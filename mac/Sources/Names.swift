private let maxNameBytes = 200
private let maxExtensionBytes = 32

/// Karşıdan gelen adı güvenli bir dosya adına indirir. Karakter yerine scalar'larla çalışır:
/// "/" + birleşen aksan Swift'te "/" karakterine eşit değildir ama dosya sisteminde ayraçtır.
func sanitizeName(_ raw: String) -> String {
    var clean: [Unicode.Scalar] = []
    for u in raw.unicodeScalars {
        if u == "/" { clean.removeAll(); continue }
        if u.properties.generalCategory == .control { continue }
        clean.append(u == ":" ? "-" : u)
    }
    clean = Array(clean.drop { $0 == "." || $0.properties.isWhitespace })
    while let u = clean.last, u.properties.isWhitespace { clean.removeLast() }
    guard !clean.isEmpty else { return "file" }

    func size(_ s: ArraySlice<Unicode.Scalar>) -> Int { s.reduce(0) { $0 + String($1).utf8.count } }
    var split = clean.lastIndex(of: ".") ?? clean.count
    if size(clean[split...]) > maxExtensionBytes { split = clean.count }
    let room = maxNameBytes - size(clean[split...])

    var out = String.UnicodeScalarView()
    var used = 0
    for u in clean[..<split] {
        used += String(u).utf8.count
        if used > room { break }
        out.append(u)
    }
    out.append(contentsOf: clean[split...])
    return String(out)
}
