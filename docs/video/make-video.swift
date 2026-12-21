// Builds the RuleKeeper explainer video with nothing but macOS: AppKit draws the scenes, the built-in
// `say` voice reads the narration, AVFoundation writes the MP4. No downloads, no third-party tools.
//
//   swiftc -O docs/video/make-video.swift -o target/make-video
//   target/make-video docs/video target/video-build            # writes docs/video/rulekeeper-explainer.mp4
//   target/make-video docs/video target/video-build --stills   # only PNG stills of every scene state
//
// The narration below is the script; docs/video/script.md is written from it.

import AppKit
import AVFoundation

let W = 1920, H = 1080
let WF = CGFloat(W), HF = CGFloat(H)
let FPS: Int32 = 30
let sRGB = CGColorSpace(name: CGColorSpace.sRGB)!
let bitmapInfo = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue

// MARK: - Look

func rgb(_ hex: UInt32, _ a: CGFloat = 1) -> NSColor {
    NSColor(srgbRed: CGFloat((hex >> 16) & 0xff) / 255, green: CGFloat((hex >> 8) & 0xff) / 255,
            blue: CGFloat(hex & 0xff) / 255, alpha: a)
}
let BG = rgb(0x0B1220), PANEL = rgb(0x131D30), PANEL2 = rgb(0x1B2840), LINE = rgb(0x2A3A55), CODEBG = rgb(0x0A101C)
let WHITE = rgb(0xF1F5F9), SOFT = rgb(0xCBD5E1), MUTED = rgb(0x8A9BB4)
let TEAL = rgb(0x2DD4BF), AMBER = rgb(0xFBBF24), RED = rgb(0xF87171), GREEN = rgb(0x4ADE80), BLUE = rgb(0x60A5FA)

func av(_ weight: String, _ size: CGFloat) -> NSFont { NSFont(name: "AvenirNext-" + weight, size: size)! }
func mono(_ size: CGFloat) -> NSFont { NSFont(name: "Menlo-Regular", size: size)! }

func attr(_ s: String, _ f: NSFont, _ c: NSColor, align: NSTextAlignment = .left, lh: CGFloat = 1.1, kern: CGFloat = 0) -> NSAttributedString {
    let p = NSMutableParagraphStyle()
    p.alignment = align
    p.lineHeightMultiple = lh
    return NSAttributedString(string: s, attributes: [.font: f, .foregroundColor: c, .paragraphStyle: p, .kern: kern])
}

func textHeight(_ s: String, _ w: CGFloat, _ f: NSFont, lh: CGFloat = 1.1) -> CGFloat {
    ceil(attr(s, f, WHITE, lh: lh).boundingRect(with: NSSize(width: w, height: 4000), options: [.usesLineFragmentOrigin, .usesFontLeading]).height)
}

@discardableResult
func text(_ s: String, _ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ f: NSFont, _ c: NSColor,
          align: NSTextAlignment = .left, lh: CGFloat = 1.1, kern: CGFloat = 0) -> CGFloat {
    let a = attr(s, f, c, align: align, lh: lh, kern: kern)
    let h = ceil(a.boundingRect(with: NSSize(width: w, height: 4000), options: [.usesLineFragmentOrigin, .usesFontLeading]).height)
    a.draw(with: NSRect(x: x, y: y, width: w, height: h + 4), options: [.usesLineFragmentOrigin, .usesFontLeading])
    return h
}

func textWidth(_ s: String, _ f: NSFont, kern: CGFloat = 0) -> CGFloat { ceil(attr(s, f, WHITE, kern: kern).size().width) }

func rrect(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat, fill: NSColor?, stroke: NSColor? = nil, lw: CGFloat = 2) {
    let p = NSBezierPath(roundedRect: NSRect(x: x, y: y, width: w, height: h), xRadius: r, yRadius: r)
    if let f = fill { f.setFill(); p.fill() }
    if let s = stroke { s.setStroke(); p.lineWidth = lw; p.stroke() }
}

func circle(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, fill: NSColor, stroke: NSColor? = nil) {
    let p = NSBezierPath(ovalIn: NSRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r))
    fill.setFill(); p.fill()
    if let s = stroke { s.setStroke(); p.lineWidth = 2; p.stroke() }
}

func arrow(_ x1: CGFloat, _ y: CGFloat, _ x2: CGFloat, _ c: NSColor) {
    let p = NSBezierPath()
    p.move(to: NSPoint(x: x1, y: y)); p.line(to: NSPoint(x: x2 - 12, y: y))
    c.setStroke(); p.lineWidth = 4; p.stroke()
    let h = NSBezierPath()
    h.move(to: NSPoint(x: x2, y: y)); h.line(to: NSPoint(x: x2 - 16, y: y - 10)); h.line(to: NSPoint(x: x2 - 16, y: y + 10)); h.close()
    c.setFill(); h.fill()
}

// MARK: - Building blocks

func card(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ title: String, _ body: String, _ accent: NSColor,
          titleSize: CGFloat = 34, bodyFont: NSFont = av("Regular", 28), bodyColor: NSColor = SOFT, titleColor: NSColor = WHITE) {
    rrect(x, y, w, h, 20, fill: PANEL, stroke: LINE)
    rrect(x + 20, y + 30, 6, h - 60, 3, fill: accent)
    var ty = y + 28
    if !title.isEmpty { ty += text(title, x + 52, ty, w - 84, av("Bold", titleSize), titleColor) + 14 }
    text(body, x + 52, ty, w - 84, bodyFont, bodyColor, lh: 1.18)
}

@discardableResult
func chip(_ s: String, _ x: CGFloat, _ y: CGFloat, _ c: NSColor, size: CGFloat = 28) -> CGFloat {
    let f = av("DemiBold", size)
    let tw = textWidth(s, f), h = size * 1.9, w = tw + size * 1.5
    rrect(x, y, w, h, h / 2, fill: c.withAlphaComponent(0.13), stroke: c.withAlphaComponent(0.75))
    text(s, x + size * 0.75, y + (h - size * 1.37) / 2, tw + 10, f, c)
    return w
}

func chips(_ items: [String], _ x: CGFloat, _ y: CGFloat, _ c: NSColor, size: CGFloat = 28, gap: CGFloat = 18, centered: Bool = false) {
    let f = av("DemiBold", size)
    let total = items.map { textWidth($0, f) + size * 1.5 }.reduce(0, +) + gap * CGFloat(items.count - 1)
    var cx = centered ? (WF - total) / 2 : x
    for s in items { cx += chip(s, cx, y, c, size: size) + gap }
}

func stat(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ big: String, _ label: String, _ c: NSColor, bigSize: CGFloat = 104) {
    rrect(x, y, w, h, 20, fill: PANEL, stroke: LINE)
    text(big, x + 44, y + 22, w - 88, av("Heavy", bigSize), c)
    text(label, x + 44, y + 30 + bigSize * 1.3, w - 88, av("Medium", 28), SOFT, lh: 1.15)
}

@discardableResult
func code(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ lines: [(String, NSColor)], size: CGFloat = 26,
          hl: Int? = nil, hlColor: NSColor = AMBER, tints: [Int: NSColor] = [:]) -> CGFloat {
    let lh = size * 1.62
    let h = CGFloat(lines.count) * lh + 52
    rrect(x, y, w, h, 18, fill: CODEBG, stroke: LINE)
    for (i, l) in lines.enumerated() {
        let ly = y + 26 + CGFloat(i) * lh
        if let t = tints[i] { rrect(x + 10, ly, w - 20, lh, 8, fill: t.withAlphaComponent(0.14)) }
        if hl == i { rrect(x + 10, ly, w - 20, lh, 8, fill: hlColor.withAlphaComponent(0.16), stroke: hlColor.withAlphaComponent(0.9)) }
        text(l.0, x + 32, ly + (lh - size * 1.17) / 2, w - 64, mono(size), l.1, lh: 1.0)
    }
    return h
}

func table(_ x: CGFloat, _ y: CGFloat, _ cols: [CGFloat], _ header: [String], _ rows: [[(String, NSColor)]],
           rowH: CGFloat = 60, cellFont: NSFont = av("Medium", 27)) {
    let w = cols.reduce(0, +)
    rrect(x, y, w, rowH * CGFloat(rows.count + 1), 18, fill: PANEL, stroke: LINE)
    var cx = x
    for (i, hd) in header.enumerated() {
        text(hd, cx + 28, y + (rowH - 31) / 2, cols[i] - 40, av("DemiBold", 23), MUTED, kern: 1)
        cx += cols[i]
    }
    for (r, row) in rows.enumerated() {
        let ry = y + rowH * CGFloat(r + 1)
        rrect(x + 2, ry, w - 4, 2, 0, fill: LINE)
        cx = x
        for (i, cell) in row.enumerated() {
            text(cell.0, cx + 28, ry + (rowH - cellFont.pointSize * 1.3) / 2, cols[i] - 40, cellFont, cell.1)
            cx += cols[i]
        }
    }
}

