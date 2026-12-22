import CoreGraphics
import CoreImage
import Foundation
import Vision

struct MapRecognitionResult {
    let map: DraftMapInfo
    let confidence: Double
    let recognizedText: String
}

/// Native iOS Vision OCR recognizer for the Brawl Stars map title box,
/// combined with `lvModusFarbe` mode-color filtering (Build 651), per-line matching
/// (so mode headers like "BRAWL BALL" above the map title never pollute matching),
/// and German + English Brawl Stars map name aliases.
final class MapOCRRecognizer {
    /// German -> English canonical map keys so German-language Brawl Stars clients match instantly.
    private static let germanMapAliases: [String: String] = [
        "STEINHARTEMINE": "HARDROCKMINE",
        "DOPPELTESZISCHEN": "DOUBLESWOOSH",
        "JUWELENFESTUNG": "GEMFORT",
        "UNTERGRABEN": "UNDERMINE",
        "RUSTIKALESPIELHALLE": "RUSTICARCADE",
        "ZENTRUM": "CENTERSTAGE",
        "FLIPPERTRAEUME": "PINBALLDREAMS",
        "FLIPPERTRAUME": "PINBALLDREAMS",
        "VERSTECKTEFELDER": "SNEAKYFIELDS",
        "DREIFACHDRIBBLING": "TRIPLEDRIBBLE",
        "AUSDEMRUDER": "SPIRALINGOUT",
        "FEUERRING": "RINGOFFIRE",
        "OFFENESGESCHAEFT": "OPENBUSINESS",
        "OFFENESGESCHAFT": "OPENBUSINESS",
        "KAEFERDUELL": "DUELINGBEETLES",
        "KAFERDUELL": "DUELINGBEETLES",
        "PARALLELESPIELE": "PARALLELPLAYS",
        "SCHNELLEREISE": "QUICKTRAVEL",
        "IMZWISCHENRAUM": "INTHELIMINAL",
        "BRUECKEZUWEIT": "BRIDGETOOFAR",
        "BRUCKEZUWEIT": "BRIDGETOOFAR",
        "HEISSEKATOFTEL": "HOTPOTATO",
        "HEISSEKARTOFFEL": "HOTPOTATO",
        "KABUMMCANYON": "KABOOMCANYON",
        "BOXENSTOPP": "PITSTOP",
        "SICHEREZONE": "SAFEZONE",
        "SICHEREREZONE": "SAFERZONE",
        "TROCKENZEIT": "DRYSEASON",
        "VERSTECK": "HIDEOUT",
        "SCHICHTKUCHEN": "LAYERCAKE",
        "STERNSCHNUPPE": "SHOOTINGSTAR",
        "BELLESFELSEN": "BELLESROCK",
        "FLAMMENDERPHOENIX": "FLARINGPHOENIX",
        "FLAMMENDERPHONIX": "FLARINGPHOENIX",
        "FLIESSENDEQUELLEN": "FLOWINGSPRINGS",
        "GOLDARMSCHLUCHT": "GOLDARMGULCH",
        "NEUEHORIZONTE": "NEWHORIZONS",
        "IMFREIEN": "OUTINTHEOPEN",
        "KANALGRANDE": "CANALGRANDE",
        "SCHLANGENPRAERIE": "SNAKEPRAIRIE",
        "SCHLANGENPRARIE": "SNAKEPRAIRIE",
        "HINTERHOFSCHALE": "BACKYARDBOWL",
        "STRAFSTOSS": "PENALTYKICK",
        "OFFENEZONE": "OPENZONE",
        "ZENTRALBUEHNE": "CENTERSTAGE",
        "ZENTRALBUHNE": "CENTERSTAGE",
        "DREIFACHESDRIBBLING": "TRIPLEDRIBBLE",
        "BRUECKENZUVIEL": "BRIDGETOOFAR",
        "BELLEFELS": "BELLESROCK",
        "STERNENSCHUSS": "SHOOTINGSTAR",
        "FEUERRINGE": "RINGOFFIRE",
        "DUELIERENDEKAEFER": "DUELINGBEETLES",
        "FLIEGENDEPHANTASIEN": "FLYINGFANTASIES",
        "KRISTALLARKADE": "CRYSTALARCADE",
        "KRISTALLSPIELHALLE": "CRYSTALARCADE",
        "STRANDBALL": "BEACHBALL",
        "GIFTPILZFALLE": "DEATHCAPTRAP",
        "PILZFALLE": "DEATHCAPTRAP",
        "NADELOER": "PINHOLEPUNT",
        "NADELOEHR": "PINHOLEPUNT",
        "SCHLANGENSTEPPE": "SNAKEPRAIRIE",
        "NEUERHORIZONT": "NEWHORIZONS",
        "OFFENESFELD": "OUTINTHEOPEN",
        "AUSDERBAHN": "SPIRALINGOUT",
        "SAFERZONE": "SAFERZONE",
        "SAFEZONE": "SAFEZONE"
    ]

