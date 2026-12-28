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

// Gizlilik
let jwtPart = "eyJhIjoi\(String(repeating: "YWFh", count: 5))In0"
let githubPat = "github_pat_\(String(repeating: "aB", count: 11))_\(String(repeating: "c1", count: 29))D"
let slackBot = "xoxb-\(String(repeating: "1", count: 12))-\(String(repeating: "2", count: 12))-\(String(repeating: "aB3d", count: 6))"
let secretCases: [(String, String)] = [
    ("secret sk-", "sk-\(String(repeating: "aB12", count: 12))"),
    ("secret sk-proj-", "sk-proj-\(String(repeating: "aB12", count: 12))"),
    ("secret sk-ant-", "sk-ant-api03-\(String(repeating: "aB12", count: 16))"),
    ("secret ghp_", "ghp_\(String(repeating: "aB12", count: 9))"),
    ("secret github_pat_", githubPat),
    ("secret slack xoxb", slackBot),
    ("secret aws akia", "AKIA\(String(repeating: "X9Q2", count: 4))"),
    ("secret google aiza", "AIza\(String(repeating: "aB12c", count: 7))"),
    ("secret stripe sk_live", "sk_live_\(String(repeating: "aB12", count: 6))"),
    ("secret jwt", "\(jwtPart).\(jwtPart).\(String(repeating: "eF56", count: 8))"),
    ("secret pem private key", "-----BEGIN PRIVATE KEY-----\n\(String(repeating: "A", count: 64))\n-----END PRIVATE KEY-----"),
    ("secret rsa private key", "-----BEGIN RSA PRIVATE KEY-----\n\(String(repeating: "B", count: 64))\n-----END RSA PRIVATE KEY-----"),
    ("secret bearer header", "Authorization: Bearer \(String(repeating: "aB12", count: 8))"),
    ("secret bearer token", "Bearer \(String(repeating: "k9M2", count: 8))"),
    ("secret env openai api key", "OPENAI_API_KEY=\(String(repeating: "k9M2", count: 8))"),
    ("secret quoted api key", "API_KEY=\"\(String(repeating: "z4Q8", count: 6))\""),
    ("secret json access_token", "{\"access_token\": \"\(String(repeating: "t7R3", count: 6))\"}"),
    ("secret assign clientSecret", "let clientSecret = \"\(String(repeating: "s5N8", count: 6))\""),
    ("secret assign password", "password = \"\(String(repeating: "p8W2", count: 4))\""),
    ("secret json authorization", "{\"Authorization\": \"\(String(repeating: "h3L7", count: 8))\"}"),
    ("secret embedded in text", "Not: ghp_\(String(repeating: "aB12", count: 9)) paylaşma"),
    ("secret escaped quote", #"{"password":"a\"longer42"}"#),
    ("secret escaped slash", #"{"password":"a\\longer42"}"#),
    ("secret leading slash", "API_KEY=\"/\(String(repeating: "aB12", count: 8))\""),
    ("secret dotted value", "TOKEN=v1.\(String(repeating: "aB12", count: 8))"),
    ("secret ini", "API_KEY = \(String(repeating: "aB12", count: 5))"),
]
for (label, sample) in secretCases { check(looksLikeSecret(sample), true, label) }

let benignLine = "2026-12-28 INFO pano sync ok, kullanıcı notu güncellendi.\n"
let largeBenign = String(repeating: benignLine, count: 400)
let largeWithSecret = "\(largeBenign)OPENAI_API_KEY=\(String(repeating: "m4N8", count: 8))\n\(String(repeating: benignLine, count: 20))"
check(looksLikeSecret(largeBenign), false, "allow large multiline")
check(looksLikeSecret(largeWithSecret), true, "secret large multiline")

// Çok uzun tek bir sözcük sonraki satırın taranmasını durdurmamalı.
let longWord = String(repeating: "eyJ", count: (maxBytes - 100) / 3)
check(looksLikeSecret(longWord), false, "allow long word")
check(looksLikeSecret(longWord + "\nghp_" + String(repeating: "a1", count: 18)), true, "secret after long word")

let syntheticUuid = "11111111-2222-4333-8444-555555555555"
let safeCases: [(String, String)] = [
    ("allow empty", ""),
    ("allow turkish text", "Merhaba dünya, şifre ve anahtar yönetimi notları buraya yazılır."),
    ("allow keyword mention", "Rotate API_KEY, OPENAI_API_KEY, access_token, clientSecret, password, Authorization regularly."),
    ("allow variable references", "let apiKey = env.OPENAI_API_KEY\nlet clientSecret = cfg.clientSecret\nlet password = input.password"),
    ("allow member", "let apiKey = config.oauth2ProviderV2Key"),
    ("allow identifier", "let password = sha256V2PasswordHash"),
    ("allow arrow", "token => token2026"),
    ("allow path", #"private_key = "/etc/ssl/production2026cert01.pem""#),
    ("allow render setting", #"render_pass = "gbuffer_v2""#),
    ("allow placeholders", "API_KEY=<your_api_key>\nOPENAI_API_KEY=${OPENAI_API_KEY}\nAuthorization: Bearer $TOKEN\npassword=\"\""),
    ("allow url", "https://example.com/docs/api-key?tab=authorization&lang=tr#access_token"),
    ("allow otp", "Tek kullanımlık doğrulama kodu: 482916"),
    ("allow sha256 hash", "sha256: \(String(repeating: "0123456789abcdef", count: 4))"),
    ("allow uuid", syntheticUuid),
    ("allow pem public key", "-----BEGIN PUBLIC KEY-----\n\(String(repeating: "A", count: 64))\n-----END PUBLIC KEY-----"),
    ("allow ssh public key", "ssh-ed25519 \(String(repeating: "A", count: 68)) user@pano"),
    ("allow non-secret high entropy", "artifact-\(String(repeating: "aB9x", count: 12))"),
]
for (label, sample) in safeCases { check(looksLikeSecret(sample), false, label) }

testPeerTrust()

for (a, b, allowed): (UInt8, UInt8, Bool) in [
    (10, 0, true), (172, 16, true), (172, 31, true), (192, 168, true), (169, 254, true),
    (100, 64, true), (100, 127, true), (100, 128, false), (172, 32, false), (127, 0, false),
    (192, 0, false), (0, 0, false), (203, 0, false)
] {
    check(allowsFileEndpoint(Data([a, b, 0, 1]), port: 40000), allowed, "file endpoint")
}
check(allowsFileEndpoint(Data([10, 1, 1, 1]), port: 80), false, "reserved port")

// Dosya kabulü ve yazmadan önce uygulanan sınırlar
let limit: Int64 = 1_073_741_824
for name in ["Öğle yemeği.JPG", "a.b.pdf", "film.mp4", "belge.docx"] {
    check(IncomingFile(name: name, size: limit)?.name, name, "valid file")
}
for name in ["", "file", ".hidden.txt", "../a.pdf", "a\\b.pdf", "a\n.pdf", "a\u{202E}cod.pdf",
             "a.jpg.command", "setup.apk", "installer.pkg", "run.sh", "macro.docm", "site.html",
             "image.jpg ", String(repeating: "ü", count: 99) + ".jpg"] {
    check(IncomingFile(name: name, size: 1) == nil, true, "reject file name")
}
for size in [-2, limit + 1, Int64.max] {
    check(IncomingFile(name: "a.pdf", size: size) == nil, true, "reject size")
}
for (size, total, last, ok): (Int64, Int64, Bool, Bool) in [
    (0, 0, true, true), (8, 7, false, true), (8, 7, true, false), (8, 9, false, false),
    (8, 8, true, true), (-1, limit, true, true), (-1, limit + 1, false, false)
] {
    check(IncomingFile(name: "a.pdf", size: size)?.permits(total: total, last: last), ok, "stream limit")
}

print(failures == 0 ? "OK" : "\(failures) failed")
exit(failures == 0 ? 0 : 1)
