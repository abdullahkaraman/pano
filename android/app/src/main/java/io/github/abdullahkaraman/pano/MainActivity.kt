package io.github.abdullahkaraman.pano

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Tek ekran: izinler, pil kısıtlaması, hizmeti başlat/durdur. */
class MainActivity : Activity() {

    companion object {
        private val PERMISSIONS = arrayOf(
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS,
        )

        fun hasPermissions(context: Context) = PERMISSIONS.all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private lateinit var status: TextView
    private lateinit var battery: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply { text = "Pano"; textSize = 28f })
        status = TextView(this).apply { textSize = 16f; setPadding(0, pad / 2, 0, pad) }
        root.addView(status)
        root.addView(Button(this).apply { text = "Başlat"; setOnClickListener { startBridge() } })
        battery = Button(this).apply { text = "Pil kısıtlamasını kaldır"; setOnClickListener { askBattery() } }
        root.addView(battery)
        root.addView(Button(this).apply {
            text = "Durdur"
            setOnClickListener { stopService(Intent(this@MainActivity, BridgeService::class.java)); render() }
        })
        root.addView(TextView(this).apply {
            textSize = 14f
            setPadding(0, pad, 0, 0)
            text = "Mac'e göndermek için: hızlı ayarlara \"Pano\" kutucuğunu ekle, ya da bir metni " +
                "paylaş menüsünden Pano'ya gönder. Mac'te kopyaladıkların otomatik olarak buraya gelir.\n\n" +
                "İlk bağlantıda iki cihazda da eşleşme onayı çıkar."
        })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun startBridge() {
        if (hasPermissions(this)) {
            BridgeService.start(this)
            render()
        } else {
            requestPermissions(PERMISSIONS, 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (hasPermissions(this)) BridgeService.start(this)
        render()
    }

    @SuppressLint("BatteryLife") // kişisel araç; arka plan BLE hizmetinin uyutulmaması gerekiyor
    private fun askBattery() {
        startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        )
    }

    private fun render() {
        status.text = when {
            !hasPermissions(this) -> "Bluetooth ve bildirim izni gerekli"
            BridgeService.instance == null -> "Durduruldu"
            BridgeService.isConnected -> "Mac'e bağlı"
            else -> "Çalışıyor, Mac bekleniyor"
        }
        val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        battery.isEnabled = !exempt
        battery.text = if (exempt) "Pil kısıtlaması kaldırıldı" else "Pil kısıtlamasını kaldır"
    }
}