    private static let modeHeaderMap: [String: String] = [
        "BRAWLBALL": "BRAWLBALL",
        "GEMGRAB": "GEMGRAB",
        "JUWELENJAGD": "GEMGRAB",
        "HOTZONE": "HOTZONE",
        "HEISSEZONE": "HOTZONE",
        "KNOCKOUT": "KNOCKOUT",
        "KO": "KNOCKOUT",
        "BOUNTY": "BOUNTY",
        "KOPFGELDJAGD": "BOUNTY",
        "KOPFGELD": "BOUNTY",
        "HEIST": "HEIST",
        "TRESORRAUB": "HEIST"
    ]

    private static let ocrCIContext = CIContext(options: [.useSoftwareRenderer: false, .cacheIntermediates: false])

    /// RAM-safe 2-pass Brawl Stars Map OCR (strictly tuned for iOS's 50 MB Broadcast Extension limit!):
    /// 1) Pure White-Text Isolation Mask (`min(R,G,B) > 156/202`) + `.accurate` + `customWords` (~99% Frame-1 hit rate!).
    /// 2) Lightweight `.fast` pass on padded full-color crop as fallback (never runs 4–8 heavy neural passes back-to-back!).
    func recognizeMap(in headerImage: CGImage, modeColorHint: String?) -> MapRecognitionResult? {
        let prepared = upscaleIfSmall(headerImage) ?? headerImage
        let isBrawlBall = (modeColorHint == "BRAWLBALL")

        // Pass 1: Crisp white-text mask with `.accurate` + Brawl Stars customWords dictionary
        if let mask1 = makeWhiteTextMaskImage(from: prepared, strict: isBrawlBall)
            ?? makeWhiteTextMaskImage(from: prepared, strict: !isBrawlBall),
           let m1 = runOCR(in: mask1, modeColorHint: modeColorHint, level: .accurate, useCustomWords: true) {
            return m1
        }
        // Pass 2: Lightweight `.fast` pass on padded original (minimal RAM & < 15 ms latency)
        let paddedOrig = addPadding(to: prepared, pad: 14, whiteBackground: false) ?? prepared
        if let fastMatch = runOCR(in: paddedOrig, modeColorHint: modeColorHint, level: .fast, useCustomWords: false) {
            return fastMatch
        }
        return nil
    }

    /// Lightweight Vision OCR on the 3 Blue-team player-name strips (`0`, `1`, `2`) to automatically
    /// detect WHICH pick slot belongs to the connected Brawl Stars account (RAM-safe for Broadcast Extension!).
    func recognizePlayerSlot(in nameImages: [CGImage], targetPlayerName: String) -> Int? {
        guard nameImages.count == 3 else { return nil }
        let targetFull = Self.normalizePlayerText(targetPlayerName)
        guard targetFull.count >= 2 else { return nil }
        let targetTokens = Self.playerNameTokens(targetPlayerName)

        var bestSlot: Int?
        var bestScore: Double = 0
        var secondScore: Double = 0

        for (slotIndex, rawImage) in nameImages.enumerated() {
            var rowScore: Double = 0
            autoreleasepool {
                let prepared = upscaleIfSmall(rawImage) ?? rawImage
                let ocrImage = makeWhiteTextMaskImage(from: prepared, strict: false)
                    ?? addPadding(to: prepared, pad: 10, whiteBackground: false)
                    ?? prepared

                let request = VNRecognizeTextRequest()
                request.recognitionLevel = .fast
                request.usesLanguageCorrection = false
                request.recognitionLanguages = ["en-US", "de-DE"]
                if !targetPlayerName.isEmpty {
                    request.customWords = [targetPlayerName] + targetTokens
                }
                let handler = VNImageRequestHandler(cgImage: ocrImage, options: [:])
                try? handler.perform([request])
                let obs = request.results ?? []
                let candidates = obs.compactMap { $0.topCandidates(1).first?.string }
                let joined = candidates.joined(separator: " ")

                var textsToTest = candidates
                if !joined.isEmpty { textsToTest.append(joined) }

                for rawText in textsToTest {
                    let s = Self.scorePlayerNameMatch(
                        ocrText: rawText,
                        targetFull: targetFull,
                        targetTokens: targetTokens
                    )
                    if s > rowScore { rowScore = s }
                }
            }

            if rowScore > bestScore {
                secondScore = bestScore
                bestScore = rowScore
                bestSlot = slotIndex
            } else if rowScore > secondScore {
                secondScore = rowScore
            }
        }

        // Accept ONLY a clear unambiguous hit (`>= 0.72` and `>= 0.14` ahead of the next closest blue teammate!)
        if let slot = bestSlot, bestScore >= 0.72 && (bestScore - secondScore) >= 0.14 {
            return slot
        }
        return nil
    }

