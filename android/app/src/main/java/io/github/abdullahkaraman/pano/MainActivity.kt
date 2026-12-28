package io.github.abdullahkaraman.pano

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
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
import android.widget.Switch
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.concurrent.thread

/** Tek ekran: bağlantı durumu, sıralı kurulum adımları, nasıl gönderilir. */
class MainActivity : Activity() {

    companion object {
        private const val KEY_PROMPTED_ADDRESS = "prompted_pending_address"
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
    private lateinit var updateStatus: TextView
    private lateinit var updateCheck: Button

    private var resumed = false
    private var approvalDialog: AlertDialog? = null
    private var approvalDialogAddress: String? = null
    private var forgetDialog: AlertDialog? = null
    private var promptedPendingAddress: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        promptedPendingAddress = savedInstanceState?.getString(KEY_PROMPTED_ADDRESS)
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

        updateStatus = findViewById(R.id.update_status)
        updateCheck = findViewById(R.id.update_check)
        updateCheck.setOnClickListener { checkUpdate() }
        findViewById<Switch>(R.id.update_auto).apply {
            isChecked = Updater.isAutomatic(context)
            showUpdateMode(isChecked)
            setOnCheckedChangeListener { _, on ->
                Updater.setAutomatic(context, on)
                if (updateCheck.isEnabled) showUpdateMode(on) // süren elle denetimin durumu silinmesin
            }
        }
        Updater.schedule(this)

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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PROMPTED_ADDRESS, promptedPendingAddress)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        BridgeService.onChange = ::render
        render()
    }

    override fun onPause() {
        resumed = false
        BridgeService.onChange = null
        super.onPause()
    }

    override fun onDestroy() {
        dismissApprovalDialog()
        forgetDialog?.dismiss()
        forgetDialog = null
        super.onDestroy()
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

    private fun showUpdateMode(automatic: Boolean) {
        updateStatus.setText(if (automatic) R.string.update_body else R.string.update_body_off)
    }

    /** İndirme dakikalar sürebilir; iş parçacığı kapanan ekranı bellekte tutmaz. */
    private fun checkUpdate() {
        updateCheck.isEnabled = false
        updateStatus.setText(R.string.update_checking)
        val app = applicationContext
        val screen = WeakReference(this)
        thread {
            val result = Updater.check(app, manual = true)
            app.mainExecutor.execute {
                screen.get()?.takeUnless { it.isDestroyed }?.run {
                    updateStatus.setText(result.text)
                    updateCheck.isEnabled = true
                }
            }
        }
    }

    // ---- Durum ----

    private fun render() {
        val permitted = hasPermissions(this)
        val running = BridgeService.isRunning
        val bluetoothOn = getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true
        val connected = BridgeService.isConnected
        val approved = BridgeService.approvedPeer(this)
        val pending = if (permitted && running && bluetoothOn && approved == null) BridgeService.pendingPeer() else null

        val state: BridgeView.State
        val title: Int
        val bodyText: String
        when {
            !permitted -> {
                state = BridgeView.State.OFF
                title = R.string.status_permission_title
                bodyText = getString(R.string.status_permission_body)
            }
            !running -> {
                state = BridgeView.State.OFF
                title = R.string.status_off_title
                bodyText = getString(R.string.status_off_body)
            }
            !bluetoothOn -> {
                state = BridgeView.State.OFF
                title = R.string.status_bt_off_title
                bodyText = getString(R.string.status_bt_off_body)
            }
            connected && approved != null -> {
                state = BridgeView.State.CONNECTED
                title = R.string.status_connected_title
                bodyText = getString(R.string.status_connected_peer_body, peerName(approved), approved.address)
            }
            pending != null -> {
                state = BridgeView.State.WAITING
                title = R.string.status_approval_title
                bodyText = getString(R.string.status_approval_body, peerName(pending), pending.address)
            }
            approved != null -> {
                state = BridgeView.State.WAITING
                title = R.string.status_waiting_title
                bodyText = getString(R.string.status_waiting_approved_body, peerName(approved), approved.address)
            }
            else -> {
                state = BridgeView.State.WAITING
                title = R.string.status_waiting_title
                bodyText = getString(R.string.status_waiting_body)
            }
        }
        bridge.state = state
        bridge.contentDescription = getString(title)
        statusTitle.setText(title)
        statusBody.text = bodyText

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
            pending != null -> showPrimary(R.string.approve_mac) { showApprovalDialog(pending) }
            approved != null -> showPrimary(R.string.forget_mac) { showForgetDialog(approved) }
            else -> primary.visibility = View.GONE
        }
        when {
            running -> showSecondary(R.string.stop_pano) {
                stopService(Intent(this, BridgeService::class.java))
                render()
            }
            approved != null -> showSecondary(R.string.forget_mac) { showForgetDialog(approved) }
            else -> secondary.visibility = View.GONE
        }

        syncDialogs(pending, approved)
    }

    private fun syncDialogs(pending: PeerIdentity?, approved: PeerIdentity?) {
        if (approved == null && forgetDialog?.isShowing == true) {
            forgetDialog?.dismiss()
            forgetDialog = null
        }
        if (pending == null) {
            dismissApprovalDialog()
            promptedPendingAddress = null
            return
        }
        if (approvalDialog?.isShowing == true && approvalDialogAddress != pending.address) {
            dismissApprovalDialog()
        }
        // Aynı bekleyen aday için Mac yeniden denemelerinde tekrar tekrar pencere açılmaz.
        if (resumed && approvalDialog?.isShowing != true && promptedPendingAddress != pending.address) {
            showApprovalDialog(pending)
        }
    }

    private fun showApprovalDialog(candidate: PeerIdentity) {
        if (approvalDialog?.isShowing == true && approvalDialogAddress == candidate.address) return
        dismissApprovalDialog()
        promptedPendingAddress = candidate.address
        approvalDialogAddress = candidate.address
        approvalDialog = AlertDialog.Builder(this)
            .setTitle(R.string.approval_dialog_title)
            .setMessage(getString(R.string.approval_dialog_body, peerName(candidate), candidate.address))
            .setPositiveButton(R.string.action_approve) { _, _ ->
                BridgeService.instance?.approvePending(candidate.address)
                render()
            }
            .setNegativeButton(R.string.action_reject) { _, _ ->
                BridgeService.instance?.rejectPending(candidate.address)
                render()
            }
            .setOnDismissListener {
                approvalDialog = null
                approvalDialogAddress = null
            }
            .show()
    }

    private fun showForgetDialog(peer: PeerIdentity) {
        if (forgetDialog?.isShowing == true) return
        forgetDialog = AlertDialog.Builder(this)
            .setTitle(R.string.forget_dialog_title)
            .setMessage(getString(R.string.forget_dialog_body, peerName(peer), peer.address))
            .setPositiveButton(R.string.action_forget) { _, _ ->
                promptedPendingAddress = null
                BridgeService.forgetPeer(this)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { forgetDialog = null }
            .show()
    }

    private fun dismissApprovalDialog() {
        approvalDialog?.dismiss()
        approvalDialog = null
        approvalDialogAddress = null
    }

    private fun peerName(peer: PeerIdentity): String =
        peer.name ?: getString(R.string.unknown_mac)

    private fun showPrimary(text: Int, onClick: () -> Unit) {
        primary.visibility = View.VISIBLE
        primary.setText(text)
        primary.setOnClickListener { onClick() }
    }

    private fun showSecondary(text: Int, onClick: () -> Unit) {
        secondary.visibility = View.VISIBLE
        secondary.setText(text)
        secondary.setOnClickListener { onClick() }
    }
}
