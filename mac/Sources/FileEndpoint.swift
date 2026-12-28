import Foundation

/// Telefonun Wi-Fi, erişim noktası, link-local veya Tailscale adresleri.
func allowsFileEndpoint(_ address: Data, port: UInt16) -> Bool {
    guard port >= 1024, address.count == 4 else { return false }
    let a = address[address.startIndex], b = address[address.startIndex + 1]
    return a == 10 || (a == 172 && (16...31).contains(b)) || (a == 192 && b == 168)
        || (a == 169 && b == 254) || (a == 100 && (64...127).contains(b))
}
