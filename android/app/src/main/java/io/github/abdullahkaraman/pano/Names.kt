package io.github.abdullahkaraman.pano

private const val MAX_NAME_BYTES = 200
private const val MAX_EXTENSION_BYTES = 32

/** Karşıdan gelen adı güvenli bir dosya adına indirir. */
fun sanitizeName(raw: String): String {
    val clean = raw.substringAfterLast('/')
        .filterNot { it.isISOControl() }
        .replace(':', '-')
        .trimStart { it == '.' || it.isWhitespace() }
        .trimEnd()
    if (clean.isEmpty()) return "file"

    val dot = clean.lastIndexOf('.')
    val extension = (if (dot >= 0) clean.substring(dot) else "")
        .takeIf { it.toByteArray().size <= MAX_EXTENSION_BYTES }.orEmpty()
    val stem = clean.removeSuffix(extension)
    val room = MAX_NAME_BYTES - extension.toByteArray().size

    // Kod noktası ortasından kesilmez.
    var end = 0
    var used = 0
    while (end < stem.length) {
        val next = end + Character.charCount(stem.codePointAt(end))
        used += stem.substring(end, next).toByteArray().size
        if (used > room) break
        end = next
    }
    return stem.substring(0, end) + extension
}