func check(_ cx: CGFloat, _ cy: CGFloat, _ c: NSColor = GREEN) {
    circle(cx, cy, 22, fill: c.withAlphaComponent(0.16), stroke: c)
    text("✓", cx - 22, cy - 19, 44, av("Bold", 26), c, align: .center)
}

func header(_ kicker: String, _ title: String) {
    text(kicker, 120, 82, 1300, av("DemiBold", 26), TEAL, kern: 3)
    text(title, 120, 120, 1680, av("Bold", 58), WHITE)
    text("RuleKeeper", 1500, 86, 300, av("DemiBold", 24), MUTED, align: .right)
}

func caption(_ s: String) {
    let f = av("Medium", 31), w: CGFloat = 1700
    let h = textHeight(s, w, f, lh: 1.05)
    let bh = h + 28, by = HF - 30 - bh
    rrect((WF - w - 60) / 2, by, w + 60, bh, 16, fill: NSColor(white: 0, alpha: 0.6))
    text(s, (WF - w) / 2, by + 14, w, f, WHITE, align: .center, lh: 1.05)
}

// MARK: - Animation helpers

func clamp(_ x: Double) -> Double { min(1, max(0, x)) }
func ease(_ x: Double) -> Double { let c = clamp(x); return c * c * (3 - 2 * c) }
/// 0 before `a` seconds, 1 after `b`, eased in between.
func seg(_ t: Double, _ a: Double, _ b: Double) -> Double { ease((t - a) / (b - a)) }
func lerp(_ a: CGFloat, _ b: CGFloat, _ p: Double) -> CGFloat { a + (b - a) * CGFloat(p) }
var CG: CGContext { NSGraphicsContext.current!.cgContext }

func faded(_ a: Double, _ body: () -> Void) {
    if a <= 0.001 { return }
    if a >= 0.999 { body(); return }
    CG.saveGState()
    CG.setAlpha(CGFloat(a))
    CG.beginTransparencyLayer(auxiliaryInfo: nil)
    body()
    CG.endTransparencyLayer()
    CG.restoreGState()
}

func moved(_ dx: CGFloat, _ dy: CGFloat, _ body: () -> Void) {
    CG.saveGState(); CG.translateBy(x: dx, y: dy); body(); CG.restoreGState()
}

func scaled(_ s: CGFloat, _ cx: CGFloat, _ cy: CGFloat, _ body: () -> Void) {
    CG.saveGState(); CG.translateBy(x: cx, y: cy); CG.scaleBy(x: s, y: s); CG.translateBy(x: -cx, y: -cy); body(); CG.restoreGState()
}

/// Appear with a little overshoot, starting `delay` seconds into `t`.
func pop(_ t: Double, _ delay: Double, _ cx: CGFloat, _ cy: CGFloat, _ body: () -> Void) {
    let d = t - delay
    if d <= 0 { return }
    let s: CGFloat = d < 0.22 ? lerp(0.55, 1.1, d / 0.22) : d < 0.4 ? lerp(1.1, 1, (d - 0.22) / 0.18) : 1
    faded(clamp(d / 0.18)) { scaled(s, cx, cy, body) }
}

/// Fade and slide up into place, starting `delay` seconds into `t`.
func rise(_ t: Double, _ delay: Double, _ body: () -> Void) {
    let p = seg(t, delay, delay + 0.45)
    faded(p) { moved(0, (1 - CGFloat(p)) * 26, body) }
}

func money(_ v: Double) -> String {
    let f = NumberFormatter()
    f.numberStyle = .decimal
    f.minimumFractionDigits = 2
    f.maximumFractionDigits = 2
    return (v < -0.004 ? "\u{2212}$" : "$") + f.string(from: NSNumber(value: abs(v)))!
}

func typed(_ s: String, _ t: Double, _ delay: Double, cps: Double = 38) -> String {
    let n = Int(max(0, (t - delay) * cps))
    return String(s.prefix(n))
}

func phone(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat) {
    rrect(x, y, w, h, 56, fill: rgb(0x04070D), stroke: rgb(0x3B4A66), lw: 4)
    rrect(x + 14, y + 14, w - 28, h - 28, 44, fill: rgb(0x0F1B2E))
    rrect(x + w / 2 - 62, y + 28, 124, 30, 15, fill: rgb(0x04070D))
}
let SCREEN = rgb(0x0F1B2E)

func cross(_ cx: CGFloat, _ cy: CGFloat, _ c: NSColor = RED) {
    circle(cx, cy, 22, fill: c.withAlphaComponent(0.16), stroke: c)
    text("\u{2715}", cx - 22, cy - 18, 44, av("Bold", 24), c, align: .center)
}

func spinner(_ cx: CGFloat, _ cy: CGFloat, _ t: Double, _ c: NSColor = MUTED) {
    let p = NSBezierPath()
    let a = CGFloat(t * 360).truncatingRemainder(dividingBy: 360)
    p.appendArc(withCenter: NSPoint(x: cx, y: cy), radius: 16, startAngle: a, endAngle: a + 270)
    c.setStroke(); p.lineWidth = 4; p.lineCapStyle = .round; p.stroke()
}

func cursor(_ x: CGFloat, _ y: CGFloat) {
    let p = NSBezierPath()
    p.move(to: NSPoint(x: x, y: y)); p.line(to: NSPoint(x: x, y: y + 34)); p.line(to: NSPoint(x: x + 9, y: y + 26))
    p.line(to: NSPoint(x: x + 16, y: y + 40)); p.line(to: NSPoint(x: x + 22, y: y + 37)); p.line(to: NSPoint(x: x + 15, y: y + 24))
    p.line(to: NSPoint(x: x + 26, y: y + 24)); p.close()
    WHITE.setFill(); p.fill(); NSColor.black.setStroke(); p.lineWidth = 2; p.stroke()
}

func ripple(_ cx: CGFloat, _ cy: CGFloat, _ t: Double, _ at: Double) {
    let d = t - at
    if d < 0 || d > 0.6 { return }
    let r = lerp(10, 60, d / 0.6)
    let p = NSBezierPath(ovalIn: NSRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r))
    WHITE.withAlphaComponent(CGFloat(0.6 * (1 - d / 0.6))).setStroke(); p.lineWidth = 4; p.stroke()
}

func avatar(_ cx: CGFloat, _ cy: CGFloat, _ letter: String, _ c: NSColor) {
    circle(cx, cy, 34, fill: c.withAlphaComponent(0.2), stroke: c)
    text(letter, cx - 34, cy - 22, 68, av("Bold", 30), c, align: .center)
}

func lock(_ cx: CGFloat, _ cy: CGFloat, open: Double, _ c: NSColor) {
    let lift = CGFloat(open) * 22
    let s = NSBezierPath(roundedRect: NSRect(x: cx - 24, y: cy - 58 - lift, width: 48, height: 70), xRadius: 24, yRadius: 24)
    c.setStroke(); s.lineWidth = 9; s.stroke()
    rrect(cx - 40, cy - 14, 80, 66, 12, fill: c)
    circle(cx, cy + 16, 8, fill: BG)
}

func calendar(_ x: CGFloat, _ y: CGFloat, _ month: String, _ day: String) {
    rrect(x, y, 150, 150, 18, fill: WHITE)
    rrect(x, y, 150, 44, 18, fill: RED)
    rrect(x, y + 26, 150, 18, 0, fill: RED)
    text(month, x, y + 8, 150, av("Bold", 22), WHITE, align: .center)
    text(day, x, y + 46, 150, av("Heavy", 74), BG, align: .center)
}

// MARK: - The video: scenes, narration, animations
//
// An element appears with sentence `at` of its scene and gets the seconds since then, so animations
// stay in step with the voice whatever its speed.

struct El { let at: Int; let enter: Bool; let draw: (Double) -> Void }
struct Scene { let kicker: String; let title: String; let lines: [String]; let els: [El] }
func E(_ at: Int, _ d: @escaping () -> Void) -> El { El(at: at, enter: true, draw: { _ in d() }) }
func A(_ at: Int, enter: Bool = false, _ d: @escaping (Double) -> Void) -> El { El(at: at, enter: enter, draw: d) }

let overdraftCode: [(String, NSColor)] = [
    ("// FeeCalculator.java", MUTED),
    ("public BigDecimal overdraftFee(BigDecimal balance) {", SOFT),
    ("    if (balance.compareTo(GRACE_LIMIT) >= 0) {", WHITE),
    ("        return new BigDecimal(\"0.00\");", SOFT),
    ("    }", SOFT),
    ("    return OVERDRAFT_FEE;", SOFT),
    ("}", SOFT),
]

