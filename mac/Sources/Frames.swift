import Foundation

// BLE çerçevesi (PROTOCOL.md)

let maxBytes = 256 * 1024
private let controlBit: UInt32 = 1 << 31

enum Message: Equatable {
    case text(String)
    case control(String)
}

func frame(_ text: String, chunkSize: Int, control: Bool = false) -> [Data]? {
    let payload = Data(text.utf8)
    guard payload.count <= maxBytes else { return nil }
    var all = Data()
    let word = UInt32(payload.count) | (control ? controlBit : 0)
    withUnsafeBytes(of: word.bigEndian) { all.append(contentsOf: $0) }
    all.append(payload)
    return stride(from: 0, to: all.count, by: chunkSize).map {
        all.subdata(in: $0..<min($0 + chunkSize, all.count))
    }
}

struct Reassembler {
    private var buf = Data()

    mutating func reset() { buf.removeAll() }

    mutating func feed(_ chunk: Data) -> [Message] {
        buf.append(chunk)
        var out: [Message] = []
        while buf.count >= 4 {
            let word = buf.prefix(4).reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
            let len = Int(word & ~controlBit)
            guard len <= maxBytes else { buf.removeAll(); break }
            guard buf.count >= 4 + len else { break }
            let body = String(decoding: buf.dropFirst(4).prefix(len), as: UTF8.self)
            out.append(word & controlBit != 0 ? .control(body) : .text(body))
            buf = Data(buf.dropFirst(4 + len))
        }
        return out
    }
}
