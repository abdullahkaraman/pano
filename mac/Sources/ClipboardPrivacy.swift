import Foundation

// Elle ya da otomatik gönderimden önce pano metninde sır arar. Sezgiseldir: bulamaması güvenli demek değildir.

private func compile(_ pattern: String, _ options: NSRegularExpression.Options = []) -> NSRegularExpression {
    try! NSRegularExpression(pattern: pattern, options: options)
}

/// Öneki tanınan anahtarlar. Sabit uzunluk yeter: devamına bakmak yalnızca taramayı yavaşlatır.
private let knownTokenPattern = compile([
    #"(?<![A-Za-z0-9])sk-(?:proj|svcacct|admin|ant|or)-[A-Za-z0-9_-]{20}"#,
    #"(?<![A-Za-z0-9])sk-[A-Za-z0-9]{20}"#,
    #"(?<![A-Za-z0-9])gh[pousr]_[A-Za-z0-9]{30}"#,
    #"(?<![A-Za-z0-9])github_pat_[A-Za-z0-9_]{22}"#,
    #"(?<![A-Za-z0-9])xox[abeoprs]-[A-Za-z0-9-]{16}"#,
    #"(?<![A-Za-z0-9])[sr]k_live_[A-Za-z0-9]{16}"#,
    #"(?<![A-Za-z0-9])A[KS]IA[A-Z0-9]{16}(?![A-Za-z0-9])"#,
    #"(?<![A-Za-z0-9])AIza[A-Za-z0-9_-]{30}"#,
    #"-----BEGIN (?:[A-Z0-9]{1,16} ){0,3}PRIVATE KEY(?: BLOCK)?-----"#,
].joined(separator: "|"))

