package io.github.abdullahkaraman.pano

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread
import org.json.JSONException
import org.json.JSONObject

/**
 * Yeni sürümü GitHub'dan indirir, doğrular ve İndirilenler'e koyar. Kurulumu her zaman kullanıcı başlatır.
 */
object Updater {
    enum class Result(val text: Int) {
        CURRENT(R.string.update_current),
        DOWNLOADED(R.string.update_downloaded),
        UNREACHABLE(R.string.update_unreachable),
        REJECTED(R.string.update_rejected),
        BUSY(R.string.update_busy),
    }

    private const val JOB_ID = 1
    private const val NOTIF_ID = 2 // 1 hizmetin, 100 sonrası aktarımların
    private const val CHANNEL = "updates"
    private const val HOUR_MS = 60 * 60_000L
    private const val TIMEOUT_MS = 15_000
    private const val LIMIT_MS = 5 * 60_000L // işin 10 dakikalık sistem sınırının altında
    private const val MAX_API = 1L shl 20

    private const val KEY_AUTO = "auto"
    private const val KEY_URI = "uri"
    private const val KEY_MEDIA = "media_version"
    private const val KEY_SAVED = "saved_sha256" // yalnız yayımlama bitince yazılır
    private const val KEY_REJECTED = "rejected_sha256"

    private val busy = AtomicBoolean()

    private fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun isAutomatic(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, true)

