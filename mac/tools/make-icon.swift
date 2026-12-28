// Pano uygulama simgesini (AppIcon.icns) çizer. Kullanım:  swift mac/tools/make-icon.swift
// Android logosuyla aynı geometri (100x100 vektör), macOS simge ızgarasına oturtulmuş:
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

    // Android pano_cards.xml ile aynı koordinatlar. 824 px gövde ve 100 px saydam kenar.
    cg.translateBy(x: 100, y: 100)
    cg.scaleBy(x: 8.24, y: 8.24)

    func surface(_ shape: NSBezierPath, _ top: UInt32, _ bottom: UInt32, depth: CGFloat) {
        cg.saveGState()
        cg.setShadow(offset: CGSize(width: 0, height: -depth * k * 8.24),
                     blur: 3 * k * 8.24, color: NSColor.black.withAlphaComponent(0.35).cgColor)
        color(bottom).setFill()
        shape.fill()
        cg.restoreGState()
        cg.saveGState()
        shape.addClip()
        let gradient = CGGradient(colorsSpace: CGColorSpace(name: CGColorSpace.sRGB),
                                  colors: [color(top).cgColor, color(bottom).cgColor] as CFArray,
                                  locations: nil)!
        cg.drawLinearGradient(gradient, start: shape.bounds.origin,
                              end: CGPoint(x: shape.bounds.midX, y: shape.bounds.maxY),
                              options: [.drawsAfterEndLocation])
        NSColor.white.withAlphaComponent(0.32).setStroke()
        shape.lineWidth = 1.1
        shape.stroke()
        cg.restoreGState()
    }

    surface(rr(0, 0, 100, 100, 22.6), 0x38475D, 0x101927, depth: 1.5)
    cg.saveGState()
    cg.translateBy(x: 44, y: 50)
    cg.rotate(by: -15 * .pi / 180)
    surface(rr(-23, -29, 46, 56, 9), 0xFFE061, 0xF4A000, depth: 2)
    cg.restoreGState()

    cg.translateBy(x: 57, y: 55)
    cg.rotate(by: 9 * .pi / 180)
    surface(rr(-23, -27, 46, 55, 9), 0xFFFFFF, 0xDFE6F1, depth: 2)
    let arrow = NSBezierPath()
    arrow.move(to: NSPoint(x: -13, y: 0))
    arrow.line(to: NSPoint(x: 13, y: 0))
    arrow.move(to: NSPoint(x: 2, y: -11))
    arrow.line(to: NSPoint(x: 13, y: 0))
    arrow.line(to: NSPoint(x: 2, y: 11))
    arrow.lineWidth = 6.5
    arrow.lineCapStyle = .round
    arrow.lineJoinStyle = .round
    color(0x182334).setStroke()
    arrow.stroke()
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
