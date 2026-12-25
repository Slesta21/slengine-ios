package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.vision.TestAssets.Fit
import com.slesdrafts.slengine.vision.core.NormRect
import com.slesdrafts.slengine.vision.core.RgbaFrame
import com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer as CoreAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test

/**
 * Real screenshots through the live path (capture size → analyzer → tracker), natively and re-composed onto
 * the screen shapes Android phones and tablets have (the game scales the draft by height on wide phones and
 * by width on taller tablets).
 */
class DraftRecognitionTest {
    companion object {
        const val PICK = "ipad-pick-knockout-flaringphoenix.jpg"
        const val BAN = "ipad-ban-empty-gemgrab-hardrockmine.jpg"
        val PICKS = listOf("MANDY", "MAX", "BARLEY", "NAJIA", "BERRY", null)
        val BANS = listOf("BROCK", "MRP", "AMBER", "COLETTE", "BROCK", "GUS")

        data class Screen(val w: Int, val h: Int, val fit: Fit)

        val SCREENS = listOf(
            Screen(0, 0, Fit.NATIVE),
            Screen(2400, 1080, Fit.HEIGHT_LEFT),   // 20:9 phone
            Screen(2400, 1080, Fit.HEIGHT_CENTER), // 20:9, grid centred
            Screen(2340, 1080, Fit.HEIGHT_LEFT),   // 19.5:9
            Screen(1920, 1080, Fit.HEIGHT_LEFT),   // 16:9
            Screen(2560, 1600, Fit.HEIGHT_LEFT),   // 16:10 tablet scaled by height
            Screen(2560, 1600, Fit.WIDTH_TOP),     // 16:10 tablet, bottom cut
            Screen(2000, 1500, Fit.WIDTH_TOP),     // 4:3
            Screen(2048, 1536, Fit.WIDTH_CENTER),  // 4:3, grid centred
        )

        @BeforeClass @JvmStatic
        fun refs() = TestAssets.loadReferences()
    }

    @Test
    fun referencesLoad() {
        // The bundled files hold > 1000 portrait vectors; 0 meant nothing could ever be matched.
        assertTrue("references: ${ReferenceMatcher.totalReferenceCount}", ReferenceMatcher.totalReferenceCount > 1000)
    }

