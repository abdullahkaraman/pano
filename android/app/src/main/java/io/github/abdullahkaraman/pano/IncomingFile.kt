package io.github.abdullahkaraman.pano

/** Teklif sınırına ek olarak akışta yazılan baytları da sınırla. */
class IncomingFile private constructor(val name: String, val size: Long) {
    companion object {
        const val LIMIT = 1L shl 30
        private val extensions = "jpg jpeg png gif webp heic heif avif bmp tif tiff dng mp4 mov m4v mkv webm avi 3gp mp3 m4a aac wav flac ogg opus amr pdf txt md csv tsv json docx xlsx pptx odt ods odp apk".split(' ').toSet()

        fun accept(name: String, size: Long): IncomingFile? {
            if (size !in -1L..LIMIT || name.toByteArray().size > 200 ||
                name.startsWith('.') || name != sanitizeName(name) || '/' in name || '\\' in name ||
                name.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() } ||
                name.substringAfterLast('.', "").lowercase() !in extensions
            ) return null
            return IncomingFile(name, size)
        }
    }

    fun permits(total: Long, last: Boolean): Boolean =
        total in 0L..LIMIT && (size == -1L || if (last) total == size else total <= size)
}
