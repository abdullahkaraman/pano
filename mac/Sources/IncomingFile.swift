import Foundation

/// Karşı tarafın bildirdiği boyuttan bağımsız olarak yazılan baytları da sınırla.
struct IncomingFile {
    static let limit: Int64 = 1 << 30
    private static let extensions = Set("jpg jpeg png gif webp heic heif avif bmp tif tiff dng mp4 mov m4v mkv webm avi 3gp mp3 m4a aac wav flac ogg opus amr pdf txt md csv tsv json docx xlsx pptx odt ods odp".split(separator: " ").map(String.init))

    let name: String
    let size: Int64

    init?(name: String, size: Int64) {
        guard (-1...Self.limit).contains(size),
              name.utf8.count <= 200, !name.hasPrefix("."), name == sanitizeName(name),
              !name.contains("\\"), !name.contains("/"),
              !name.unicodeScalars.contains(where: { $0.properties.generalCategory == .format }),
              let dot = name.lastIndex(of: "."), dot != name.startIndex,
              Self.extensions.contains(name[name.index(after: dot)...].lowercased()) else { return nil }
        self.name = name
        self.size = size
    }

    func permits(total: Int64, last: Bool) -> Bool {
        (0...Self.limit).contains(total) && (size == -1 || (last ? total == size : total <= size))
    }
}
