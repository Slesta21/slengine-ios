import CoreGraphics
import CoreImage
import CoreMedia
import CoreVideo
import Foundation
import ImageIO
import ReplayKit
import UniformTypeIdentifiers

/// Reusable RGBA8 top-to-bottom pixel buffer (identical byte layout to HTML5 Canvas ImageData).
final class RGBAFrameBuffer {
    var pixels: [UInt8] = []
    var width: Int = 0
    var height: Int = 0

    func ensureCapacity(width: Int, height: Int) {
        let required = width * height * 4
        if pixels.count != required {
            pixels = [UInt8](repeating: 0, count: required)
        }
        self.width = width
        self.height = height
    }

    /// Zero-allocation in-place pixel copy into this reusable buffer (eliminates ~9 MB/s heap churn in Broadcast Extension).
    func copy(from source: RGBAFrameBuffer) {
        ensureCapacity(width: source.width, height: source.height)
        let count = pixels.count
        guard count > 0, source.pixels.count == count else { return }
        source.pixels.withUnsafeBufferPointer { src in
            guard let srcPtr = src.baseAddress else { return }
            pixels.withUnsafeMutableBufferPointer { dst in
                guard let dstPtr = dst.baseAddress else { return }
                memcpy(dstPtr, srcPtr, count)
            }
        }
    }

    /// Crops an exact top-left normalized rect (`0...1`) directly out of the in-memory RGBA8 buffer
    /// into a `CGImage` (used for instant Frame-1 Map-OCR on embedded Discord streams at any position/orientation).
    func cropCGImage(normalizedTopLeftRect: CGRect) -> CGImage? {
        guard width > 8, height > 8, pixels.count >= width * height * 4 else { return nil }
        let x0 = max(0, min(width - 2, Int((normalizedTopLeftRect.origin.x * CGFloat(width)).rounded(.down))))
        let y0 = max(0, min(height - 2, Int((normalizedTopLeftRect.origin.y * CGFloat(height)).rounded(.down))))
        let cw = max(8, min(width - x0, Int((normalizedTopLeftRect.size.width * CGFloat(width)).rounded(.up))))
        let ch = max(8, min(height - y0, Int((normalizedTopLeftRect.size.height * CGFloat(height)).rounded(.up))))

        var cropped = [UInt8](repeating: 0, count: cw * ch * 4)
        let rowBytes = cw * 4
        pixels.withUnsafeBufferPointer { srcBuf in
            guard let srcBase = srcBuf.baseAddress else { return }
            cropped.withUnsafeMutableBufferPointer { dstBuf in
                guard let dstBase = dstBuf.baseAddress else { return }
                for row in 0..<ch {
                    let srcOff = ((y0 + row) * width + x0) * 4
                    memcpy(dstBase.advanced(by: row * rowBytes), srcBase.advanced(by: srcOff), rowBytes)
                }
            }
        }

        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue
        guard let provider = CGDataProvider(data: Data(cropped) as CFData) else { return nil }
        return CGImage(
            width: cw,
            height: ch,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: rowBytes,
            space: colorSpace,
            bitmapInfo: CGBitmapInfo(rawValue: bitmapInfo),
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }
}

/// Memory-safe pixel extractor designed for iOS Broadcast Upload Extensions (50 MB RAM limit).
/// Reuses a single CIContext and a single RGBAFrameBuffer across frames.
/// Explicitly converts Display P3 buffers into standard sRGB so RGB thresholds match `live-kern.js` & `sle-ref.json`.
final class PixelBufferExtractor {
    private let ciContext: CIContext
    private let sRGBColorSpace: CGColorSpace
    private let reusableJPEGData: NSMutableData = NSMutableData(capacity: 65_536) ?? NSMutableData()
    let frameBuffer = RGBAFrameBuffer()

    init() {
        let sRGB = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        self.sRGBColorSpace = sRGB
        self.ciContext = CIContext(options: [
            .cacheIntermediates: false,
            .useSoftwareRenderer: false,
            .highQualityDownsample: false,
            .workingColorSpace: sRGB,
            .outputColorSpace: sRGB
        ])
    }

    /// Converts a ReplayKit CMSampleBuffer into an upright landscape RGBA8 buffer (max width `maxWidth`)
    /// and returns an oriented full-res CIImage reference for sharp map-header OCR cropping.
    /// Handles iPad/iPhone ReplayKit quirk where an already-landscape buffer may carry a `.left`/`.right` tag.
    func extractRGBA(
        from sampleBuffer: CMSampleBuffer,
        maxWidth: Int = 960
    ) -> (buffer: RGBAFrameBuffer, orientedImage: CIImage)? {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
            return nil
        }