/// Maria's banking app. `balance` and the two newest rows are drawn by the caller's animation.
func bankApp(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, balance: Double, rows: [(String, String, NSColor)], balanceColor: NSColor? = nil) {
    phone(x, y, w, h)
    text("MiniBank", x, y + 84, w, av("Bold", 30), WHITE, align: .center)
    text("Maria  \u{00B7}  Checking", x, y + 128, w, av("Medium", 22), MUTED, align: .center)
    text(money(balance), x, y + 168, w, av("Heavy", 62), balanceColor ?? (balance < 0 ? AMBER : WHITE), align: .center)
    text("RECENT", x + 44, y + 282, 200, av("DemiBold", 18), MUTED, kern: 2)
    for (i, r) in rows.enumerated() {
        let ry = y + 316 + CGFloat(i) * 74
        rrect(x + 34, ry, w - 68, 62, 14, fill: PANEL2)
        text(r.0, x + 54, ry + 16, w - 220, av("Medium", 23), WHITE)
        text(r.1, x + w - 220, ry + 16, 166, av("DemiBold", 23), r.2, align: .right)
    }
}

let scenes: [Scene] = [
    // 1
    Scene(kicker: "", title: "", lines: [
        "This is RuleKeeper.",
        "It finds the money rules hidden in your code, and proves they still hold after every change. Let's see why that matters, with a real example.",
    ], els: [
        A(0) { t in
            pop(t, 0, WF / 2, 390) { text("RuleKeeper", 0, 300, WF, av("Heavy", 150), WHITE, align: .center) }
            let p = seg(t, 0.4, 1.0)
            rrect(WF / 2 - 110 * CGFloat(p), 500, 220 * CGFloat(p), 8, 4, fill: TEAL)
        },
        A(1) { t in
            rise(t, 0) { text("Find the money rules hidden in your code.\nProve they still hold after every change.", 0, 560, WF, av("Medium", 46), SOFT, align: .center, lh: 1.2) }
            rise(t, 0.8) { text("FOR REGULATED JAVA TEAMS  \u{00B7}  BANKS  \u{00B7}  CREDIT UNIONS  \u{00B7}  INSURERS  \u{00B7}  FINTECHS", 0, 770, WF, av("DemiBold", 26), TEAL, align: .center, kern: 2) }
        },
    ]),

    // 2
    Scene(kicker: "A REAL EXAMPLE", title: "Meet Maria", lines: [
        "Meet Maria. She has 120 dollars in her account.",
        "She pays a grocery bill of 125 dollars, so her balance goes to minus five dollars.",
        "Her bank's policy is clear: an overdraft of five dollars or less is free. So Maria pays nothing.",
        "Behind that promise is one line of code.",
    ], els: [
        A(0) { t in
            rise(t, 0) { bankApp(140, 240, 440, 660, balance: 120, rows: [("Salary", "+$120.00", GREEN)]) }
        },
        A(1) { t in
            let p = seg(t, 0.9, 2.2)
            let slide = 1 - seg(t, 0.2, 0.8)
            rrect(140 + 30, 240 + 160, 380, 100, 0, fill: SCREEN)
            text(money(120 - 125 * p), 140, 240 + 168, 440, av("Heavy", 62), 120 - 125 * p < 0 ? AMBER : WHITE, align: .center)
            rrect(140 + 30, 240 + 310, 380, 160, 0, fill: SCREEN)
            moved(CGFloat(slide) * 420, 0) {
                rrect(140 + 34, 240 + 316, 372, 62, 14, fill: PANEL2)
                text("Grocery store", 194, 240 + 332, 220, av("Medium", 23), WHITE)
                text("\u{2212}$125.00", 360, 240 + 332, 166, av("DemiBold", 23), AMBER, align: .right)
            }
            rrect(140 + 34, 240 + 390, 372, 62, 14, fill: PANEL2)
            text("Salary", 194, 240 + 406, 220, av("Medium", 23), WHITE)
            text("+$120.00", 360, 240 + 406, 166, av("DemiBold", 23), GREEN, align: .right)
        },
        A(2) { t in
            rise(t, 0) { card(680, 250, 1120, 230, "The bank's policy", "An overdraft of $5.00 or less is free.\nBelow that, the fee is $25.00.", BLUE, bodyFont: av("Medium", 32), bodyColor: WHITE) }
            pop(t, 1.6, 300, 820) {
                rrect(180, 790, 360, 64, 32, fill: GREEN.withAlphaComponent(0.18), stroke: GREEN)
                text("Fee: $0.00  \u{2713}", 180, 803, 360, av("Bold", 28), GREEN, align: .center)
            }
        },
        A(3) { t in
            rise(t, 0) { code(680, 520, 1120, overdraftCode, size: 25) }
            let p = seg(t, 1.0, 1.6)
            faded(p) {
                let lh: CGFloat = 25 * 1.62
                rrect(690, 520 + 26 + 2 * lh, 1100, lh, 8, fill: AMBER.withAlphaComponent(0.16), stroke: AMBER)
                text("    if (balance.compareTo(GRACE_LIMIT) >= 0) {", 712, 520 + 26 + 2 * lh + (lh - 25 * 1.17) / 2, 1060, mono(25), WHITE, lh: 1.0)
            }
        },
    ]),

    // 3
    Scene(kicker: "A REAL EXAMPLE", title: "One character later", lines: [
        "Now a developer, or an AI assistant, tidies up this code, and changes one character.",
        "Next month, Maria is overdrawn by exactly five dollars again. This time, she is charged 25 dollars.",
        "So is every customer overdrawn by exactly five dollars, against the bank's own policy.",
        "And the bank's tests? All of them still pass. Nobody notices.",
    ], els: [
        A(0) { t in
            rise(t, 0) {
                rrect(120, 250, 1040, 120, 18, fill: CODEBG, stroke: LINE)
                let removed = t > 1.8
                let line = removed ? "if (balance.compareTo(GRACE_LIMIT) > 0) {" : "if (balance.compareTo(GRACE_LIMIT) >= 0) {"
                text(line, 160, 290, 980, mono(34), removed ? RED : WHITE)
                if !removed && Int(t * 3) % 2 == 0 && t > 0.6 {
                    rrect(160 + 20.5 * 32 + 6, 286, 4, 46, 2, fill: AMBER)
                }
                if removed {
                    let ghost = 1 - seg(t, 1.8, 2.6)
                    faded(ghost) { text("=", 160 + 20.5 * 32, 290 - CGFloat(1 - ghost) * 30, 40, mono(34), AMBER) }
                }
            }
            pop(t, 2.2, 360, 410) { chip("one character removed", 120, 392, AMBER, size: 26) }
        },
        A(1) { t in
            rise(t, 0) { bankApp(1300, 240, 440, 660, balance: -5, rows: [("Grocery store", "\u{2212}$125.00", AMBER), ("Salary", "+$120.00", GREEN)]) }
            let p = seg(t, 1.6, 2.4)
            if p > 0 {
                rrect(1300 + 30, 240 + 160, 380, 100, 0, fill: SCREEN)
                text(money(-5 - 25 * p), 1300, 240 + 168, 440, av("Heavy", 62), RED, align: .center)
            }
            let drop = seg(t, 0.8, 1.3)
            faded(drop) {
                moved(0, (1 - CGFloat(drop)) * -80) {
                    rrect(1250, 210, 540, 96, 22, fill: rgb(0x1E2A40), stroke: RED)
                    text("MiniBank  \u{00B7}  now", 1280, 224, 480, av("DemiBold", 20), MUTED)
                    text("Overdraft fee  \u{2212}$25.00", 1280, 252, 480, av("Bold", 30), RED)
                }
            }
        },
        A(2) { t in
            text("EVERYONE OVERDRAWN BY EXACTLY $5.00", 120, 470, 1100, av("DemiBold", 22), MUTED, kern: 2)
            let n = Int(t * 18)
            for i in 0..<36 {
                let cx = 150 + CGFloat(i % 18) * 58, cy = 530 + CGFloat(i / 18) * 64
                let hit = i < n
                circle(cx, cy - 10, 11, fill: hit ? RED : MUTED.withAlphaComponent(0.5))
                rrect(cx - 18, cy + 4, 36, 20, 10, fill: hit ? RED : MUTED.withAlphaComponent(0.5))
            }
        },
        A(3) { t in
            rise(t, 0) {
                rrect(120, 690, 1040, 190, 18, fill: PANEL, stroke: LINE)
                text("The bank's existing tests", 160, 712, 900, av("Bold", 30), WHITE)
            }
            for i in 0..<6 {
                let at = 0.5 + Double(i) * 0.3
                let cx = 190 + CGFloat(i) * 80
                if t < at { spinner(cx, 800, t) } else { pop(t, at, cx, 800) { check(cx, 800) } }
            }
            pop(t, 2.5, 900, 800) { text("6 passed, 0 failed", 680, 780, 460, av("Bold", 32), GREEN) }
        },
    ]),

    // 4
    Scene(kicker: "IT HAPPENS EVERYWHERE", title: "Small changes, real money", lines: [
        "This isn't one unlucky line. Money rules break in small ways all the time.",
        "Rounding: a wire fee of six dollars sixteen and a half cents should round up to six seventeen. Change the rounding mode, and it rounds down.",
        "Leap years: on February 29th, daily interest should divide by 366 days, not 365.",
        "Fee caps: the terms promise a maximum wire fee of 50 dollars. Remove one line, and a large transfer is charged 75.",
        "We planted these, and two more, in a demo bank. Its existing tests missed all five.",
    ], els: [
        A(0) { t in
            for (i, title) in ["Rounding", "Leap years", "Fee caps"].enumerated() {
                let x = 120 + CGFloat(i) * 570
                pop(t, 0.3 + Double(i) * 0.5, x + 270, 530) { card(x, 250, 540, 560, title, "", TEAL) }
            }
        },
        A(1) { t in
            rise(t, 0) {
                text("Wire transfer  $1,233.00", 172, 330, 460, av("Medium", 27), SOFT)
                text(typed("0.5% fee = $6.165", t, 0.6, cps: 16), 172, 380, 460, mono(30), WHITE)
            }
            rise(t, 2.0) {
                check(196, 520); text("half-up  \u{2192}  $6.17", 236, 500, 400, av("Bold", 32), GREEN)
                text("what the policy says", 236, 542, 400, av("Medium", 22), MUTED)
            }
            rise(t, 3.4) {
                cross(196, 640); text("half-even  \u{2192}  $6.16", 236, 620, 400, av("Bold", 32), RED)
                text("after one small change", 236, 662, 400, av("Medium", 22), MUTED)
            }
        },
        A(2) { t in
            rise(t, 0) {
                text("$100,000 at 5%, one day's interest", 742, 330, 460, av("Medium", 25), SOFT)
            }
            pop(t, 0.5, 815, 455) { calendar(740, 380, "FEB 2024", "29") }
            rise(t, 1.6) { check(766, 640); text("\u{00F7} 366  \u{2192}  $13.66", 806, 620, 400, av("Bold", 32), GREEN) }
            rise(t, 2.6) { cross(766, 730); text("\u{00F7} 365  \u{2192}  $13.70", 806, 710, 400, av("Bold", 32), RED) }
        },
        A(3) { t in
            rise(t, 0) {
                text("Wire transfer  $15,000.00", 1312, 330, 460, av("Medium", 27), SOFT)
                text(typed("0.5% fee = $75.00", t, 0.6, cps: 16), 1312, 380, 460, mono(30), WHITE)
            }
            rise(t, 2.2) {
                check(1336, 520); text("capped  \u{2192}  $50.00", 1376, 500, 400, av("Bold", 32), GREEN)
                text("what the terms promise", 1376, 542, 400, av("Medium", 22), MUTED)
            }
            rise(t, 3.4) {
                cross(1336, 640); text("cap removed  \u{2192}  $75.00", 1376, 620, 400, av("Bold", 32), RED)
                text("one line deleted", 1376, 662, 400, av("Medium", 22), MUTED)
            }
        },
        A(4) { t in pop(t, 0.3, WF / 2, 860) { chips(["5 planted bugs", "existing tests caught 0 of them"], 0, 835, RED, size: 26, centered: true) } },
    ]),

    // 5
    Scene(kicker: "THE PROBLEM", title: "Then the auditor asks", lines: [
        "Then the auditor asks: which money rules must this code follow, who approved them, and do they still hold after last week's changes?",
        "Today, the answer is usually spreadsheets, screenshots, and trust.",
    ], els: [
        A(0) { t in
            let qs = ["Which money rules must this code follow?", "Who approved each one, and when?", "Do they still hold after last week's changes?"]
            for (i, q) in qs.enumerated() {
                rise(t, Double(i) * 1.6) { card(120 + CGFloat(i) * 570, 260, 540, 300, "", q, BLUE, bodyFont: av("DemiBold", 36), bodyColor: WHITE) }
            }
        },
        A(1) { t in
            rise(t, 0) { text("TODAY'S ANSWER", 120, 640, 800, av("DemiBold", 26), MUTED, kern: 3) }
            let items = ["Spreadsheets", "Screenshots", "\u{201C}Trust us\u{201D}"]
            var x: CGFloat = 120
            for (i, s) in items.enumerated() {
                let w = textWidth(s, av("DemiBold", 38)) + 57
                let cx = x + w / 2
                pop(t, 0.5 + Double(i) * 0.7, cx, 726) { chip(s, cx - w / 2, 690, AMBER, size: 38) }
                x += w + 26
            }
        },
    ]),

    // 6
    Scene(kicker: "THE SOLUTION", title: "RuleKeeper in five steps", lines: [
        "RuleKeeper closes that gap in five steps.",
        "It finds the money rules in Java code, and records how they actually behave.",
        "People approve them.",
        "They become checks that run on every change.",
        "And every build produces signed evidence that an auditor can verify.",
        "It runs inside your own network, and needs nothing but Java.",
    ], els: {
        let steps = [("Find", "money methods in your Java code", 1), ("Record", "real behavior on boundary inputs", 1),
                     ("Approve", "people decide: keep, bug or don't know", 2), ("Check", "plain JUnit tests on every change", 3),
                     ("Prove", "signed evidence for auditors", 4)]
        var els: [El] = []
        for (i, s) in steps.enumerated() {
            let x = 120 + CGFloat(i) * 345
            let delay = 0.4 + Double(i) * 0.35
            els.append(A(s.2) { t in
                let p = seg(t, i == 1 ? 1.2 : 0, (i == 1 ? 1.2 : 0) + 0.4)
                faded(p * (1 - seg(t, 3.0, 3.6))) { rrect(x, 300, 300, 360, 22, fill: TEAL.withAlphaComponent(0.06), stroke: TEAL, lw: 4) }
            })
            els.append(A(0) { t in
                pop(t, delay, x + 150, 480) {
                    rrect(x, 300, 300, 360, 22, fill: PANEL, stroke: LINE)
                    circle(x + 62, 362, 32, fill: TEAL.withAlphaComponent(0.16), stroke: TEAL)
                    text("\(i + 1)", x + 30, 342, 64, av("Bold", 32), TEAL, align: .center)
                    text(s.0, x + 36, 420, 240, av("Bold", 44), WHITE)
                    text(s.1, x + 36, 492, 240, av("Medium", 27), SOFT, lh: 1.15)
                }
                if i > 0 { faded(seg(t, delay, delay + 0.4)) { arrow(x - 40, 480, x - 6, TEAL) } }
            })
        }
        els.append(A(5) { t in
            let pos = (t * 0.55).truncatingRemainder(dividingBy: 1)
            let i = Int(pos * 5)
            let x = 120 + CGFloat(i) * 345
            rrect(x, 300, 300, 360, 22, fill: nil, stroke: TEAL, lw: 4)
            rise(t, 0.3) { chips(["Self-hosted", "No code leaves your network", "Only a JDK needed", "AI never decides"], 0, 740, TEAL, size: 30, centered: true) }
        })
        return els
    }()),

    // 7
    Scene(kicker: "STEP 1  \u{00B7}  FIND", title: "Find the money methods", lines: [
        "Step one: find. RuleKeeper reads your Java code, and finds every method that handles money. In the demo bank, it found 11.",
        "Pure calculations, like a fee or an interest formula, are safe to run, so RuleKeeper runs them.",
        "Anything that saves to a database, calls another system, or reads the clock is never run. It's listed with the reason instead.",
    ], els: {
        let methods: [(String, String?)] = [
            ("MiniBankApp.main", "prints and saves"),
            ("Account.withBalance", "can't be sampled automatically"),
            ("DailyInterestJob.postInterest", "saves to the database"),
            ("DailyInterestJob.previewTodaysInterest", "reads today's date"),
            ("FeeCalculator.overdraftFee", nil), ("FeeCalculator.wireTransferFee", nil),
            ("InterestCalculator.dailyInterest", nil), ("InterestCalculator.effectiveAnnualYield", nil),
            ("LoanCalculator.monthlyPayment", nil), ("LoanCalculator.biweeklyPayment", nil), ("LoanCalculator.payment", nil),
        ]
        func rowY(_ i: Int) -> CGFloat { 282 + CGFloat(i) * 55 }
        return [
            A(0) { t in
                rrect(120, 250, 1680, 640, 20, fill: PANEL, stroke: LINE)
                let scan = rowY(0) - 20 + CGFloat(t) * 160
                var found = 0
                for (i, m) in methods.enumerated() where scan > rowY(i) + 10 {
                    found += 1
                    faded(clamp(Double(scan - rowY(i) - 10) / 40)) {
                        text(m.0, 160, rowY(i) + 8, 900, mono(25), WHITE)
                    }
                }
                if scan < rowY(10) + 80 {
                    rrect(130, scan, 1660, 3, 1, fill: TEAL)
                    rrect(130, scan - 26, 1660, 26, 0, fill: TEAL.withAlphaComponent(0.07))
                }
                text("money methods found: \(found)", 1300, 196, 500, av("Bold", 30), TEAL, align: .right)
            },
            A(1) { t in
                var k = 0
                for (i, m) in methods.enumerated() where m.1 == nil {
                    pop(t, 0.3 + Double(k) * 0.25, 1180, rowY(i) + 24) { chip("RUN  \u{00B7}  pure calculation", 1080, rowY(i) + 2, GREEN, size: 21) }
                    k += 1
                }
            },
            A(2) { t in
                for (i, m) in methods.enumerated() {
                    if let why = m.1 {
                        let c = i == 1 ? AMBER : RED
                        pop(t, 0.3 + Double(i) * 0.4, 1260, rowY(i) + 24) { chip((i == 1 ? "NOT RUN" : "NEVER RUN") + "  \u{00B7}  " + why, 1080, rowY(i) + 2, c, size: 21) }
                    }
                }
            },
        ]
    }()),

    // 8
    Scene(kicker: "STEP 2  \u{00B7}  RECORD", title: "Record how the code really behaves", lines: [
        "Step two: record. RuleKeeper tries each calculation at the edges, where bugs hide.",
        "For Maria's overdraft fee, it tries one cent below the limit, exactly at the limit, and one cent above.",
        "Each answer is written down as the code's real behavior today. Across the demo bank, that's 334 examples.",
    ], els: {
        func px(_ v: Double) -> CGFloat { 960 + CGFloat((v + 5.0) / 0.01) * 70 }
        return [
            A(0) { t in
                rise(t, 0) {
                    rrect(120, 250, 1680, 340, 20, fill: PANEL, stroke: LINE)
                    text("Balance, near the overdraft limit", 160, 270, 900, av("DemiBold", 24), MUTED, kern: 1)
                }
                let p = seg(t, 0.3, 1.3)
                rrect(px(-5.1), 470, (px(-4.9) - px(-5.1)) * CGFloat(p), 4, 2, fill: SOFT)
                for v in [-5.10, -5.05, -5.00, -4.95, -4.90] where p > 0.5 {
                    rrect(px(v) - 1, 462, 3, 20, 1, fill: SOFT)
                    text(money(v), px(v) - 80, 490, 160, mono(22), MUTED, align: .center)
                }
                pop(t, 1.4, px(-5), 535) { chip("the limit", px(-5) - 70, 525, AMBER, size: 22) }
            },
            A(1) { t in
                let probes: [(Double, String, NSColor, CGFloat)] = [(-5.01, "$25.00", RED, 700), (-5.00, "$0.00", GREEN, 960), (-4.99, "$0.00", GREEN, 1220)]
                for (i, pr) in probes.enumerated() {
                    let at = 0.6 + Double(i) * 1.1
                    let fall = seg(t, at, at + 0.5)
                    if fall > 0 {
                        let y = lerp(330, 470, fall)
                        circle(px(pr.0), y, 12, fill: TEAL)
                    }
                    pop(t, at + 0.55, pr.3, 360) {
                        rrect(pr.3 - 115, 318, 230, 84, 14, fill: PANEL2, stroke: pr.2)
                        text(money(pr.0), pr.3 - 115, 326, 230, mono(22), SOFT, align: .center)
                        text("fee " + pr.1, pr.3 - 115, 356, 230, av("Bold", 28), pr.2, align: .center)
                    }
                }
            },
            A(2) { t in
                rise(t, 0) {
                    text("RECORDED  \u{00B7}  overdraftFee", 120, 625, 900, av("DemiBold", 22), MUTED, kern: 2)
                }
                let rows = [("-5.01", "25.00"), ("-5.00", "0.00"), ("-4.99", "0.00")]
                for (i, r) in rows.enumerated() {
                    rise(t, 0.3 + Double(i) * 0.3) {
                        let y = 665 + CGFloat(i) * 62
                        rrect(120, y, 900, 54, 12, fill: PANEL, stroke: LINE)
                        text("balance " + r.0, 150, y + 12, 400, mono(25), SOFT)
                        text("fee " + r.1, 600, y + 12, 400, mono(25), TEAL)
                    }
                }
                rise(t, 0.6) { rrect(1080, 625, 720, 255, 20, fill: PANEL, stroke: LINE) }
                let n = Int(334 * seg(t, 1.2, 3.2))
                faded(seg(t, 0.6, 1.0)) {
                    text("\(n)", 1120, 640, 600, av("Heavy", 110), TEAL)
                    text("examples recorded across 7 calculations", 1120, 800, 640, av("Medium", 28), SOFT)
                }
            },
        ]
    }()),

    // 9
    Scene(kicker: "STEP 3  \u{00B7}  APPROVE", title: "People decide. AI only suggests.", lines: [
        "Step three: approve. A person reads each rule in plain English, and answers: keep, bug, or don't know.",
        "An AI model can suggest the wording, but it's only a suggestion, and it can never approve anything.",
        "If Ana thinks a rule is a bug, it stays locked until a second person, Ben, confirms it.",
        "No one can change a money rule alone.",
    ], els: [
        A(0) { t in
            rise(t, 0) {
                rrect(120, 250, 1020, 570, 20, fill: PANEL, stroke: LINE)
                rrect(120, 250, 1020, 56, 20, fill: PANEL2)
                rrect(120, 285, 1020, 21, 0, fill: PANEL2)
                for (i, c) in [RED, AMBER, GREEN].enumerated() { circle(152 + CGFloat(i) * 28, 278, 8, fill: c.withAlphaComponent(0.8)) }
                text("127.0.0.1:8765  \u{00B7}  RuleKeeper review  \u{00B7}  on your own machine", 250, 263, 860, av("Medium", 22), MUTED)
                text("FeeCalculator.wireTransferFee(BigDecimal)", 170, 335, 940, mono(26), TEAL)
                text("Wire fee is 0.5% of the amount, rounded half-up to cents, never less than $5.00 or more than $50.00.",
                     170, 445, 920, av("DemiBold", 35), WHITE, lh: 1.2)
            }
            let labels: [(String, NSColor)] = [("Keep", GREEN), ("Bug", RED), ("Don't know", SOFT)]
            let clicked = t > 2.6
            for (i, b) in labels.enumerated() {
                let bx = 170 + CGFloat(i) * 250
                rise(t, 0.3) {
                    rrect(bx, 700, 225, 76, 14, fill: b.1.withAlphaComponent(i == 0 && clicked ? 0.45 : 0.15), stroke: b.1)
                    text(b.0, bx, 718, 225, av("Bold", 31), i == 0 && clicked ? WHITE : b.1, align: .center)
                }
            }
            let m = seg(t, 1.2, 2.4)
            if t > 1.0 && t < 3.6 { cursor(lerp(900, 280, m), lerp(620, 735, m)) }
            ripple(282, 738, t, 2.5)
            pop(t, 2.8, 640, 650) { chip("Kept by Ana  \u{00B7}  2026-12-19", 520, 625, GREEN, size: 22) }
        },
        A(1) { t in pop(t, 0.4, 420, 400) { chip("AI suggestion  \u{00B7}  checked  \u{00B7}  can never approve", 170, 378, AMBER, size: 22) } },
        A(2) { t in
            rise(t, 0) {
                rrect(1180, 250, 620, 570, 20, fill: PANEL, stroke: LINE)
                text("A bug claim", 1220, 275, 540, av("Bold", 32), WHITE)
            }
            rise(t, 0.4) { avatar(1260, 380, "A", BLUE); text("Ana: \u{201C}this is a bug\u{201D}", 1310, 362, 470, av("DemiBold", 27), WHITE) }
            let opened = seg(t, 3.6, 4.2)
            pop(t, 1.0, 1490, 560) { lock(1490, 560, open: opened, opened > 0.5 ? GREEN : AMBER) }
            faded(seg(t, 1.2, 1.6) * (1 - opened)) { text("still locked: needs a second person", 1220, 640, 540, av("Medium", 25), AMBER, align: .center) }
            rise(t, 2.6) { avatar(1260, 730, "B", TEAL); text("Ben confirms", 1310, 712, 300, av("DemiBold", 27), WHITE) }
            pop(t, 3.2, 1580, 730) { check(1580, 730) }
            faded(opened) { text("unlocked by two people", 1220, 640, 540, av("Medium", 25), GREEN, align: .center) }
        },
        A(3) { t in pop(t, 0.2, WF / 2, 860) { chips(["No one can change a money rule alone"], 0, 838, TEAL, size: 26, centered: true) } },
    ]),

    // 10
    Scene(kicker: "STEP 4  \u{00B7}  CHECK", title: "Rules become tests that run on every change", lines: [
        "Step four: check. Each approved rule becomes an ordinary test that runs on every change.",
        "Remember Maria's one-character change? Now the tests run on it.",
        "Exactly five dollars should be free, but the code now charges 25. The build fails, before any customer is charged.",
        "These checks caught all five planted bugs.",
        "And to prove the checks themselves can fail, a mutation gate makes small deliberate changes to the code. The checks noticed 42 of 47.",
    ], els: [
        A(0) { t in
            rise(t, 0) {
                code(120, 250, 960, [
                    ("// generated plain JUnit 5 test", MUTED),
                    ("@ParameterizedTest", BLUE),
                    ("void givesRecordedResult(String balance,", SOFT),
                    ("                         String recordedResult) {", SOFT),
                    ("    assertEquals(recordedResult, outcome(balance));", WHITE),
                    ("}", SOFT),
                    ("{\"-5.01\", \"25.00\"},  {\"-5.00\", \"0.00\"},", TEAL),
                ], size: 23)
            }
        },
        A(1) { t in
            rise(t, 0) {
                rrect(1120, 250, 680, 560, 20, fill: PANEL, stroke: LINE)
                text("Test run", 1160, 272, 400, av("Bold", 30), WHITE)
                rrect(1160, 322, 600, 46, 10, fill: RED.withAlphaComponent(0.12))
                text("- >= 0     + > 0", 1180, 330, 560, mono(23), RED)
            }
            let rows = ["balance \u{2212}100.00 gives 25.00", "balance \u{2212}5.01 gives 25.00", "balance \u{2212}5.00 gives 0.00"]
            for (i, r) in rows.enumerated() {
                let y = 400 + CGFloat(i) * 70
                rise(t, 0.5 + Double(i) * 0.3) { text(r, 1220, y, 520, mono(23), SOFT) }
                let done = 1.6 + Double(i) * 0.5
                if t > 0.5 + Double(i) * 0.3 {
                    if i < 2 && t > done { pop(t, done, 1185, y + 14) { check(1185, y + 14) } } else { spinner(1185, y + 14, t) }
                }
            }
        },
        A(2) { t in
            rrect(1160, 530, 60, 60, 0, fill: PANEL)
            pop(t, 0.3, 1185, 554) { cross(1185, 554) }
            rise(t, 0.8) { text("expected 0.00, got 25.00", 1220, 580, 520, mono(22), RED) }
            pop(t, 1.6, 1460, 700) {
                rrect(1160, 650, 600, 110, 16, fill: RED.withAlphaComponent(0.18), stroke: RED)
                text("BUILD FAILED", 1160, 662, 600, av("Heavy", 38), RED, align: .center)
                text("overdraftFee rule broken  \u{00B7}  nobody charged", 1160, 714, 600, av("Medium", 23), SOFT, align: .center)
            }
        },
        A(3) { t in pop(t, 0.2, 360, 715) { stat(120, 600, 470, 230, "5 of 5", "planted bugs caught", GREEN, bigSize: 84) } },
        A(4) { t in
            pop(t, 0.2, 845, 715) { stat(610, 600, 470, 230, "", "small code changes noticed", TEAL) }
            let n = Int(42 * seg(t, 0.6, 2.4))
            faded(seg(t, 0.4, 0.7)) { text("\(n) of 47", 654, 620, 420, av("Heavy", 84), TEAL) }
        },
    ]),

    // 11
    Scene(kicker: "STEP 5  \u{00B7}  PROVE", title: "Signed evidence for auditors", lines: [
        "Step five: prove. After every build, RuleKeeper writes an evidence file for the auditor.",
        "It says who approved each rule and when, which tests ran, and which methods are not covered, and why.",
        "The file is signed with the bank's own key.",
        "Now suppose someone quietly edits a rule after signing.",
        "The auditor runs one command, and the signature no longer matches. Verification fails, and names the file.",
    ], els: {
        let lines: [(String, NSColor)] = [
            ("rule:        wireTransferFee(BigDecimal)", WHITE), ("state:       approved", GREEN),
            ("decided:     Ana \u{00B7} 2026-12-19", SOFT), ("tests:       30 run \u{00B7} 0 failed", SOFT),
            ("code:        sha256 41c27a9b\u{2026}", SOFT), ("notCovered:  5 methods, each with the reason", AMBER),
        ]
        return [
            A(0) { t in
                rise(t, 0) {
                    rrect(120, 250, 1000, 560, 20, fill: CODEBG, stroke: LINE)
                    text("evidence.json  (example)", 160, 272, 800, av("DemiBold", 24), MUTED, kern: 1)
                }
                for i in 0..<3 { rise(t, 0.6 + Double(i) * 0.4) { text(lines[i].0, 160, 330 + CGFloat(i) * 52, 940, mono(25), lines[i].1) } }
            },
            A(1) { t in for i in 3..<6 { rise(t, 0.4 + Double(i - 3) * 0.6) { text(lines[i].0, 160, 330 + CGFloat(i) * 52, 940, mono(25), lines[i].1) } } },
            A(2) { t in
                pop(t, 0.2, 980, 720) {
                    circle(980, 720, 70, fill: TEAL.withAlphaComponent(0.16), stroke: TEAL)
                    text("SIGNED", 910, 692, 140, av("Heavy", 26), TEAL, align: .center)
                    text("Ed25519", 910, 726, 140, av("Medium", 18), SOFT, align: .center)
                }
                pop(t, 1.0, 1470, 380) { card(1160, 250, 640, 260, "VERIFIED", "Signature valid.\nAll files match the evidence.", GREEN, titleSize: 44, titleColor: GREEN) }
            },
            A(3) { t in
                rise(t, 0) {
                    rrect(1160, 550, 640, 260, 20, fill: CODEBG, stroke: LINE)
                    text("overdraftFee.yaml", 1200, 572, 560, av("DemiBold", 24), MUTED)
                    avatar(1740, 600, "?", RED)
                    text("status:", 1200, 640, 200, mono(28), SOFT)
                }
                let old = "unknown", new = "approved"
                let del = Int(max(0, min(Double(old.count), (t - 1.0) * 14)))
                let shown = t < 1.6 ? String(old.prefix(old.count - del)) : typed(new, t, 1.7, cps: 12)
                text(shown, 1340, 640, 400, mono(28), t < 1.6 ? WHITE : RED)
                if Int(t * 3) % 2 == 0 { rrect(1340 + CGFloat(shown.count) * 16.9 + 2, 640, 3, 34, 1, fill: AMBER) }
                rise(t, 2.6) { text("edited after signing", 1200, 720, 560, av("Medium", 24), RED) }
            },
            A(4) { t in
                if t > 1.0 {
                    let shake = t < 1.6 ? CGFloat(sin(t * 60) * 8 * (1.6 - t)) : 0
                    moved(shake, 0) {
                        rrect(1160, 250, 640, 260, 20, fill: PANEL, stroke: RED, lw: 3)
                        rrect(1180, 280, 6, 200, 3, fill: RED)
                        text("NOT VERIFIED", 1212, 278, 560, av("Bold", 44), RED)
                        text("Signature does not match.\nChanged: overdraftFee.yaml", 1212, 350, 560, av("Regular", 28), SOFT, lh: 1.18)
                    }
                }
                pop(t, 1.2, 980, 720) {
                    let p = NSBezierPath()
                    p.move(to: NSPoint(x: 935, y: 675)); p.line(to: NSPoint(x: 1025, y: 765))
                    p.move(to: NSPoint(x: 1025, y: 675)); p.line(to: NSPoint(x: 935, y: 765))
                    RED.setStroke(); p.lineWidth = 10; p.lineCapStyle = .round; p.stroke()
                }
            },
        ]
    }()),

    // 12
    Scene(kicker: "PRINCIPLES", title: "Built to be trusted", lines: [
        "Four principles run through all of it. AI never decides a verdict.",
        "Code that isn't a pure calculation is never run.",
        "Coverage is honest: everything not checked is listed.",
        "And it's self-hosted. Your code stays in your network.",
    ], els: [
        A(0) { t in pop(t, 0.6, 535, 405) { card(120, 260, 830, 290, "AI never decides", "AI may suggest rules. Examples come from running the code; checks are plain tests anyone can re-run.", TEAL) } },
        A(1) { t in pop(t, 0.1, 1385, 405) { card(970, 260, 830, 290, "Never runs unsafe code", "Only pure calculations are executed. Databases, other systems and the clock are reported, never run.", TEAL) } },
        A(2) { t in pop(t, 0.1, 535, 725) { card(120, 580, 830, 290, "Honest coverage", "Every method not checked is listed with the reason. No claim of full verification.", TEAL) } },
        A(3) { t in pop(t, 0.1, 1385, 725) { card(970, 580, 830, 290, "Self-hosted", "Your code stays in your network. No third-party libraries in the core.", TEAL) } },
    ]),

    // 13
    Scene(kicker: "HOW TO USE IT", title: "From your code to signed evidence", lines: [
        "Here's how to use it. First, build it with Maven.",
        "Run the rules command on your code. It finds the money methods, records their behavior, and drafts one rule file per method.",
        "Optionally, ask an AI model to suggest the rule sentences.",
        "Open the review screen, and decide each rule.",
        "Generate the checks, and commit them with your code.",
        "Finally, write the signed evidence, and give your auditor the public key and the verify command.",
    ], els: {
        let steps: [(Int, Double, String, String)] = [
            (0, 0.4, "# build (Java 21, Maven)", "mvn verify"),
            (1, 0.3, "# find + record: one draft rule file per money method", "rulekeeper rules --src src/main/java --classes target/classes --rules rules"),
            (2, 0.3, "# optional: an AI model you choose suggests rule sentences", "rulekeeper propose --src src/main/java --rules rules --proposer claude"),
            (3, 0.3, "# approve: opens a review page on http://127.0.0.1:8765", "rulekeeper review --src src/main/java --rules rules --reviewer \"Ana\""),
            (4, 0.3, "# check: generate plain JUnit tests, commit them with your code", "rulekeeper checks --src src/main/java --rules rules --out src/test/java"),
            (5, 0.3, "# prove: signed evidence for the auditor", "rulekeeper evidence ... --private-key private-key.pem --out evidence"),
            (5, 2.6, "# the auditor checks it", "rulekeeper verify-evidence --evidence evidence/evidence.json --public-key public-key.pem"),
        ]
        var els: [El] = [E(0) {
            rrect(120, 245, 1680, 650, 20, fill: CODEBG, stroke: LINE)
            for (i, c) in [RED, AMBER, GREEN].enumerated() { circle(156 + CGFloat(i) * 28, 278, 8, fill: c.withAlphaComponent(0.8)) }
            text("rulekeeper  =  java -jar rulekeeper-core-0.1.0-SNAPSHOT.jar", 260, 264, 1500, mono(20), MUTED)
        }]
        for (i, s) in steps.enumerated() {
            let y = 318 + CGFloat(i) * 80
            els.append(A(s.0) { t in
                faded(seg(t, s.1, s.1 + 0.3)) { text(s.2, 160, y, 1600, mono(21), MUTED) }
                let cmd = typed("$ " + s.3, t, s.1 + 0.3, cps: 55)
                text(cmd, 160, y + 31, 1600, mono(24), s.0 == 2 ? AMBER : WHITE)
            })
        }
        return els
    }()),

    // 14
    Scene(kicker: "ON EVERY CHANGE", title: "One GitHub Actions workflow", lines: [
        "On GitHub, one workflow does all of this on every pull request.",
        "It builds and tests, refuses invalid rules or stale checks, runs the mutation gate on the methods that changed, and attaches signed evidence to the run.",
        "A run takes about a minute and a half. Merge only when it's green.",
    ], els: [
        A(0) { t in
            rise(t, 0) {
                rrect(120, 255, 1100, 630, 20, fill: PANEL, stroke: LINE)
                text("RuleKeeper  \u{00B7}  pull request", 170, 290, 1000, av("Bold", 34), WHITE)
            }
        },
        A(0) { t in
            let items = ["Build and run all tests", "Refuse invalid rules and out-of-date checks", "Planted-bug checks: 5 of 5 caught",
                         "Mutation gate on the methods that changed", "Signed evidence attached to the run"]
            for (i, s) in items.enumerated() {
                let y = 395 + CGFloat(i) * 95
                rise(t, 0.4 + Double(i) * 0.25) {
                    circle(196, y + 22, 18, fill: PANEL, stroke: MUTED.withAlphaComponent(0.6))
                    text(s, 250, y, 940, av("Medium", 32), WHITE)
                }
            }
        },
        A(1) { t in
            let items = ["Build and run all tests", "Refuse invalid rules and out-of-date checks", "Planted-bug checks: 5 of 5 caught",
                         "Mutation gate on the methods that changed", "Signed evidence attached to the run"]
            for (i, s) in items.enumerated() {
                let y = 395 + CGFloat(i) * 95
                let start = Double(i) * 1.4, done = start + 1.1
                _ = s
                if t > start { if t < done { spinner(196, y + 22, t) } else { pop(t, done, 196, y + 22) { check(196, y + 22) } } }
            }
        },
        A(2) { t in
            pop(t, 0.2, 1530, 405) { stat(1260, 255, 540, 300, "~1.5 min", "per run on GitHub", TEAL, bigSize: 84) }
            pop(t, 1.4, 1530, 735) {
                let glow = 0.5 + 0.5 * sin(t * 5)
                rrect(1260, 585, 540, 300, 20, fill: PANEL, stroke: GREEN.withAlphaComponent(0.5 + 0.5 * CGFloat(glow)), lw: 3)
                rrect(1330, 640, 400, 90, 18, fill: GREEN.withAlphaComponent(0.25), stroke: GREEN)
                text("Merge  \u{2713}", 1330, 662, 400, av("Bold", 36), GREEN, align: .center)
                text("Red? The run names the rule,\nmethod or file.", 1300, 760, 480, av("Medium", 24), SOFT, align: .center)
            }
        },
    ]),

    // 15
    Scene(kicker: "", title: "", lines: [
        "In short: the money rules your customers depend on are found, written down, approved by people, checked on every change, and proven with signed evidence.",
        "So the next time a small change would have cost Maria 25 dollars, it never reaches her.",
        "RuleKeeper. Keep the money rules honest.",
    ], els: [
        A(0) { t in
            pop(t, 0, WF / 2, 300) { text("RuleKeeper", 0, 220, WF, av("Heavy", 120), WHITE, align: .center) }
            let items = ["Found", "Recorded", "Approved", "Checked", "Proven"]
            let f = av("DemiBold", 40)
            let widths = items.map { textWidth($0, f) + 60 }
            var x = (WF - widths.reduce(0, +) - 26 * 4) / 2
            for (i, s) in items.enumerated() {
                let w = widths[i]
                let cx = x + w / 2
                pop(t, 1.0 + Double(i) * 0.9, cx, 488) { chip(s, cx - w / 2, 450, TEAL, size: 40) }
                x += w + 26
            }
        },
        A(1) { t in rise(t, 0.2) { text("Maria's $5.00 overdraft stays free.", 0, 600, WF, av("DemiBold", 40), GREEN, align: .center) } },
        A(2) { t in
            rise(t, 0) { text("Keep the money rules honest.", 0, 680, WF, av("DemiBold", 54), WHITE, align: .center) }
            rise(t, 0.6) { text("Works end to end on the demo bank  \u{00B7}  Java 21  \u{00B7}  no third-party runtime libraries in the core", 0, 790, WF, av("Medium", 27), MUTED, align: .center) }
        },
    ]),
]

