// Pano uygulama simgesini (AppIcon.icns) çizer. Kullanım:  swift mac/tools/make-icon.swift
// Android logosuyla aynı geometri (108x108 vektör), macOS simge ızgarasına oturtulmuş:
// 1024 px tuvalde 824 px'lik yuvarlatılmış kare, çevresinde saydam boşluk.
import AppKit

let root = URL(fileURLWithPath: CommandLine.arguments[0]).deletingLastPathComponent().deletingLastPathComponent()
let out = root.appendingPathComponent("Resources/AppIcon.icns")
let work = FileManager.default.temporaryDirectory.appendingPathComponent("pano-icon-\(getpid())")
let iconset = work.appendingPathComponent("AppIcon.iconset")
try FileManager.default.createDirectory(at: iconset, withIntermediateDirectories: true)

func color(_ hex: UInt32) -> NSColor {
    NSColor(srgbRed: CGFloat((hex >> 16) & 255) / 255, green: CGFloat((hex >> 8) & 255) / 255,
            blue: CGFloat(hex & 255) / 255, alpha: 1)
}

func rr(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat) -> NSBezierPath {
    NSBezierPath(roundedRect: NSRect(x: x, y: y, width: w, height: h), xRadius: r, yRadius: r)
}

/// `px` x `px` piksellik PNG verisi.
func render(_ px: Int) -> Data {
    let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: px, pixelsHigh: px, bitsPerSample: 8,
                               samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
                               colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
    let ctx = NSGraphicsContext(bitmapImageRep: rep)!
    NSGraphicsContext.current = ctx
    let cg = ctx.cgContext
    let k = CGFloat(px) / 1024
    // Y aşağı doğru; 1024 birimlik tuval koordinatları.
    cg.translateBy(x: 0, y: CGFloat(px))
    cg.scaleBy(x: k, y: -k)

    // macOS ızgarası: 824 gövde, kenarlarda 100 boşluk. Android logosunda kare x4..104 (100 birim).
    let body = NSRect(x: 100, y: 100, width: 824, height: 824)
    let s: CGFloat = 824 / 100
    func X(_ v: CGFloat) -> CGFloat { 100 + (v - 4) * s }
    func Y(_ v: CGFloat) -> CGFloat { 100 + (v - 4) * s }

    let shape = rr(body.minX, body.minY, body.width, body.height, 24 * s)
    cg.saveGState()
    cg.setShadow(offset: CGSize(width: 0, height: -10), blur: 24, color: NSColor.black.withAlphaComponent(0.30).cgColor)
    color(0x18202B).setFill()
    shape.fill()
    cg.restoreGState()

    color(0xF3F5F7).setFill()
    rr(X(34), Y(35), 40 * s, 44 * s, 5 * s).fill()
    color(0xF5C518).setFill()
    rr(X(43), Y(29), 22 * s, 12 * s, 3 * s).fill()

    color(0x18202B).setStroke()
    for (y, x2) in [(CGFloat(53), CGFloat(66)), (62, 57)] {
        let p = NSBezierPath()
        p.move(to: NSPoint(x: X(42), y: Y(y)))
        p.line(to: NSPoint(x: X(x2), y: Y(y)))
        p.lineWidth = 3.2 * s
        p.lineCapStyle = .round
        p.stroke()
    }
    NSGraphicsContext.current = nil
    return rep.representation(using: .png, properties: [:])!
}

// iconutil'in beklediği adlar: icon_<n>x<n>.png ve @2x karşılıkları.
let sizes: [(Int, Int)] = [(16, 1), (16, 2), (32, 1), (32, 2), (128, 1), (128, 2), (256, 1), (256, 2), (512, 1), (512, 2)]
for (pt, scale) in sizes {
    let name = scale == 1 ? "icon_\(pt)x\(pt).png" : "icon_\(pt)x\(pt)@2x.png"
    try render(pt * scale).write(to: iconset.appendingPathComponent(name))
}

let p = Process()
p.executableURL = URL(fileURLWithPath: "/usr/bin/iconutil")
p.arguments = ["-c", "icns", iconset.path, "-o", out.path]
try p.run()
p.waitUntilExit()
guard p.terminationStatus == 0 else { FileHandle.standardError.write(Data("iconutil failed\n".utf8)); exit(1) }
try? render(1024).write(to: work.appendingPathComponent("preview-1024.png"))
print("Yazıldı: \(out.path)")
print("Önizleme: \(work.path)/preview-1024.png")