        let rawW = CVPixelBufferGetWidth(pixelBuffer)
        let rawH = CVPixelBufferGetHeight(pixelBuffer)
        guard rawW > 64, rawH > 64 else { return nil }

        let orientation = cgOrientation(from: sampleBuffer)
        var ciImage = CIImage(cvPixelBuffer: pixelBuffer)

        // ReplayKit orientation handling:
        // Only apply 90-degree rotation if the raw buffer is portrait and rotating yields landscape,
        // or apply 180-degree flip (.down) if upside down. Never rotate an already-landscape iPad frame into portrait!
        if rawW > rawH {
            if orientation == .down || orientation == .downMirrored {
                ciImage = ciImage.oriented(orientation)
            }
        } else {
            if orientation != .up {
                ciImage = ciImage.oriented(orientation)
            }
        }

        // Normalize origin to (0, 0)
        if ciImage.extent.origin.x != 0 || ciImage.extent.origin.y != 0 {
            ciImage = ciImage.transformed(
                by: CGAffineTransform(translationX: -ciImage.extent.origin.x, y: -ciImage.extent.origin.y)
            )
        }

        let srcW = ciImage.extent.width
        let srcH = ciImage.extent.height
        guard srcW > 64, srcH > 64 else { return nil }

        let maxDim = max(srcW, srcH)
        let scale = min(1.0, CGFloat(maxWidth) / maxDim)
        let targetW = max(1, Int((srcW * scale).rounded()))
        let targetH = max(1, Int((srcH * scale).rounded()))

        let scaled: CIImage
        if scale < 0.999 {
            scaled = ciImage.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        } else {
            scaled = ciImage
        }

        let renderRect = CGRect(x: 0, y: 0, width: targetW, height: targetH)
        guard let cgImage = ciContext.createCGImage(scaled, from: renderRect) else {
            return nil
        }

        guard renderCGImageToBuffer(cgImage, targetWidth: targetW, targetHeight: targetH) else {
            return nil
        }
        return (frameBuffer, ciImage)
    }

    /// Encodes a lightweight upright JPEG frame (~50–80 KB) using the reused `CIContext`
    /// for the optional local Wi-Fi Stream Relay (Discord on PC while Slengine runs live).
    func encodeRelayJPEG(
        from sampleBuffer: CMSampleBuffer,
        maxWidth: Int = 960,
        quality: CGFloat = 0.60
    ) -> Data? {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
            return nil
        }

        let rawW = CVPixelBufferGetWidth(pixelBuffer)
        let rawH = CVPixelBufferGetHeight(pixelBuffer)
        guard rawW > 64, rawH > 64 else { return nil }

        let orientation = cgOrientation(from: sampleBuffer)
        var ciImage = CIImage(cvPixelBuffer: pixelBuffer)

        if rawW > rawH {
            if orientation == .down || orientation == .downMirrored {
                ciImage = ciImage.oriented(orientation)
            }
        } else {
            if orientation != .up {
                ciImage = ciImage.oriented(orientation)
            }
        }

        if ciImage.extent.origin.x != 0 || ciImage.extent.origin.y != 0 {
            ciImage = ciImage.transformed(
                by: CGAffineTransform(translationX: -ciImage.extent.origin.x, y: -ciImage.extent.origin.y)
            )
        }

        let srcW = ciImage.extent.width
        let srcH = ciImage.extent.height
        guard srcW > 64, srcH > 64 else { return nil }

        let maxDim = max(srcW, srcH)
        let scale = min(1.0, CGFloat(maxWidth) / maxDim)
        let targetW = max(1, Int((srcW * scale).rounded()))
        let targetH = max(1, Int((srcH * scale).rounded()))
        let scaled = scale < 0.999
            ? ciImage.samplingLinear().transformed(by: CGAffineTransform(scaleX: scale, y: scale))
            : ciImage

        let renderRect = CGRect(x: 0, y: 0, width: targetW, height: targetH)
        // Direct GPU JPEG encode via CIContext (zero intermediate 2 MB CGImage allocation inside 50 MB Broadcast Extension!)
        let croppedScaled = scaled.cropped(to: renderRect)
        let jpegOpts: [CIImageRepresentationOption: Any] = [
            CIImageRepresentationOption(rawValue: kCGImageDestinationLossyCompressionQuality as String): quality
        ]
        if let directJPEG = ciContext.jpegRepresentation(of: croppedScaled, colorSpace: sRGBColorSpace, options: jpegOpts) {
            return directJPEG
        }