// MARK: - Rendering

func newContext(_ data: UnsafeMutableRawPointer? = nil, bytesPerRow: Int = 0) -> CGContext {
    CGContext(data: data, width: W, height: H, bitsPerComponent: 8, bytesPerRow: bytesPerRow, space: sRGB, bitmapInfo: bitmapInfo)!
}

struct Timing { let start: Double; let end: Double; let lines: [Double] }
var timings: [Timing] = []

func reveal(_ si: Int, _ at: Int) -> Double {
    at == 0 ? timings[si].start + 0.35 : timings[si].lines[at] - 0.1
}

/// Draws scene `si` as it looks at absolute time `time` into the current context.
func drawScene(_ si: Int, _ time: Double) {
    let s = scenes[si]
    BG.setFill()
    NSRect(x: 0, y: 0, width: WF, height: HF).fill()
    NSGradient(colors: [TEAL.withAlphaComponent(0.09), TEAL.withAlphaComponent(0)])!
        .draw(fromCenter: NSPoint(x: 1750, y: 60), radius: 0, toCenter: NSPoint(x: 1750, y: 60), radius: 1000, options: [])
    if !s.kicker.isEmpty { header(s.kicker, s.title) }
    for e in s.els {
        let r = reveal(si, e.at)
        let dt = time - r
        if dt < 0 { continue }
        if e.enter { rise(dt, 0) { e.draw(dt) } } else { e.draw(dt) }
    }
    var k = 0
    for (i, l) in timings[si].lines.enumerated() where l - 0.15 <= time { k = i }
    faded(seg(time, timings[si].lines[k] - 0.15, timings[si].lines[k] + 0.1)) { caption(s.lines[k]) }
}

