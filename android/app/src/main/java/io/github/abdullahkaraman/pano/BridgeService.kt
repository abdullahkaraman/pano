package io.github.abdullahkaraman.pano

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.content.ComponentName
import java.util.UUID
import org.json.JSONException
import org.json.JSONObject

/**
 * Ön plan hizmeti: BLE GATT sunucusu + reklam. Mac bağlanınca reklam durur (pil),
 * bağlantı kopunca yeniden başlar. Bütün durum ana thread'de değişir.
 */
@SuppressLint("MissingPermission") // izinler MainActivity'de alınmadan hizmet başlatılmaz
class BridgeService : Service() {

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("6e1f0001-5a3c-4b8e-9d2a-7c1b0e9f4a10")
        val TO_PHONE_UUID: UUID = UUID.fromString("6e1f0002-5a3c-4b8e-9d2a-7c1b0e9f4a10")
        val TO_MAC_UUID: UUID = UUID.fromString("6e1f0003-5a3c-4b8e-9d2a-7c1b0e9f4a10")
        val FILES_UUID: UUID = UUID.fromString("6e1f0004-5a3c-4b8e-9d2a-7c1b0e9f4a10")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val CHANNEL = "pano"
        private const val NOTIF_ID = 1
        private const val BEAT_TIMEOUT_MS = 60_000L // Mac 20 sn'de bir yoklar
        private const val PREFS = "pano"
        private const val KEY_APPROVED_ADDRESS = "approved_peer_address"
        private const val KEY_APPROVED_NAME = "approved_peer_name"

        @Volatile var instance: BridgeService? = null
            private set

        /** Açık ekranın durumu yeniden çizmesi için; ana thread'de çağrılır. */
        var onChange: (() -> Unit)? = null

        val isRunning: Boolean get() = instance?.let { !it.stopping } ?: false

        val isConnected: Boolean get() = instance?.linked ?: false

        fun approvedPeer(context: Context): PeerIdentity? =
            instance?.approvedPeer ?: loadApprovedPeer(context)

        fun pendingPeer(): PeerIdentity? = instance?.pendingPeer

