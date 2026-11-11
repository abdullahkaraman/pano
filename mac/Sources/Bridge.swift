import CoreBluetooth
import Foundation

let serviceUUID = CBUUID(string: "6E1F0001-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let toPhoneUUID = CBUUID(string: "6E1F0002-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let toMacUUID = CBUUID(string: "6E1F0003-5A3C-4B8E-9D2A-7C1B0E9F4A10")
let maxBytes = 256 * 1024

/// Telefonu servis UUID'siyle bulur, bağlanır, koparsa yeniden arar. Bütün olaylar ana kuyrukta.
final class Bridge: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    var onState: ((String, Bool) -> Void)?
    var onReceive: ((String) -> Void)?

    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var toPhone: CBCharacteristic?
    private var ready = false
    private var inbox = Reassembler()
    private var outQueue: [Data] = []
    private var writing = false

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
    }

    /// Kuyruğa alındıysa nil, alınmadıysa sebep döner.
    @discardableResult
    func send(_ text: String) -> String? {
        guard ready, let p = peripheral else { return NSLocalizedString("send.phone_not_connected", comment: "") }
        let size = max(20, p.maximumWriteValueLength(for: .withoutResponse))
        guard let chunks = frame(text, chunkSize: size) else { return NSLocalizedString("send.text_too_long", comment: "") }
        outQueue.append(contentsOf: chunks)
        pump()
        return nil
    }

    private func pump() {
        guard !writing, let p = peripheral, let ch = toPhone, let next = outQueue.first else { return }
        writing = true
        p.writeValue(next, for: ch, type: .withResponse)
    }

    private func report(_ text: String, connected: Bool = false) { onState?(text, connected) }

    private func scan() {
        guard central.state == .poweredOn else { return }
        report(NSLocalizedString("status.searching", comment: ""))
        central.scanForPeripherals(withServices: [serviceUUID])
    }

    private func reset() {
        toPhone = nil
        ready = false
        inbox.reset()
        outQueue.removeAll()
        writing = false
    }

    // MARK: Central

    func centralManagerDidUpdateState(_ c: CBCentralManager) {
        switch c.state {
        case .poweredOn: scan()
        case .poweredOff: reset(); report(NSLocalizedString("status.bluetooth_off", comment: ""))
        case .unauthorized: report(NSLocalizedString("status.bluetooth_unauthorized", comment: ""))
        default: report(NSLocalizedString("status.bluetooth_unavailable", comment: ""))
        }
    }

    func centralManager(_ c: CBCentralManager, didDiscover p: CBPeripheral,
                        advertisementData: [String: Any], rssi: NSNumber) {
        guard peripheral == nil || peripheral?.state == .disconnected else { return }
        c.stopScan()
        peripheral = p
        p.delegate = self
        report(NSLocalizedString("status.connecting", comment: ""))
        c.connect(p)
    }

    func centralManager(_ c: CBCentralManager, didConnect p: CBPeripheral) {
        p.discoverServices([serviceUUID])
    }

    func centralManager(_ c: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        peripheral = nil
        reset()
        scan()
    }

    func centralManager(_ c: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        peripheral = nil
        reset()
        scan()
    }

    // MARK: Peripheral

    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = p.services?.first(where: { $0.uuid == serviceUUID }) else {
            central.cancelPeripheralConnection(p); return
        }
        p.discoverCharacteristics([toPhoneUUID, toMacUUID], for: s)
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor s: CBService, error: Error?) {
        let chars = s.characteristics ?? []
        guard let w = chars.first(where: { $0.uuid == toPhoneUUID }),
              let n = chars.first(where: { $0.uuid == toMacUUID }) else {
            central.cancelPeripheralConnection(p); return
        }
        toPhone = w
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
        report(ready ? NSLocalizedString("status.connected", comment: "") : NSLocalizedString("status.link_not_ready", comment: ""), connected: ready)
        pump()
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor ch: CBCharacteristic, error: Error?) {
        guard error == nil, ch.uuid == toMacUUID, let value = ch.value else { return }
        inbox.feed(value).forEach { onReceive?($0) }
    }

    func peripheral(_ p: CBPeripheral, didWriteValueFor ch: CBCharacteristic, error: Error?) {
        writing = false
        if error != nil { outQueue.removeAll() } else if !outQueue.isEmpty { outQueue.removeFirst() }
        pump()
    }
}

// MARK: Çerçeve (PROTOCOL.md)

func frame(_ text: String, chunkSize: Int) -> [Data]? {
    let payload = Data(text.utf8)
    guard payload.count <= maxBytes else { return nil }
    var all = Data()
    withUnsafeBytes(of: UInt32(payload.count).bigEndian) { all.append(contentsOf: $0) }
    all.append(payload)
    return stride(from: 0, to: all.count, by: chunkSize).map {
        all.subdata(in: $0..<min($0 + chunkSize, all.count))
    }
}

struct Reassembler {
    private var buf = Data()

    mutating func reset() { buf.removeAll() }

    mutating func feed(_ chunk: Data) -> [String] {
        buf.append(chunk)
        var out: [String] = []
        while buf.count >= 4 {
            let len = buf.prefix(4).reduce(0) { $0 << 8 | Int($1) }
            guard len <= maxBytes else { buf.removeAll(); break }
            guard buf.count >= 4 + len else { break }
            let body = buf.dropFirst(4).prefix(len)
            out.append(String(decoding: body, as: UTF8.self))
            buf = Data(buf.dropFirst(4 + len))
        }
        return out
    }
}