        guard let cgImage = ciContext.createCGImage(croppedScaled, from: renderRect) else {
            return nil
        }
        let mutableData = reusableJPEGData
        mutableData.length = 0
        guard let dest = CGImageDestinationCreateWithData(
            mutableData as CFMutableData,
            UTType.jpeg.identifier as CFString,
            1,
            nil
        ) else {
            return nil
        }
        let props: [CFString: Any] = [
            kCGImageDestinationLossyCompressionQuality: quality
        ]
        CGImageDestinationAddImage(dest, cgImage, props as CFDictionary)
        guard CGImageDestinationFinalize(dest) else { return nil }
        return Data(bytes: mutableData.bytes, count: mutableData.length)
    }

    /// Extracts an RGBA8 buffer from a CGImage (used for PhotosPicker screenshot testing in the main app).
    func extractRGBA(from cgImage: CGImage, maxWidth: Int = 1200) -> (buffer: RGBAFrameBuffer, fullImage: CGImage)? {
        let srcW = cgImage.width
        let srcH = cgImage.height
        guard srcW > 64, srcH > 64 else { return nil }

        let targetW = min(maxWidth, srcW)
        let targetH = max(1, Int((Double(srcH) * Double(targetW) / Double(srcW)).rounded()))

        guard renderCGImageToBuffer(cgImage, targetWidth: targetW, targetHeight: targetH) else {
            return nil
        }
        return (frameBuffer, cgImage)
    }

    /// Creates a small, full-resolution CGImage crop for the map header ROI (top-left normalized rect 0...1).
    func cropMapHeader(from orientedImage: CIImage, normalizedTopLeftRect: CGRect) -> CGImage? {
        let ext = orientedImage.extent
        let x = ext.origin.x + normalizedTopLeftRect.origin.x * ext.width
        let w = normalizedTopLeftRect.size.width * ext.width
        let h = normalizedTopLeftRect.size.height * ext.height
        let yBottom = ext.origin.y + (1.0 - normalizedTopLeftRect.origin.y - normalizedTopLeftRect.size.height) * ext.height
        let cropRect = CGRect(x: x, y: yBottom, width: w, height: h)
            .intersection(ext)
            .integral
        guard cropRect.width >= 16, cropRect.height >= 8 else { return nil }
        return ciContext.createCGImage(orientedImage, from: cropRect)
    }

    /// Creates a full-resolution CGImage crop from a CGImage using top-left normalized rect (0...1).
    func cropMapHeader(from cgImage: CGImage, normalizedTopLeftRect: CGRect) -> CGImage? {
        let w = CGFloat(cgImage.width)
        let h = CGFloat(cgImage.height)
        let cropRect = CGRect(
            x: normalizedTopLeftRect.origin.x * w,
            y: normalizedTopLeftRect.origin.y * h,
            width: normalizedTopLeftRect.size.width * w,
            height: normalizedTopLeftRect.size.height * h
        )
        .intersection(CGRect(x: 0, y: 0, width: w, height: h))
        .integral
        guard cropRect.width >= 16, cropRect.height >= 8 else { return nil }
        return cgImage.cropping(to: cropRect)
    }

    private func renderCGImageToBuffer(_ cgImage: CGImage, targetWidth: Int, targetHeight: Int) -> Bool {
        frameBuffer.ensureCapacity(width: targetWidth, height: targetHeight)
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        return frameBuffer.pixels.withUnsafeMutableBytes { rawPtr -> Bool in
            guard let baseAddress = rawPtr.baseAddress else { return false }
            guard let ctx = CGContext(
                data: baseAddress,
                width: targetWidth,
                height: targetHeight,
                bitsPerComponent: 8,
                bytesPerRow: targetWidth * 4,
                space: sRGBColorSpace,
                bitmapInfo: bitmapInfo
            ) else {
                return false
            }
            ctx.interpolationQuality = .medium
            ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: targetWidth, height: targetHeight))
            return true
        }
    }

    private func cgOrientation(from sampleBuffer: CMSampleBuffer) -> CGImagePropertyOrientation {
        guard let attachment = CMGetAttachment(
            sampleBuffer,
            key: RPVideoSampleOrientationKey as CFString,
            attachmentModeOut: nil
        ) as? NSNumber else {
            return .up
        }
        return CGImagePropertyOrientation(rawValue: attachment.uint32Value) ?? .up
    }
}
