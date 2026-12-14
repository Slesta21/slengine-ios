import CoreGraphics
import UIKit

/// Renders a crisp visual vision-debug overlay onto a tested Brawl Stars screenshot,
/// drawing the detected `gameRect`, exact Map-OCR header box, and matched pick/ban status
/// so recognition accuracy can be inspected in seconds.
enum VisionDebugRenderer {
    static func render(
        source: CGImage,
        analysis: FrameAnalysisResult,
        mapResult: MapRecognitionResult?
    ) -> UIImage {
        let srcW = CGFloat(source.width)
        let srcH = CGFloat(source.height)
        let maxSide: CGFloat = 1280
        let scale = min(1.0, maxSide / max(srcW, srcH))
        let outSize = CGSize(width: max(1, (srcW * scale).rounded()), height: max(1, (srcH * scale).rounded()))

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        let renderer = UIGraphicsImageRenderer(size: outSize, format: format)

        return renderer.image { ctx in
            let cg = ctx.cgContext
            UIImage(cgImage: source).draw(in: CGRect(origin: .zero, size: outSize))

            // Subtle dark vignette at top for readable telemetry bar
            UIColor.black.withAlphaComponent(0.72).setFill()
            cg.fill(CGRect(x: 0, y: 0, width: outSize.width, height: 34))

            let mapLabel = mapResult.map { "\($0.map.name) (\(Int(($0.confidence * 100).rounded()))%)" } ?? "Map nicht erkannt"
            let headerTxt = "DIAGNOSE · \(analysis.diagnosticSummary) · OCR: \(mapLabel)"
            (headerTxt as NSString).draw(
                in: CGRect(x: 10, y: 8, width: outSize.width - 20, height: 20),
                withAttributes: [
                    .font: UIFont.monospacedSystemFont(ofSize: 12, weight: .bold),
                    .foregroundColor: UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0)
                ]
            )

            // 1) Draw exact Map-OCR Header Crop in Yellow
            if let mapNorm = analysis.mapHeaderNormalizedRect {
                let mapRect = CGRect(
                    x: mapNorm.origin.x * outSize.width,
                    y: mapNorm.origin.y * outSize.height,
                    width: mapNorm.size.width * outSize.width,
                    height: mapNorm.size.height * outSize.height
                )
                UIColor(red: 1.0, green: 0.788, blue: 0.302, alpha: 1.0).setStroke()
                let path = UIBezierPath(rect: mapRect)
                path.lineWidth = 2.5
                path.stroke()

                let tagRect = CGRect(x: mapRect.minX, y: mapRect.maxY + 2, width: max(180, mapRect.width), height: 18)
                UIColor.black.withAlphaComponent(0.82).setFill()
                UIBezierPath(roundedRect: tagRect, cornerRadius: 4).fill()
                ("OCR: \(mapLabel)" as NSString).draw(
                    in: tagRect.insetBy(dx: 5, dy: 2),
                    withAttributes: [
                        .font: UIFont.monospacedSystemFont(ofSize: 10.5, weight: .bold),
                        .foregroundColor: UIColor(red: 1.0, green: 0.788, blue: 0.302, alpha: 1.0)
                    ]
                )
            }

            // 2) Draw matched Picks & Bans telemetry strip along the bottom
            let stripH: CGFloat = 58
            let stripRect = CGRect(x: 0, y: outSize.height - stripH, width: outSize.width, height: stripH)
            UIColor.black.withAlphaComponent(0.84).setFill()
            cg.fill(stripRect)

            let pickParts = analysis.picks.enumerated().map { idx, p -> String in
                let team = idx < 3 ? "B\(idx + 1)" : "R\(idx - 2)"
                if let k = p.matchedKey {
                    let pct = Int((p.matchScore * 100).rounded())
                    let st = p.isLocked ? " fest" : " ~"
                    return "\(team):\(BrawlerCatalog.displayName(for: k))(\(pct)%\(st))"
                }
                return "\(team):–"
            }
            let banParts = analysis.bans.enumerated().map { idx, b -> String in
                if let k = b.matchedKey {
                    return "Ban\(idx + 1):\(BrawlerCatalog.displayName(for: k))(\(Int((b.matchScore * 100).rounded()))%)"
                }
                return "Ban\(idx + 1):–"
            }

            (pickParts.joined(separator: "  ") as NSString).draw(
                in: CGRect(x: 10, y: stripRect.minY + 8, width: outSize.width - 20, height: 18),
                withAttributes: [
                    .font: UIFont.monospacedSystemFont(ofSize: 11.5, weight: .bold),
                    .foregroundColor: UIColor(red: 0.357, green: 0.616, blue: 1.0, alpha: 1.0)
                ]
            )
            (banParts.joined(separator: "  ") as NSString).draw(
                in: CGRect(x: 10, y: stripRect.minY + 32, width: outSize.width - 20, height: 18),
                withAttributes: [
                    .font: UIFont.monospacedSystemFont(ofSize: 11, weight: .semibold),
                    .foregroundColor: UIColor(red: 1.0, green: 0.420, blue: 0.506, alpha: 1.0)
                ]
            )
        }
    }
}