    fun setAutomatic(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO, on).apply()
        schedule(context)
    }

    /** Otomatik denetim yalnız kotasız ağda çalışır; elle denetim her ağı kullanır. */
    fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (!isAutomatic(context)) {
            jobs.cancel(JOB_ID)
        } else if (jobs.getPendingJob(JOB_ID) == null) {
            jobs.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, UpdateJob::class.java))
                    .setPeriodic(24 * HOUR_MS, 2 * HOUR_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setPersisted(true)
                    .setBackoffCriteria(HOUR_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build()
            )
        }
    }

    /** Ağ ve dosya işi yapar; ana thread'de çağrılmaz. */
    fun check(context: Context, manual: Boolean, cancelled: () -> Boolean = { false }): Result {
        if (!busy.compareAndSet(false, true)) return Result.BUSY
        val apk = File(context.cacheDir, "update.apk")
        val deadline = SystemClock.elapsedRealtime() + LIMIT_MS
        return try {
            update(context, manual, apk) {
                val optedOut = !manual && !isAutomatic(context)
                if (cancelled() || optedOut || SystemClock.elapsedRealtime() > deadline) throw IOException("stopped")
            }
        } catch (_: RejectedUpdate) {
            Result.REJECTED
        } catch (_: JSONException) {
            Result.REJECTED
        } catch (_: Exception) { // ağ ve dosya hatalarının yanında MediaStore'un attıkları
            Result.UNREACHABLE
        } finally {
            apk.delete()
            busy.set(false)
        }
    }

    private fun update(context: Context, manual: Boolean, apk: File, alive: () -> Unit): Result {
        val packages = context.packageManager
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val installed = identity(packages.getPackageInfo(context.packageName, flags))
        val release = latest(installed.versionCode, alive)
        if (release == null) {
            clean(context)
            return Result.CURRENT
        }
        val prefs = prefs(context)
        // Kullanıcı indirileni sildiyse yalnız elle denetim yeniden indirir.
        if (prefs.getString(KEY_SAVED, null) == release.sha256 && (!manual || isSaved(context, release))) {
            if (manual) announce(context, release)
            return Result.DOWNLOADED
        }
        if (!manual && prefs.getString(KEY_REJECTED, null) == release.sha256) return Result.REJECTED

        get(release.url, redirects = 1, alive) { input -> apk.outputStream().use { release.receive(input, it, alive) } }
        val archive = packages.getPackageArchiveInfo(apk.path, flags)
        if (archive == null || !release.trusts(identity(archive), installed)) {
            prefs.edit().putString(KEY_REJECTED, release.sha256).commit()
            return Result.REJECTED
        }
        alive()
        publish(context, release, apk, alive)
        announce(context, release)
        return Result.DOWNLOADED
    }

    private fun identity(info: PackageInfo) = ApkIdentity(
        info.packageName, info.longVersionCode, info.versionName,
        info.signingInfo?.apkContentsSigners?.map { it.toCharsString() }.orEmpty().toSet(),
    )

    private fun latest(installed: Long, alive: () -> Unit): UpdateRelease? {
        val body = ByteArrayOutputStream()
        get(UpdateRelease.API, redirects = 0, alive) { input ->
            UpdateRelease.copy(input, MAX_API, alive) { bytes, count -> body.write(bytes, 0, count) }
        }
        val json = JSONObject(body.toString("UTF-8"))
        val assets = json.getJSONArray("assets")
        return UpdateRelease.newer(
            json.getString("tag_name"),
            json.getBoolean("draft") || json.getBoolean("prerelease"),
            List(assets.length()) {
                val asset = assets.getJSONObject(it)
                ReleaseAsset(
                    asset.getString("name"), asset.getString("browser_download_url"),
                    asset.getLong("size"), asset.optString("digest"),
                )
            },
            installed,
        )
    }

    /** `alive` her istekten önce, yönlendirmeler dahil, yeniden sorulur. */
    private fun get(url: String, redirects: Int, alive: () -> Unit, read: (InputStream) -> Unit) {
        alive()
        val link = URL(url).openConnection() as HttpsURLConnection
        try {
            link.connectTimeout = TIMEOUT_MS
            link.readTimeout = TIMEOUT_MS
            link.instanceFollowRedirects = false
            link.useCaches = false
            link.setRequestProperty("User-Agent", "Pano") // varsayılan başlık telefon modelini taşır
            link.setRequestProperty("Accept-Encoding", "identity")
            val status = link.responseCode
            val next = link.getHeaderField("Location")
            when {
                status == HttpsURLConnection.HTTP_OK -> link.inputStream.use(read)
                status in 300..399 && redirects > 0 && next != null && UpdateRelease.isAssetHost(next) ->
                    get(next, redirects - 1, alive, read)
                else -> throw IOException("http $status")
            }
        } finally {
            link.disconnect()
        }
    }

    // ---- İndirilenler ----

    /** Yarım kalan kayıt da sonraki denetimde silinebilsin diye satır, içerik yazılmadan kaydedilir. */
    private fun publish(context: Context, release: UpdateRelease, apk: File, alive: () -> Unit) {
        clean(context)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, release.fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val row = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("insert")
        prefs(context).edit()
            .putString(KEY_URI, row.toString())
            .putString(KEY_MEDIA, MediaStore.getVersion(context))
            .commit()
        try {
            val output = resolver.openOutputStream(row) ?: throw IOException("open")
            output.use { out -> apk.inputStream().use { it.copyTo(out) } }
            alive()
            val published = resolver.update(row, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            if (published != 1) throw IOException("publish")
        } catch (e: Exception) {
            clean(context)
            throw e
        }
        prefs(context).edit().putString(KEY_SAVED, release.sha256).commit()
    }

    /** Medya veritabanı yenilendiyse eski kimlik başka bir dosyayı gösterebilir; o zaman kayda güvenilmez. */
    private fun savedRow(context: Context): Uri? {
        val prefs = prefs(context)
        if (prefs.getString(KEY_MEDIA, null) != MediaStore.getVersion(context)) return null
        return prefs.getString(KEY_URI, null)?.let(Uri::parse)
    }

    private fun isSaved(context: Context, release: UpdateRelease): Boolean {
        val row = savedRow(context) ?: return false
        return context.contentResolver.query(row, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)
            ?.use { it.moveToFirst() && it.getLong(0) == release.size } == true
    }

    /** Yalnız güncelleyicinin kendi koyduğu dosyayı ve bildirimini siler; alınan APK'lara dokunmaz. */
    private fun clean(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        savedRow(context)?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        prefs(context).edit().remove(KEY_URI).remove(KEY_MEDIA).remove(KEY_SAVED).commit()
    }

    private fun announce(context: Context, release: UpdateRelease) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.updates_title), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            context, NOTIF_ID, OpenFileActivity.downloads(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            NOTIF_ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_pano)
                .setContentTitle(context.getString(R.string.update_notif_title, release.version))
                .setContentText(context.getString(R.string.update_notif_body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}

/** Günlük arka plan denetimi; Pano hizmeti kapalıyken de çalışır. */
class UpdateJob : JobService() {
    private var stopped = AtomicBoolean()

    override fun onStartJob(params: JobParameters): Boolean {
        val stop = AtomicBoolean().also { stopped = it }
        thread {
            val result = Updater.check(applicationContext, manual = false, cancelled = stop::get)
            if (!stop.get()) jobFinished(params, result == Updater.Result.UNREACHABLE)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped.set(true)
        return true
    }
}
