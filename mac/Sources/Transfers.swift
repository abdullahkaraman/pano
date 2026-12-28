import Foundation

private let readyTimeout: TimeInterval = 30

/// Dosya gönderme kuyruğu ve alma. Durum ana kuyrukta; dosya ve ağ işi arka planda.
final class Transfers {
    /// Süren aktarımın yüzdesi; boyut bilinmiyorsa -1, aktarım yoksa nil.
    var onProgress: ((Int?) -> Void)?
    var onSent: ((_ name: String) -> Void)?
    var onReceived: ((URL) -> Void)?
    var onError: ((_ name: String, _ reason: String) -> Void)?

    private struct Offer {
        let id: String
        let name: String
        let key: Data
        let file: FileHandle
        let size: Int64
    }

    private let bridge: Bridge
    private let background = DispatchQueue.global(qos: .userInitiated)
    private var queue: [URL] = []
    private var sending = false
    private var waiting: Offer? // telefonun "ready" yanıtı bekleniyor
    private var active: [String: Int] = [:]
    private var receiving = Set<String>()

    init(bridge: Bridge) {
        self.bridge = bridge
        bridge.onControl = { [weak self] in self?.handle($0) }
    }

    func send(_ urls: [URL]) {
        func isFolder(_ url: URL) -> Bool { (try? url.resourceValues(forKeys: [.isDirectoryKey]))?.isDirectory == true }
        if let folder = urls.first(where: isFolder) {
            onError?(folder.lastPathComponent, NSLocalizedString("file.no_folders", comment: ""))
        }
        let files = urls.filter { !isFolder($0) }
        guard let first = files.first else { return }
        if let reason = bridge.fileBlocker {
            onError?(first.lastPathComponent, reason)
            return
        }
        queue += files
        sendNext()
    }

    private func handle(_ message: [String: Any]) {
        guard let id = message["id"] as? String, UUID(uuidString: id) != nil else { return }
        switch message["t"] as? String {
        case "ready":
            guard let offer = waiting, offer.id == id else { return }
            waiting = nil
            upload(offer, hosts: message["hosts"] as? [String] ?? [], port: port(message))
        case "fail":
            guard let offer = waiting, offer.id == id else { return }
            waiting = nil
            let reason = message["reason"] as? String
            let error: TransferError = reason == "policy" ? .policy : (reason == "no_wifi" ? .unreachable : .failed)
            finishSend(offer.id, offer.name, error: error)
        case "offer":
            receive(id, message)
        default:
            break
        }
    }

    private func port(_ message: [String: Any]) -> UInt16 {
        (message["port"] as? Int).flatMap(UInt16.init(exactly:)) ?? 0
    }

    // MARK: Mac'ten telefona

    private func sendNext() {
        guard !sending, !queue.isEmpty else { return }
        sending = true
        let url = queue.removeFirst()
        let id = UUID().uuidString
        background.async {
            let opened = Result { () -> (FileHandle, Int64) in
                let file = try FileHandle(forReadingFrom: url)
                let size = try file.seekToEnd()
                try file.seek(toOffset: 0)
                return (file, Int64(size))
            }
            DispatchQueue.main.async {
                guard case .success(let (file, size)) = opened else {
                    self.finishSend(id, url.lastPathComponent, error: .failed)
                    return
                }
                let key = Data((0..<32).map { _ in UInt8.random(in: .min ... .max) }) // SystemRandomNumberGenerator
                self.offer(Offer(id: id, name: url.lastPathComponent, key: key, file: file, size: size))
            }
        }
    }

    private func offer(_ offer: Offer) {
        let reason = bridge.sendControl([
            "t": "offer", "id": offer.id, "name": offer.name, "size": offer.size, "key": offer.key.base64EncodedString(),
        ])
        if let reason {
            queue.removeAll() // bağlantı yok: kalan dosyalar için aynı hatayı tekrarlama
            sending = false
            onError?(offer.name, reason)
            return
        }
        waiting = offer
        setProgress(offer.id, 0)
        DispatchQueue.main.asyncAfter(deadline: .now() + readyTimeout) { [weak self] in
            guard let self, self.waiting?.id == offer.id else { return }
            self.waiting = nil
            self.finishSend(offer.id, offer.name, error: .failed)
        }
    }

    private func upload(_ offer: Offer, hosts: [String], port: UInt16) {
        let progress = progressReporter(offer.id, size: offer.size)
        run({ () throws -> Void in
            let link = try FileLink(hosts: hosts, port: port, key: offer.key)
            defer { link.close() }
            try link.send(offer.file, size: offer.size, progress: progress)
        }, then: { result in
            switch result {
            case .success: self.finishSend(offer.id, offer.name, error: nil)
            case .failure(let error):
                let cause = error as? TransferError ?? .failed
                if cause == .unreachable {
                    self.queue.removeAll() // kalanlar da ulaşamaz; telefon boşuna beklemesin
                    self.bridge.sendControl(["t": "fail", "id": offer.id, "reason": "no_wifi"])
                }
                self.finishSend(offer.id, offer.name, error: cause)
            }
        })
    }

