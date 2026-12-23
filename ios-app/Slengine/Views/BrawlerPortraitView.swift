import SwiftUI

struct BrawlerPortraitView: View {
    let brawlerKey: String
    var size: CGFloat = 52
    var cornerRadius: CGFloat = 12
    var borderColor: Color = SlesdraftsTheme.hairlineStrong
    var fallbackBackground: Color = SlesdraftsTheme.surfaceElevated
    var borderWidth: CGFloat = 1

    @ObservedObject private var cache = BrawlerPortraitCache.shared

    var body: some View {
        let name = BrawlerCatalog.displayName(for: brawlerKey)
        let cached = cache.cachedImage(for: brawlerKey)

        ZStack {
            fallbackBackground

            if let uiImage = cached {
                Image(uiImage: uiImage)
                    .resizable()
                    .scaledToFill()
            } else {
                Text(String(name.prefix(2)).uppercased())
                    .font(.sles(size * 0.34, .bold))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(borderColor, lineWidth: borderWidth)
        )
        .onAppear {
            if cached == nil {
                BrawlerPortraitCache.shared.prefetch(keys: [brawlerKey])
            }
        }
        .onChange(of: brawlerKey) { _, newKey in
            if BrawlerPortraitCache.shared.cachedImage(for: newKey) == nil {
                BrawlerPortraitCache.shared.prefetch(keys: [newKey])
            }
        }
    }
}

/// Official Brawl Stars map thumbnail view (`.lvk2-map` style from Slesdrafts).
struct MapThumbnailView: View {
    let mapKey: String
    let modeHex: UInt32
    var width: CGFloat = 38
    var height: CGFloat = 50

    @ObservedObject private var cache = BrawlerPortraitCache.shared

    var body: some View {
        let accent = Color(hex: modeHex)
        let cached = cache.cachedMapImage(for: mapKey)

        ZStack {
            SlesdraftsTheme.surfaceElevated

            if let uiImage = cached {
                Image(uiImage: uiImage)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "map.fill")
                    .font(.sles(width * 0.42, .semibold))
                    .foregroundStyle(accent.opacity(0.75))
            }
        }
        .frame(width: width, height: height)
        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1)
        )
        .onAppear {
            if cached == nil {
                BrawlerPortraitCache.shared.prefetchMap(key: mapKey)
            }
        }
        .onChange(of: mapKey) { _, newKey in
            if BrawlerPortraitCache.shared.cachedMapImage(for: newKey) == nil {
                BrawlerPortraitCache.shared.prefetchMap(key: newKey)
            }
        }
    }
}