    @Test
    fun pickScreenOnAllScreenSizes() {
        val problems = ArrayList<String>()
        for (s in SCREENS) {
            val id = "pick ${s.w}×${s.h} ${s.fit}"
            val r = DraftFrameAnalyzer().analyze(TestAssets.liveFrame(PICK, s.w, s.h, s.fit))
            println("$id → ${r.diagnosticSummary}")
            if (!r.isDraftScreen || !r.isPickPhase) { problems += "$id: ${r.diagnosticSummary}"; continue }
            if (r.modeColorHint != "KNOCKOUT") problems += "$id: mode ${r.modeColorHint}"
            if (r.detectedFirstPick != TeamColor.BLUE) problems += "$id: firstPick ${r.detectedFirstPick}"
            if (r.detectedTurnTeam != TeamColor.RED) problems += "$id: turn ${r.detectedTurnTeam}"
            val picks = r.picks.map { if (it.isLocked) it.matchedKey else null }
            if (picks != PICKS) problems += "$id: picks $picks"
            // Small ban icons: one may stay unrecognized (same on iOS), none may be wrong.
            val bans = r.bans.map { it.matchedKey }
            bans.forEachIndexed { i, k -> if (k != null && k != BANS[i]) problems += "$id: ban[$i] $k != ${BANS[i]}" }
            if (bans.count { it != null } < 5) problems += "$id: bans $bans"
            if (r.blueNameNormalizedRects.size != 3) problems += "$id: name strips ${r.blueNameNormalizedRects.size}"
            if (r.mapTextVectors.isEmpty()) problems += "$id: no map vectors"
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    @Test
    fun emptyBanScreenOnAllScreenSizes() {
        val problems = ArrayList<String>()
        for (s in SCREENS) {
            val id = "ban ${s.w}×${s.h} ${s.fit}"
            val r = DraftFrameAnalyzer().analyze(TestAssets.liveFrame(BAN, s.w, s.h, s.fit))
            println("$id → ${r.diagnosticSummary}")
            if (!r.isDraftScreen || !r.isBanPhase) { problems += "$id: ${r.diagnosticSummary}"; continue }
            if (r.modeColorHint != "GEMGRAB") problems += "$id: mode ${r.modeColorHint}"
            if (r.bans.any { it.matchedKey != null }) problems += "$id: phantom ban ${r.bans.map { it.matchedKey }}"
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    /**
     * The core analyzer with the HUD area set as the service does. (Its result uses plain Kotlin rects:
     * `android.graphics.RectF` is an empty stub in JVM unit tests.)
     */
    private fun analyzeCore(name: String, hud: NormRect): com.slesdrafts.slengine.vision.core.FrameAnalysisResult {
        val f = TestAssets.liveFrame(name)
        val rgba = RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }
        val a = CoreAnalyzer()
        a.occlusion = hud
        return a.analyze(rgba)
    }

    /**
     * Real 20:9 phone screenshot (user report "nothing recognized, not even the map"): the game scales the
     * draft by height and cuts its bottom, so the lower probes are off-screen; the HUD sits over the grid.
     */
    @Test
    fun widePhoneWithCutGridAndHud() {
        val r = analyzeCore("phone-wide-pick-brawlball-centerstage.jpg", NormRect(1043.0 / 2000, 645.0 / 923, 942.0 / 2000, 270.0 / 923))
        println("wide phone → ${r.diagnosticSummary} bans=${r.bans.map { it.matchedKey }}")
        assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isPickPhase)
        assertEquals("BRAWLBALL", r.modeColorHint)
        assertEquals(listOf("VINCE", "LILY", "RICO", "BO", "SURGE", "AMBER"), r.bans.map { it.matchedKey })
        assertTrue("picks ${r.picks.map { it.matchedKey }}", r.picks.all { it.matchedKey == null })
        assertEquals(TeamColor.RED, r.detectedTurnTeam)
        // Map header crop must land on the "BRAWL BALL / Center Stage" pill (OCR reads it from there).
        val m = r.mapHeaderNormalizedRect!!
        assertTrue("map rect $m", m.x in 0.37..0.45 && m.y < 0.03 && m.x + m.width in 0.52..0.60 && m.y + m.height in 0.08..0.14)
    }

    /**
     * Real 3:2 tablet screenshot (user report "Shelly was banned, not Nori"): the HUD covers the blue team's
     * lower rows. Before, its pixels were read as game and the whole grid was located wrongly.
     */
    @Test
    fun tabletWithHudOverTheBlueTeam() {
        val r = analyzeCore("ipad-pick-brawlball-centerstage-shellyban.jpg", NormRect(5.0 / 2000, 352.0 / 1335, 670.0 / 2000, 423.0 / 1335))
        println("tablet + HUD → ${r.diagnosticSummary} bans=${r.bans.map { it.matchedKey }}")
        assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isPickPhase)
        assertEquals("BRAWLBALL", r.modeColorHint)
        assertEquals(listOf("SHELLY", null, null, null, null, null), r.bans.map { it.matchedKey })
        assertTrue("picks ${r.picks.map { it.matchedKey }}", r.picks.all { it.matchedKey == null })
        // Slots under the HUD carry no information: neither empty nor a brawler.
        assertTrue(!r.picks[1].isEmpty && !r.picks[2].isEmpty)
        val m = r.mapHeaderNormalizedRect!!
        assertTrue("map rect $m", m.x in 0.40..0.50 && m.y < 0.03 && m.x + m.width in 0.58..0.66)
    }

    /** The same picture as an uploaded screenshot: nobody tells the analyzer where the window is. */
    @Test
    fun tabletWithUnknownWindowOverTheBlueTeam() {
        val r = DraftFrameAnalyzer().analyze(TestAssets.liveFrame("ipad-pick-brawlball-centerstage-shellyban.jpg"))
        println("tablet + unknown window → ${r.diagnosticSummary} first=${r.detectedFirstPick} bans=${r.bans.map { it.matchedKey }} picks=${r.picks.map { "${it.matchedKey}/${it.isLocked}/${it.isEmpty}" }}")
        assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isPickPhase)
        assertEquals("BRAWLBALL", r.modeColorHint)
        assertEquals(listOf("SHELLY", null, null, null, null, null), r.bans.map { it.matchedKey })
        assertTrue("picks ${r.picks.map { it.matchedKey }}", r.picks.none { it.isLocked || it.matchedKey != null })
    }

