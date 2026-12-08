// 生成 AppIcon.icns：深色圆角方块 + 屏幕网格 + 麦克风点
// 用法：swiftc -O make_icon.swift -o /tmp/makeicon && /tmp/makeicon <输出目录>
import Cocoa

func draw(size: CGFloat) -> NSImage {
    let img = NSImage(size: NSSize(width: size, height: size))
    img.lockFocus()
    let s = size

    // 背景：深灰圆角
    let bg = NSBezierPath(roundedRect: NSRect(x: s * 0.06, y: s * 0.06,
                                             width: s * 0.88, height: s * 0.88),
                          xRadius: s * 0.20, yRadius: s * 0.20)
    let grad = NSGradient(colors: [NSColor(calibratedRed: 0.16, green: 0.18, blue: 0.22, alpha: 1),
                                   NSColor(calibratedRed: 0.05, green: 0.06, blue: 0.08, alpha: 1)])
    grad?.draw(in: bg, angle: -90)

    // 屏幕
    let scr = NSRect(x: s * 0.20, y: s * 0.34, width: s * 0.60, height: s * 0.40)
    let screen = NSBezierPath(roundedRect: scr, xRadius: s * 0.05, yRadius: s * 0.05)
    NSColor(calibratedRed: 0.35, green: 0.72, blue: 1.0, alpha: 1).setFill()
    screen.fill()

    // 屏上的应用格 2x2
    NSColor(calibratedWhite: 0.10, alpha: 0.85).setFill()
    let pad = s * 0.045
    let w = (scr.width - pad * 3) / 2
    let h = (scr.height - pad * 3) / 2
    for r in 0..<2 {
        for c in 0..<2 {
            let box = NSRect(x: scr.minX + pad + CGFloat(c) * (w + pad),
                             y: scr.minY + pad + CGFloat(r) * (h + pad),
                             width: w, height: h)
            NSBezierPath(roundedRect: box, xRadius: s * 0.018, yRadius: s * 0.018).fill()
        }
    }

    // 麦克风
    let micW = s * 0.10, micH = s * 0.15
    let mic = NSRect(x: (s - micW) / 2, y: s * 0.14, width: micW, height: micH)
    NSColor.white.setFill()
    NSBezierPath(roundedRect: mic, xRadius: micW / 2, yRadius: micW / 2).fill()
    let stand = NSRect(x: (s - micW * 0.30) / 2, y: s * 0.10, width: micW * 0.30, height: s * 0.035)
    NSBezierPath(roundedRect: stand, xRadius: s * 0.01, yRadius: s * 0.01).fill()

    img.unlockFocus()
    return img
}

let outDir = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "."
let iconset = (outDir as NSString).appendingPathComponent("AppIcon.iconset")
try? FileManager.default.createDirectory(atPath: iconset, withIntermediateDirectories: true)

for base in [16, 32, 128, 256, 512] {
    for scale in [1, 2] {
        let px = base * scale
        let img = draw(size: CGFloat(px))
        guard let tiff = img.tiffRepresentation,
              let rep = NSBitmapImageRep(data: tiff),
              let png = rep.representation(using: .png, properties: [:]) else { continue }
        let name = scale == 1 ? "icon_\(base)x\(base).png" : "icon_\(base)x\(base)@2x.png"
        try? png.write(to: URL(fileURLWithPath: (iconset as NSString).appendingPathComponent(name)))
    }
}
print("iconset: \(iconset)")
