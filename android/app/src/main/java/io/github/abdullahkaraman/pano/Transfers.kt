package io.github.abdullahkaraman.pano

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/** Gönderilecek açık dosya; `size` negatifse bilinmiyor. */
class OutFile(val fd: ParcelFileDescriptor, val name: String, val size: Long)

/**
 * Dosya gönderme kuyruğu ve alma. Telefon hep dinler, Mac hep bağlanır. Kontrol mesajları ana
 * thread'de, dosya ve ağ işi kendi thread'lerinde. `sendControl` Mac'e ulaşamıyorsa false döner.
 */
class Transfers(private val context: Context, private val sendControl: (JSONObject) -> Boolean) {

    companion object {
        private const val CHANNEL = "files"
        private const val PROGRESS_MS = 500L
        private val NICS = listOf("wlan", "swlan", "ap", "eth", "tun") // Mac bu sırayla dener; tun: VPN

        /** Mac'in ulaşabileceği IPv4 adresleri; boşsa Wi-Fi da VPN de yok. */
        fun macHosts(): List<String> = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { nic -> nic.isUp && !nic.isLoopback && NICS.any { nic.name.startsWith(it) } }
                .sortedBy { nic -> NICS.indexOfFirst { nic.name.startsWith(it) } }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
        } catch (_: IOException) {
            emptyList()
        }
    }

    /** Mac'in bağlanmasını bekleyen teklif; `reason` beklemenin neden kesildiğini taşır. */
    private class Offer(val server: ServerSocket) {
        @Volatile var reason = R.string.transfer_failed
    }

    private class Place(val collection: Uri, val folder: String, val saved: Int, val mediaMime: String? = null)

    /** Fotoğraf ve video galeride görünsün diye kendi klasörüne gider. */
    private fun placeFor(name: String): Place {
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT)).orEmpty()
        return when {
            type.startsWith("image/") -> Place(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_PICTURES + "/Pano", R.string.saved_to_gallery, type,
            )
            type.startsWith("video/") -> Place(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_MOVIES + "/Pano", R.string.saved_to_gallery, type,
            )
            else -> Place(MediaStore.Downloads.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_DOWNLOADS, R.string.saved_to_downloads)
        }
    }

    private class Failure(val reason: Int) : IOException()

    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val outgoing = Executors.newSingleThreadExecutor()
    private val waiting = mutableMapOf<String, Offer>() // yalnız ana thread
    private val receiving = mutableSetOf<String>() // yalnız ana thread
    private val noteIds = AtomicInteger(100)

    private val sockets = mutableSetOf<Closeable>() // `stopped` ile birlikte kendi kilidi altında
    private var stopped = false

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_files), NotificationManager.IMPORTANCE_LOW)
        )
    }

    // ---- Ana thread ----

    fun send(files: List<OutFile>) = files.forEach { outgoing.execute { upload(it) } }

    fun onOffer(message: JSONObject) {
        val id = message.opt("id") as? String ?: return
        if (id.length != 36 || runCatching { UUID.fromString(id) }.isFailure) return
        val size = when (val n = message.opt("size")) {
            is Long -> n
            is Int -> n.toLong()
            else -> -2L
        }
        val incoming = IncomingFile.accept(message.opt("name") as? String ?: "", size)
        if (incoming == null || receiving.size >= 2 || id in receiving || id in waiting) {
            sendControl(fail(id, "policy"))
            return
        }
        val key = try {
            Base64.getDecoder().decode(message.optString("key"))
        } catch (_: IllegalArgumentException) {
            ByteArray(0)
        }
        when {
            key.size != 32 -> sendControl(fail(id, "error"))
            macHosts().isEmpty() -> sendControl(fail(id, "no_wifi"))
            else -> {
                receiving.add(id)
                thread {
                    try { download(id, key, incoming) }
                    finally { main.post { receiving.remove(id) } }
                }
            }
        }
    }

    fun onFail(message: JSONObject) {
        val offer = waiting[message.optString("id")] ?: return
        when (message.optString("reason")) {
            "no_wifi" -> offer.reason = R.string.no_wifi
            "policy" -> offer.reason = R.string.file_policy
        }
        offer.server.close()
    }

    /** Açık soketleri kapatır; süren ve sıradaki aktarımlar hata yolundan geçip dosyalarını kapatır. */
    fun stop() {
        outgoing.shutdown()
        synchronized(sockets) {
            stopped = true
            sockets.toList()
        }.forEach { it.close() }
    }

    // ---- Aktarım thread'leri ----

    private fun upload(file: OutFile) = awake {
        val note = noteIds.incrementAndGet()
        try {
            file.fd.use { fd ->
                val id = UUID.randomUUID().toString()
                val key = ByteArray(32).also(SecureRandom()::nextBytes)
                show(note, file.name, R.string.sending_to_mac, percent = -1)
                val link = listen(id, key) { hosts, port ->
                    JSONObject().put("t", "offer").put("id", id).put("name", file.name).put("size", file.size)
                        .put("key", Base64.getEncoder().encodeToString(key)).put("hosts", hosts).put("port", port)
                }
                try {
                    link.send(FileInputStream(fd.fileDescriptor), file.size, progress(note, file.name, R.string.sending_to_mac, file.size))
                } finally {
                    release(link)
                }
            }
            show(note, file.name, R.string.sent_to_mac)
        } catch (e: Exception) {
            show(note, file.name, (e as? Failure)?.reason ?: R.string.transfer_failed)
        }
    }

    private fun download(id: String, key: ByteArray, incoming: IncomingFile) = awake {
        val name = incoming.name
        val size = incoming.size
        val link = try {
            listen(id, key) { hosts, port ->
                JSONObject().put("t", "ready").put("id", id).put("hosts", hosts).put("port", port)
            }
        } catch (_: IOException) {
            main.post { sendControl(fail(id, "error")) } // Mac bağlanamadı; hatayı o gösterir
            return@awake
        }
        val note = noteIds.incrementAndGet()
        val resolver = context.contentResolver
        val place = placeFor(name)
        var partial: Uri? = null
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.RELATIVE_PATH, place.folder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val row = resolver.insert(place.collection, values) ?: throw IOException("insert")
            partial = row
            val output = resolver.openOutputStream(row) ?: throw IOException("open")
            output.use { link.receive(it, incoming, progress(note, name, R.string.receiving_from_mac, size)) }
            val published = resolver.update(row, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            if (published != 1) throw IOException("publish")
            partial = null
            try {
                link.confirm()
            } catch (_: IOException) { // dosya artık yerinde; yanıt gitmese de silinmez
            }
            val open = place.mediaMime?.let { OpenFileActivity.media(context, row, it) }
                ?: OpenFileActivity.downloads(context)
            show(note, name, place.saved, open = open)
        } catch (_: Exception) {
            partial?.let { runCatching { resolver.delete(it, null, null) } }
            show(note, name, R.string.transfer_failed)
        } finally {
            release(link)
        }
    }

    /** Dinlemeye başlar, `announce` mesajını Mac'e yollar ve Mac'in bağlanmasını bekler. */
    private fun listen(id: String, key: ByteArray, announce: (JSONArray, Int) -> JSONObject): FileLink {
        val hosts = macHosts()
        if (hosts.isEmpty()) throw Failure(R.string.no_wifi)
        val server = track(ServerSocket(0))
        val offer = Offer(server)
        val message = announce(JSONArray(hosts), server.localPort)
        main.post {
            waiting[id] = offer
            if (!sendControl(message)) {
                offer.reason = R.string.mac_not_connected
                server.close()
            }
        }
        try {
            return track(FileLink.accept(server, key))
        } catch (_: IOException) {
            throw Failure(offer.reason)
        } finally {
            main.post { waiting.remove(id) }
            release(server)
        }
    }

    private fun fail(id: String, reason: String) = JSONObject().put("t", "fail").put("id", id).put("reason", reason)

    private fun <T : Closeable> track(item: T): T {
        synchronized(sockets) {
            if (!stopped) {
                sockets += item
                return item
            }
        }
        item.close()
        throw IOException("stopped")
    }

    private fun release(item: Closeable) {
        synchronized(sockets) { sockets -= item }
        item.close()
    }

    /** İşlemci ve Wi-Fi yalnız aktarım sürerken uyanık tutulur. */
    @SuppressLint("WakelockTimeout") // süre dosyaya bağlı; takılan aktarım 30 sn'de hataya düşer
    private fun awake(work: () -> Unit) {
        val cpu = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pano:transfer")
        val wifi = context.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "pano:transfer")
        cpu.acquire()
        wifi.acquire()
        try {
            work()
        } finally {
            wifi.release()
            cpu.release()
        }
    }

    // ---- Bildirim ----

    private fun progress(note: Int, name: String, text: Int, size: Long): (Long) -> Unit {
        var shown = 0L
        return { done ->
            val now = SystemClock.elapsedRealtime()
            if (now - shown >= PROGRESS_MS) {
                shown = now
                show(note, name, text, percent = if (size > 0) (done * 100 / size).toInt() else -1)
            }
        }
    }

    /** `percent` verilirse sürüyor demektir, -1 boyut bilinmiyor; `open` dokununca açılır. */
    private fun show(note: Int, name: String, text: Int, percent: Int? = null, open: Intent? = null) {
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_pano)
            .setContentTitle(name)
            .setContentText(context.getString(text))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
        if (percent != null) builder.setProgress(100, percent.coerceAtLeast(0), percent < 0).setOngoing(true)
        if (open != null) {
            builder.setContentIntent(
                PendingIntent.getActivity(context, note, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
        }
        manager.notify(note, builder.build())
    }
}