    private func finishSend(_ id: String, _ name: String, error: TransferError?) {
        setProgress(id, nil)
        sending = false
        if let error { onError?(name, text(error)) } else { onSent?(name) }
        sendNext()
    }

    // MARK: Telefondan Mac'e

    private func receive(_ id: String, _ message: [String: Any]) {
        guard let key = (message["key"] as? String).flatMap({ Data(base64Encoded: $0) }), key.count == 32,
              let hosts = message["hosts"] as? [String] else {
            bridge.sendControl(["t": "fail", "id": id, "reason": "error"])
            return
        }
        guard receiving.count < 2, !receiving.contains(id), active[id] == nil,
              let name = message["name"] as? String,
              let number = message["size"] as? NSNumber,
              ["i", "s", "q", "l"].contains(String(cString: number.objCType)),
              let incoming = IncomingFile(name: name, size: number.int64Value) else {
            bridge.sendControl(["t": "fail", "id": id, "reason": "policy"])
            return
        }
        let port = self.port(message)
        let size = incoming.size
        receiving.insert(id)
        setProgress(id, size > 0 ? 0 : -1)
        let progress = progressReporter(id, size: size)
        run({ () throws -> URL in
            let link = try FileLink(hosts: hosts, port: port, key: key)
            defer { link.close() }
            return try save(from: link, incoming: incoming, progress: progress)
        }, then: { result in
            self.receiving.remove(id)
            self.setProgress(id, nil)
            switch result {
            case .success(let url):
                self.onReceived?(url)
            case .failure(let error):
                let cause = error as? TransferError ?? .failed
                if cause == .unreachable {
                    self.bridge.sendControl(["t": "fail", "id": id, "reason": "no_wifi"])
                }
                self.onError?(name, self.text(cause))
            }
        })
    }

    // MARK: Ortak

    /// İşi arka planda yapar, sonucu ana kuyruğa döner; bu sırada Mac boşta diye uyumaz.
    private func run<T>(_ work: @escaping () throws -> T, then: @escaping (Result<T, Error>) -> Void) {
        background.async {
            let activity = ProcessInfo.processInfo.beginActivity(options: .userInitiated, reason: "File transfer")
            let result = Result(catching: work)
            ProcessInfo.processInfo.endActivity(activity)
            DispatchQueue.main.async { then(result) }
        }
    }

    private func text(_ error: TransferError) -> String {
        switch error {
        case .unreachable: return NSLocalizedString("file.no_wifi", comment: "")
        case .failed: return NSLocalizedString("file.failed", comment: "")
        case .policy: return NSLocalizedString("file.policy", comment: "")
        }
    }

    /// Arka planda çağrılır; ana kuyruğa yalnız yüzde değişince gider.
    private func progressReporter(_ id: String, size: Int64) -> (Int64) -> Void {
        var shown = 0
        return { [weak self] done in
            guard size > 0 else { return }
            let percent = Int(done * 100 / size)
            guard percent != shown else { return }
            shown = percent
            DispatchQueue.main.async { self?.setProgress(id, percent) }
        }
    }

    private func setProgress(_ id: String, _ percent: Int?) {
        active[id] = percent
        onProgress?(active.values.min())
    }
}

/// Gizli geçici dosyaya alır, tamamlanınca İndirilenler'de boş bir ada taşır.
private func save(from link: FileLink, incoming: IncomingFile, progress: (Int64) -> Void) throws -> URL {
    let fm = FileManager.default
    let folder = try fm.url(for: .downloadsDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
    let temp = folder.appendingPathComponent(".pano-\(UUID().uuidString).part")
    guard fm.createFile(atPath: temp.path, contents: nil, attributes: [.posixPermissions: 0o600]) else { throw TransferError.failed }
    defer { try? fm.removeItem(at: temp) } // taşındıysa etkisiz
    let file = try FileHandle(forWritingTo: temp)
    defer { try? file.close() }
    try link.receive(into: file, incoming: incoming, progress: progress)
    try file.close()
    let saved = try moveToFreeName(temp, folder: folder, name: incoming.name)
    try? link.confirm() // dosya artık yerinde; yanıt gitmese de silinmez
    return saved
}

/// "a.pdf" doluysa "a (2).pdf". moveItem var olanın üstüne yazmaz.
private func moveToFreeName(_ temp: URL, folder: URL, name: String) throws -> URL {
    let ext = (name as NSString).pathExtension
    let stem = (name as NSString).deletingPathExtension
    var n = 1
    while true {
        let candidate = n == 1 ? name : ext.isEmpty ? "\(stem) (\(n))" : "\(stem) (\(n)).\(ext)"
        let target = folder.appendingPathComponent(candidate)
        do {
            try FileManager.default.moveItem(at: temp, to: target)
            return target
        } catch CocoaError.fileWriteFileExists {
            n += 1
        }
    }
}
