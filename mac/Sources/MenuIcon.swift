import AppKit

/// Menü çubuğu simgesi: Android logosundaki pano + mandal siluetinin tek renkli (template) hali.
/// Bağlı: dolu pano, satırlar oyuk. Bağlı değil: yalnızca pano çerçevesi. İkisinde de mandal dolu.
func makeStatusIcon(connected: Bool) -> NSImage {
    let image = NSImage(size: NSSize(width: 18, height: 18), flipped: true) { _ in
        // Logo koordinatları (108x108 vektör), 0.34 ile 18 pt'e oturtulur; silüet x34-74, y29-79.
        let s: CGFloat = 0.34
        func X(_ v: CGFloat) -> CGFloat { 9 + (v - 54) * s }
        func Y(_ v: CGFloat) -> CGFloat { 0.5 + (v - 29) * s }
        func rr(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat) -> NSBezierPath {
            NSBezierPath(roundedRect: NSRect(x: X(x), y: Y(y), width: w * s, height: h * s),
                         xRadius: r * s, yRadius: r * s)
        }
        NSColor.black.setFill()
        NSColor.black.setStroke()

        let board = rr(34, 35, 40, 44, 5)
        if connected {
            for (y, x2) in [(CGFloat(53), CGFloat(66)), (62, 57)] {
                board.append(rr(42, y - 1.6, x2 - 42, 3.2, 1.6))
            }
            board.windingRule = .evenOdd
            board.fill()
        } else {
            let rect = NSRect(x: X(34) + 0.55, y: Y(35) + 0.55, width: 40 * s - 1.1, height: 44 * s - 1.1)
            let p = NSBezierPath(roundedRect: rect, xRadius: 5 * s - 0.5, yRadius: 5 * s - 0.5)
            p.lineWidth = 1.1
            p.stroke()
        }

        // Mandalın çevresini panodan oy, sonra mandalı çiz.
        NSGraphicsContext.current?.cgContext.setBlendMode(.clear)
        rr(43 - 2.4, 29 - 2.4, 22 + 4.8, 12 + 4.8, 5).fill()
        NSGraphicsContext.current?.cgContext.setBlendMode(.normal)
        rr(43, 29, 22, 12, 3).fill()
        return true
    }
    image.isTemplate = true
    image.accessibilityDescription = "Pano"
    return image
}
