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

        @Volatile var instance: BridgeService? = null
            private set

        /** Açık ekranın durumu yeniden çizmesi için; ana thread'de çağrılır. */
        var onChange: (() -> Unit)? = null

        val isConnected: Boolean get() = instance?.linked ?: false

        fun start(context: Context) {
            context.startForegroundService(Intent(context, BridgeService::class.java))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var manager: BluetoothManager
    private var server: BluetoothGattServer? = null
    private var toMac: BluetoothGattCharacteristic? = null
    private var advertising = false

    private var mac: BluetoothDevice? = null
    private var subscribed = false
    private var macFiles = false // Mac "hello" dedi: kontrol çerçevelerini anlıyor
    private lateinit var transfers: Transfers
    private var lastBeat = 0L // 0: bu Mac yoklama göndermiyor (eski sürüm), zaman aşımı uygulanmaz
    private val mtus = mutableMapOf<BluetoothDevice, Int>()
    private val inbox = Reassembler()
    private val outQueue = ArrayDeque<ByteArray>()
    private var sending = false
    private var retries = 0

    // Telefon uyurken zamanlayıcı gecikir; süre her okumada yeniden hesaplanır.
    private val silent get() = lastBeat != 0L && SystemClock.elapsedRealtime() - lastBeat >= BEAT_TIMEOUT_MS
    private val linked get() = mac != null && subscribed && !silent

    /** Link açık görünse de Mac susmuşsa bağlantıyı bırakır, yeniden bulunabilir olur. */
    private val dropIfSilent = Runnable {
        if (!silent) return@Runnable
        mac?.let { server?.cancelConnection(it) }
        resetLink()
        startAdvertising()
        refresh()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        manager = getSystemService(BluetoothManager::class.java)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN)
        )
        transfers = Transfers(this, ::sendControl)
        registerReceiver(btState, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (server == null && manager.adapter?.isEnabled == true) setUp()
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(btState)
        transfers.stop()
        tearDown()
        instance = null
        onChange?.invoke()
        super.onDestroy()
    }

    // ---- Mac'e gönderme ----

    /** Kuyruğa alındıysa null, alınmadıysa kullanıcıya gösterilecek sebebin string kaynak kimliği döner. */
    fun send(text: String): Int? {
        val device = mac
        if (device == null || !linked) return R.string.mac_not_connected
        val chunks = frame(text, (mtus[device] ?: 23) - 3) ?: return R.string.text_too_long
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
        val chunks = frame(message.toString(), (mtus[device] ?: 23) - 3, control = true) ?: return false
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
        val chunk = outQueue.firstOrNull() ?: return
        val ch = toMac ?: return
        val result = server?.notifyCharacteristicChanged(device, ch, false, chunk)
        if (result == BluetoothStatusCodes.SUCCESS) {
            sending = true
            retries = 0
        } else if (++retries < 50) {
            main.postDelayed(::pump, 20)
        } else {
            outQueue.clear()
            retries = 0
        }
    }

    // ---- Kurulum ----

    private fun setUp() {
        val s = manager.openGattServer(this, callback) ?: return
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
        stopAdvertising()
        server?.close()
        server = null
        toMac = null
        mtus.clear()
        resetLink()
        refresh()
    }

    private fun resetLink() {
        mac = null
        subscribed = false
        macFiles = false
        inbox.reset()
        outQueue.clear()
        sending = false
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
            main.post { advertising = false; main.postDelayed(::startAdvertising, 5_000) }
        }
    }

    private val btState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> if (server == null) setUp()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    advertising = false
                    tearDown()
                }
            }
        }
    }

    // ---- GATT olayları (binder thread'den ana thread'e taşınır) ----

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            main.post { if (status == BluetoothGatt.GATT_SUCCESS) startAdvertising() }
        }

        // Sunucu telefonun bütün BLE bağlantılarını görür (saat, kulaklık). Mac, ancak
        // bildirimlere abone olunca (onDescriptorWriteRequest) Mac sayılır.
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState != BluetoothProfile.STATE_DISCONNECTED) return
            main.post {
                mtus.remove(device)
                if (device == mac) {
                    resetLink()
                    startAdvertising()
                    refresh()
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, newMtu: Int) {
            main.post { mtus[device] = newMtu }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
        ) {
            val ok = characteristic.uuid == FILES_UUID && offset <= 1
            server?.sendResponse(
                device, requestId,
                if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_READ_NOT_PERMITTED,
                offset, if (ok) byteArrayOf(1).copyOfRange(offset, 1) else null,
            )
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            main.post {
                // Abone olmayan yazarsa reddedilir: Mac bağlı olmadığını anlar, yeniden abone olur.
                val ok = characteristic.uuid == TO_PHONE_UUID && !preparedWrite && offset == 0 &&
                    device == mac && subscribed
                if (responseNeeded) {
                    server?.sendResponse(
                        device, requestId,
                        if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED,
                        0, null,
                    )
                }
                if (ok) {
                    if (value.isEmpty() || lastBeat != 0L) beat()
                    inbox.feed(value).forEach(::onMessage)
                }
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            if (descriptor.uuid == CCCD_UUID) main.post {
                val enable = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (enable) {
                    resetLink()
                    mac = device
                    subscribed = true
                    stopAdvertising()
                } else if (device == mac) {
                    resetLink()
                    startAdvertising()
                }
                refresh()
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor,
        ) {
            val value = if (subscribed && device == mac) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            main.post {
                sending = false
                if (status == BluetoothGatt.GATT_SUCCESS) outQueue.removeFirstOrNull() else outQueue.clear()
                pump()
            }
        }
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
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification())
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
