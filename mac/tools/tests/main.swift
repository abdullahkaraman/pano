import Foundation

// mac/tools/test.sh ile Sources içindeki saf dosyalarla birlikte derlenir.

/// Android'deki RecordsTest.kt ile aynı olmalı: anahtar 00..1f, yön 1, sayaç 0, AAD 0, "pano".
let vector = "00000014924dec50d915f7e6af2b1eb7a2b2675e0e5f5cfb"

var failures = 0
func check<T: Equatable>(_ got: T, _ want: T, _ what: String) {
    if got == want { return }
    failures += 1
    print("FAIL \(what)\n  got:  \(got)\n  want: \(want)")
}
func rejects(_ what: String, _ body: () throws -> Void) {
    do { try body() } catch { return }
    failures += 1
    print("FAIL \(what): accepted")
}

let key = Data((0..<32).map { UInt8($0) })
let pano = Data("pano".utf8)
func cipher(_ d: Direction = .macToPhone) -> RecordCipher { RecordCipher(key: key, direction: d) }

// Kayıtlar
var tx = cipher()
let first = try tx.seal(pano, last: false)
check(first.map { String(format: "%02x", $0) }.joined(), vector, "fixed vector")
check(try recordLength(first.prefix(4)), 20, "record length")
let body = Data(first.dropFirst(4))

var rx = cipher()
check(rx.open(body, last: true), nil, "wrong AAD")
var tampered = body
tampered[0] ^= 1
check(rx.open(tampered, last: false), nil, "tampered")
rejects("tampered data") { _ = try rx.openData(tampered) }
var other = cipher(.phoneToMac)
check(other.open(body, last: false), nil, "wrong direction")
check(rx.open(body, last: false), pano, "opens after rejected attempts")
check(rx.open(body, last: false), nil, "replayed")

let end = try rx.openData(Data(try tx.seal(Data(), last: true).dropFirst(4)))
check(end.plain, Data(), "empty final record")
check(end.last, true, "final flag")

rejects("oversize plaintext") { _ = try tx.seal(Data(count: maxPlain + 1), last: false) }
rejects("oversize length") { _ = try recordLength(Data([0, 1, 0, 17])) }
rejects("huge length") { _ = try recordLength(Data([255, 255, 255, 255])) }
rejects("short length") { _ = try recordLength(Data([0, 0, 0, 15])) }
check(try recordLength(Data([0, 1, 0, 16])), maxPlain + 16, "largest length")

// Çerçeve
let long = String(repeating: "ğ", count: 100)
let hello = #"{"t":"hello"}"#
var stream = Data()
for (text, control) in [("merhaba", false), (hello, true), (long, false), ("", false)] {
    for chunk in frame(text, chunkSize: 20, control: control)! { stream.append(chunk) }
}
var inbox = Reassembler()
var messages: [Message] = []
for start in stride(from: 0, to: stream.count, by: 20) {
    messages += inbox.feed(stream.subdata(in: start..<min(start + 20, stream.count)))
}
check(messages, [.text("merhaba"), .control(hello), .text(long), .text("")], "mixed frames")
check(frame(String(repeating: "a", count: maxBytes + 1), chunkSize: 20, control: true) == nil, true, "oversize control")

// Adlar
let names: [(String, String)] = [
    ("rapor.pdf", "rapor.pdf"),
    ("../../etc/passwd", "passwd"),
    ("a/", "file"),
    ("", "file"),
    ("..", "file"),
    (".bashrc", "bashrc"),
    (" . .x.txt ", "x.txt"),
    ("a\u{0}b\r\n\u{7f}.txt", "ab.txt"),
    ("10:30.png", "10-30.png"),
    ("evil/\u{301}x", "\u{301}x"),
    (String(repeating: "ü", count: 300) + ".pdf", String(repeating: "ü", count: 98) + ".pdf"),
    ("a." + String(repeating: "x", count: 300), "a." + String(repeating: "x", count: 198)),
    (String(repeating: "😀", count: 100), String(repeating: "😀", count: 50)),
]
for (raw, want) in names { check(sanitizeName(raw), want, "name \(raw.prefix(20).debugDescription)") }

print(failures == 0 ? "OK" : "\(failures) failed")
exit(failures == 0 ? 0 : 1)
