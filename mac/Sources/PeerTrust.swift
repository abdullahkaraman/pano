import Foundation

// Hangi telefona güvenildiği. CoreBluetooth'tan bağımsızdır; kimlik, macOS'un telefona verdiği UUID'dir.

/// Eşleşmiş ama kullanıcının henüz onaylamadığı telefon.
struct PeerCandidate: Equatable {
    let request = UUID()
    let id: UUID
    let name: String?
}

/// Tek onaylı telefon. Onay yeniden başlatmada korunur, yalnız `forget` ile silinir.
struct PeerTrust {
    private static let pinKey = "approvedPhoneID"
    /// Eski sürümlerin son bağlandığı telefon: yalnız yeniden bağlanma ipucu, onay sayılmaz.
    private static let hintKey = "phoneID"

    private let defaults: UserDefaults
    private var declined: Set<UUID> = [] // yalnız bu oturum için

    init(defaults: UserDefaults = .standard) { self.defaults = defaults }

    /// Kayıt okunamasa da true: bozuk bir onay başka telefona kapı açmamalı.
    var isPinned: Bool { defaults.object(forKey: Self.pinKey) != nil }

    var pinned: UUID? { stored(Self.pinKey) }

    /// Reklam beklemeden bağlanmayı denemeye değer telefon.
    var reconnectID: UUID? {
        (isPinned ? pinned : stored(Self.hintKey)).flatMap { mayConnect($0) ? $0 : nil }
    }

    /// Bağlanılabilir mi? Veri alışverişi için ayrıca `isApproved` gerekir.
    func mayConnect(_ id: UUID) -> Bool {
        isPinned ? pinned == id : !declined.contains(id)
    }

    func isApproved(_ id: UUID) -> Bool { pinned == id }

    /// Var olan onayın üstüne yazmaz; başka telefon için önce `forget` gerekir.
    func approve(_ id: UUID) -> Bool {
        guard mayConnect(id) else { return false }
        defaults.set(id.uuidString, forKey: Self.pinKey)
        return true
    }

    mutating func decline(_ id: UUID) { declined.insert(id) }

    func forget() {
        defaults.removeObject(forKey: Self.pinKey)
        defaults.removeObject(forKey: Self.hintKey)
    }

    private func stored(_ key: String) -> UUID? {
        defaults.string(forKey: key).flatMap(UUID.init(uuidString:))
    }
}

/// Adı karşı taraf belirler: satır sonu ya da yön işaretiyle onay penceresini yanıltmasın.
func peerDisplayName(_ raw: String?) -> String? {
    let hidden = CharacterSet.controlCharacters.union(.newlines)
    let kept = (raw ?? "").unicodeScalars.filter { !hidden.contains($0) }.prefix(64)
    let name = String(String.UnicodeScalarView(kept)).trimmingCharacters(in: .whitespaces)
    return name.isEmpty ? nil : name
}