func render(_ si: Int, _ time: Double) -> CGImage {
    let ctx = newContext()
    ctx.translateBy(x: 0, y: HF)
    ctx.scaleBy(x: 1, y: -1)
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(cgContext: ctx, flipped: true)
    drawScene(si, time)
    NSGraphicsContext.restoreGraphicsState()
    return ctx.makeImage()!
}

func writePNG(_ img: CGImage, _ url: URL) {
    let d = CGImageDestinationCreateWithURL(url as CFURL, "public.png" as CFString, 1, nil)!
    CGImageDestinationAddImage(d, img, nil)
    CGImageDestinationFinalize(d)
}

// MARK: - Narration

func spoken(_ s: String) -> String {
    var t = s
    for (a, b) in [("RuleKeeper", "Rule Keeper"), ("JUnit", "J-Unit"), ("OpenSSL", "Open S S L")] {
        t = t.replacingOccurrences(of: a, with: b)
    }
    return t
}

/// The most natural English voice installed: Premium, then Enhanced, then Samantha.
func bestVoice() -> String {
    let p = Process()
    let pipe = Pipe()
    p.executableURL = URL(fileURLWithPath: "/usr/bin/say")
    p.arguments = ["-v", "?"]
    p.standardOutput = pipe
    try! p.run()
    let out = String(data: pipe.fileHandleForReading.readDataToEndOfFile(), encoding: .utf8)!
    p.waitUntilExit()
    var names: [String] = []
    for line in out.split(separator: "\n") where line.contains("en_US") || line.contains("en_GB") {
        if let r = line.range(of: #"^.+?(?=\s{2,}[a-z]{2}_[A-Z]{2})"#, options: .regularExpression) { names.append(String(line[r])) }
    }
    for pref in ["Ava (Premium)", "Zoe (Premium)", "Evan (Premium)", "Ava (Enhanced)", "Zoe (Enhanced)", "Evan (Enhanced)", "Nathan (Enhanced)"] where names.contains(pref) {
        return pref
    }
    if let any = names.first(where: { $0.contains("(Premium)") || $0.contains("(Enhanced)") }) { return any }
    return "Samantha"
}

func say(_ line: String, _ voice: String, _ url: URL) {
    let p = Process()
    p.executableURL = URL(fileURLWithPath: "/usr/bin/say")
    p.arguments = ["-v", voice] + (voice == "Samantha" ? ["-r", "172"] : ["-r", "182"]) + ["-o", url.path, spoken(line)]
    try! p.run()
    p.waitUntilExit()
    precondition(p.terminationStatus == 0, "say failed for: \(line)")
}

func seconds(_ url: URL) -> Double {
    let f = try! AVAudioFile(forReading: url)
    return Double(f.length) / f.fileFormat.sampleRate
}

// MARK: - Main

let args = CommandLine.arguments
guard args.count >= 3 else {
    print("usage: make-video <output folder> <build folder> [--stills] [--voice NAME]")
    exit(2)
}
let outDir = URL(fileURLWithPath: args[1])
let buildDir = URL(fileURLWithPath: args[2])
let stillsOnly = args.contains("--stills")
let voice = args.firstIndex(of: "--voice").map { args[$0 + 1] } ?? bestVoice()
try FileManager.default.createDirectory(at: outDir, withIntermediateDirectories: true)
try FileManager.default.createDirectory(at: buildDir.appendingPathComponent("audio"), withIntermediateDirectories: true)
try FileManager.default.createDirectory(at: buildDir.appendingPathComponent("stills"), withIntermediateDirectories: true)
print("Voice: \(voice)")

var audio: [(URL, Double)] = []
var t = 0.6
var script = "# RuleKeeper explainer: narration script\n\nWritten by `docs/video/make-video.swift`, which also builds the video. Each paragraph is one caption.\n"
for (si, s) in scenes.enumerated() {
    let sceneStart = t
    t += 0.5
    var starts: [Double] = []
    script += "\n## \(si + 1). " + (s.kicker.isEmpty ? "RuleKeeper" : s.kicker.replacingOccurrences(of: "  \u{00B7}  ", with: ": ") + ": " + s.title) + "\n\n"
    for (k, line) in s.lines.enumerated() {
        let url = buildDir.appendingPathComponent(String(format: "audio/%02d-%d.aiff", si + 1, k))
        if stillsOnly {
            starts.append(t); t += Double(line.split(separator: " ").count) / 2.8 + 0.45
        } else {
            say(line, voice, url)
            let d = seconds(url)
            starts.append(t); audio.append((url, t)); t += d + 0.45
        }
        script += line + "\n\n"
    }
    t += 0.8
    timings.append(Timing(start: sceneStart, end: t, lines: starts))
}
let total = t + 0.6

if stillsOnly {
    // Each scene at the end of every sentence (all animation finished) and mid-way through it
    for si in scenes.indices {
        for k in timings[si].lines.indices {
            let end = k + 1 < timings[si].lines.count ? timings[si].lines[k + 1] - 0.2 : timings[si].end - 0.1
            writePNG(render(si, end), buildDir.appendingPathComponent(String(format: "stills/%02d-%d.png", si + 1, k)))
            writePNG(render(si, (timings[si].lines[k] + end) / 2), buildDir.appendingPathComponent(String(format: "stills/%02d-%d-mid.png", si + 1, k)))
        }
    }
    print("Stills written to \(buildDir.path)/stills")
    exit(0)
}

script += "---\n\nLength: \(Int(total) / 60) min \(Int(total) % 60) s. Voice: macOS \(voice).\n"
try script.write(to: outDir.appendingPathComponent("script.md"), atomically: true, encoding: .utf8)
print(String(format: "Narration: %d captions, %.0f seconds", audio.count, total))

// Video track (silent), every frame drawn so the animations move
let videoURL = buildDir.appendingPathComponent("video.mov")
try? FileManager.default.removeItem(at: videoURL)
let writer = try AVAssetWriter(outputURL: videoURL, fileType: .mov)
let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
    AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: W, AVVideoHeightKey: H,
    AVVideoCompressionPropertiesKey: [AVVideoAverageBitRateKey: 1_800_000, AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel,
                                      AVVideoMaxKeyFrameIntervalKey: 300, AVVideoMaxKeyFrameIntervalDurationKey: 10],
])
input.expectsMediaDataInRealTime = false
let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
    kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferWidthKey as String: W, kCVPixelBufferHeightKey as String: H,
])
writer.add(input)
writer.startWriting()
writer.startSession(atSourceTime: .zero)