        /** Onaylı Mac kaydını kalıcı olarak siler, açık oturumu/aktarımları kapatıp hizmeti durdurur. */
        fun forgetPeer(context: Context) {
            clearApprovedPeer(context)
            instance?.forgetAndStop()
            context.stopService(Intent(context, BridgeService::class.java))
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, BridgeService::class.java))
        }

        private fun loadApprovedPeer(context: Context): PeerIdentity? {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return PeerIdentity.from(
                prefs.getString(KEY_APPROVED_ADDRESS, null),
                prefs.getString(KEY_APPROVED_NAME, null),
            )
        }

        private fun saveApprovedPeer(context: Context, peer: PeerIdentity) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_APPROVED_ADDRESS, peer.address)
                .putString(KEY_APPROVED_NAME, peer.name)
                .commit()
        }

        private fun clearApprovedPeer(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_APPROVED_ADDRESS)
                .remove(KEY_APPROVED_NAME)
                .commit()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var manager: BluetoothManager
    private lateinit var trust: PeerTrust
    private var server: BluetoothGattServer? = null
    private var toMac: BluetoothGattCharacteristic? = null
    private var advertising = false
    private var serverGeneration = 0L
    private var linkGeneration = 0L
    private var transfersStopped = false
    private var stopping = false

    private var mac: BluetoothDevice? = null
    private var subscribed = false
    private var macFiles = false // Mac "hello" dedi: kontrol çerçevelerini anlıyor
    private lateinit var transfers: Transfers
    private var lastBeat = 0L // 0: bu Mac yoklama göndermiyor (eski sürüm), zaman aşımı uygulanmaz
    private val mtus = mutableMapOf<String, Int>()
    private val inbox = Reassembler()
    private val outQueue = ArrayDeque<ByteArray>()
    private var sending = false
    private var retries = 0

    val approvedPeer: PeerIdentity? get() = trust.approved
    val pendingPeer: PeerIdentity? get() = trust.pending

    // Telefon uyurken zamanlayıcı gecikir; süre her okumada yeniden hesaplanır.
    private val silent get() = lastBeat != 0L && SystemClock.elapsedRealtime() - lastBeat >= BEAT_TIMEOUT_MS
    private val linked: Boolean
        get() {
            val device = mac ?: return false
            return subscribed && !silent && trust.isTrusted(device.address, isBonded(device))
        }

    /** Link açık görünse de Mac susmuşsa bağlantıyı bırakır, yeniden bulunabilir olur. */
    private val dropIfSilent = Runnable {
        if (!silent) return@Runnable
        dropActiveSession(mac)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(BluetoothManager::class.java)
        trust = PeerTrust(loadApprovedPeer(this))
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN)
        )
        transfers = Transfers(this, ::sendControl)
        transfersStopped = false
        stopping = false
        registerReceiver(
            btState,
            IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            },
        )
        instance = this
        Updater.schedule(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (stopping || transfersStopped) {
            stopping = false
            trust = PeerTrust(loadApprovedPeer(this))
            transfers = Transfers(this, ::sendControl)
            transfersStopped = false
        }
        startForeground(NOTIF_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (server == null && manager.adapter?.isEnabled == true) setUp()
        return START_STICKY
    }

    override fun onDestroy() {
        stopping = true
        unregisterReceiver(btState)
        stopTransfersOnce()
        tearDown()
        instance = null
        onChange?.invoke()
        super.onDestroy()
    }

    // ---- Eş onayı ve unutma ----

    /** Bekleyen eşleşmiş Mac adayını onaylar; sonraki yeniden denemede kabul edilir. */
    fun approvePending(expectedAddress: String): Boolean {
        val clean = normalizePeerAddress(expectedAddress) ?: return false
        val device = try {
            manager.adapter?.getRemoteDevice(clean)
        } catch (_: IllegalArgumentException) {
            null
        }
        val bonded = device != null && isBonded(device)
        if (!bonded) {
            val effect = trust.onBondLost(clean, mac?.address)
            if (effect.pendingCleared) refresh()
            return false
        }
        val approved = trust.approvePending(clean, bonded = true) ?: return false
        saveApprovedPeer(this, approved)
        if (server != null && manager.adapter?.isEnabled == true && mac == null) startAdvertising()
        refresh()
        return true
    }

    /** Bekleyen adayı bu oturum boyunca reddeder; tekrar onay penceresi açılmaz. */
    fun rejectPending(expectedAddress: String): Boolean {
        if (!trust.rejectPending(expectedAddress)) return false
        refresh()
        return true
    }

    /** Onaylı kaydı siler, açık oturumu ve aktarımları kapatıp hizmeti durdurur. */
    private fun forgetAndStop() {
        trust.forget()
        stopping = true
        stopTransfersOnce()
        tearDown()
        stopSelf()
    }

    // ---- Mac'e gönderme ----

    /** Kuyruğa alındıysa null, alınmadıysa kullanıcıya gösterilecek sebebin string kaynak kimliği döner. */
    fun send(text: String): Int? {
        val device = mac
        if (device == null || !linked) return R.string.mac_not_connected
        val chunks = frame(text, payloadLimit(device)) ?: return R.string.text_too_long
        outQueue.addAll(chunks)
        pump()
        return null
    }

    /** `send` gibi sebep döner; dosyalar her durumda burada devralınır ve kapatılır. */
    fun sendFiles(files: List<OutFile>): Int? {
        val reason = when {
            !linked -> R.string.mac_not_connected
            !macFiles -> R.string.mac_too_old
            Transfers.macHosts().isEmpty() -> R.string.no_wifi
            else -> null
        }
        if (reason != null) files.forEach { it.fd.close() } else transfers.send(files)
        return reason
    }

    private fun sendControl(message: JSONObject): Boolean {
        val device = mac
        if (device == null || !linked || !macFiles) return false
        val chunks = frame(message.toString(), payloadLimit(device), control = true) ?: return false
        outQueue.addAll(chunks)
        pump()
        return true
    }

    private fun onMessage(message: Message) {
        when (message) {
            is Message.Text -> toClipboard(message.text)
            is Message.Control -> {
                val json = try { JSONObject(message.json) } catch (_: JSONException) { return }
                when (json.optString("t")) {
                    "hello" -> macFiles = true
                    "offer" -> transfers.onOffer(json)
                    "fail" -> transfers.onFail(json)
                }
            }
        }
    }

    private fun pump() {
        if (sending) return
        val device = mac ?: return
        val bonded = isBonded(device)
        if (!trust.canSendNotification(device.address, bonded, mac?.address, subscribed)) {
            outQueue.clear()
            retries = 0
            if (!trust.isTrusted(device.address, bonded)) dropActiveSession(device)
            return
        }
        val chunk = outQueue.firstOrNull() ?: return
        val ch = toMac ?: return
        val result = server?.notifyCharacteristicChanged(device, ch, false, chunk)
        if (result == BluetoothStatusCodes.SUCCESS) {
            sending = true
            retries = 0
        } else if (++retries < 50) {
            val linkGen = linkGeneration
            main.postDelayed({ if (linkGen == linkGeneration) pump() }, 20)
        } else {
            outQueue.clear()
            retries = 0
        }
    }

    // ---- Kurulum ----

    private fun setUp() {
        val gen = ++serverGeneration
        val s = manager.openGattServer(this, makeCallback(gen)) ?: return
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                TO_PHONE_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED,
            )
        )
        val notify = BluetoothGattCharacteristic(
            TO_MAC_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
        )
        notify.addDescriptor(
            BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED or
                    BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED,
            )
        )
        service.addCharacteristic(notify)
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                FILES_UUID,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
            )
        )
        toMac = notify
        server = s
        s.addService(service) // reklam onServiceAdded'da başlar
    }

    private fun tearDown() {
        serverGeneration++ // eski sunucudan gelebilecek gecikmiş geri çağrıları geçersiz kılar
        stopAdvertising()
        mac?.let { server?.cancelConnection(it) }
        server?.close()
        server = null
        toMac = null
        mtus.clear()
        trust.clearTransient()
        resetLink()
        refresh()
    }

    private fun stopTransfersOnce() {
        if (transfersStopped) return
        transfersStopped = true
        transfers.stop()
    }

    private fun dropActiveSession(device: BluetoothDevice? = mac) {
        val target = device ?: mac
        target?.let { server?.cancelConnection(it) }
        resetLink()
        if (server != null && manager.adapter?.isEnabled == true) startAdvertising()
        refresh()
    }

    private fun resetLink() {
        linkGeneration++
        mac = null
        subscribed = false
        macFiles = false
        inbox.reset()
        outQueue.clear()
        sending = false
        retries = 0
        lastBeat = 0L
        main.removeCallbacks(dropIfSilent)
    }

    private fun startAdvertising() {
        if (advertising || server == null) return
        val advertiser = manager.adapter?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .setIncludeDeviceName(false)
            .build()
        advertiser.startAdvertising(settings, data, advertiseCallback)
        advertising = true
    }

    private fun stopAdvertising() {
        if (!advertising) return
        manager.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
        advertising = false
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            val gen = serverGeneration
            main.post {
                if (gen != serverGeneration) return@post
                advertising = false
                main.postDelayed({ if (gen == serverGeneration && mac == null) startAdvertising() }, 5_000)
            }
        }
    }

    private val btState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_ON -> if (!stopping && server == null) setUp()
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        advertising = false
                        tearDown()
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        ?: return
                    val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    if (state != BluetoothDevice.BOND_BONDED) handleBondLoss(device)
                }
            }
        }
    }

    private fun handleBondLoss(device: BluetoothDevice) {
        val effect = trust.onBondLost(device.address, mac?.address)
        if (effect.dropActiveSession) {
            dropActiveSession(device)
        } else if (effect.pendingCleared) {
            refresh()
        }
    }

    // ---- GATT olayları (binder thread'den ana thread'e taşınır; eski sunucu olayları düşürülür) ----

    private fun makeCallback(gen: Long) = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            main.post {
                if (gen != serverGeneration) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) startAdvertising()
            }
        }

        // Sunucu telefonun bütün BLE bağlantılarını görür (saat, kulaklık). Yalnız aktif ve onaylı
        // Mac koptuğunda oturum sıfırlanır; bekleyen aday kopunca onay isteği korunur.
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState != BluetoothProfile.STATE_DISCONNECTED) return
            main.post {
                if (gen != serverGeneration) return@post
                normalizePeerAddress(device.address)?.let(mtus::remove)
                if (trust.onDisconnect(device.address, mac?.address)) {
                    resetLink()
                    startAdvertising()
                    refresh()
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, newMtu: Int) {
            main.post {
                if (gen != serverGeneration) return@post
                normalizePeerAddress(device.address)?.let { mtus[it] = newMtu }
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
        ) {
            main.post {
                if (gen != serverGeneration) return@post
                if (!trust.canRead(device.address, isBonded(device))) {
                    server?.sendResponse(device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION, 0, null)
                    return@post
                }
                val ok = characteristic.uuid == FILES_UUID && offset in 0..1
                server?.sendResponse(
                    device, requestId,
                    if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_READ_NOT_PERMITTED,
                    offset, if (ok) byteArrayOf(1).copyOfRange(offset, 1) else null,
                )
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            val payload = value.copyOf()
            main.post {
                if (gen != serverGeneration) return@post
                val bonded = isBonded(device)
                val trusted = trust.isTrusted(device.address, bonded)
                val active = samePeer(device, mac)
                if (!trusted) {
                    if (responseNeeded) {
                        server?.sendResponse(device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION, 0, null)
                    }
                    // Aktif oturumun eşleşmesi düştüyse bağlantıyı hemen bırak.
                    if (active) dropActiveSession(device)
                    return@post
                }
                // Abone olmayan onaylı Mac yazarsa reddedilir: bağlı olmadığını anlayıp yeniden abone olur.
                val ok = characteristic.uuid == TO_PHONE_UUID && !preparedWrite && offset == 0 &&
                    trust.canReceiveFrame(device.address, bonded, mac?.address, subscribed)
                if (responseNeeded) {
                    server?.sendResponse(
                        device, requestId,
                        if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,
                        0, null,
                    )
                }
                if (ok) {
                    if (payload.isEmpty() || lastBeat != 0L) beat()
                    inbox.feed(payload).forEach(::onMessage)
                }
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            val payload = value.copyOf()
            main.post {
                if (gen != serverGeneration) return@post
                val validTarget = descriptor.uuid == CCCD_UUID &&
                    descriptor.characteristic?.uuid == TO_MAC_UUID &&
                    !preparedWrite &&
                    offset == 0
                val isEnable = payload.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                val isDisable = payload.contentEquals(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
                if (!validTarget || (!isEnable && !isDisable)) {
                    if (responseNeeded) {
                        server?.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0, null)
                    }
                    return@post
                }

                val bonded = isBonded(device)
                if (isEnable) {
                    val previousName = trust.approved?.name
                    when (
                        val decision = trust.evaluateSubscribe(
                            address = device.address,
                            name = safeName(device),
                            bonded = bonded,
                            validNotificationEnable = true,
                        )
                    ) {
                        is SubscribeDecision.Allow -> {
                            if (decision.peer.name != previousName) saveApprovedPeer(this@BridgeService, decision.peer)
                            if (responseNeeded) {
                                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                            }
                            resetLink()
                            mac = device
                            subscribed = true
                            stopAdvertising()
                            refresh()
                        }
                        is SubscribeDecision.Pending -> {
                            // Eşleşmiş aday kullanıcı onaylayana dek reddedilir; Mac yeniden dener.
                            if (responseNeeded) {
                                server?.sendResponse(
                                    device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION, 0, null,
                                )
                            }
                            if (decision.stateChanged) refresh()
                        }
                        SubscribeDecision.Reject -> {
                            if (responseNeeded) {
                                server?.sendResponse(
                                    device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION, 0, null,
                                )
                            }
                        }
                    }
                } else {
                    when (trust.evaluateUnsubscribe(device.address, bonded, mac?.address)) {
                        UnsubscribeDecision.ALLOW_AND_RESET -> {
                            if (responseNeeded) {
                                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                            }
                            resetLink()
                            startAdvertising()
                            refresh()
                        }
                        UnsubscribeDecision.ALLOW_NOOP -> {
                            if (responseNeeded) {
                                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                            }
                        }
                        UnsubscribeDecision.REJECT_AND_RESET -> {
                            if (responseNeeded) {
                                server?.sendResponse(
                                    device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION, 0, null,
                                )
                            }
                            dropActiveSession(device)
                        }
                        UnsubscribeDecision.REJECT -> {
                            if (responseNeeded) {
                                server?.sendResponse(
                                    device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION, 0, null,
                                )
                            }
                        }
                    }
                }
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor,
        ) {
            main.post {
                if (gen != serverGeneration) return@post
                if (descriptor.uuid != CCCD_UUID || descriptor.characteristic?.uuid != TO_MAC_UUID || offset != 0) {
                    server?.sendResponse(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, 0, null)
                    return@post
                }
                if (!trust.canRead(device.address, isBonded(device))) {
                    server?.sendResponse(device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION, 0, null)
                    return@post
                }
                val value = if (subscribed && samePeer(device, mac)) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            main.post {
                if (gen != serverGeneration) return@post
                // Eski veya başka bir cihazın geri çağrısı aktif oturumu bozamaz.
                if (!samePeer(device, mac) || !sending) return@post
                sending = false
                val bonded = isBonded(device)
                if (!trust.canSendNotification(device.address, bonded, mac?.address, subscribed)) {
                    outQueue.clear()
                    retries = 0
                    if (!trust.isTrusted(device.address, bonded)) dropActiveSession(device)
                    return@post
                }
                if (status == BluetoothGatt.GATT_SUCCESS) outQueue.removeFirstOrNull() else outQueue.clear()
                pump()
            }
        }
    }

    private fun isBonded(device: BluetoothDevice): Boolean = try {
        device.bondState == BluetoothDevice.BOND_BONDED
    } catch (_: SecurityException) {
        false
    }

    private fun safeName(device: BluetoothDevice): String? = try {
        device.name
    } catch (_: SecurityException) {
        null
    }

    private fun samePeer(a: BluetoothDevice?, b: BluetoothDevice?): Boolean {
        val left = normalizePeerAddress(a?.address) ?: return false
        val right = normalizePeerAddress(b?.address) ?: return false
        return left == right
    }

    private fun payloadLimit(device: BluetoothDevice): Int {
        val mtu = normalizePeerAddress(device.address)?.let(mtus::get) ?: 23
        return mtu.coerceAtLeast(23) - 3
    }

    private fun beat() {
        lastBeat = SystemClock.elapsedRealtime()
        main.removeCallbacks(dropIfSilent)
        main.postDelayed(dropIfSilent, BEAT_TIMEOUT_MS)
    }

    private fun toClipboard(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mac", text))
    }

    // ---- Bildirim ve kutucuk durumu ----

    private fun refresh() {
        if (!stopping) {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification())
        }
        TileService.requestListeningState(this, ComponentName(this, ClipTileService::class.java))
        onChange?.invoke()
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val sendIntent = PendingIntent.getActivity(
            this, 1, Intent(this, SendActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when {
            manager.adapter?.isEnabled != true -> getString(R.string.notif_bluetooth_off)
            isConnected -> getString(R.string.connected_to_mac)
            pendingPeer != null -> getString(R.string.notif_approval_needed)
            else -> getString(R.string.notif_waiting_for_mac)
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_pano)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.send_to_mac), sendIntent).build())
            .build()
    }
}
