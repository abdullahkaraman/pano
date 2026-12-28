import CoreBluetooth
import Foundation

let serviceUUID = CBUUID(string: "6E1F0001-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let toPhoneUUID = CBUUID(string: "6E1F0002-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let toMacUUID = CBUUID(string: "6E1F0003-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let filesUUID = CBUUID(string: "6E1F0004-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let beatInterval: TimeInterval = 20
let retryDelay: TimeInterval = 10

/// Telefonu servis UUID'siyle bulur, bağlanır, koparsa yeniden arar. Bütün olaylar ana kuyrukta.
final class Bridge: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    var onState: ((String, Bool) -> Void)?
    var onReceive: ((String) -> Void)?
    var onControl: (([String: Any]) -> Void)?
    /// Onay bekleyen telefon var; kim olduğu `candidate`'ta.
    var onCandidate: (() -> Void)?

    private(set) var candidate: PeerCandidate?
    private var trust = PeerTrust()
    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var toPhone: CBCharacteristic?
    private var toMac: CBCharacteristic?
    private var ready = false
    private var phoneFiles = false // telefon dosya aktarımını destekliyor
    private var inbox = Reassembler()
    private var outQueue: [Data] = []
    private var writing = false
    private var retry: Timer? // en çok bir bekleyen deneme; `reset` iptal eder

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
        Timer.scheduledTimer(withTimeInterval: beatInterval, repeats: true) { [weak self] _ in self?.beat() }
    }

    // MARK: Onay

    var hasTrustedPhone: Bool { trust.isPinned }

    /// Veri alışverişine açık telefon: bağlı, onaylı ve abone olunmuş.
    private var livePhone: CBPeripheral? {
        guard ready, let p = peripheral, p.state == .connected, trust.isApproved(p.identifier) else { return nil }
        return p
    }

    /// Yalnız hâlâ bağlı olan ve kullanıcıya gösterilen telefonu onaylar.
    func approve(_ id: UUID) {
        guard let p = peripheral, p.state == .connected, p.identifier == id,
              candidate?.id == id, trust.approve(id) else { return }
        relink(p) // baştan abone olur: iki tarafın çerçevesi de temiz başlar
    }

    /// Bu oturumda bir daha bağlanmaz, başka telefon aramayı sürdürür.
    func decline(_ id: UUID) {
        trust.decline(id)
        guard let p = peripheral, p.identifier == id else { return }
        drop(p)
        scan(adopt: true)
    }

    /// Onayı siler ve bağlantıyı keser. Dosya kuyruğu yeni telefona geçmesin diye ardından uygulama kapanmalı.
    func forget() {
        trust.forget()
        if central.state == .poweredOn { central.stopScan() }
        cancelRetry() // bağlı telefon yokken de bekleyen deneme kalmasın
        if let p = peripheral { drop(p) }
    }

    private func drop(_ p: CBPeripheral) {
        peripheral = nil // geç gelen olayları artık yok sayılır
        reset()
        central.cancelPeripheralConnection(p)
    }

    /// Eşleşti ama onaysız: aboneliği bırakır ki onaya kadar telefon da veri göndermesin.
    private func hold(_ p: CBPeripheral, _ ch: CBCharacteristic) {
        p.setNotifyValue(false, for: ch)
        candidate = PeerCandidate(id: p.identifier, name: peerDisplayName(p.name))
        report(NSLocalizedString("status.awaiting_approval", comment: ""))
        onCandidate?()
    }

    // MARK: Gönderme

    /// Kuyruğa alındıysa nil, alınmadıysa sebep döner.
    @discardableResult
    func send(_ text: String) -> String? {
        enqueue(text, control: false)
    }

    /// Dosya gönderilemiyorsa sebebi.
    var fileBlocker: String? {
        if livePhone == nil { return NSLocalizedString("send.phone_not_connected", comment: "") }
        return phoneFiles ? nil : NSLocalizedString("file.phone_too_old", comment: "")
    }

    /// Yalnız desteklediği bilinen telefona gider; `send` gibi sebep döner.
    @discardableResult
    func sendControl(_ message: [String: Any]) -> String? {
        if let reason = fileBlocker { return reason }
        guard let json = try? JSONSerialization.data(withJSONObject: message) else {
            return NSLocalizedString("file.failed", comment: "")
        }
        return enqueue(String(decoding: json, as: UTF8.self), control: true)
    }

    private func enqueue(_ text: String, control: Bool) -> String? {
        guard let p = livePhone else { return NSLocalizedString("send.phone_not_connected", comment: "") }
        let size = max(20, p.maximumWriteValueLength(for: .withoutResponse))
        guard let chunks = frame(text, chunkSize: size, control: control) else { return NSLocalizedString("send.text_too_long", comment: "") }
        outQueue.append(contentsOf: chunks)
        pump()
        return nil
    }

    private func pump() {
        guard !writing, let p = livePhone, let ch = toPhone, let next = outQueue.first else { return }
        writing = true
        p.writeValue(next, for: ch, type: .withResponse)
    }

    /// Boş yazma: telefon Mac'in hâlâ burada olduğunu, Mac de telefonun yanıt verdiğini görür.
    private func beat() {
        guard ready, outQueue.isEmpty else { return }
        outQueue.append(Data())
        pump()
    }

    private func report(_ text: String, connected: Bool = false) { onState?(text, connected) }

    /// `adopt`: bilinen telefona reklam beklemeden de bağlan. Uyku sonrası sistem bağlantısı
    /// açık kalabilir; telefon o zaman kendini bağlı sayar, reklam yapmaz ve taramada görünmez.
    private func scan(adopt: Bool) {
        guard central.state == .poweredOn else { return }
        if !adopt, trust.pinned != nil {
            central.stopScan()
            report(NSLocalizedString("status.retry_phone", comment: ""))
            scheduleRetry()
            return
        }
        report(NSLocalizedString("status.searching", comment: ""))
        central.scanForPeripherals(withServices: [serviceUUID])
        if adopt, let id = trust.reconnectID,
           let known = central.retrievePeripherals(withIdentifiers: [id]).first {
            attach(known)
        }
        if peripheral == nil { scheduleRetry() }
    }

    /// Tarama sürerken onaylı telefonu reklamsız da dener. Telefon Mac'i henüz onaylamadıysa
    /// aboneliği reddeder; sabit bekleme hızlı kopma döngüsünü önler.
    private func scheduleRetry() {
        cancelRetry()
        guard trust.pinned != nil else { return }
        let timer = Timer(fire: Date(timeIntervalSinceNow: retryDelay), interval: 0, repeats: false) { [weak self] _ in
            guard let self, self.peripheral == nil, self.trust.pinned != nil else { return }
            self.retry = nil
            self.scan(adopt: true)
        }
        retry = timer
        RunLoop.main.add(timer, forMode: .common)
    }

    private func cancelRetry() {
        retry?.invalidate()
        retry = nil
    }

    private func attach(_ p: CBPeripheral) {
        reset() // önceki telefonun kuyruğu ve onay isteği buna geçmesin
        peripheral = p
        p.delegate = self
        central.connect(p)
    }

    /// Bağlantı açıkken servisi baştan kurar (telefonda servis değişti ya da yazma reddedildi).
    private func relink(_ p: CBPeripheral) {
        guard p == peripheral, p.state == .connected else { return }
        reset()
        report(NSLocalizedString("status.connecting", comment: ""))
        p.discoverServices([serviceUUID])
    }

    private func reset() {
        cancelRetry()
        candidate = nil
        toPhone = nil
        toMac = nil
        ready = false
        phoneFiles = false
        inbox.reset()
        outQueue.removeAll()
        writing = false
    }

    // MARK: Central

    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        if c.state != .poweredOn { peripheral = nil; reset() }
        switch c.state {
        case .poweredOn: scan(adopt: true)
        case .poweredOff: report(NSLocalizedString("status.bluetooth_off", comment: ""))
        case .unauthorized: report(NSLocalizedString("status.bluetooth_unauthorized", comment: ""))
        default: report(NSLocalizedString("status.bluetooth_unavailable", comment: ""))
        }
    }

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral,
                        advertisementData: [String: Any], rssi: NSNumber) {
        guard c.isScanning, trust.mayConnect(p.identifier) else { return }
        if let current = peripheral, current.state != .disconnected {
            guard current.state == .connecting, current.identifier != p.identifier else { return }
            c.cancelPeripheralConnection(current) // bilinen telefon yok, başkası bulundu
        }
        report(NSLocalizedString("status.connecting", comment: ""))
        attach(p)
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) {
        guard p == peripheral else { return }
        c.stopScan()
        p.discoverServices([serviceUUID])
    }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        guard p == peripheral else { return }
        peripheral = nil
        reset()
        scan(adopt: false)
    }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        guard p == peripheral else { return }
        peripheral = nil
        reset()
        // Hata yoksa biz kestik (servis yok, eşleşme başarısız): hemen değil, `retryDelay` sonra deneriz.
        scan(adopt: error != nil)
    }

    // MARK: Peripheral

    func peripheral(_ p: CBPeripheral, didModifyServices invalidated: [CBService]) {
        if invalidated.contains(where: { $0.uuid == serviceUUID }) { relink(p) }
    }

    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard p == peripheral else { return }
        guard let s = p.services?.first(where: { $0.uuid == serviceUUID }) else {
            central.cancelPeripheralConnection(p); return
        }
        p.discoverCharacteristics([toPhoneUUID, toMacUUID, filesUUID], for: s)
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) {
        guard p == peripheral else { return }
        let chars = s.characteristics ?? []
        guard let w = chars.first(where: { $0.uuid == toPhoneUUID }),
              let n = chars.first(where: { $0.uuid == toMacUUID }) else {
            central.cancelPeripheralConnection(p); return
        }
        toPhone = w
        toMac = n
        phoneFiles = chars.contains { $0.uuid == filesUUID } // eski telefonda yok, metin yine çalışır
        // Şifreli CCCD: ilk seferde macOS ve Android eşleşme onayı ister.
        p.setNotifyValue(true, for: n)
    }

    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor ch: CBCharacteristic, error: Error?) {
        guard p == peripheral, p.state == .connected, ch === toMac else { return }
        if let error {
            reset()
            report(String(format: NSLocalizedString("status.pairing_failed", comment: ""), error.localizedDescription))
            central.cancelPeripheralConnection(p)
            return
        }
        if candidate != nil { return } // aboneliği `hold` bıraktı, onay bekleniyor
        guard ch.isNotifying else {
            reset()
            report(NSLocalizedString("status.link_not_ready", comment: ""))
            central.cancelPeripheralConnection(p)
            return
        }
        guard trust.isApproved(p.identifier) else { hold(p, ch); return }
        ready = true
        report(NSLocalizedString("status.connected", comment: ""), connected: true)
        if phoneFiles { sendControl(["t": "hello"]) }
        pump()
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor ch: CBCharacteristic, error: Error?) {
        guard p == livePhone, ch === toMac, error == nil, let value = ch.value else { return }
        for message in inbox.feed(value) {
            switch message {
            case .text(let text):
                onReceive?(text)
            case .control(let json):
                guard let object = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] else { continue }
                onControl?(object)
            }
        }
    }

    func peripheral(_ p: CBPeripheral, didWriteValueFor ch: CBCharacteristic, error: Error?) {
        guard p == peripheral, ch === toPhone else { return } // eski bağlantının yazması kuyruğu ilerletmesin
        if error != nil { relink(p); return }
        writing = false
        if !outQueue.isEmpty { outQueue.removeFirst() }
        pump()
    }
}