/// Ayrı ve sınırlı: ICU'nun yığını uzun dizide taşarsa eşleşme sessizce biter, öteki anahtarlar kaçmasın.
/// Başlangıç sınırı "-" ve "_" içerir ki aynı uzun dizi baştan baştan taranmasın.
private let jwtPattern = compile(
    #"(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_-]{10,512}+\.[A-Za-z0-9_-]{10,16384}+\.[A-Za-z0-9_-]{10}"#)

/// Belgelerdeki "Bearer YOUR_ACCESS_TOKEN" gibi örnekler anahtar sayılmaz.
private let notSample = "(?!(?i:your|example|placeholder|x{4}))"

/// Rakam ya da uzun kesintisiz dizi aranır; "bearer authentication" gibi düz yazı takılmaz.
private let bearerPattern = compile(
    #"\bbearer[ \t]{1,8}\#(notSample)(?:(?=[A-Za-z._~+/=-]{0,200}[0-9])[A-Za-z0-9._~+/=-]{16}|[A-Za-z0-9]{24})"#,
    .caseInsensitive)

/// Sır adı + atama. Değer ileri bakışla yakalanır ki içindeki başka bir atama atlanmasın.
/// Gruplar: 1 değişken bildirimi, 2 işleç, 3 tırnaklı değer, 4 tırnaksız değer, 5 ardından gelen kod işareti.
/// Tırnaklı değer kaçışlı tırnak ve ters bölüyü içerir; ardından ayraç gelen kaçışlı tırnak ise değeri kapatır.
private let assignmentPattern = compile([
    #"(?:(\b(?:let|var|const))[ \t]{1,8}[a-z0-9_]{0,64})?"#,
    #"(?:(?<!public[ _-]?)(?:api|access|secret|private|encryption|signing)[ _-]?key"#,
    #"|token|secret|password|passwd|passphrase|pwd|(?:db|smtp|mail|user|admin|root|mysql|postgres|redis|ftp)_pass|authorization)"#,
    #"\\{0,3}["'`]?\]?[ \t]{0,40}"#,
    #"(:[ \t]{0,8}[A-Za-z][A-Za-z0-9_.?<>\[\]]{0,40}[ \t]{0,8}=(?![=>])|:=|=>|=(?!=)|:(?!:))[ \t]{0,40}"#,
    #"(?=\\{0,3}["'`](?:(?:bearer|basic|token|apikey)[ \t]{1,8})?"#,
    #"((?:[^"'`\\\r\n]|\\{1,4}["'`](?![ \t\r\n,;:)\]}>\\])|\\\\){1,256}+)"#,
    #"|(?:(?:bearer|basic|token|apikey)[ \t]{1,8})?([^\s"'`\\,;\&()\[\]\{\}]{1,256})[ \t]{0,4}([,;()\[\]\{\}])?)"#,
].joined(), .caseInsensitive)

private let placeholderPattern = compile([
    #"^(?:your|example|dummy|insert|replace|<|\{|\$\{|\$\(|\$[a-z_][a-z0-9_]*$|%[a-z0-9_]+%$)"#,
    #"your[_-]|change[_-]?me|placeholder|redacted|x{4}|\*{3}|\.{3}|…"#,
].joined(separator: "|"), .caseInsensitive)
private let urlPattern = compile(#"^[a-z][a-z0-9+.-]{0,20}://"#, .caseInsensitive)
private let pathPattern = compile(#"^(?:(?:~|\.\.?)/|/[^/]+/|[A-Za-z]:\\)"#)
private let identifierPattern = compile(#"^[A-Za-z_][A-Za-z0-9_]*[?!]*$"#)
private let memberPattern = compile(#"^[A-Za-z_][A-Za-z0-9_]*(?:[?!]*\.[A-Za-z_][A-Za-z0-9_]*)+[?!]*$"#)

private extension NSRegularExpression {
    func found(in text: String) -> Bool {
        firstMatch(in: text, options: [], range: NSRange(text.startIndex..., in: text)) != nil
    }
}

/// Metnin herhangi bir yerinde sır olması muhtemelse true. maxBytes'ı aşan metin taranmaz; frame() onu zaten reddeder.
func looksLikeSecret(_ text: String) -> Bool {
    guard text.utf8.count <= maxBytes else { return false }
    return knownTokenPattern.found(in: text) || jwtPattern.found(in: text)
        || bearerPattern.found(in: text) || assignsSecret(text)
}

private func assignsSecret(_ text: String) -> Bool {
    let range = NSRange(text.startIndex..., in: text)
    return assignmentPattern.matches(in: text, options: [], range: range).contains { match in
        func group(_ i: Int) -> String? { Range(match.range(at: i), in: text).map { String(text[$0]) } }

        if let value = group(3) { return isLiteralSecret(value, quoted: true, inCode: false) }
        guard let value = group(4) else { return false }
        // Eşittir çevresindeki boşluk tek başına kod belirtisi değildir.
        return isLiteralSecret(value, quoted: false, inCode: group(1) != nil || group(2) == "=>" || group(5) != nil)
    }
}

/// Sır adına atanan şey gerçek bir değer mi, yoksa başvuru, yer tutucu ya da etiket mi?
private func isLiteralSecret(_ value: String, quoted: Bool, inCode: Bool) -> Bool {
    if placeholderPattern.found(in: value) || urlPattern.found(in: value) { return false }
    if pathPattern.found(in: value) || (inCode && memberPattern.found(in: value)) { return false }

    // Uzun, rastgele görünen değerleri kodda da denetle.
    let tokenRun = hasTokenRun(value, quoted: quoted)
    if inCode, identifierPattern.found(in: value), value.count < 32 || !tokenRun { return false }
    if tokenRun { return true }

    // Yalnızca rakam OTP olabilir; yalnızca harf ise çoğunlukla arayüz etiketidir ("password": "Parola").
    return value.count >= 7
        && !value.contains(where: { $0.isWhitespace })
        && value.contains(where: { $0.isLetter })
        && value.contains(where: { $0.isNumber || "!@#$%^&*=".contains($0) })
}

/// Rastgele üretilmiş görünen kesintisiz ASCII harf/rakam dizisi.
private func hasTokenRun(_ value: String, quoted: Bool) -> Bool {
    let runs = value.split(whereSeparator: { !($0.isASCII && ($0.isLetter || $0.isNumber)) })
    return runs.contains { run in
        (quoted && run.count >= 24)
            || (run.count >= 16 && run.contains(where: { $0.isLetter }) && run.filter { $0.isNumber }.count >= 2)
    }
}
