import AppKit
import ServiceManagement
import Sparkle

/// Menü çubuğu uygulaması: panoyu izler, telefona gönderir; telefondan geleni panoya yazar.
final class App: NSObject, NSApplicationDelegate, NSMenuItemValidation {
    private let bridge = Bridge()
    private weak var approvalWindow: NSWindow?
    private lazy var transfers = Transfers(bridge: bridge)
    private lazy var notifier = Notifier()
    private var state = (text: NSLocalizedString("starting", comment: ""), connected: false)
    private var dropZone: DropZone?
    private var progress: Int? // aktarım yoksa nil, boyut bilinmiyorsa -1
    private let pasteboard = NSPasteboard.general
    private var lastChange = NSPasteboard.general.changeCount
    private var item: NSStatusItem!
    private var updaterController: SPUStandardUpdaterController?
    private let stateItem = NSMenuItem(title: NSLocalizedString("starting", comment: ""), action: nil, keyEquivalent: "")
    private let autoItem = NSMenuItem(title: NSLocalizedString("menu.auto_send", comment: ""), action: #selector(toggleAuto), keyEquivalent: "")
    private let loginItem = NSMenuItem(title: NSLocalizedString("menu.launch_at_login", comment: ""), action: #selector(toggleLogin), keyEquivalent: "")
    private let forgetItem = NSMenuItem(title: NSLocalizedString("menu.forget_phone", comment: ""), action: #selector(forgetPhone), keyEquivalent: "")
    private let checkUpdatesItem = NSMenuItem(title: NSLocalizedString("menu.check_updates", comment: ""), action: #selector(checkForUpdates(_:)), keyEquivalent: "")
    private let autoUpdatesItem = NSMenuItem(title: NSLocalizedString("menu.auto_updates", comment: ""), action: #selector(toggleAutoUpdates), keyEquivalent: "")

    private var autoSend: Bool {
        get { UserDefaults.standard.object(forKey: "autoSend") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "autoSend") }
    }

    private var autoUpdatesEnabled: Bool {
        guard let updater = updaterController?.updater else { return false }
        return updater.automaticallyChecksForUpdates
    }

    func applicationDidFinishLaunching(_ note: Notification) {
        item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        setIcon(connected: false)

        let menu = NSMenu()
        stateItem.isEnabled = false
        menu.addItem(stateItem)
        menu.addItem(.separator())
        let sendNow = NSMenuItem(title: NSLocalizedString("menu.send_now", comment: ""), action: #selector(sendNow), keyEquivalent: "")
        let sendFile = NSMenuItem(title: NSLocalizedString("menu.send_file", comment: ""), action: #selector(chooseFiles), keyEquivalent: "")
        for i in [sendNow, sendFile, autoItem, loginItem, forgetItem] { i.target = self; menu.addItem(i) }
        menu.addItem(.separator())
        for i in [checkUpdatesItem, autoUpdatesItem] { i.target = self; menu.addItem(i) }
        menu.addItem(.separator())
        menu.addItem(NSMenuItem(title: NSLocalizedString("menu.quit", comment: ""), action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q"))
        item.menu = menu
        updaterController = SPUStandardUpdaterController(startingUpdater: true, updaterDelegate: nil, userDriverDelegate: nil)
        refreshChecks()

        bridge.onState = { [weak self] text, connected in
            if let self, self.bridge.candidate == nil, let window = self.approvalWindow,
               NSApp.modalWindow === window { NSApp.abortModal() }
            self?.state = (text, connected)
            self?.render()
        }
        bridge.onReceive = { [weak self] text in self?.receive(text) }
        // Ana kuyruk bloğunun içinden runModal, pencere kapanana kadar Bluetooth olaylarını durdururdu.
        bridge.onCandidate = { [weak self] in RunLoop.main.perform { self?.askApproval() } }
        transfers.onProgress = { [weak self] percent in
            self?.progress = percent
            self?.render()
        }
        transfers.onSent = { [weak self] name in
            self?.notifier.show(name, NSLocalizedString("file.sent", comment: ""))
        }
        transfers.onReceived = { [weak self] url in
            self?.notifier.show(url.lastPathComponent, NSLocalizedString("file.received", comment: ""), file: url)
        }
        transfers.onError = { [weak self] name, reason in
            self?.notifier.show(name, reason, denied: { self?.stateItem.title = reason })
        }
        dropZone = DropZone(canSend: { [weak self] in self?.bridge.fileBlocker == nil },
                            onDrop: { [weak self] in self?.transfers.send($0) })
        _ = notifier // bildirime tıklanarak açılınca da delege hazır olsun

        Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in self?.tick() }
    }

    private func tick() {
        guard pasteboard.changeCount != lastChange else { return }
        lastChange = pasteboard.changeCount
        if autoSend { sendClipboard(manual: false) }
    }

    private func sendClipboard(manual: Bool) {
        guard let text = shareableText() else {
            if manual { stateItem.title = NSLocalizedString("status.nothing_to_send", comment: "") }
            return
        }
        guard !looksLikeSecret(text) else {
            if manual { stateItem.title = NSLocalizedString("status.private_text", comment: "") }
            return
        }
        let reason = bridge.send(text)
        if manual, let reason { stateItem.title = reason }
    }

    /// Parola yöneticilerinin gizli/geçici işaretlediği içerik gönderilmez (nspasteboard.org).
    private func shareableText() -> String? {
        let skip: Set<String> = [
            "org.nspasteboard.ConcealedType",
            "org.nspasteboard.TransientType",
            "org.nspasteboard.AutoGeneratedType",
        ]
        let types = Set((pasteboard.types ?? []).map(\.rawValue))
        guard types.isDisjoint(with: skip) else { return nil }
        return pasteboard.string(forType: .string).flatMap { $0.isEmpty ? nil : $0 }
    }

    private func receive(_ text: String) {
        pasteboard.clearContents()
        pasteboard.setString(text, forType: .string)
        lastChange = pasteboard.changeCount // telefona geri yankılanmasın
    }

    /// Aktarım sürerken yüzde, bitince gerçek bağlantı durumu.
    private func render() {
        setIcon(connected: state.connected)
        let percent = progress.map { $0 < 0 ? "…" : "\($0)%" }
        item.button?.title = percent.map { " " + $0 } ?? ""
        item.button?.imagePosition = percent == nil ? .imageOnly : .imageLeading
        stateItem.title = percent.map { String(format: NSLocalizedString("status.transferring", comment: ""), $0) } ?? state.text
    }

    // MARK: Telefon onayı

    private func askApproval() {
        guard let phone = bridge.candidate else { return } // bu arada koptu ya da yanıtlandı
        let name = phone.name ?? NSLocalizedString("peer.unnamed", comment: "")
        let allowed = confirm(
            String(format: NSLocalizedString("peer.approve_title", comment: ""), name),
            String(format: NSLocalizedString("peer.approve_info", comment: ""), phone.id.uuidString),
            action: NSLocalizedString("peer.approve", comment: ""),
            cancel: NSLocalizedString("peer.decline", comment: ""), approving: true)
        guard bridge.candidate == phone else { return }
        guard allowed else { bridge.decline(phone.id); return }
        lastChange = pasteboard.changeCount // onaydan önce kopyalanan gönderilmesin
        bridge.approve(phone.id)
    }

    @objc private func forgetPhone() {
        guard confirm(
            NSLocalizedString("peer.forget_title", comment: ""),
            NSLocalizedString("peer.forget_info", comment: ""),
            action: NSLocalizedString("peer.forget", comment: ""),
            cancel: NSLocalizedString("peer.cancel", comment: "")) else { return }
        bridge.forget()
        NSApp.terminate(nil) // bekleyen dosyalar yeni telefona gitmesin
    }

    /// Return ile yanlışlıkla onaylanmaz: eylem düğmesine tıklamak gerekir.
    private func confirm(_ title: String, _ info: String, action: String, cancel: String, approving: Bool = false) -> Bool {
        let alert = NSAlert()
        alert.alertStyle = .warning
        alert.messageText = title
        alert.informativeText = info
        let cancelButton = alert.addButton(withTitle: cancel)
        cancelButton.keyEquivalent = "\u{1b}"
        let actionButton = alert.addButton(withTitle: action)
        actionButton.keyEquivalent = ""
        actionButton.hasDestructiveAction = !approving
        alert.window.initialFirstResponder = cancelButton
        if approving { approvalWindow = alert.window }
        defer { approvalWindow = nil }
        NSApp.activate(ignoringOtherApps: true)
        return alert.runModal() == .alertSecondButtonReturn
    }

    func validateMenuItem(_ menuItem: NSMenuItem) -> Bool {
        switch menuItem {
        case forgetItem:
            return bridge.hasTrustedPhone
        case checkUpdatesItem:
            return updaterController?.updater.canCheckForUpdates ?? false
        case autoUpdatesItem:
            autoUpdatesItem.state = autoUpdatesEnabled ? .on : .off
            return updaterController != nil
        default:
            return true
        }
    }

    // MARK: Dosya gönderme

    @objc private func chooseFiles() {
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = true
        panel.canChooseDirectories = false
        NSApp.activate(ignoringOtherApps: true)
        // runModal yoklama zamanlayıcısını durdurur, telefon bağlantıyı bırakırdı.
        panel.begin { [weak self] response in
            if response == .OK { self?.transfers.send(panel.urls) }
        }
    }

    private func setIcon(connected: Bool) {
        item.button?.image = makeStatusIcon(connected: connected)
        item.button?.appearsDisabled = !connected
    }

    private func refreshChecks() {
        autoItem.state = autoSend ? .on : .off
        loginItem.state = SMAppService.mainApp.status == .enabled ? .on : .off
        autoUpdatesItem.state = autoUpdatesEnabled ? .on : .off
    }

    @objc private func sendNow() {
        render()
        sendClipboard(manual: true)
    }

    @objc private func toggleAuto() {
        autoSend.toggle()
        refreshChecks()
    }

    @objc private func toggleLogin() {
        do {
            if SMAppService.mainApp.status == .enabled {
                try SMAppService.mainApp.unregister()
            } else {
                try SMAppService.mainApp.register()
            }
        } catch {
            stateItem.title = NSLocalizedString("status.login_failed", comment: "")
        }
        refreshChecks()
    }

    @objc private func checkForUpdates(_ sender: Any?) {
        NSApp.activate(ignoringOtherApps: true)
        updaterController?.checkForUpdates(sender)
    }

    @objc private func toggleAutoUpdates() {
        guard let updater = updaterController?.updater else { return }
        let enabled = !autoUpdatesEnabled
        updater.automaticallyDownloadsUpdates = enabled
        updater.automaticallyChecksForUpdates = enabled
        refreshChecks()
    }
}

let app = NSApplication.shared
let delegate = App()
app.delegate = delegate
app.setActivationPolicy(.accessory)
app.run()