let frames = Int(total * Double(FPS))
let full = CGRect(x: 0, y: 0, width: W, height: H)
var si = 0
var outgoing: (Int, CGImage)? = nil
for n in 0..<frames { autoreleasepool {
    let time = Double(n) / Double(FPS)
    while si + 1 < scenes.count && timings[si + 1].start <= time { si += 1 }
    while !input.isReadyForMoreMediaData { Thread.sleep(forTimeInterval: 0.002) }
    var pb: CVPixelBuffer?
    CVPixelBufferPoolCreatePixelBuffer(nil, adaptor.pixelBufferPool!, &pb)
    CVPixelBufferLockBaseAddress(pb!, [])
    let ctx = newContext(CVPixelBufferGetBaseAddress(pb!), bytesPerRow: CVPixelBufferGetBytesPerRow(pb!))
    ctx.setFillColor(CGColor(gray: 0, alpha: 1))
    ctx.fill(full)
    let into = time - timings[si].start
    if into < 0.6 && si > 0 {
        if outgoing?.0 != si - 1 { outgoing = (si - 1, render(si - 1, timings[si].start - 0.02)) }
        ctx.draw(outgoing!.1, in: full)
    }
    ctx.setAlpha(CGFloat(si == 0 ? seg(time, 0, 0.6) : seg(into, 0, 0.6)))
    ctx.draw(render(si, time), in: full)
    ctx.setAlpha(1)
    let fadeOut = (time - (total - 0.7)) / 0.7
    if fadeOut > 0 {
        ctx.setFillColor(CGColor(gray: 0, alpha: CGFloat(min(1, fadeOut))))
        ctx.fill(full)
    }
    CVPixelBufferUnlockBaseAddress(pb!, [])
    adaptor.append(pb!, withPresentationTime: CMTime(value: CMTimeValue(n), timescale: FPS))
    if n % (Int(FPS) * 30) == 0 { print("  \(n / Int(FPS)) s of \(Int(total)) s"); fflush(stdout) }
} }
input.markAsFinished()
let done = DispatchSemaphore(value: 0)
writer.finishWriting { done.signal() }
done.wait()
precondition(writer.status == .completed, "video writing failed: \(String(describing: writer.error))")

