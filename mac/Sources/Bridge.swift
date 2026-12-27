import CoreBluetooth
import Foundation

let serviceUUID = CBUUID(string: "6E1F0001-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let toPhoneUUID = CBUUID(string: "6E1F0002-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let toMacUUID = CBUUID(string: "6E1F0003-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let filesUUID = CBUUID(string: "6E1F0004-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let beatInterval: TimeInterval = 20

/// Telefonu servis UUID'siyle bulur, bağlanır, koparsa yeniden arar. Bütün olaylar ana kuyrukta.
final class Bridge: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    var onState: ((String, Bool) -> Void)?
    var onReceive: ((String) -> Void)?
    var onControl: (([String: Any]) -> Void)?

    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var toPhone: CBCharacteristic?
    private var ready = false
    private var phoneFiles = false // telefon dosya aktarımını destekliyor
    private var inbox = Reassembler()
    private var outQueue: [Data] = []
    private var writing = false
    private let phoneKey = "phoneID"

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
        Timer.scheduledTimer(withTimeInterval: beatInterval, repeats: true) { [weak self] _ in self?.beat() }
    }

    /// Kuyruğa alındıysa nil, alınmadıysa sebep döner.
    @discardableResult
    func send(_ text: String) -> String? {
        enqueue(text, control: false)
    }

    /// Dosya gönderilemiyorsa sebebi.
    var fileBlocker: String? {
        if !ready { return NSLocalizedString("send.phone_not_connected", comment: "") }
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
        guard ready, let p = peripheral else { return NSLocalizedString("send.phone_not_connected", comment: "") }
        let size = max(20, p.maximumWriteValueLength(for: .withoutResponse))
        guard let chunks = frame(text, chunkSize: size, control: control) else { return NSLocalizedString("send.text_too_long", comment: "") }
        outQueue.append(contentsOf: chunks)
        pump()
        return nil
    }

    private func pump() {
        guard !writing, let p = peripheral, let ch = toPhone, let next = outQueue.first else { return }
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
        report(NSLocalizedString("status.searching", comment: ""))
        central.scanForPeripherals(withServices: [serviceUUID])
        if adopt, let id = UserDefaults.standard.string(forKey: phoneKey).flatMap(UUID.init(uuidString:)),
           let known = central.retrievePeripherals(withIdentifiers: [id]).first {
            attach(known)
        }
    }

    private func attach(_ p: CBPeripheral) {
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
        toPhone = nil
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
        if let current = peripheral, current.state != .disconnected {
            guard current.state == .connecting, current.identifier != p.identifier else { return }
            c.cancelPeripheralConnection(current) // bilinen telefon yok, başkası bulundu
        }
        report(NSLocalizedString("status.connecting", comment: ""))
        attach(p)
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) {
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
        // Hata yoksa biz kestik (servis yok, eşleşme başarısız): hemen yeniden bağlanıp dönmeyelim.
        scan(adopt: error != nil)
    }

    // MARK: Peripheral

    func peripheral(_ p: CBPeripheral, didModifyServices invalidated: [CBService]) {
        if invalidated.contains(where: { $0.uuid == serviceUUID }) { relink(p) }
    }

    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = p.services?.first(where: { $0.uuid == serviceUUID }) else {
            central.cancelPeripheralConnection(p); return
        }
        p.discoverCharacteristics([toPhoneUUID, toMacUUID, filesUUID], for: s)
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) {
        let chars = s.characteristics ?? []
        guard let w = chars.first(where: { $0.uuid == toPhoneUUID }),
              let n = chars.first(where: { $0.uuid == toMacUUID }) else {
            central.cancelPeripheralConnection(p); return
        }
        toPhone = w
        phoneFiles = chars.contains { $0.uuid == filesUUID } // eski telefonda yok, metin yine çalışır
        // Şifreli CCCD: ilk seferde macOS ve Android eşleşme onayı ister.
        p.setNotifyValue(true, for: n)
    }

    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor ch: CBCharacteristic, error: Error?) {
        if let error {
            report(String(format: NSLocalizedString("status.pairing_failed", comment: ""), error.localizedDescription))
            central.cancelPeripheralConnection(p)
            return
        }
        ready = ch.isNotifying
        if ready { UserDefaults.standard.set(p.identifier.uuidString, forKey: phoneKey) }
        report(ready ? NSLocalizedString("status.connected", comment: "") : NSLocalizedString("status.link_not_ready", comment: ""), connected: ready)
        if phoneFiles { sendControl(["t": "hello"]) }
        pump()
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor ch: CBCharacteristic, error: Error?) {
        guard error == nil, ch.uuid == toMacUUID, let value = ch.value else { return }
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
        if error != nil { relink(p); return }
        writing = false
        if !outQueue.isEmpty { outQueue.removeFirst() }
        pump()
    }
}
