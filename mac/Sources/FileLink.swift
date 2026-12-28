import Foundation
import Network

private let connectTimeout: TimeInterval = 4
private let ioTimeout: TimeInterval = 30

enum TransferError: Error { case unreachable, failed, policy }

/// Bir ağ geri çağrısını süre sınırıyla bekler.
private final class Waiter: @unchecked Sendable {
    private let done = DispatchSemaphore(value: 0)
    private let lock = NSLock()
    private var result: Result<Data, Error> = .failure(TransferError.failed)

    func finish(_ r: Result<Data, Error>) {
        lock.lock()
        result = r
        lock.unlock()
        done.signal()
    }

    func wait(_ timeout: TimeInterval) throws -> Data {
        guard done.wait(timeout: .now() + timeout) == .success else { throw TransferError.failed }
        lock.lock()
        defer { lock.unlock() }
        return try result.get()
    }
}

/// Telefona açılan şifreli dosya akışı (PROTOCOL.md). Çağrılar bekletir; ana kuyrukta kullanılmaz.
final class FileLink {
    private let conn: NWConnection
    private var tx: RecordCipher
    private var rx: RecordCipher

    init(hosts: [String], port: UInt16, key: Data) throws {
        var found: NWConnection?
        for host in hosts.prefix(8).compactMap({ IPv4Address($0) }) where found == nil {
            guard allowsFileEndpoint(host.rawValue, port: port) else { continue }
            found = FileLink.connect(host, port)
        }
        guard let found else { throw TransferError.unreachable }
        conn = found
        tx = RecordCipher(key: key, direction: .macToPhone)
        rx = RecordCipher(key: key, direction: .phoneToMac)
        do {
            try write(tx.seal(Data("pano".utf8), last: false))
        } catch {
            close()
            throw error
        }
    }

    private static func connect(_ host: IPv4Address, _ port: UInt16) -> NWConnection? {
        guard let port = NWEndpoint.Port(rawValue: port) else { return nil }
        let params = NWParameters.tcp
        params.preferNoProxies = true
        let conn = NWConnection(host: .ipv4(host), port: port, using: params)
        let waiter = Waiter()
        conn.stateUpdateHandler = { state in
            switch state {
            case .ready: waiter.finish(.success(Data()))
            case .failed(let error): waiter.finish(.failure(error))
            default: break // .waiting: yerel ağ izni ya da yol beklenebilir, süre dolana dek kal
            }
        }
        conn.start(queue: DispatchQueue(label: "pano.link"))
        guard (try? waiter.wait(connectTimeout)) != nil else { conn.cancel(); return nil }
        conn.stateUpdateHandler = nil
        return conn
    }

    func close() { conn.cancel() }

    // MARK: Akış

    func send(_ file: FileHandle, size: Int64, progress: (Int64) -> Void) throws {
        var total: Int64 = 0
        var last = false
        while !last {
            try autoreleasepool {
                let chunk = try file.read(upToCount: Int(min(Int64(maxPlain), size - total))) ?? Data()
                total += Int64(chunk.count)
                last = total == size
                guard last || !chunk.isEmpty else { throw TransferError.failed } // dosya kısaldı
                try write(tx.seal(chunk, last: last))
            }
            progress(total)
        }
        guard let reply = try rx.open(readRecord(), last: false), reply == Data("ok".utf8) else { throw TransferError.failed }
    }

    func receive(into file: FileHandle, incoming: IncomingFile, progress: (Int64) -> Void) throws {
        var total: Int64 = 0
        var last = false
        while !last {
            try autoreleasepool {
                let record = try rx.openData(readRecord())
                last = record.last
                total += Int64(record.plain.count)
                guard incoming.permits(total: total, last: last) else { throw TransferError.failed }
                try file.write(contentsOf: record.plain)
            }
            progress(total)
        }
    }

    /// Dosya kaydedildi: "ok" yollar, bağlantı kesilmeden ulaşsın diye telefonun kapatmasını bekler.
    func confirm() throws {
        try write(tx.seal(Data("ok".utf8), last: false))
        _ = try? read(1, timeout: 2)
    }

    // MARK: Baytlar

    private func write(_ data: Data) throws {
        let waiter = Waiter()
        conn.send(content: data, completion: .contentProcessed { error in
            if let error { waiter.finish(.failure(error)) } else { waiter.finish(.success(Data())) }
        })
        _ = try waiter.wait(ioTimeout)
    }

    private func readRecord() throws -> Data { try read(recordLength(read(4))) }

    private func read(_ count: Int, timeout: TimeInterval = ioTimeout) throws -> Data {
        var data = Data()
        while data.count < count {
            let waiter = Waiter()
            conn.receive(minimumIncompleteLength: 1, maximumLength: count - data.count) { chunk, _, _, error in
                if let chunk, !chunk.isEmpty {
                    waiter.finish(.success(chunk))
                } else {
                    waiter.finish(.failure(error ?? TransferError.failed))
                }
            }
            data.append(try waiter.wait(timeout))
        }
        return data
    }
}
