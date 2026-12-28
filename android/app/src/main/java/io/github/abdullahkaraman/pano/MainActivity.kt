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
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.concurrent.thread

/** Kaymayan tek ekran: bağlantı durumu ve eylemler. Kurulum, yardım ve güncellemeler pencerede açılır. */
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

    private lateinit var status: View
    private lateinit var bridge: BridgeView
    private lateinit var statusTitle: TextView
    private lateinit var statusBody: TextView
    private lateinit var setup: LinearLayout
    private lateinit var setupOpen: Button
    private lateinit var primary: Button
    private lateinit var secondary: Button
    private lateinit var stepPermission: View
    private lateinit var stepBattery: View
    private lateinit var stepTile: View
    private lateinit var updateStatus: TextView
    private lateinit var updateCheck: Button

    // Bir kez kurulur, kapanıp açılınca içeriği (elle denetimin sonucu dahil) korunur.
    private lateinit var setupDialog: AlertDialog
    private lateinit var infoDialog: AlertDialog
    private lateinit var updatesDialog: AlertDialog

    private var refit = true
    private var resumed = false
    private var approvalDialog: AlertDialog? = null
    private var approvalDialogAddress: String? = null
    private var forgetDialog: AlertDialog? = null
    private var promptedPendingAddress: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        promptedPendingAddress = savedInstanceState?.getString(KEY_PROMPTED_ADDRESS)
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.status)
        bridge = findViewById(R.id.bridge)
        statusTitle = findViewById(R.id.status_title)
        statusBody = findViewById(R.id.status_body)
        setupOpen = findViewById(R.id.setup_open)
        primary = findViewById(R.id.primary)
        secondary = findViewById(R.id.secondary)

        // Dar ekranda büyük yazıyla güncelleme etiketine yer aç. Uygulama simgesi kalır.
        val config = resources.configuration
        if (config.screenWidthDp < 400 && config.fontScale >= 1.4f) {
            findViewById<View>(R.id.wordmark).visibility = View.GONE
        }

        val setupView = layoutInflater.inflate(R.layout.dialog_setup, null)
        val updatesView = layoutInflater.inflate(R.layout.dialog_updates, null)
        setup = setupView.findViewById(R.id.setup)
        setupDialog = panel(R.string.setup_title, setupView)
        infoDialog = panel(R.string.info_title)
        updatesDialog = panel(R.string.updates_title, updatesView)
        setupOpen.setOnClickListener { setupDialog.show() }
        findViewById<View>(R.id.info_open).setOnClickListener { infoDialog.show() }
        infoDialog.setButton(AlertDialog.BUTTON_NEUTRAL, getString(R.string.updates_title)) { _, _ -> updatesDialog.show() }

        stepPermission = addStep(R.string.step_permission_title, R.string.step_permission_body, R.string.action_allow) { start() }
        stepBattery = addStep(R.string.step_battery_title, R.string.step_battery_body, R.string.action_allow) { askBattery() }
        stepTile = addStep(R.string.step_tile_title, R.string.step_tile_body, R.string.action_add) { addTile() }

        updateStatus = updatesView.findViewById(R.id.update_status)
        updateCheck = updatesView.findViewById(R.id.update_check)
        updateCheck.setOnClickListener { checkUpdate() }
        val autoUpdate = findViewById<Switch>(R.id.update_auto)
        findViewById<View>(R.id.update_label).setOnClickListener { autoUpdate.performClick() }
        autoUpdate.apply {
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

        // Yatayda yükseklik az: durum solda, eylemler sağda.
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            findViewById<LinearLayout>(R.id.main).orientation = LinearLayout.HORIZONTAL
            status.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            findViewById<View>(R.id.actions).layoutParams =
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.BOTTOM
                    marginStart = base[0]
                }
        }

        // Alan ya da metin değişince, çizimden hemen önce bir kez sığdırılır; yarım kare görünmez.
        status.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) refit = true
        }
        status.viewTreeObserver.addOnPreDrawListener {
            val fitted = !refit
            if (refit) {
                refit = false
                fitStatus()
            }
            fitted
        }
    }

    /** Ana ekran kaymaz: yer daralınca önce çizim, sonra ayrıntının sığmayan satırları gizlenir; tam metin yardım penceresindedir. */
    private fun fitStatus() {
        fun margin(view: View) = (view.layoutParams as ViewGroup.MarginLayoutParams).topMargin
        fun height(view: View): Int {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(status.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            return view.measuredHeight
        }
        statusBody.maxLines = Int.MAX_VALUE
        val room = status.height - margin(statusTitle) - height(statusTitle) - margin(statusBody)
        val detail = height(statusBody)
        bridge.visibility = if (detail + margin(bridge) + bridge.layoutParams.height <= room) View.VISIBLE else View.GONE
        // Yazı tipinin üst ve alt boşluklarını da gerçek satır ölçüsüne kat.
        if (detail > room) {
            var lines = statusBody.layout.getLineForVertical(room.coerceAtLeast(0)) + 1
            while (lines > 0) {
                statusBody.maxLines = lines
                if (height(statusBody) <= room) break
                lines--
            }
            statusBody.visibility = if (lines > 0) View.VISIBLE else View.GONE
        } else {
            statusBody.visibility = View.VISIBLE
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
        dismissPanels()
        super.onDestroy()
    }

    private fun panel(title: Int, view: View? = null): AlertDialog =
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(android.R.string.ok, null)
            .create()
            .apply { window?.setBackgroundDrawableResource(R.drawable.bg_dialog) }

    private fun dismissPanels() {
        setupDialog.dismiss()
        infoDialog.dismiss()
        updatesDialog.dismiss()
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
        // Bağlıyken ana ekranda ad ve gönderme ipucu durur; adresli tam kimlik yardım penceresindedir.
        statusBody.text = if (state == BridgeView.State.CONNECTED && approved != null) {
            getString(R.string.status_connected_tip, peerName(approved))
        } else {
            bodyText
        }
        refit = true
        infoDialog.setMessage(infoText(getString(title), bodyText))

        val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val tileAdded = ClipTileService.isAdded(this)
        renderStep(stepPermission, permitted)
        renderStep(stepBattery, exempt)
        renderStep(stepTile, tileAdded)
        val setupDone = permitted && exempt && tileAdded
        if (setupDone) setupDialog.dismiss()

        // İzin yokken ana eylem kurulumu açar; tek ekranda tek çağrı.
        setupOpen.visibility = if (permitted && !setupDone) View.VISIBLE else View.GONE
        when {
            !permitted -> showPrimary(R.string.setup_open) { setupDialog.show() }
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

    private fun infoText(title: String, body: String): CharSequence = SpannableStringBuilder().apply {
        fun section(heading: String, text: String) {
            if (isNotEmpty()) append("\n\n")
            append(heading, StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append("\n").append(text)
        }
        section(title, body)
        section(getString(R.string.info_receive_title), "${getString(R.string.status_connected_body)} ${getString(R.string.info_receive_files)}")
        section(getString(R.string.usage_title), getString(R.string.usage_body))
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
        dismissPanels() // onay başka pencerenin üstüne binmesin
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