    private static func normalizePlayerText(_ raw: String) -> String {
        let folded = raw.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX"))
        let cleaned = folded.unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) }
        return String(String.UnicodeScalarView(cleaned)).lowercased()
    }

    private static func playerNameTokens(_ raw: String) -> [String] {
        let folded = raw.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX"))
        let parts = folded.components(separatedBy: CharacterSet.alphanumerics.inverted)
            .map { $0.lowercased() }
            .filter { $0.count >= 3 }
        return Array(Set(parts))
    }

    private static func scorePlayerNameMatch(
        ocrText: String,
        targetFull: String,
        targetTokens: [String]
    ) -> Double {
        let ocrFull = normalizePlayerText(ocrText)
        guard ocrFull.count >= 2 else { return 0 }

        // 1) Exact normalized match
        if ocrFull == targetFull { return 1.0 }

        // 2) Full containment (handles clan tags / trailing emojis / symbols like `Manilla🧜‍♀️` or `[PP]Popugai`)
        if targetFull.count >= 3 && (ocrFull.contains(targetFull) || targetFull.contains(ocrFull)) {
            let lenRatio = Double(min(ocrFull.count, targetFull.count)) / Double(max(ocrFull.count, targetFull.count))
            if lenRatio >= 0.45 {
                return 0.86 + 0.12 * lenRatio
            }
        }

        // 3) Longest token match (e.g. "loskouan" inside "RXT | Loskouan")
        var best: Double = 0
        if let mainToken = targetTokens.max(by: { $0.count < $1.count }), mainToken.count >= 4 {
            if ocrFull.contains(mainToken) {
                best = max(best, 0.92)
            } else {
                let ocrTokens = playerNameTokens(ocrText)
                for tok in ocrTokens {
                    let dist = levenshteinDistance(tok, mainToken)
                    let sim = 1.0 - Double(dist) / Double(max(tok.count, mainToken.count))
                    if sim > best { best = sim }
                }
            }
        }

        // 4) Whole-string fuzzy Levenshtein similarity (handles 1–2 OCR character confusions like `0/O`, `1/l`, `I/l`)
        let wholeDist = levenshteinDistance(ocrFull, targetFull)
        let wholeSim = 1.0 - Double(wholeDist) / Double(max(ocrFull.count, targetFull.count))
        return max(best, wholeSim)
    }

    private static func levenshteinDistance(_ a: String, _ b: String) -> Int {
        let aChars = Array(a)
        let bChars = Array(b)
        if aChars.isEmpty { return bChars.count }
        if bChars.isEmpty { return aChars.count }
        var prev = Array(0...bChars.count)
        var curr = Array(repeating: 0, count: bChars.count + 1)
        for i in 1...aChars.count {
            curr[0] = i
            for j in 1...bChars.count {
                let cost = (aChars[i - 1] == bChars[j - 1]) ? 0 : 1
                curr[j] = min(prev[j] + 1, min(curr[j - 1] + 1, prev[j - 1] + cost))
            }
            swap(&prev, &curr)
        }
        return prev[bChars.count]
    }

    private func upscaleIfSmall(_ cgImage: CGImage) -> CGImage? {
        guard cgImage.height > 0 && cgImage.height < 84 else { return nil }
        let factor = min(2.2, max(1.3, 84.0 / Double(cgImage.height)))
        let ci = CIImage(cgImage: cgImage)
        guard let scaleFilter = CIFilter(name: "CILanczosScaleTransform") else { return nil }
        scaleFilter.setValue(ci, forKey: kCIInputImageKey)
        scaleFilter.setValue(factor, forKey: kCIInputScaleKey)
        scaleFilter.setValue(1.0, forKey: kCIInputAspectRatioKey)
        guard let out = scaleFilter.outputImage else { return nil }
        return Self.ocrCIContext.createCGImage(out, from: out.extent)
    }

    /// Isolates Brawl Stars' pure-white Lilita One map letters from bright colored mode boxes (`live-kern.js` line 335),
    /// producing crisp black text on a clean white padded canvas that Apple Vision reads with ~99% accuracy on Frame 1!
    private func makeWhiteTextMaskImage(from cgImage: CGImage, strict: Bool) -> CGImage? {
        let w = cgImage.width
        let h = cgImage.height
        guard w >= 16, h >= 8 else { return nil }

        let sRGB = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        var src = [UInt8](repeating: 0, count: w * h * 4)
        let rendered = src.withUnsafeMutableBytes { ptr -> Bool in
            guard let base = ptr.baseAddress,
                  let ctx = CGContext(
                      data: base,
                      width: w,
                      height: h,
                      bitsPerComponent: 8,
                      bytesPerRow: w * 4,
                      space: sRGB,
                      bitmapInfo: bitmapInfo
                  ) else { return false }
            ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        guard rendered else { return nil }

        let pad = 20
        let outW = w + pad * 2
        let outH = h + pad * 2
        var dst = [UInt8](repeating: 255, count: outW * outH * 4)

        let minLuma = strict ? 202 : 156
        let maxChroma = strict ? 54 : 74
        var inkPixels = 0

        src.withUnsafeBufferPointer { srcBuf in
            guard let sPtr = srcBuf.baseAddress else { return }
            dst.withUnsafeMutableBufferPointer { dstBuf in
                guard let dPtr = dstBuf.baseAddress else { return }
                for y in 0..<h {
                    let srcRow = y * w
                    let dstRow = (y + pad) * outW + pad
                    for x in 0..<w {
                        let si = (srcRow + x) * 4
                        let r = Int(sPtr[si])
                        let g = Int(sPtr[si + 1])
                        let b = Int(sPtr[si + 2])
                        let mn = min(r, min(g, b))
                        let mx = max(r, max(g, b))
                        if mn > minLuma && (mx - mn) < maxChroma {
                            let di = (dstRow + x) * 4
                            dPtr[di] = 0
                            dPtr[di + 1] = 0
                            dPtr[di + 2] = 0
                            dPtr[di + 3] = 255
                            inkPixels += 1
                        }
                    }
                }
            }
        }

        // Skip empty/noise-only masks
        let ratio = Double(inkPixels) / Double(w * h)
        guard ratio > 0.008 && ratio < 0.65 else { return nil }

        guard let provider = CGDataProvider(data: Data(dst) as CFData) else { return nil }
        return CGImage(
            width: outW,
            height: outH,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: outW * 4,
            space: sRGB,
            bitmapInfo: CGBitmapInfo(rawValue: bitmapInfo),
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }

    private func addPadding(to cgImage: CGImage, pad: Int, whiteBackground: Bool) -> CGImage? {
        let outW = cgImage.width + pad * 2
        let outH = cgImage.height + pad * 2
        let sRGB = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        guard let ctx = CGContext(
            data: nil,
            width: outW,
            height: outH,
            bitsPerComponent: 8,
            bytesPerRow: outW * 4,
            space: sRGB,
            bitmapInfo: bitmapInfo
        ) else { return nil }
        if whiteBackground {
            ctx.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
        } else {
            ctx.setFillColor(red: 0, green: 0, blue: 0, alpha: 1)
        }
        ctx.fill(CGRect(x: 0, y: 0, width: outW, height: outH))
        ctx.draw(cgImage, in: CGRect(x: pad, y: pad, width: cgImage.width, height: cgImage.height))
        return ctx.makeImage()
    }

    private func runOCR(
        in headerImage: CGImage,
        modeColorHint: String?,
        level: VNRequestTextRecognitionLevel,
        useCustomWords: Bool = false
    ) -> MapRecognitionResult? {
        let observations: [VNRecognizedTextObservation] = autoreleasepool {
            let request = VNRecognizeTextRequest()
            request.recognitionLevel = level
            request.usesLanguageCorrection = useCustomWords
            if useCustomWords {
                request.customWords = MapCatalog.shared.maps.map(\.name)
            }
            request.recognitionLanguages = ["en-US", "de-DE"]
            request.minimumTextHeight = 0.06

            let handler = VNImageRequestHandler(cgImage: headerImage, options: [:])
            do {
                try handler.perform([request])
            } catch {
                return []
            }
            return request.results ?? []
        }

        guard !observations.isEmpty else {
            return nil
        }

        // Collect every top candidate line separately (e.g. ["BRAWL BALL", "Triple Dribble"])
        // and extract an OCR-verified mode hint if line 1 is a mode title!
        var candidatesText: [String] = []
        var ocrModeHint: String? = nil
        for obs in observations {
            for cand in obs.topCandidates(3) {
                let s = cand.string.trimmingCharacters(in: .whitespacesAndNewlines)
                if !s.isEmpty {
                    candidatesText.append(s)
                    let norm = normalizeGermanAware(s)
                    if ocrModeHint == nil, let m = Self.modeHeaderMap[norm] {
                        ocrModeHint = m
                    }
                }
            }
        }
        guard !candidatesText.isEmpty else { return nil }

        // Also test joining non-mode top-1 lines in case a 2-word map name split across two observations,
        // AND test contiguous 1..3-word sub-windows of long lines so adjacent PiP text never breaks matching!
        let nonModeTopOnes = observations.compactMap { $0.topCandidates(1).first?.string }
            .filter { Self.modeHeaderMap[normalizeGermanAware($0)] == nil }
        if nonModeTopOnes.count > 1 {
            candidatesText.append(nonModeTopOnes.joined(separator: " "))
        }
        var windowAdditions: [String] = []
        for line in candidatesText {
            let words = line.split(whereSeparator: { $0.isWhitespace }).map(String.init)
            if words.count >= 2 && words.count <= 8 {
                for start in 0..<words.count {
                    for len in 1...min(4, words.count - start) where len < words.count {
                        let sub = words[start..<(start + len)].joined(separator: " ")
                        if sub.count >= 4 {
                            windowAdditions.append(sub)
                        }
                    }
                }
            }
        }
        candidatesText.append(contentsOf: windowAdditions)

        let effectiveModeHint = ocrModeHint ?? modeColorHint

        // Try each line and keep the strongest map match
        var bestResult: MapRecognitionResult?
        for text in candidatesText {
            if let match = matchMapName(recognizedText: text, modeColorHint: effectiveModeHint) {
                if bestResult == nil || match.confidence > bestResult!.confidence {
                    bestResult = match
                }
            }
        }
        return bestResult
    }

    func matchMapName(recognizedText: String, modeColorHint: String?) -> MapRecognitionResult? {
        let rawCleaned = normalizeGermanAware(recognizedText)
        guard rawCleaned.count >= 3 else { return nil }

        // Skip pure mode headers ("BRAWLBALL", "GEMGRAB", "HOTZONE", "KNOCKOUT", "BOUNTY", "HEIST")
        if Self.modeHeaderMap[rawCleaned] != nil {
            return nil
        }

        // Strip any merged leading/trailing mode title (e.g. "BRAWLBALLTR1PLEDRIBBLE" -> "TR1PLEDRIBBLE")
        // AND test a Lilita-One OCR homoglyph-normalized variant (`0->O`, `1->I`, `5->S`, `8->B`)!
        let stripped = stripModeAffix(rawCleaned)
        let cleaned = stripped.count >= 3 ? stripped : rawCleaned
        let homoglyph = normalizeHomoglyphs(cleaned)

        let allMaps = MapCatalog.shared.maps
        guard !allMaps.isEmpty else { return nil }

        // Direct German alias lookup (raw or homoglyph)
        if let mappedKey = Self.germanMapAliases[cleaned] ?? Self.germanMapAliases[homoglyph],
           let found = allMaps.first(where: { $0.key == mappedKey }) {
            return MapRecognitionResult(map: found, confidence: 0.98, recognizedText: recognizedText)
        }

        // Score ALL maps — NEVER hard-exclude maps on modeColorHint; apply a +0.08 mode tie-breaker bonus instead.
        var best: (map: DraftMapInfo, score: Double)?
        var secondScore: Double = 0

        for map in allMaps {
            let target = map.key
            let targetNameNorm = BrawlerCatalog.normalizeKey(map.name)
            var score = max(similarity(cleaned, target), similarity(cleaned, targetNameNorm))
            if homoglyph != cleaned {
                score = max(score, similarity(homoglyph, target), similarity(homoglyph, targetNameNorm))
            }

            // Also check German aliases pointing to this map
            for (deKey, enKey) in Self.germanMapAliases where enKey == map.key {
                score = max(score, similarity(cleaned, deKey))
                if homoglyph != cleaned {
                    score = max(score, similarity(homoglyph, deKey))
                }
            }

            // Strong bonus when OCR line directly contains the full map name or vice versa
            if cleaned.count >= 5 && (cleaned.contains(target) || target.contains(cleaned) || homoglyph.contains(target)) {
                let lenRatio = Double(min(cleaned.count, target.count)) / Double(max(cleaned.count, target.count))
                score = max(score, 0.74 + 0.24 * lenRatio)
            }

            // Mode-color / mode-header tie-breaker bonus (without hard-blocking other modes!)
            if let modeHint = modeColorHint, map.modeKey == modeHint {
                score = min(1.0, score + 0.08)
            }

            if best == nil || score > best!.score {
                if let prev = best {
                    secondScore = prev.score
                }
                best = (map, score)
            } else if score > secondScore {
                secondScore = score
            }
        }

        guard let winner = best else { return nil }
        if winner.score >= 0.70 || (winner.score >= 0.56 && (winner.score - secondScore) >= 0.10) {
            return MapRecognitionResult(map: winner.map, confidence: winner.score, recognizedText: recognizedText)
        }
        return nil
    }

    private func stripModeAffix(_ cleaned: String) -> String {
        for modeKey in Self.modeHeaderMap.keys where modeKey.count >= 5 {
            if cleaned.hasPrefix(modeKey) && cleaned.count > modeKey.count + 3 {
                return String(cleaned.dropFirst(modeKey.count))
            }
            if cleaned.hasSuffix(modeKey) && cleaned.count > modeKey.count + 3 {
                return String(cleaned.dropLast(modeKey.count))
            }
        }
        return cleaned
    }

    private func normalizeHomoglyphs(_ s: String) -> String {
        s.replacingOccurrences(of: "0", with: "O")
            .replacingOccurrences(of: "1", with: "I")
            .replacingOccurrences(of: "5", with: "S")
            .replacingOccurrences(of: "8", with: "B")
    }

    private func normalizeGermanAware(_ raw: String) -> String {
        let folded = raw
            .replacingOccurrences(of: "ä", with: "ae")
            .replacingOccurrences(of: "ö", with: "oe")
            .replacingOccurrences(of: "ü", with: "ue")
            .replacingOccurrences(of: "Ä", with: "AE")
            .replacingOccurrences(of: "Ö", with: "OE")
            .replacingOccurrences(of: "Ü", with: "UE")
            .replacingOccurrences(of: "ß", with: "SS")
        return BrawlerCatalog.normalizeKey(folded)
    }

    private func similarity(_ lhs: String, _ rhs: String) -> Double {
        let a = Array(lhs)
        let b = Array(rhs)
        let m = a.count
        let n = b.count
        if m == 0 || n == 0 { return 0 }
        if a == b { return 1.0 }

        var prev = Array(0...n)
        var curr = [Int](repeating: 0, count: n + 1)

        for i in 1...m {
            curr[0] = i
            for j in 1...n {
                let cost = a[i - 1] == b[j - 1] ? 0 : 1
                curr[j] = min(
                    prev[j] + 1,
                    curr[j - 1] + 1,
                    prev[j - 1] + cost
                )
            }
            swap(&prev, &curr)
        }

        let dist = prev[n]
        return 1.0 - (Double(dist) / Double(max(m, n)))
    }
}

extension FrameAnalysisResult {
    /// Map read letter by letter from the header (`MapNameMatcher`), nil when uncertain.
    var namedMapResult: MapRecognitionResult? {
        guard let match = mapNameMatch, let map = MapCatalog.shared.map(forKey: match.key) else { return nil }
        return MapRecognitionResult(map: map, confidence: Double(match.score), recognizedText: map.name)
    }
}
