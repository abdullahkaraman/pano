package io.github.abdullahkaraman.pano

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.StatusBarManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Tek ekran: bağlantı durumu, sıralı kurulum adımları, nasıl gönderilir. */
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

    private lateinit var bridge: BridgeView
    private lateinit var statusTitle: TextView
    private lateinit var statusBody: TextView
    private lateinit var setup: LinearLayout
    private lateinit var usage: View
    private lateinit var primary: Button
    private lateinit var secondary: Button
    private lateinit var stepPermission: View
    private lateinit var stepBattery: View
    private lateinit var stepTile: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bridge = findViewById(R.id.bridge)
        statusTitle = findViewById(R.id.status_title)
        statusBody = findViewById(R.id.status_body)
        setup = findViewById(R.id.setup)
        usage = findViewById(R.id.usage)
        primary = findViewById(R.id.primary)
        secondary = findViewById(R.id.secondary)

        stepPermission = addStep(R.string.step_permission_title, R.string.step_permission_body, R.string.action_allow) { start() }
        stepBattery = addStep(R.string.step_battery_title, R.string.step_battery_body, R.string.action_allow) { askBattery() }
        stepTile = addStep(R.string.step_tile_title, R.string.step_tile_body, R.string.action_add) { addTile() }

        secondary.setOnClickListener {
            stopService(Intent(this, BridgeService::class.java))
            render()
        }

        // Açık temada sistem çubuğu simgeleri koyu olmalı.
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (night) 0 else light, light)

        // Kenardan kenara çizim: sistem çubuklarının payı içerik dolgusuna eklenir.
        val content = findViewById<View>(R.id.content)
        val base = intArrayOf(content.paddingLeft, content.paddingTop, content.paddingRight, content.paddingBottom)
        content.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(base[0] + bars.left, base[1] + bars.top, base[2] + bars.right, base[3] + bars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        BridgeService.onChange = ::render
        render()
    }

    override fun onPause() {
        BridgeService.onChange = null
        super.onPause()
    }

    private fun addStep(title: Int, body: Int, action: Int, onAction: () -> Unit): View {
        val row = layoutInflater.inflate(R.layout.item_step, setup, false)
        row.findViewById<TextView>(R.id.title).setText(title)
        row.findViewById<TextView>(R.id.body).setText(body)
        row.findViewById<Button>(R.id.action).apply {
            setText(action)
            setOnClickListener { onAction() }
        }
        setup.addView(row)
        return row
    }

    private fun renderStep(row: View, done: Boolean) {
        row.findViewById<ImageView>(R.id.mark).setImageResource(if (done) R.drawable.step_done else R.drawable.step_todo)
        row.findViewById<Button>(R.id.action).visibility = if (done) View.GONE else View.VISIBLE
        val title = row.findViewById<TextView>(R.id.title).text
        row.contentDescription = if (done) getString(R.string.step_done, title) else null
    }

    // ---- Eylemler ----

    private fun start() {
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

    @SuppressLint("BatteryLife") // arka plandaki BLE hizmetinin uyutulmaması gerekiyor
    private fun askBattery() {
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    private fun addTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, ClipTileService::class.java),
            getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_pano),
            mainExecutor,
        ) { result ->
            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
            ) {
                ClipTileService.setAdded(this, true)
            }
            render()
        }
    }

    @SuppressLint("MissingPermission") // yalnız izinler verildikten sonra gösterilir
    private fun enableBluetooth() {
        startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    }

    // ---- Durum ----

    private fun render() {
        val permitted = hasPermissions(this)
        val running = BridgeService.instance != null
        val bluetoothOn = getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true
        val connected = BridgeService.isConnected

        val (state, title, body) = when {
            !permitted -> Triple(BridgeView.State.OFF, R.string.status_permission_title, R.string.status_permission_body)
            !running -> Triple(BridgeView.State.OFF, R.string.status_off_title, R.string.status_off_body)
            !bluetoothOn -> Triple(BridgeView.State.OFF, R.string.status_bt_off_title, R.string.status_bt_off_body)
            connected -> Triple(BridgeView.State.CONNECTED, R.string.status_connected_title, R.string.status_connected_body)
            else -> Triple(BridgeView.State.WAITING, R.string.status_waiting_title, R.string.status_waiting_body)
        }
        bridge.state = state
        bridge.contentDescription = getString(title)
        statusTitle.setText(title)
        statusBody.setText(body)

        val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val tileAdded = ClipTileService.isAdded(this)
        renderStep(stepPermission, permitted)
        renderStep(stepBattery, exempt)
        renderStep(stepTile, tileAdded)
        val setupDone = permitted && exempt && tileAdded
        setup.visibility = if (setupDone) View.GONE else View.VISIBLE
        usage.visibility = if (setupDone) View.VISIBLE else View.GONE

        // İzin yokken eylem kurulum listesindeki ilk adımdır; tek ekranda tek çağrı.
        when {
            !permitted -> primary.visibility = View.GONE
            !running -> showPrimary(R.string.start_pano) { start() }
            !bluetoothOn -> showPrimary(R.string.turn_on_bluetooth) { enableBluetooth() }
            else -> primary.visibility = View.GONE
        }
        secondary.visibility = if (running) View.VISIBLE else View.GONE
        secondary.setText(R.string.stop_pano)
    }

    private fun showPrimary(text: Int, onClick: () -> Unit) {
        primary.visibility = View.VISIBLE
        primary.setText(text)
        primary.setOnClickListener { onClick() }
    }
}
