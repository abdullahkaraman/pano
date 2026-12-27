import CryptoKit
import Foundation

// Dosya akışının şifreli kayıtları (PROTOCOL.md)

let maxPlain = 64 * 1024
private let tagSize = 16

struct RecordError: Error {}

enum Direction: UInt8 {
    case macToPhone = 1
    case phoneToMac = 2
}

/// Tek yönün şifresi; sayaç her başarılı kayıtta artar, nonce hiç yinelenmez.
struct RecordCipher {
    private let key: SymmetricKey
    private let direction: Direction
    private var counter: UInt64 = 0

    init(key: Data, direction: Direction) {
        self.key = SymmetricKey(data: key)
        self.direction = direction
    }

    private func nonce() throws -> AES.GCM.Nonce {
        var bytes = Data([direction.rawValue, 0, 0, 0])
        withUnsafeBytes(of: counter.bigEndian) { bytes.append(contentsOf: $0) }
        return try AES.GCM.Nonce(data: bytes)
    }

    /// Uzunluk öneki dahil, gönderilmeye hazır kayıt.
    mutating func seal(_ plain: Data, last: Bool) throws -> Data {
        guard plain.count <= maxPlain else { throw RecordError() }
        let box = try AES.GCM.seal(plain, using: key, nonce: nonce(), authenticating: Data([last ? 1 : 0]))
        counter += 1
        var out = Data()
        withUnsafeBytes(of: UInt32(plain.count + tagSize).bigEndian) { out.append(contentsOf: $0) }
        out.append(box.ciphertext)
        out.append(box.tag)
        return out
    }

    /// `body`: uzunluk öneki olmadan kayıt. Doğrulanmazsa nil döner, sayaç ilerlemez.
    mutating func open(_ body: Data, last: Bool) -> Data? {
        guard body.count >= tagSize, let nonce = try? nonce(),
              let box = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: body.dropLast(tagSize), tag: body.suffix(tagSize)),
              let plain = try? AES.GCM.open(box, using: key, authenticating: Data([last ? 1 : 0])) else { return nil }
        counter += 1
        return plain
    }

    /// Son kayıt akışta ayrıca işaretlenmez; hangi AAD ile doğrulandığından anlaşılır.
    mutating func openData(_ body: Data) throws -> (plain: Data, last: Bool) {
        if let plain = open(body, last: false) { return (plain, false) }
        if let plain = open(body, last: true) { return (plain, true) }
        throw RecordError()
    }
}

/// 4 baytlık önekten kayıt uzunluğu; sınır dışıysa yer ayrılmadan reddedilir.
func recordLength(_ header: Data) throws -> Int {
    let len = header.reduce(0) { $0 << 8 | Int($1) }
    guard header.count == 4, len >= tagSize, len <= maxPlain + tagSize else { throw RecordError() }
    return len
}