/**
 * Alınan dosya bildirimine dokunulunca açar. Medya dosyaları okuma izniyle görüntüleyiciye gider;
 * İndirilenler'deki dosyalar sistem İndirilenler'i açar.
 */
class OpenFileActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val downloads = intent?.getBooleanExtra(EXTRA_DOWNLOADS, false) == true
        val opened = if (downloads) openDownloads() else openMedia()
        if (!opened) {
            val hint = if (downloads) R.string.cannot_open_file else R.string.cannot_open_media
            Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
        }
        finish()
    }

    private fun openMedia(): Boolean {
        val uri = intent?.getParcelableExtra(EXTRA_URI, Uri::class.java) ?: return false
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull()?.takeIf(::isMedia)
            ?: intent?.getStringExtra(EXTRA_MIME)?.takeIf(::isMedia)
            ?: return false
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return launch(view)
    }

    private fun openDownloads(): Boolean =
        launch(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun launch(target: Intent): Boolean = try {
        startActivity(target)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    companion object {
        private const val EXTRA_URI = "uri"
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_DOWNLOADS = "downloads"

        private fun isMedia(mime: String): Boolean =
            mime.startsWith("image/") || mime.startsWith("video/")

        fun media(context: Context, uri: Uri, mime: String): Intent =
            Intent(context, OpenFileActivity::class.java)
                .putExtra(EXTRA_URI, uri)
                .putExtra(EXTRA_MIME, mime)

        fun downloads(context: Context): Intent =
            Intent(context, OpenFileActivity::class.java)
                .putExtra(EXTRA_DOWNLOADS, true)
    }
}