// Narration: one AAC track, then joined with the video without re-encoding either
func export(_ asset: AVAsset, _ preset: String, _ url: URL, _ type: AVFileType) {
    try? FileManager.default.removeItem(at: url)
    let ex = AVAssetExportSession(asset: asset, presetName: preset)!
    ex.outputURL = url
    ex.outputFileType = type
    ex.shouldOptimizeForNetworkUse = true
    ex.exportAsynchronously { done.signal() }
    done.wait()
    precondition(ex.status == .completed, "export failed: \(String(describing: ex.error))")
}

let narration = AVMutableComposition()
let nTrack = narration.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid)!
var cursorTime = CMTime.zero
for (url, start) in audio {
    let a = AVURLAsset(url: url)
    let at = CMTime(seconds: start, preferredTimescale: 44100)
    if at > cursorTime { nTrack.insertEmptyTimeRange(CMTimeRange(start: cursorTime, end: at)) }
    try nTrack.insertTimeRange(CMTimeRange(start: .zero, duration: a.duration), of: a.tracks(withMediaType: .audio)[0], at: at)
    cursorTime = at + a.duration
}
let narrationURL = buildDir.appendingPathComponent("narration.m4a")
export(narration, AVAssetExportPresetAppleM4A, narrationURL, .m4a)

let comp = AVMutableComposition()
let vAsset = AVURLAsset(url: videoURL)
let vTrack = comp.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid)!
try vTrack.insertTimeRange(CMTimeRange(start: .zero, duration: vAsset.duration), of: vAsset.tracks(withMediaType: .video)[0], at: .zero)
let nAsset = AVURLAsset(url: narrationURL)
let aTrack = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid)!
try aTrack.insertTimeRange(CMTimeRange(start: .zero, duration: min(nAsset.duration, vAsset.duration)), of: nAsset.tracks(withMediaType: .audio)[0], at: .zero)
let outURL = outDir.appendingPathComponent("rulekeeper-explainer.mp4")
export(comp, AVAssetExportPresetPassthrough, outURL, .mp4)
print("Wrote \(outURL.path)")
