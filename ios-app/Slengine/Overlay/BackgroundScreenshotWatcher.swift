import CoreGraphics
import Foundation
import Photos
import UIKit

/// Watches the iOS Photos library for newly captured screenshots while the user is
/// streaming Brawl Stars directly via Discord on the iPad (where Apple's ReplayKit
/// cannot be shared between Discord and Slengine at the same time).
///
/// Because `FloatingPiPController` keeps the app active in the background via PiP + audio session,
/// taking a screenshot (e.g. AssistiveTouch 1-Tap, Apple Pencil corner swipe, or Power+VolUp)
/// triggers automatic background recognition and updates the floating PiP HUD over Brawl Stars
/// without leaving the game or interrupting the Discord stream.
@MainActor
final class BackgroundScreenshotWatcher: NSObject, ObservableObject {
    @Published private(set) var isActive: Bool = false
    @Published private(set) var authStatus: PHAuthorizationStatus = PHPhotoLibrary.authorizationStatus(for: .readWrite)
    @Published private(set) var lastDetectedTime: Date?

    private var onScreenshot: ((CGImage) -> Void)?
    private var watchStartDate: Date = Date()
    private var lastProcessedAssetID: String?
    private var fallbackTimer: Timer?
    private var isFetchingImage: Bool = false

    func start(onScreenshot: @escaping (CGImage) -> Void) {
        self.onScreenshot = onScreenshot

        let current = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        authStatus = current

        if current == .authorized || current == .limited {
            activateObserver()
        } else if current == .notDetermined {
            PHPhotoLibrary.requestAuthorization(for: .readWrite) { [weak self] newStatus in
                Task { @MainActor in
                    guard let self else { return }
                    self.authStatus = newStatus
                    if newStatus == .authorized || newStatus == .limited {
                        self.activateObserver()
                    }
                }
            }
        }
    }

    func stop() {
        if isActive {
            PHPhotoLibrary.shared().unregisterChangeObserver(self)
        }
        fallbackTimer?.invalidate()
        fallbackTimer = nil
        isActive = false
        onScreenshot = nil
    }

    private func activateObserver() {
        watchStartDate = Date()
        lastProcessedAssetID = fetchLatestScreenshotAsset()?.localIdentifier

        if !isActive {
            PHPhotoLibrary.shared().register(self)
            isActive = true
        }

        // Lightweight fallback poll every 1.2 s while PiP keeps the app alive in background
        fallbackTimer?.invalidate()
        fallbackTimer = Timer.scheduledTimer(withTimeInterval: 1.2, repeats: true) { [weak self] _ in
            Task { @MainActor in
                self?.checkForNewScreenshot()
            }
        }
    }

    private func fetchLatestScreenshotAsset() -> PHAsset? {
        let options = PHFetchOptions()
        options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        options.fetchLimit = 1
        options.predicate = NSPredicate(
            format: "mediaType == %d AND ((mediaSubtype & %d) != 0)",
            PHAssetMediaType.image.rawValue,
            PHAssetMediaSubtype.photoScreenshot.rawValue
        )
        return PHAsset.fetchAssets(with: options).firstObject
    }

    private func checkForNewScreenshot() {
        guard isActive, !isFetchingImage else { return }
        guard let asset = fetchLatestScreenshotAsset() else { return }
        guard asset.localIdentifier != lastProcessedAssetID else { return }

        // Only process screenshots created after watcher started (with 3 s grace margin)
        if let created = asset.creationDate, created < watchStartDate.addingTimeInterval(-3.0) {
            lastProcessedAssetID = asset.localIdentifier
            return
        }

        lastProcessedAssetID = asset.localIdentifier
        isFetchingImage = true

        let reqOptions = PHImageRequestOptions()
        reqOptions.deliveryMode = .highQualityFormat
        reqOptions.resizeMode = .fast
        reqOptions.isNetworkAccessAllowed = false
        reqOptions.isSynchronous = false

        let targetSize = CGSize(width: 1400, height: 1050)
        PHImageManager.default().requestImage(
            for: asset,
            targetSize: targetSize,
            contentMode: .aspectFit,
            options: reqOptions
        ) { [weak self] image, info in
            let isDegraded = (info?[PHImageResultIsDegradedKey] as? Bool) ?? false
            if isDegraded { return }

            Task { @MainActor in
                guard let self else { return }
                self.isFetchingImage = false
                guard let uiImage = image, let cg = Self.uprightCGImage(from: uiImage) else { return }
                self.lastDetectedTime = Date()
                self.onScreenshot?(cg)
            }
        }
    }

    private static func uprightCGImage(from image: UIImage) -> CGImage? {
        if image.imageOrientation == .up, let cg = image.cgImage {
            return cg
        }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        let renderer = UIGraphicsImageRenderer(size: image.size, format: format)
        let rendered = renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: image.size))
        }
        return rendered.cgImage
    }
}

extension BackgroundScreenshotWatcher: PHPhotoLibraryChangeObserver {
    nonisolated func photoLibraryDidChange(_ changeInstance: PHChange) {
        Task { @MainActor in
            self.checkForNewScreenshot()
        }
    }
}