    /** Real phone screenshot (user report): phone held upright, game as a band in the middle, HUD on top. */
    @Test
    fun portraitPhoneWithLetterboxedGame() {
        val r = DraftFrameAnalyzer().analyze(TestAssets.liveFrame("phone-portrait-ban-bounty-hideout.jpg"))
        println("portrait → ${r.diagnosticSummary}")
        assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isBanPhase)
        assertEquals("BOUNTY", r.modeColorHint)
        assertTrue("no phantom bans ${r.bans.map { it.matchedKey }}", r.bans.all { it.matchedKey == null })
        assertNotNull(r.mapHeaderNormalizedRect)
    }

    @Test
    fun trackerLocksPicksAndBansOnAWidePhone() {
        val frame = TestAssets.liveFrame(PICK, 2400, 1080, Fit.HEIGHT_LEFT)
        val analyzer = DraftFrameAnalyzer()
        val tracker = DraftStateTracker()
        val map = MapCatalog.mapForKey("FLARINGPHOENIX") ?: error("map")
        var snap: com.slesdrafts.slengine.model.DraftSnapshot? = null
        repeat(4) {
            val (picks, bans) = tracker.confirmedExclusions
            snap = tracker.update(analyzer.analyze(frame, picks, bans), MapRecognitionResult(map, 0.9, map.name))
        }
        val s = snap
        assertNotNull(s)
        s!!
        assertEquals(listOf("MANDY", "MAX", "BARLEY"), s.bluePicks)
        assertEquals(listOf("NAJIA", "BERRY"), s.redPicks)
        assertEquals(TeamColor.BLUE, s.firstPick)
        assertTrue("bans ${s.bans}", s.bans.containsAll(listOf("BROCK", "MRP", "AMBER", "COLETTE", "GUS")))
    }

    /**
     * Real 20:9 phone screenshots, pick phase, Gem Grab (user report: "Bull ban not recognized, first pick
     * wrong"). Blue's row shows the pick-order badge "1" = Blue picks first; Bull is banned by Blue.
     */
    @Test
    fun phoneGemGrabBanAndFirstPick() {
        val shots = listOf(
            "phone-pick-gemgrab-hover-frank.jpg", "phone-pick-gemgrab-hover-bea.jpg",
            "phone-pick-gemgrab-hover-leon.jpg", "phone-pick-gemgrab-empty.jpg",
            "phone-pick-gemgrab-gemfort-hover.jpg",
        )
        val hud = NormRect(1125.0 / 2000, 0.0, 875.0 / 2000, 490.0 / 923)
        var blueFp = 0
        for (n in shots) {
            val r = analyzeCore(n, hud)
            println("$n → ${r.diagnosticSummary}")
            assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isPickPhase)
            assertEquals("GEMGRAB", r.modeColorHint)
            assertEquals(listOf("BULL", null, null, null, null, null), r.bans.map { it.matchedKey })
            assertTrue("no pick locked", r.picks.none { it.isLocked })
            assertTrue("never Red first: ${r.detectedFirstPick}", r.detectedFirstPick != TeamColor.RED)
            if (r.detectedFirstPick == TeamColor.BLUE) blueFp++
        }
        assertTrue("Blue first pick read in $blueFp of ${shots.size}", blueFp >= 3)
    }

    /**
     * Real 20:9 phone screenshots with the HUD at the top right (user report "picks recognized wrongly").
     * A red-faced portrait in a red pick box (Clancy, Grom's hood) holds short runs of background red; they were
     * read as the bottom edge of the box, so the grid sat ~50 px too high and the picks were read off the
     * wrong spots (the cached rect then kept that for the following frames).
     */
    @Test
    fun phonePicksWithRedPortraitsInTheRedBoxes() {
        data class Shot(val file: String, val hud: NormRect, val mode: String, val picks: List<String?>)
        val shots = listOf(
            Shot("phone-pick6-brawlball-pinballdreams-hud.jpg", NormRect(1255.0 / 2000, 130.0 / 923, 745.0 / 2000, 420.0 / 923),
                "BRAWLBALL", listOf("SURGE", "SAM", "LOU", "BO", "GRIFF", null)),
            Shot("phone-pick4-hotzone-parallelplays-hud.jpg", NormRect(1240.0 / 2000, 155.0 / 923, 760.0 / 2000, 425.0 / 923),
                "HOTZONE", listOf(null, null, null, "CLANCY", "JUJU", null)),
            Shot("phone-pick4-knockout-bellesrock-hud.jpg", NormRect(1260.0 / 2000, 275.0 / 923, 740.0 / 2000, 410.0 / 923),
                "KNOCKOUT", listOf("MANDY", "NAJIA", "MELODIE", "MRP", "GROM", null)),
        )
        val problems = ArrayList<String>()
        for (s in shots) {
            val r = analyzeCore(s.file, s.hud)
            println("${s.file} → ${r.diagnosticSummary} picks=${r.picks.map { it.matchedKey }}")
            if (!r.isDraftScreen || !r.isPickPhase) { problems += "${s.file}: ${r.diagnosticSummary}"; continue }
            if (r.modeColorHint != s.mode) problems += "${s.file}: mode ${r.modeColorHint}"
            val picks = r.picks.map { if (it.isLocked) it.matchedKey else null }
            s.picks.forEachIndexed { i, k -> if (k != null && picks[i] != k) problems += "${s.file}: pick[$i] ${picks[i]} != $k" }
            // No wrong key anywhere: a slot is either the right brawler or unread.
            picks.forEachIndexed { i, k -> if (k != null && s.picks[i] != null && k != s.picks[i]) problems += "${s.file}: wrong pick[$i] $k" }
            if (r.detectedFirstPick != TeamColor.BLUE) problems += "${s.file}: firstPick ${r.detectedFirstPick}"
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    /**
     * Website Build 867 port: the same real screenshots dimmed, in night mode and pale must read like the
     * original (before: no draft found at all when dimmed), bans are aligned finely, the map name is read in the
     * game font. Unsure slots may stay open, a wrong name is never allowed.
     */
    @Test
    fun colorsAndDimmingDoNotMatter() {
        class Shot(val file: String, val hud: NormRect?, val map: String, val picks: List<String?>, val bans: List<String?>)
        val shots = listOf(
            Shot("phone-pick6-brawlball-pinballdreams-hud.jpg", NormRect(1255.0 / 2000, 130.0 / 923, 745.0 / 2000, 420.0 / 923), "PINBALLDREAMS",
                listOf("SURGE", "SAM", "LOU", "BO", "GRIFF", null), listOf("GALE", "POCO", "RICO", "MRP", "?", "RICO")),
            Shot("phone-pick4-hotzone-parallelplays-hud.jpg", NormRect(1225.0 / 2000, 155.0 / 923, 775.0 / 2000, 430.0 / 923), "PARALLELPLAYS",
                listOf("BIBI", null, null, "CLANCY", "JUJU", null), listOf("?", "EDGAR", "LOU", "LUMI", "EDGAR", "?")),
            Shot("phone-pick4-knockout-bellesrock-hud.jpg", NormRect(1260.0 / 2000, 275.0 / 923, 740.0 / 2000, 410.0 / 923), "BELLESROCK",
                listOf("MANDY", "NAJIA", "MELODIE", "MRP", "GROM", null), listOf("GENE", "?", "?", "?", "MORTIS", "EDGAR")),
            Shot(PICK, null, "FLARINGPHOENIX", PICKS, BANS),
        )
        val looks = mapOf<String, (DoubleArray) -> Unit>(
            "original" to {},
            "dimmed" to { c -> for (i in 0..2) c[i] *= 0.5 },
            "night" to { c -> c[1] *= 220 / 255.0; c[2] *= 158 / 255.0 },
            "pale" to { c -> val l = .213 * c[0] + .715 * c[1] + .072 * c[2]; for (i in 0..2) c[i] = (l + (c[i] - l) * .65) * .9 },
        )
        val names = MapNameMatcher(TestAssets::renderGameFont)
        val problems = ArrayList<String>()
        for (s in shots) for ((look, change) in looks) {
            val id = "${s.file} $look"
            val f = TestAssets.liveFrame(s.file)
            val c = DoubleArray(3)
            for (i in f.pixels.indices) {
                val p = f.pixels[i]
                for (k in 0..2) c[k] = ((p shr (16 - 8 * k)) and 0xFF).toDouble()
                change(c)
                f.pixels[i] = (0xFF shl 24) or (c[0].toInt().coerceIn(0, 255) shl 16) or (c[1].toInt().coerceIn(0, 255) shl 8) or c[2].toInt().coerceIn(0, 255)
            }
            val r = CoreAnalyzer().also { it.occlusion = s.hud }.analyze(RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) })
            if (!r.isDraftScreen || !r.isPickPhase) { problems += "$id: ${r.diagnosticSummary}"; continue }
            val picks = r.picks.map { if (it.isLocked) it.matchedKey else null }
            if (picks != s.picks) problems += "$id: picks $picks"
            val bans = r.bans.map { it.matchedKey }
            s.bans.forEachIndexed { i, k -> if (k != "?" && bans[i] != null && bans[i] != k) problems += "$id: ban[$i] ${bans[i]} != $k" }
            if (s.bans.indices.count { s.bans[it] != "?" && bans[it] == null } > 1) problems += "$id: bans $bans"
            val map = names.match(r.mapNameText, r.modeColorHint)?.map?.key
            if (map != s.map) problems += "$id: map $map"
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    /**
     * iOS 5b774a3: on the victory screen a red skin hit the probe points of the enemy panel and was read as a draft.
     * Rebuilt here: the panel of a real draft becomes uneven (stripes of other colors, about a third stays red).
     */
    @Test
    fun unevenRedIsNoDraft() {
        val f = TestAssets.liveFrame(PICK)
        fun read() = CoreAnalyzer().analyze(RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) })
        assertTrue(read().isDraftScreen)
        for (y in f.height * 55 / 100 until f.height) for (x in 0 until f.width * 36 / 100) {
            if ((x / 9 + y / 9) % 3 != 0) f.pixels[y * f.width + x] = if ((x / 9) % 2 == 0) 0xFFC8A078.toInt() else 0xFF3C5078.toInt()
        }
        assertFalse(read().diagnosticSummary, read().isDraftScreen)
    }

    /** Every map name of the catalog must be told apart from the others of its mode. */
    @Test
    fun mapNamesInTheGameFontAreDistinct() {
        val m = MapNameMatcher(TestAssets::renderGameFont)
        val wrong = MapCatalog.maps.filter { m.match(TestAssets.renderGameFont(MapCatalog.displayName(it.key, it.name)), it.modeKey)?.map?.key != it.key }
        assertTrue("$wrong", wrong.isEmpty() && MapCatalog.maps.size > 20)
    }

    /** A soft picture (small screen, scaled recording) must still name the map; "Safe Zone" and "Safe(r) Zone" were mixed up. */
    @Test
    fun mapNamesAreReadFromASoftPicture() {
        val m = MapNameMatcher(TestAssets::renderGameFont)
        val played = MapCatalog.maps.filter { it.gamesCount > 1000 }
        val read = m.match(TestAssets.renderGameFont("Safe Zone", 13f), "HEIST")
        assertEquals("SAFEZONE", read?.map?.key)
        assertEquals("SAFERZONE", m.match(TestAssets.renderGameFont("Safe(r) Zone"), "HEIST")?.map?.key)
        val wrong = played.filter { val r = m.match(TestAssets.renderGameFont(it.name, 13f), it.modeKey); r != null && r.map.key != it.key }
        assertTrue("$wrong", wrong.isEmpty())
    }

    /** Screens of real devices, from square foldables to the longest phones, and the game with bars around it. */
    @Test
    fun everyScreenFormatIsRead() {
        val screens = listOf(
            3200 to 2136, 2800 to 1840, 2560 to 1600, 1920 to 1200, 1340 to 800, 1280 to 800, 2048 to 1536, 2732 to 2048, 2388 to 1668, 2160 to 1620, // tablets
            2208 to 1840, 2176 to 1812, 2480 to 2200, 2268 to 2076, // foldables, opened
            1280 to 720, 1920 to 1080, 2560 to 1440, 2160 to 1080, 2280 to 1080, 2340 to 1080, 2400 to 1080, 1600 to 720, 3120 to 1440, 2520 to 1080, 2640 to 1080, // phones
        )
        val names = MapNameMatcher(TestAssets::renderGameFont)
        val problems = ArrayList<String>()
        fun check(id: String, w: Int, h: Int, fit: TestAssets.Fit) {
            val f = TestAssets.liveFrame(PICK, w, h, fit)
            val r = CoreAnalyzer().analyze(RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) })
            if (!r.isDraftScreen) { problems += "$id: no draft, ${r.diagnosticSummary}"; return }
            val picks = r.picks.map { if (it.isLocked) it.matchedKey else null }
            if (picks != PICKS) problems += "$id: $picks"
            val map = names.match(r.mapNameText, r.modeColorHint)?.map?.key
            if (map != "FLARINGPHOENIX") problems += "$id: map $map"
        }
        for ((w, h) in screens) {
            val wide = w * 1397 > h * 2000
            check("$w x $h", w, h, if (wide) TestAssets.Fit.HEIGHT_CENTER else TestAssets.Fit.WIDTH_CENTER)
            check("$h x $w upright", h, w, TestAssets.Fit.WIDTH_CENTER)
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    /** A wrongly confirmed First Pick is corrected once the frames keep showing the other team. */
    @Test
    fun trackerCorrectsAWrongFirstPick() {
        val analyzer = DraftFrameAnalyzer()
        val tracker = DraftStateTracker()
        val map = MapCatalog.mapForKey("HARDROCKMINE") ?: error("map")
        val mr = MapRecognitionResult(map, 0.9, map.name)
        val frame = TestAssets.liveFrame("phone-pick-gemgrab-empty.jpg")
        val real = analyzer.analyze(frame)
        // Three frames claiming Red (e.g. a misread digit) confirm Red (iOS: 3 steady frames) ...
        repeat(3) { tracker.update(real.copy(detectedFirstPick = TeamColor.RED), mr) }
        assertEquals(TeamColor.RED, tracker.update(real.copy(detectedFirstPick = null), mr)!!.firstPick)
        // ... then the real frames (badge "1" → Blue) win after 5 steady frames, as on iOS.
        var snap: com.slesdrafts.slengine.model.DraftSnapshot? = null
        repeat(6) {
            val (picks, bans) = tracker.confirmedExclusions
            snap = tracker.update(analyzer.analyze(frame, picks, bans), mr)
        }
        assertEquals(TeamColor.BLUE, snap!!.firstPick)
        assertEquals(listOf("BULL"), snap!!.blueBans)
    }

    /**
     * User report "Shelly / Bull banned, app shows Nori": the online standard set was older than the bundled one
     * and replaced it. An older set must be rejected; the bans then stay Shelly and Bull.
     */
    @Test
    fun olderOnlineStandardDoesNotReplaceBundledBans() {
        val engine = ReferenceMatcher.engine
        val bundled = engine.standardStamp
        assertNotNull("bundled live-standard.json has t", bundled)
        val olderOnline = """{"standard":{"t":${bundled!! - 797_351_170L},"p":[],"m":[],"b":[{"k":"NORI","v":[${List(300) { (it % 7) * 10 - 30 }.joinToString(",")}]}]},"t":24}"""
        assertTrue("older set rejected", !engine.loadStandard(olderOnline))
        assertEquals(bundled, engine.standardStamp)
        val shelly = analyzeCore("ipad-pick-brawlball-centerstage-shellyban.jpg", NormRect(5.0 / 2000, 352.0 / 1335, 670.0 / 2000, 423.0 / 1335))
        assertEquals("SHELLY", shelly.bans[0].matchedKey)
        val bull = analyzeCore("phone-pick-gemgrab-empty.jpg", NormRect(1125.0 / 2000, 0.0, 875.0 / 2000, 490.0 / 923))
        assertEquals("BULL", bull.bans[0].matchedKey)
    }

    @Test
    fun captureSizeKeepsTheDraftLargeEnough() {
        assertEquals(960 to 670, LiveCaptureSize.fit(2000, 1397))
        assertEquals(1488 to 670, LiveCaptureSize.fit(2400, 1080))
        assertEquals(670 to 1488, LiveCaptureSize.fit(1080, 2400))
        assertEquals(1600 to 576, LiveCaptureSize.fit(3200, 1152))
        assertEquals(960 to 720, LiveCaptureSize.fit(2048, 1536))
    }
}
