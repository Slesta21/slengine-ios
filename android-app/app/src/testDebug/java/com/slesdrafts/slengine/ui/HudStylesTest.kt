package com.slesdrafts.slengine.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Point
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.map.Mapper
import com.slesdrafts.slengine.service.GridMark
import com.slesdrafts.slengine.service.GridMarks
import com.slesdrafts.slengine.model.MarkStyle
import com.slesdrafts.slengine.service.FollowedMarks
import com.slesdrafts.slengine.service.PipChoice
import com.slesdrafts.slengine.service.gridTips
import com.slesdrafts.slengine.service.GridShade
import com.slesdrafts.slengine.service.Pictures
import com.slesdrafts.slengine.engine.BuildAdvice
import com.slesdrafts.slengine.engine.PickPool
import com.slesdrafts.slengine.engine.SlengineApiClient
import com.slesdrafts.slengine.model.BanRecommendation
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.EloEstimate
import com.slesdrafts.slengine.model.FigureCatalog
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.SlesLang
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.service.CardArt
import com.slesdrafts.slengine.service.FloatingHudView
import com.slesdrafts.slengine.service.HudDeparture
import com.slesdrafts.slengine.service.HudLock
import com.slesdrafts.slengine.service.HudNotice
import com.slesdrafts.slengine.service.HudPart
import com.slesdrafts.slengine.service.HudTilt
import com.slesdrafts.slengine.vision.TestAssets
import com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer
import com.slesdrafts.slengine.vision.core.NormRect
import com.slesdrafts.slengine.vision.core.RgbaFrame
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** All looks of the floating window in every state of a draft, on a phone in landscape. Pictures with SLES_SHOTS. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w865dp-h399dp-land-xhdpi")
class HudStylesTest {
    private val blue = listOf("MANDY", "MAX", "VINCE")
    private val red = listOf("NAJIA", "BERRY", "BROCK")
    private val bans = listOf("MORTIS", "CROW", "EDGAR", "GRAY", "PIPER")
    private val history = listOf(
        PickHistoryEntry("MANDY", TeamColor.BLUE, 1, PickGrade.BRILL, 1, 2.1, null, 0.0, 0.521),
        PickHistoryEntry("NAJIA", TeamColor.RED, 2, PickGrade.FEHL, 14, -9.6, "THUNDERFROGS", 0.096, 0.571),
        PickHistoryEntry("BERRY", TeamColor.RED, 3, PickGrade.OK, 6, 1.9, null, 0.02, 0.552),
        PickHistoryEntry("MAX", TeamColor.BLUE, 4, PickGrade.KOMF, 9, 0.9, "EDGAR", 0.05, 0.561),
        PickHistoryEntry("VINCE", TeamColor.BLUE, 5, PickGrade.BEST, 1, 6.1, null, 0.001, 0.62),
        PickHistoryEntry("BROCK", TeamColor.RED, 6, PickGrade.UNG, 8, -4.4, "LOU", 0.06, 0.664)
    )
    private val account = ConnectedAccount("TEST", "Testspieler", 61234, 9400, 7, mapOf("MANDY" to 11, "MAX" to 11), emptySet())
    private var screen = "phone-wide-pick-brawlball-centerstage.jpg"

    @Before fun images() {
        CardArt.direct = true
        fun dir(url: String) = System.getenv(if ("/model/" in url || "/figur-" in url) "SLES_FIGURES" else if ("/maps/" in url) "SLES_MAPS" else "SLES_PORTRAITS") ?: "/nirgends"
        FigureCatalog.load(File("src/main/assets/figuren.json").readText())
        BuildAdvice.load(File("src/main/assets/builds.json").readText())
        Coil.setImageLoader(ImageLoader.Builder(ApplicationProvider.getApplicationContext<Application>()).allowHardware(false).dispatcher(Dispatchers.Unconfined).interceptorDispatcher(Dispatchers.Unconfined).components {
            add(Mapper<String, File> { url, _ -> if (url.startsWith("http")) File(dir(url), url.substringAfterLast('/')) else null })
        }.build())
    }

    private fun draft(a: Int, b: Int, ban: Int = 5) = DraftSnapshot(
        "BELLESROCK", "Belle's Rock", "KNOCKOUT", if (a + b == 6) DraftPhase.FINISHED else if (a + b == 0) DraftPhase.BAN else DraftPhase.PICK, TeamColor.BLUE,
        blue.take(a), red.take(b), bans.take(ban), bans.take(minOf(3, ban)), bans.take(ban).drop(3), myBlueSlot = 2)

    private fun eval(file: String, d: DraftSnapshot, english: Boolean = false) =
        SlengineApiClient.parseGetResponse(JSONObject(javaClass.getResource("/ui/$file.json")!!.readText()), d, d.currentTurnTeam, SlengineSettings(english = english))

    private fun base(d: DraftSnapshot, file: String, english: Boolean = false) =
        OverlayHudState(isLiveActive = true, statusText = "Liest den Draft", snapshot = d, evaluation = eval(file, d, english), pickHistory = history.take(d.totalPicks), settings = SlengineSettings(english = english))

    private val states: List<Triple<String, OverlayHudState, OverlayHudState?>> by lazy {
        val b = listOf("THUNDERFROGS", "VINCE", "EDGAR", "BROCK").map { BanRecommendation(it, BrawlerCatalog.displayName(it), "stark auf dieser Map", 0.2) }
        val solo = base(draft(2, 2), "pick")
        val before = base(draft(1, 1), "duo")
        listOf(
            Triple("solo", solo, null),
            Triple("duo", base(draft(1, 2), "duo"), null),
            Triple("gegner", base(draft(3, 2), "p6"), null),
            Triple("ban", draft(0, 0, 3).let { d -> OverlayHudState(isLiveActive = true, snapshot = d, evaluation = eval("ban", d).copy(picks = emptyList(), bans = b)) }, null),
            Triple("fertig", base(draft(3, 3), "ende").copy(eloEstimate = EloEstimate(listOf(48, 31, -22, -41), true, "")), null),
            Triple("warten", OverlayHudState(isLiveActive = true, statusText = "Live läuft · Öffne Brawl Stars"), null),
            Triple("auswahl", solo.copy(snapshot = draft(2, 2).copy(hoveringBlue = "EDGAR")), null),
            Triple("meldung", before.copy(pickHistory = history.take(2)), before.copy(pickHistory = history.take(1))),
            Triple("verdeckt", solo.copy(notice = HudNotice(HudNotice.Kind.PICK)), null),
        )
    }

    private val areas by lazy {
        TestAssets.loadReferences()
        val f = TestAssets.liveFrame(screen)
        DraftFrameAnalyzer().analyze(RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }).areas
    }

    private fun view(style: OverlayStyle, state: OverlayHudState, before: OverlayHudState? = null, act: FloatingHudView.() -> Unit = {}): FloatingHudView {
        val v = FloatingHudView(Robolectric.setupActivity(ComponentActivity::class.java), { _, _ -> }, { _, _ -> }, {}, {}, {}, {})
        fun styled(s: OverlayHudState) = s.copy(settings = s.settings.copy(overlayStyle = style)).let {
            if (style == OverlayStyle.FROST) taggedFrostFixture(it) else it
        }
        v.setAreas(areas)
        v.updateState(styled(before ?: state))
        v.updateState(styled(state))
        repeat(5) { Thread.sleep(60); ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS) }
        v.act()
        return v
    }

    /** Draws the windows like the phone does: only what lies inside one of them is visible. */
    private fun windows(v: FloatingHudView): Bitmap {
        val (w, h) = v.desiredSizePx()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val parts = v.parts()
        assertTrue(parts.isNotEmpty())
        parts.forEachIndexed { i, r ->
            assertTrue("$r in ${w}x$h", r.width() > 0 && r.height() > 0 && Rect(0, 0, w, h).contains(r))
            val part: View = if (i == 0) v else HudPart(v, i)
            part.layout(0, 0, r.width(), r.height())
            val bmp = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888)
            part.draw(Canvas(bmp))
            Canvas(out).drawBitmap(bmp, r.left.toFloat(), r.top.toFloat(), null)
        }
        return out
    }

    private fun position(style: OverlayStyle, bmp: Bitmap, w: Int, h: Int) =
        when (style) {
            OverlayStyle.INSEL, OverlayStyle.KLASSISCH, OverlayStyle.STRATEGE, OverlayStyle.FROST -> w - bmp.width - 24 to 24
            OverlayStyle.FUGE -> 608 to ((h - bmp.height) * .9f).toInt()
            OverlayStyle.KARTEN -> w - bmp.width - 24 to h - bmp.height - 24
            OverlayStyle.SOCKEL -> w - bmp.width - 24 to h - bmp.height
            OverlayStyle.PIP -> (w * .285f).toInt() - bmp.width to (h - bmp.height) / 2
            else -> w - bmp.width to h - bmp.height
        }

    private fun shot(name: String, v: FloatingHudView) {
        val bmp = windows(v)
        val dir = System.getenv("SLES_SHOTS") ?: return
        val w = 1730
        val h = 798
        val pic = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        BitmapFactory.decodeFile(System.getenv("SLES_BACKDROP") ?: File(TestAssets.screensDir, screen).path)?.let { Canvas(pic).drawBitmap(it, null, Rect(0, 0, w, h), null) }
        val (x, y) = position(v.state.settings.overlayStyle, bmp, w, h)
        Canvas(pic).drawBitmap(bmp, x.toFloat(), y.toFloat(), null)
        File(dir, "stil-$name.png").outputStream().use { pic.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** What the set still brings: every look, before and during the set, exact and below Masters, with and without hints. */
    @Test fun eloOfTheSet() {
        SlesLang.load(File("src/main/assets/sprachen.json").readText())
        try {
            val end = states.first { it.first == "fertig" }.second
            fun scene(lang: String, score: String?, rough: Boolean, plain: Boolean) = end.copy(
                eloEstimate = EloEstimate(listOf(107, 98, -97, -106), true, "", score, rough),
                snapshot = if (plain) end.snapshot!!.copy(myBlueSlot = null) else end.snapshot,
                evaluation = if (plain) end.evaluation!!.copy(matchups = null) else end.evaluation,
                settings = SlengineSettings().withLanguage(lang),
            )
            // Over: won and read from the profile, lost and only worked out; then waiting for the next one.
            val now = System.currentTimeMillis()
            fun over(score: String, real: Int?, rough: Boolean) = scene("de", score, rough, false).let { it.copy(eloEstimate = it.eloEstimate!!.copy(real = real), lastSet = com.slesdrafts.slengine.model.LastSet(score, real ?: -97, real != null, real?.let { r -> 9208 + r }, now)) }
            val won = over("2:1", 104, false)
            val lost = over("1:2", null, true)
            for (style in OverlayStyle.entries) {
                fun look(s: OverlayHudState) = view(style, s.copy(settings = s.settings.copy(overlayStyle = style)))
                look(won).let { v -> assertEquals(style.id, null, v.plan()); assertTrue(style.id, v.teamBuilds().isEmpty()); shot("satz-${style.id}-1", v) }
                shot("satz-${style.id}-2", look(lost))
                look(won.copy(snapshot = null, evaluation = null, eloEstimate = null)).let { v -> assertEquals(style.id, 104, v.resting()?.elo); shot("satz-${style.id}-3", v) }
                look(won.copy(snapshot = null, evaluation = null, lastSet = won.lastSet!!.copy(atMs = now - 13 * 3_600_000L))).let { v -> assertEquals(style.id, null, v.resting()) }
            }
            listOf(scene("de", null, true, false), scene("en", "1:0", false, false), scene("en", "0:1", true, true), scene("pl", "1:1", true, false), scene("de", null, true, true)).forEachIndexed { i, s ->
                SlesLang.set(s.settings.lang)
                for (style in OverlayStyle.entries) shot("elo-${style.id}-$i", view(style, s.copy(settings = s.settings.copy(overlayStyle = style))))
            }
        } finally {
            SlesLang.set("de")
        }
    }

    @Test fun departure() {
        SlesLang.load(File("src/main/assets/sprachen.json").readText())
        SlesLang.set("it")
        try {
            departureFrames()
        } finally {
            SlesLang.set("de")
        }
    }

    private fun departureFrames() {
        val finished = states.first { it.first == "fertig" }.second.copy(settings = SlengineSettings().withLanguage("it"))
        val size = Point(1730, 798)
        val blank = Bitmap.createBitmap(size.x, size.y, Bitmap.Config.ARGB_8888)
        val actual = blank.copy(blank.config!!, true)
        for (style in OverlayStyle.entries) {
            val v = view(style, finished)
            val original = windows(v)
            val (x, y) = position(style, original, size.x, size.y)
            val parent = FrameLayout(v.context)
            (v.context as ComponentActivity).setContentView(parent)
            val views = v.parts().mapIndexed { i, r ->
                val part = if (i == 0) v else HudPart(v, i)
                parent.addView(part)
                part.layout(x + r.left, y + r.top, x + r.right, y + r.bottom)
                part
            }
            val exit = HudDeparture.capture(views, size)
            fun frame(t: Float) {
                actual.eraseColor(0)
                exit.drawAt(Canvas(actual), t)
            }
            frame(0f)
            assertTrue(style.id, !actual.sameAs(blank))
            val start = actual.copy(actual.config!!, false)
            frame(.42f)
            assertTrue(style.id, !actual.sameAs(start) && !actual.sameAs(blank))
            frame(.76f)
            assertTrue(style.id, !actual.sameAs(start) && !actual.sameAs(blank))
            frame(1f)
            assertTrue(style.id, actual.sameAs(blank))
            v.motion.enter()
            assertTrue(views.all { it.alpha == 1f && it.translationX == 0f && it.translationY == 0f })
            System.getenv("SLES_EXIT_FRAMES")?.let { dir ->
                val frames = (HudDeparture.DURATION_MS * 60 / 1000).toInt()
                for (i in 0..frames) {
                    frame(i.toFloat() / frames)
                    File(dir, "${style.id}-$i.png").outputStream().use { actual.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
        }
    }

    @Test fun interruptDepartureAndKeepTheOriginalWindows() {
        assertTrue(!HudDeparture.allowed(reduceMotion = true, hot = false))
        assertTrue(!HudDeparture.allowed(reduceMotion = false, hot = true))
        val v = view(OverlayStyle.INSEL, states.first { it.first == "fertig" }.second)
        val activity = v.context as ComponentActivity
        val parent = FrameLayout(activity)
        activity.setContentView(parent)
        val parts = v.parts().mapIndexed { i, r ->
            val part = if (i == 0) v else HudPart(v, i)
            parent.addView(part)
            part.layout(r.left + 100, r.top, r.right + 100, r.bottom)
            part
        }
        val lock = HudLock(v)
        parent.addView(lock)
        lock.layout(0, 0, 48, 48)
        val size = Point(1730, 798)
        val exit = HudDeparture.capture(parts + lock, size)
        val image = Bitmap.createBitmap(size.x, size.y, Bitmap.Config.ARGB_8888)
        exit.drawAt(Canvas(image), 0f)
        val location = IntArray(2)
        for (part in parts + lock) {
            part.getLocationOnScreen(location)
            assertTrue(image.getPixel(location[0] + part.width / 2, location[1] + part.height / 2) != 0)
        }
        var finished = false
        val wm = activity.windowManager
        val base = WindowManager.LayoutParams()
        exit.play(wm, base, .8f) { finished = true }
        val params = exit.layoutParams as WindowManager.LayoutParams
        assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(params.alpha == .8f && base.alpha == 1f)
        exit.dismiss(wm)
        ShadowLooper.idleMainLooper(HudDeparture.DURATION_MS + 200, TimeUnit.MILLISECONDS)
        assertTrue(!finished && exit.parent == null)
        assertTrue((parts + lock).all { it.parent == parent })
    }

    private fun all(style: OverlayStyle) {
        for ((name, s, before) in states) shot("${style.id}-$name", view(style, s, before))
        shot("${style.id}-menue", view(style, states[0].second.copy(account = account, settings = SlengineSettings(favoriteBrawlerKeys = listOf("MAX"), onlyPower11 = true))) { styles.setMenu(true) })
    }

    /** Own filter: the chip says which one; if nobody fits, the window shows the best of all and says so. */
    @Test fun ownFilter() {
        val d = draft(2, 2)
        for ((name, favs) in listOf("filter" to listOf("EDGAR", "COLT", "BROCK"), "filter-leer" to listOf("MANDY"))) {
            val s = SlengineSettings(onlyFavorites = true, favoriteBrawlerKeys = favs)
            val e = SlengineApiClient.parseGetResponse(JSONObject(javaClass.getResource("/ui/pick.json")!!.readText()), d, d.currentTurnTeam, s, emptySet(), favs.toSet())
            assertEquals(name == "filter-leer", e.poolMissed)
            for (style in OverlayStyle.entries) shot("${style.id}-$name", view(style, base(d, "pick").copy(evaluation = e, settings = s)))
        }
    }

    @Test fun readyPickKeepsItsPlaceDuringGrade() {
        val next = base(draft(2, 2), "pick")
        val before = base(draft(1, 2), "duo")
        for (style in listOf(OverlayStyle.INSEL, OverlayStyle.SOCKEL, OverlayStyle.FUGE, OverlayStyle.UEBERTRAGUNG)) {
            val v = view(style, next, before)
            assertEquals(next.pickHistory.last(), v.freshGrade)
            val graded = windows(v)
            val area = when (style) {
                OverlayStyle.FUGE, OverlayStyle.UEBERTRAGUNG -> v.parts().first()
                else -> v.parts().last()
            }
            v.endMessage()
            val plain = windows(v)
            assertEquals(v.desiredSizePx(), graded.width to graded.height)
            fun lead(b: Bitmap) = Bitmap.createBitmap(b, area.left, area.top, area.width(), area.height())
            assertTrue("$style hid the next pick", lead(graded).sameAs(lead(plain)))
            assertTrue("$style lost the grade", !graded.sameAs(plain))
        }
    }

    /** Tapping quickly through the brawlers: at the end the window shows the last one, without a rest of the others. */
    @Test fun quickSelection() {
        val solo = base(draft(2, 2), "pick")
        val keys = solo.evaluation!!.picks.take(9).map { it.key } + "SHELLY"
        fun look(style: OverlayStyle, key: String?) = solo.copy(snapshot = draft(2, 2).copy(hoveringBlue = key), settings = solo.settings.copy(overlayStyle = style)).let { if (style == OverlayStyle.FROST) taggedFrostFixture(it) else it }
        val bad = ArrayList<String>()
        for (style in OverlayStyle.entries) for (pause in listOf(16L, 90L, 200L)) {
            val activity = Robolectric.setupActivity(ComponentActivity::class.java)
            val v = FloatingHudView(activity, { _, _ -> }, { _, _ -> }, {}, {}, {}, {})
            activity.setContentView(v)
            v.setAreas(areas)
            v.updateState(look(style, null))
            fun idle(ms: Long) { repeat((ms / 16).toInt()) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS); windows(v) } }
            idle(700)
            repeat(3) { round -> for (k in keys) { v.updateState(look(style, k)); idle(pause) }; if (round == 1) { v.updateState(look(style, null)); idle(pause) } }
            val last = keys[3]
            v.updateState(look(style, last))
            idle(1_600)
            if (!windows(v).sameAs(windows(view(style, look(style, last))))) bad.add("${style.id} $pause ms")
        }
        assertTrue("still something of another brawler: $bad", bad.isEmpty())
    }

    /** Any state, any order: no combination of draft, answer, message and settings may end the app. */
    /** SLES_SEEDS=30 plays thirty times as many different drafts, for a long run now and then. */
    private fun chaos(style: OverlayStyle, seed: Int) = repeat(System.getenv("SLES_SEEDS")?.toIntOrNull() ?: 1) {
        SlesLang.load(File("src/main/assets/sprachen.json").readText())
        try { chaosRun(style, seed + 100 * it) } finally { SlesLang.set("de") }
    }

    private fun chaosRun(style: OverlayStyle, seed: Int) {
        val rnd = kotlin.random.Random(seed)
        val all = BrawlerCatalog.all.map { it.key }
        val evals = listOf("solo", "duo", "gegner", "ban", "fertig").map { n -> states.first { it.first == n }.second.evaluation }
        fun one(): OverlayHudState {
            val a = rnd.nextInt(4); val b = rnd.nextInt(4)
            val keys = all.shuffled(rnd)
            val ban = rnd.nextInt(7)
            val phase = if (rnd.nextInt(4) > 0) (if (a + b == 6) DraftPhase.FINISHED else if (a + b == 0) DraftPhase.BAN else DraftPhase.PICK) else DraftPhase.entries.random(rnd)
            val snap = DraftSnapshot(if (rnd.nextInt(8) == 0) "GEMFORT" else "BELLESROCK", if (rnd.nextInt(8) == 0) "" else "Belle's Rock", "KNOCKOUT", phase, if (rnd.nextBoolean()) TeamColor.BLUE else TeamColor.RED,
                keys.take(a), keys.drop(3).take(b), keys.drop(6).take(ban), keys.drop(6).take(minOf(3, ban)), keys.drop(6).take(ban).drop(3),
                hoveringBlue = keys.drop(20 + rnd.nextInt(3)).first().takeIf { rnd.nextBoolean() }, hoveringRed = "UNKNOWNKEY".takeIf { rnd.nextInt(4) == 0 }, myBlueSlot = rnd.nextInt(4).takeIf { it < 3 })
            val e = evals.random(rnd)?.let { e ->
                e.copy(blueWinChance = listOf(.01, .3, .5, .62, .99).random(rnd), activeTeam = if (rnd.nextInt(3) > 0) snap.currentTurnTeam else listOf(null, TeamColor.BLUE, TeamColor.RED).random(rnd),
                    picks = e.picks.shuffled(rnd).take(listOf(0, 1, 2, 3, 40).random(rnd)).map { p -> if (rnd.nextInt(3) == 0) p.copy(partnerKey = listOf(null, "", "MAX").random(rnd), partnerName = listOf(null, "", "Max").random(rnd), reasons = emptyList(), nextPicks = emptyList()) else p },
                    pool = listOf(null, PickPool(keys.take(3).toSet(), true, false), PickPool(emptySet(), true, true)).random(rnd), poolMissed = rnd.nextInt(4) == 0,
                    bans = keys.take(rnd.nextInt(5)).map { BanRecommendation(it, BrawlerCatalog.displayName(it), "", 0.0) })
            }?.takeIf { rnd.nextInt(7) > 0 }
            return OverlayHudState(isLiveActive = true, statusText = "", snapshot = snap.takeIf { rnd.nextInt(12) > 0 }, evaluation = e, pickHistory = history.shuffled(rnd).take(rnd.nextInt(7)),
                eloEstimate = EloEstimate(listOf(48, 31, -22, -41).take(rnd.nextInt(5)), rnd.nextBoolean(), "", listOf(null, "1:0", "0:1", "1:1", "2:1", "x").random(rnd), rnd.nextBoolean()).takeIf { rnd.nextBoolean() }, account = account.takeIf { rnd.nextBoolean() },
                evaluationError = "x".takeIf { rnd.nextInt(5) == 0 }, notice = HudNotice(HudNotice.Kind.entries.random(rnd), rnd.nextInt(4), rnd.nextBoolean()).takeIf { rnd.nextInt(4) == 0 },
                settings = SlengineSettings(english = rnd.nextInt(4) > 0, lang = listOf("en", "es", "pl", "uk", "ja", "ar").random(rnd), onlyPower11 = rnd.nextBoolean(), minBuffies = rnd.nextInt(4), showBuild = rnd.nextInt(4) > 0, onlyFavorites = rnd.nextBoolean(), favoriteBrawlerKeys = keys.take(rnd.nextInt(3)), overlayStyle = style, overlayFigures = rnd.nextBoolean(), overlayNames = rnd.nextBoolean(), pickMessage = rnd.nextInt(4) > 0,
                    tapThrough = rnd.nextBoolean(), reduceMotion = rnd.nextInt(3) == 0, compactOverlay = rnd.nextInt(4) == 0))
        }
        val bad = LinkedHashMap<String, String>()
        for (attached in listOf(true, false)) {
            val activity = Robolectric.setupActivity(ComponentActivity::class.java)
            val v = FloatingHudView(activity, { _, _ -> }, { _, _ -> }, {}, {}, {}, {})
            if (attached) activity.setContentView(v)
            if (attached) v.setAreas(areas)
            repeat(180) { n ->
                val s = one()
                try {
                    if (n % 9 == 4) v.styles.setMenu(rnd.nextBoolean())
                    if (n % 23 == 7) v.setMinimized(rnd.nextBoolean())
                    if (n % 13 == 5) v.previewScale(listOf(OverlayStyle.MIN_SCALE, 1f, OverlayStyle.MAX_SCALE).random(rnd))
                    if (n == 60) v.setAreas(areas)
                    SlesLang.set(s.settings.language)
                    v.updateState(s)
                    val (w, h) = v.desiredSizePx()
                    tapAt(v, rnd.nextInt(w).toFloat() / 2, rnd.nextInt(h).toFloat() / 2)
                    ShadowLooper.idleMainLooper(rnd.nextLong(5, 250), TimeUnit.MILLISECONDS)
                    if (!v.isMinimized) windows(v)
                } catch (e: Throwable) {
                    val at = e.stackTrace.firstOrNull { "slengine" in it.className && "Test" !in it.className }
                    bad.putIfAbsent("${e.javaClass.simpleName} $at", "${e.message?.take(120)} seed $seed n $n ${s.snapshot?.phase} ${s.snapshot?.bluePicks?.size}+${s.snapshot?.redPicks?.size} eval ${s.evaluation?.activeTeam} ${s.evaluation?.picks?.size}/${s.evaluation?.bans?.size}")
                }
            }
        }
        assertTrue("${style.id}: " + bad.entries.joinToString("\n"), bad.isEmpty())
    }
    @Test fun chaosClassic() = chaos(OverlayStyle.KLASSISCH, 1)
    @Test fun chaosBroadcast() = chaos(OverlayStyle.UEBERTRAGUNG, 2)
    @Test fun chaosCards() = chaos(OverlayStyle.KARTEN, 3)
    @Test fun chaosIsland() = chaos(OverlayStyle.INSEL, 4)
    @Test fun chaosDock() = chaos(OverlayStyle.SOCKEL, 5)
    @Test fun chaosRail() = chaos(OverlayStyle.FUGE, 6)
    @Test fun chaosInGame() = chaos(OverlayStyle.SPIEL, 7)

    @Test fun chaosStrategist() = chaos(OverlayStyle.STRATEGE, 8)
    @Test fun chaosPip() = chaos(OverlayStyle.PIP, 9)
    /** Every look by a player, also one that comes new with a pull request. */
    @Test fun playersLooksInEveryState() = OverlayStyle.entries.filter { it.by != null }.forEach { all(it) }
    @Test fun playersLooksInAnyOrder() = OverlayStyle.entries.filter { it.by != null }.forEach { chaos(it, 1 + it.ordinal) }
    @Test fun pip() = all(OverlayStyle.PIP)
    @Test fun strategist() = all(OverlayStyle.STRATEGE)
    @Test fun glass() {
        for (style in OverlayStyle.entries) for (i in listOf(0, 3)) shot("${style.id}-glas-${states[i].first}", view(style, states[i].second.copy(settings = states[i].second.settings.copy(glass = SlengineSettings.MAX_GLASS))))
    }
    @Test fun broadcast() = all(OverlayStyle.UEBERTRAGUNG)
    @Test fun dock() = all(OverlayStyle.SOCKEL)
    @Test fun island() = all(OverlayStyle.INSEL)
    @Test fun sideRail() = all(OverlayStyle.FUGE)
    @Test fun inGame() = all(OverlayStyle.SPIEL)
    @Test fun cards() {
        all(OverlayStyle.KARTEN)
        for (tab in 1..2) for (i in listOf(0, 1, 2, 4)) shot("karten-${states[i].first}-$tab", view(OverlayStyle.KARTEN, states[i].second) { tapAt(this, 278f, 33f + tab * 67f) })
    }

    /** The build on the suggestions, after a pick that was not the first one, and at the end; without it nothing of it is left. */
    @Test fun build() {
        val owner = account.copy(brawlerPowers = BrawlerCatalog.all.associate { it.key to 11 }, brawlerBuffies = mapOf("EDGAR" to 1, "COLT" to 3, "MAX" to 0),
            brawlerMissing = mapOf("VINCE" to "s23001451", "EDGAR" to "SH", "MAX" to "s", "MANDY" to "g", "BYRON" to "h"))
        val mine = states.toMap3("solo").copy(account = owner)
        val rated = history.map { if (it.brawlerKey == "VINCE") it.copy(rank = 6, grade = PickGrade.OK, betterKey = "LOU") else it }
        val done = states.toMap3("fertig").copy(account = owner, pickHistory = rated)
        // Just picked, the other team is next and nothing is calculated yet.
        val before = base(draft(3, 2), "p6").copy(account = owner, pickHistory = rated.take(4), evaluation = null)
        val duo = states.toMap3("duo").let { it.copy(account = owner, snapshot = it.snapshot!!.copy(myBlueSlot = 1)) }
        for (style in OverlayStyle.entries) {
            shot("bau-${style.id}-1", view(style, mine))
            shot("bau-${style.id}-2", view(style, before.copy(pickHistory = rated.take(5)), before))
            shot("bau-${style.id}-3", view(style, done))
            shot("bau-${style.id}-4", view(style, duo))
            shot("bau-${style.id}-5", view(style, mine.copy(settings = mine.settings.copy(overlayFigures = true, overlayNames = false))))
            val off = view(style, mine.copy(settings = mine.settings.copy(showBuild = false)))
            assertTrue(style.id, off.kit("VINCE").isEmpty() && off.ownBuild() == null)
            assertTrue(style.id, view(style, mine).kit("VINCE").size == 3)
            assertEquals(style.id, "VINCE", view(style, done).ownBuild()?.first)
            // At the end the game asks for the build: it is there for the first suggestion too.
            assertEquals(style.id, "VINCE", view(style, states.toMap3("fertig").copy(account = owner)).ownBuild()?.first)
            // Clear duels: who goes on whom.
            fun duels(vararg p: Double) = done.evaluation!!.let { e -> e.copy(matchups = com.slesdrafts.slengine.model.MatchupSummary(0, 0, 0, cells = p.toList().chunked(3).flatMapIndexed { i, r -> r.mapIndexed { j, v -> com.slesdrafts.slengine.model.MatchupCell(done.snapshot!!.bluePicks[i], done.snapshot!!.redPicks[j], v) } })) }
            val clear = done.copy(evaluation = duels(.2, -2.6, .4, .1, .3, -1.2, 1.8, -.4, -3.1))
            view(style, clear).plan()!!.let { p -> assertEquals(style.id, 3, p.pairs.size); assertEquals(style.id, "VINCE", p.pairs[0].blue); assertTrue(style.id, p.avoid != null) }
            shot("plan-${style.id}-1", view(style, clear))
            shot("plan-${style.id}-2", view(style, clear.copy(settings = clear.settings.copy(overlayNames = false, showBuild = false))))
            shot("plan-${style.id}-3", view(style, clear.copy(evaluation = duels(.2, .6, .4, .1, .3, .2, 1.8, -.4, -.1))))
            shot("plan-${style.id}-4", view(style, clear.copy(snapshot = clear.snapshot!!.copy(myBlueSlot = null))))
            // The first game: no Elo yet, so the small looks have room for the builds.
            shot("plan-${style.id}-5", view(style, clear.copy(eloEstimate = null)))
            shot("plan-${style.id}-6", view(style, clear.copy(eloEstimate = null, snapshot = clear.snapshot!!.copy(myBlueSlot = null))))
            // The builds of all three; only a pick that is known for sure stands out.
            view(style, clear).teamBuilds().let { t -> assertEquals(3, t.size); assertEquals(listOf("VINCE"), t.filter { it.own }.map { it.key }); assertEquals(2, t.count { it.dim }); assertTrue(t.all { b -> b.parts.size == 2 }) }
            view(style, clear.copy(snapshot = clear.snapshot!!.copy(myBlueSlot = null))).teamBuilds().let { t -> assertEquals(3, t.size); assertTrue(t.none { it.own || it.dim }) }
            assertTrue(view(style, clear.copy(settings = clear.settings.copy(showBuild = false))).teamBuilds().isEmpty())
            assertEquals(style.id, null, view(style, clear.copy(evaluation = duels(.2, .6, .4, .1, .3, .2, .8, -.4, -.9))).plan())
            assertTrue(style.id, view(style, states.toMap3("solo").let { it.copy(snapshot = it.snapshot!!.copy(myBlueSlot = 0)) }).kit("VINCE").isEmpty())
        }
        shot("bau-kompakt-1", view(OverlayStyle.KLASSISCH, mine.copy(settings = mine.settings.copy(compactOverlay = true))))
        shot("bau-kompakt-3", view(OverlayStyle.KLASSISCH, done.copy(settings = done.settings.copy(compactOverlay = true))))
    }

    private fun List<Triple<String, OverlayHudState, OverlayHudState?>>.toMap3(name: String) = first { it.first == name }.second

    /** The trading cards in every state of a draft, and turned with the phone. */
    @Test fun tradingCards() {
        for ((name, s, before) in states) for ((kind, tilt) in listOf("sammel" to 0f, "sammel-ganz" to 1.2f, "sammel-links" to -.7f, "sammel-rechts" to .7f)) {
            if (tilt != 0f && name !in listOf("solo", "duo")) continue
            fun of(o: OverlayHudState) = o.copy(settings = o.settings.copy(overlayTrading = true))
            shot("$kind-$name", view(OverlayStyle.KARTEN, of(s), before?.let(::of)) {
                if (tilt != 0f) {
                    fun hold(a: Float) = this.tilt.update(kotlin.math.sin(a), -kotlin.math.cos(a), 0f)
                    hold(0f)
                    repeat(9) { hold(tilt * .33f) }
                    assertTrue("${this.tilt.x}", this.tilt.x * tilt > 0f)
                }
            })
        }
        val solo = states.first { it.first == "solo" }.second
        shot("sammel-ohne", view(OverlayStyle.KARTEN, solo.copy(settings = solo.settings.copy(overlayTrading = true, overlayNames = false, showBuild = false))))
    }

    /** The four levels of the trading cards, with and without the number. */
    @Test fun cardLevels() {
        fun of(v: Double) = com.slesdrafts.slengine.service.CardLevel.of(v).ordinal
        assertEquals(listOf(0, 0, 0, 1, 1, 1, 2, 2, 3), listOf(-3.0, 0.0, 1.94, 1.96, 2.0, 4.94, 4.96, 9.94, 9.96).map(::of))
        for (name in listOf("solo", "duo")) {
            val s = states.first { it.first == name }.second
            val e = s.evaluation!!
            for ((i, gains) in listOf(listOf(1.2, .4, -1.4), listOf(4.2, 2.6, 1.1), listOf(7.8, 5.3, 2.4), listOf(12.6, 7.1, 4.2)).withIndex()) for (score in listOf(true, false)) {
                val picks = e.picks.mapIndexed { j, p -> p.copy(chanceAfter = e.blueWinChance + (gains.getOrElse(j) { 0.0 }) / 100) }
                shot("stufe-$name-${i + 1}-$score", view(OverlayStyle.KARTEN, s.copy(evaluation = e.copy(picks = picks), settings = s.settings.copy(overlayTrading = true, overlayScore = score))))
            }
        }
    }

    /** Held still in a new way, the cards come back to the middle and nothing is drawn any more. */
    @Test fun tiltComesBack() {
        val t = HudTilt()
        repeat(5) { t.update(0f, -1f, 0f) }
        assertEquals(0f, t.x)
        repeat(12) { t.update(.25f, -.97f, 0f) }
        assertTrue(t.x > .4f)
        repeat(900) { t.update(.25f, -.97f, 0f) }
        assertEquals(0f, t.x)
        assertTrue((1..50).none { t.update(.25f, -.97f, 0f) })
        // Turned to landscape: no jump.
        t.update(-1f, 0f, 0f)
        assertEquals(0f, t.x)
    }

    /** Every brawler has a place for its head. */
    @Test fun heads() {
        val k = JSONObject(File("src/main/assets/karten/koepfe.json").readText()).getJSONObject("k")
        assertTrue(k.length() >= 111)
    }

    /** Every look with figures and without names, and what the ban phase looks like. */
    @Test fun figuresAndNames() {
        for (style in OverlayStyle.entries) for ((name, s, before) in states) {
            fun shots(kind: String, change: (SlengineSettings) -> SlengineSettings) =
                shot("$kind-${style.id}-$name", view(style, s.copy(settings = change(s.settings)), before?.let { it.copy(settings = change(it.settings)) }))
            if (name == "ban") shots("flach") { it }
            if (name in listOf("solo", "duo", "ban")) shots("figur") { it.copy(overlayFigures = true) }
            if (name in listOf("solo", "duo", "ban", "gegner", "auswahl", "meldung")) shots("ohne") { it.copy(overlayNames = false) }
            if (name in listOf("solo", "duo", "ban")) shots("mix") { it.copy(overlayFigures = true, overlayMix = true) }
            if (name in listOf("solo", "ban")) shots("farbe") { it.copy(overlayColors = true) }
            if (name in listOf("solo", "duo")) shots("farbe3d") { it.copy(overlayColors = true, overlayFigures = true) }
            if (name in listOf("duo", "ban")) shots("beides") { it.copy(overlayFigures = true, overlayNames = false) }
        }
    }

    private fun tapAt(v: FloatingHudView, x: Float, y: Float) {
        windows(v) // the places of the buttons come from the last picture
        val d = v.resources.displayMetrics.density
        for (a in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) v.dispatchTouchEvent(MotionEvent.obtain(0, 0, a, x * d, y * d, 0))
    }

    @Test fun languages() {
        SlesLang.load(File("src/main/assets/sprachen.json").readText())
        try {
            for (code in listOf("tr", "ja", "ru")) {
                SlesLang.set(code)
                for (style in OverlayStyle.entries.drop(1)) shot("${style.id}-$code", view(style, base(draft(2, 2), "pick", true).let { it.copy(settings = it.settings.withLanguage(code)) }))
            }
        } finally {
            SlesLang.set("de")
        }
    }

    /** "In game" must never hide what the recognition reads. */
    @Test fun inGameLeavesThePlacesFree() {
        for ((name, s, before) in states) {
            val v = view(OverlayStyle.SPIEL, s, before)
            val (w, h) = v.desiredSizePx()
            val n = com.slesdrafts.slengine.service.OverlayPlacement.notice(
                v.screenRects(0, 0, w, h),
                areas!!, com.slesdrafts.slengine.vision.DraftStateTracker.Open((0..5).toSet(), (0..5).toSet(), true))
            assertEquals(name, null, n)
        }
    }

    /** The same on a tablet, where the draft has other proportions. */
    @Test @Config(qualifiers = "w1000dp-h698dp-land-xhdpi")
    fun inGameOnTablet() {
        screen = "ipad-pick-knockout-flaringphoenix.jpg"
        inGameLeavesThePlacesFree()
        val dir = System.getenv("SLES_SHOTS") ?: return
        for (i in listOf(0, 1, 2, 4)) {
            val bmp = windows(view(OverlayStyle.SPIEL, states[i].second))
            val pic = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            Canvas(pic).drawBitmap(BitmapFactory.decodeFile(File(TestAssets.screensDir, screen).path), null, Rect(0, 0, bmp.width, bmp.height), null)
            Canvas(pic).drawBitmap(bmp, 0f, 0f, null)
            File(dir, "tablet-${states[i].first}.png").outputStream().use { pic.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Taps go through: a lock at the place of the menu button, and no window over another one (Android adds up their opacity). */
    @Test fun tapThrough() {
        for (style in OverlayStyle.entries) for ((name, s, before) in states) {
            val v = view(style, s.copy(settings = s.settings.copy(tapThrough = true)), before?.let { it.copy(settings = it.settings.copy(tapThrough = true)) })
            windows(v)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            // A notice has something to tap.
            assertEquals("$style $name", name != "verdeckt", v.locked)
            if (!v.locked) continue
            val (w, h) = v.desiredSizePx()
            assertTrue("$style $name ${v.lockSpot} in $w x $h", !v.lockSpot.isEmpty && Rect(0, 0, w, h).contains(v.lockSpot.centerX(), v.lockSpot.centerY()))
            val parts = v.parts()
            for (i in parts.indices) for (j in 0 until i) Rect(parts[i]).let { assertTrue("$style $name $it ${parts[j]}", !it.intersect(parts[j]) || it.width() <= 2 || it.height() <= 2) }
            val dir = System.getenv("SLES_SHOTS") ?: continue
            if (name != "solo") continue
            val out = Bitmap.createBitmap(w + 40, h + 40, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFF5A3A6A.toInt()) }
            val c = Canvas(out)
            c.drawBitmap(windows(v), 20f, 20f, android.graphics.Paint().apply { alpha = 204 })
            c.translate(20f + v.lockSpot.left, 20f + v.lockSpot.top)
            v.drawLock(c, v.lockSpot.width().toFloat(), v.lockSpot.height().toFloat())
            File(dir, "schloss-${style.id}.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Pulled with the corner: 100 % holds on, every other size stays possible, and the menu steps through 100. */
    @Test fun size() {
        for (style in OverlayStyle.entries) {
            assertEquals(100, style.percentOf(style.defaultScale))
            var last = 0f
            var held = 0
            for (i in 0..800) {
                val s = style.sizeOf(OverlayStyle.MIN_SCALE + i / 1000f)
                assertTrue("$style $i", s >= last)
                if (style.percentOf(s) == 100) { held++; assertEquals(style.defaultScale, s, 0f) }
                last = s
            }
            assertTrue("$style held $held", held in 55..110)
            assertEquals(OverlayStyle.MAX_SCALE, last, .006f)
            assertEquals(OverlayStyle.MIN_SCALE, style.sizeOf(OverlayStyle.MIN_SCALE), .006f)
            for (p in 72..134) { val s = style.defaultScale * p / 100; if (s in OverlayStyle.MIN_SCALE..OverlayStyle.MAX_SCALE) assertEquals("$style $p", p, style.percentOf(style.sizeOf(style.fingerOf(s)))) }
        }
        val v = view(OverlayStyle.KLASSISCH, states[0].second)
        v.setScale(OverlayStyle.KLASSISCH.defaultScale * .8f)
        val seen = ArrayList<Int>()
        fun at() = OverlayStyle.KLASSISCH.percentOf(v.scale)
        val d = v.resources.displayMetrics.density
        windows(v)
        val (w, h) = v.desiredSizePx()
        fun touch(a: Int, x: Float) = v.dispatchTouchEvent(MotionEvent.obtain(0, 0, a, x, h - 5 * d, 0))
        touch(MotionEvent.ACTION_DOWN, w - 5 * d)
        for (i in 1..120) { touch(MotionEvent.ACTION_MOVE, w - 5 * d + i * 2 * d); seen.add(at()); if (i == 20) shot("groesse-frei", v) }
        assertTrue("$seen", seen.count { it == 100 } >= 5 && seen.any { it in 85..98 } && seen.any { it in 102..115 })
        while (at() > 100) touch(MotionEvent.ACTION_MOVE, w - 5 * d + (240 - 2 * seen.size.also { seen.add(at()) } + 240) * d)
        assertEquals(100, at())
        shot("groesse-100", v)
        touch(MotionEvent.ACTION_UP, w.toFloat())
        assertEquals(OverlayStyle.KLASSISCH.defaultScale, v.prefs.getFloat("hud_scale", 0f), 0f)
        v.setScale(OverlayStyle.KLASSISCH.defaultScale * .93f)
        v.step(1); assertEquals(95, at()); v.step(1); assertEquals(100, at()); v.step(1); assertEquals(105, at()); v.step(-1); assertEquals(100, at()); v.step(-1); assertEquals(95, at())
    }

    /** From one suggestion to the next: only what changes moves, and the window never gets a hole. */
    @Test fun blends() {
        for (style in OverlayStyle.entries.filter { it !in listOf(OverlayStyle.SPIEL, OverlayStyle.FROST) }) {
            val activity = Robolectric.setupActivity(ComponentActivity::class.java)
            val v = FloatingHudView(activity, { _, _ -> }, { _, _ -> }, {}, {}, {}, {})
            // Frost intentionally publishes new rankings on the first frame; its own immediate tests are below.
            // Test the legacy suggestion transition alone, not the intentionally immediate Live team card.
            // The own pick has its own landing-ring test (ownPickClicksIntoPlace).
            fun set(i: Int) {
                val s = states[i].second
                val legacy = s.copy(isLiveActive = false, snapshot = s.snapshot?.copy(myBlueSlot = 0),
                    settings = s.settings.copy(overlayStyle = style, pickMessage = false))
                assertEquals(null, com.slesdrafts.slengine.service.teamTip(legacy))
                v.updateState(legacy)
            }
            set(0)
            activity.setContentView(v)
            assertTrue(v.isAttachedToWindow)
            repeat(12) { windows(v); Thread.sleep(20); ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS) }
            val a = windows(v)
            set(2)
            val frames = arrayListOf(windows(v))
            repeat(16) { ShadowLooper.idleMainLooper(30, TimeUnit.MILLISECONDS); frames.add(windows(v)) }
            repeat(12) { Thread.sleep(20); ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS); windows(v) }
            val b = windows(v)
            System.getenv("SLES_SHOTS")?.let { dir -> for (i in frames.indices) File(dir, "weich-${style.id}-$i.png").outputStream().use { frames[i].compress(Bitmap.CompressFormat.PNG, 100, it) } }
            fun far(p: Bitmap, q: Bitmap): Double {
                var sum = 0L
                for (y in 0 until p.height step 3) for (x in 0 until p.width step 3) { val m = p.getPixel(x, y); val n = q.getPixel(x, y); for (sh in intArrayOf(0, 8, 16)) sum += kotlin.math.abs((m shr sh and 255) - (n shr sh and 255)) }
                return sum / (p.width * p.height / 3.0)
            }
            val way = far(a, b)
            assertTrue("$style $way", way > 1)
            assertTrue("$style in between", far(a, frames[2]) > way * .02 && far(b, frames[2]) > way * .02)
            assertEquals("$style is there after half a second", 0.0, far(b, frames.last()), way * .02)
            assertTrue("$style ends at the new picture: ${far(b, frames.last())} of $way", far(b, frames.last()) < way * .2)
            // What is the same before and after stands still; the cards may move as a group.
            for ((n, f) in frames.withIndex()) {
                var same = 0
                var moved = 0
                for (y in 0 until a.height step 2) for (x in 0 until a.width step 2) if (a.getPixel(x, y) == b.getPixel(x, y)) { same++; if (f.getPixel(x, y) != a.getPixel(x, y)) moved++ }
                assertTrue("$style picture $n: $moved of $same", moved < same * (if (style == OverlayStyle.KARTEN) .5 else .25))
            }
            val x = a.width - a.width / 3
            val y = a.height * 3 / 5
            for (f in frames) assertTrue("$style hole ${f.getPixel(x, y) ushr 24}", f.getPixel(x, y) ushr 24 >= minOf(a.getPixel(x, y) ushr 24, b.getPixel(x, y) ushr 24) - 4)
        }
    }

    /** The own pick clicks into place, and in the result the charts grow; both end exactly where they stand still, and neither moves with reduced animations. */
    private fun moments(name: String, style: OverlayStyle, from: OverlayHudState, to: OverlayHudState, reduced: Boolean = false, card: Int = 0) {
        val activity = Robolectric.setupActivity(ComponentActivity::class.java)
        val v = FloatingHudView(activity, { _, _ -> }, { _, _ -> }, {}, {}, {}, {})
        v.prefs.edit().putInt("hud_card", card).apply()
        fun set(s: OverlayHudState) = v.updateState(s.copy(settings = s.settings.copy(overlayStyle = style, pickMessage = name == "meldung", overlayFigures = false, reduceMotion = reduced)))
        fun run(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
        fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        // Without the folder with portraits (build server) plain colours stand in for them.
        val drawn = to.snapshot!!.let { it.bluePicks + it.redPicks }.map { "b:" + BrawlerCatalog.canonicalKey(it) }.filter { v.bitmap(it) == null && System.getenv("SLES_PORTRAITS") == null }
        for (id in drawn) Pictures.cache.put(id, Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { it.eraseColor(id.hashCode() or 0xFF000000.toInt()) })
        set(to); activity.setContentView(v)
        repeat(12) { windows(v); Thread.sleep(20); run(100) }
        set(from)
        repeat(12) { windows(v); Thread.sleep(20); run(100) }
        set(to)
        val frames = List(26) { windows(v).also { run(40) } }
        val end = pixels(frames.last())
        System.getenv("SLES_SHOTS")?.let { dir -> if (!reduced) for (i in frames.indices) File(dir, "moment-$name-${style.id}-%02d.png".format(i)).outputStream().use { frames[i].compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val moving = frames.count { !pixels(it).contentEquals(end) }
        if (reduced) assertEquals("$name $style stands still", 0, moving) else {
            assertTrue("$name $style moves: $moving", moving in 10..22)
            v.motion.enter()
            repeat(6) { windows(v); run(100) }
            assertTrue("$name $style ends clean", pixels(windows(v)).contentEquals(end))
        }
        drawn.forEach { Pictures.cache.remove(it) }
    }
    @Test fun ownPickClicksIntoPlace() {
        val after = states[0].second.let { it.copy(snapshot = it.snapshot!!.copy(myBlueSlot = 1)) }
        val d = after.snapshot!!
        val hover = after.copy(snapshot = d.copy(bluePicks = d.bluePicks.take(1), hoveringBlue = d.bluePicks[1]))
        for (reduced in listOf(false, true)) moments("einrasten", OverlayStyle.KLASSISCH, hover, after, reduced)
    }
    @Test fun resultGrows() {
        val before = states[2].second
        val end = states[4].second
        for (style in listOf(OverlayStyle.KLASSISCH, OverlayStyle.UEBERTRAGUNG)) for (reduced in listOf(false, true)) moments("ergebnis", style, before, end, reduced)
        for (card in 0..1) moments("ergebnis$card", OverlayStyle.KARTEN, before, end, card = card)
    }

    private fun everyChange(figures: Boolean, styles: List<OverlayStyle>) {
        val bad = ArrayList<String>()
        for (style in styles) {
            val activity = Robolectric.setupActivity(ComponentActivity::class.java)
            val v = FloatingHudView(activity, { _, _ -> }, { _, _ -> }, {}, {}, {}, {})
            fun set(i: Int) = v.updateState(states[i].second.let { s -> s.copy(settings = s.settings.copy(overlayStyle = style, pickMessage = false, overlayFigures = figures)) }.let { if (style == OverlayStyle.FROST) taggedFrostFixture(it) else it })
            fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
            fun run(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
            fun rest(): Bitmap { repeat(9) { windows(v); run(100) }; return windows(v) }
            v.setAreas(areas)
            set(0)
            activity.setContentView(v)
            for (i in states.indices) { set(i); rest(); Thread.sleep(25) } // load the pictures
            val still = states.indices.map { set(it); val b = rest(); v.motion.enter(); rest().let { again -> if (!pixels(again).contentEquals(pixels(b))) bad.add("$style ${states[it].first}: moving there ends differently from opening there") }; pixels(b) }
            for (i in states.indices) for (j in states.indices) if (i != j) {
                set(i); rest()
                set(j)
                repeat(3) { windows(v); run(40) }
                set((j + 1) % states.size) // the next change comes while everything still moves
                repeat(2) { windows(v); run(40) }
                set(j)
                val end = pixels(rest())
                if (end.size != still[j].size) bad.add("$style ${states[i].first} > ${states[j].first}: size")
                else { val n = end.indices.count { end[it] != still[j][it] }; if (n > 0) bad.add("$style ${states[i].first} > ${states[j].first}: $n pixels left over") }
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun everyChangeEndsCleanA() = everyChange(false, listOf(OverlayStyle.KLASSISCH))
    @Test fun everyChangeEndsCleanB() = everyChange(true, listOf(OverlayStyle.KLASSISCH))
    @Test fun everyChangeEndsCleanC() = everyChange(false, listOf(OverlayStyle.KARTEN, OverlayStyle.UEBERTRAGUNG))
    @Test fun everyChangeEndsCleanD() = everyChange(false, OverlayStyle.entries.filter { it !in listOf(OverlayStyle.KLASSISCH, OverlayStyle.KARTEN, OverlayStyle.UEBERTRAGUNG) })
    @Test fun everyChangeEndsCleanE() = everyChange(true, listOf(OverlayStyle.KARTEN, OverlayStyle.UEBERTRAGUNG))
    @Test fun everyChangeEndsCleanF() = everyChange(true, OverlayStyle.entries.filter { it !in listOf(OverlayStyle.KLASSISCH, OverlayStyle.KARTEN, OverlayStyle.UEBERTRAGUNG) })

    @Test fun sizeAndMenu() {
        val asked = ArrayList<Pair<Int, Int>>()
        val v = FloatingHudView(Robolectric.setupActivity(ComponentActivity::class.java), { _, _ -> }, { w, h -> asked.add(w to h) }, {}, {}, {}, {})
        v.updateState(states[0].second.let { it.copy(settings = it.settings.copy(overlayStyle = OverlayStyle.KARTEN)) })
        val before = v.desiredSizePx().first
        tapAt(v, 100f, 60f)
        assertTrue(v.styles.menuOpen)
        tapAt(v, 30f, 172f) // first button: size
        tapAt(v, 30f, 172f) // smaller
        assertTrue(v.desiredSizePx().first < before)
        assertEquals(v.desiredSizePx(), asked.last())
        // Every look keeps its own size.
        v.updateState(states[0].second.let { it.copy(settings = it.settings.copy(overlayStyle = OverlayStyle.SOCKEL)) })
        assertEquals(1f, v.scale)
    }

    @Test fun pipCordUsesStationaryNonTouchableWindows() {
        assertEquals(10, OverlayStyle.entries.size)
        val hud = view(OverlayStyle.PIP, states.first().second)
        val windows = mutableMapOf<View, WindowManager.LayoutParams>()
        val wm = object : WindowManager by (hud.context as ComponentActivity).windowManager {
            override fun addView(view: View, params: ViewGroup.LayoutParams) {
                windows[view] = params as WindowManager.LayoutParams
            }
            override fun removeViewImmediate(view: View) { windows.remove(view) }
        }
        val marks = GridMarks(hud.context, wm, .8f)
        val grid = NormRect(.36, .12, .64, .88)
        val tips = gridTips(hud.state)
        val key = tips.keys.first()
        for ((w, h) in listOf(2400 to 1080, 1920 to 1080, 2000 to 1500)) {
            val pip = hud.screenRects(40, 0, w, h).single()
            val covered = listOf(pip, NormRect(.55, .65, .2, .15))
            fun show(hook: String?) = marks.show(mapOf(key to NormRect(.6, .26, .09, .14)), tips,
                WindowManager.LayoutParams(), w, h, grid, covered, GridShade.OFF, null, MarkStyle.BANNER, hook, pip)
            assertTrue(show(key))
            val pieces = windows.keys.toSet()
            val rects = windows.values.map {
                assertTrue(it.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
                assertTrue(it.alpha <= .8f)
                Rect(it.x, it.y, it.x + it.width, it.y + it.height)
            }
            assertTrue(rects.size > 1)
            assertTrue(rects.any { it.contains(40 + hud.desiredSizePx().first, (pip.height * h * 62 / 88).toInt()) })
            for ((i, r) in rects.withIndex()) {
                assertTrue(rects.take(i).none { Rect.intersects(r, it) })
                assertTrue(covered.none { it.x * w < r.right - .5 && (it.x + it.width) * w > r.left + .5 &&
                    it.y * h < r.bottom - .5 && (it.y + it.height) * h > r.top + .5 })
            }
            assertTrue(show(null))
            assertEquals(pieces, windows.keys)
            marks.clear()
            assertTrue(windows.isEmpty())
        }
    }

    @Test fun pipReleasesTheCordBeforeTheOldBorderFades() {
        val grid = NormRect(.35, .12, .65, .88)
        val pip = NormRect(.1, .4, .15, .2)
        val cells = mapOf("MAX" to NormRect(.6, .25, .1, .2))
        val tips = mapOf("MAX" to com.slesdrafts.slengine.service.GridTip(GridMark.BEST))
        val v = GridMarks.MarkView(ctxForMarks(), 1000, 500, grid)
        v.layout(0, 0, 1000, 500)
        fun render(visible: Boolean): Bitmap {
            v.update(if (visible) cells else emptyMap(), tips, GridShade.OFF, hook = "MAX", pip = pip,
                still = false, now = android.os.SystemClock.uptimeMillis() - if (visible) 200 else 20)
            return Bitmap.createBitmap(1000, 500, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        val before = render(true)
        val after = render(false)
        fun hasInk(image: Bitmap, x: Int) = (0 until image.height).any { image.getPixel(x, it) != 0 }
        assertTrue(hasInk(before, 300))
        assertTrue(!hasInk(after, 300))
        assertTrue(hasInk(after, 650))
    }

    @Test fun pipFollowsOnlyTheFirstVisibleRecommendation() {
        val s = states.first().second.copy(settings = SlengineSettings(overlayStyle = OverlayStyle.PIP, markGrid = true, tapThrough = true))
        val v = view(OverlayStyle.PIP, s)
        val tips = gridTips(s)
        val key = tips.keys.first()
        val guide = v.pip
        assertEquals(PipChoice(key, false), guide.choice)
        assertTrue(v.locked)
        val grid = NormRect(.35, .12, .65, .88)
        val cell = NormRect(.45, .26, .09, .14)
        val tracker = FollowedMarks()
        tracker.found(mapOf(key to cell, tips.keys.last() to cell.copy(y = .7)), tips.keys, 0, 1000, grid, emptyList())
        fun locate(scroll: Int, covered: List<NormRect> = emptyList()) =
            guide.locate(tracker.at(scroll, 0.0, 1000, grid, covered), tips)
        assertEquals(null, locate(-250))
        assertEquals(key, locate(0))
        assertEquals(null, locate(0, listOf(cell)))
        assertEquals(key, locate(0))
        assertEquals(null, locate(-250))
        assertTrue(!guide.found)
        assertEquals(key, locate(0))
        guide.onMenuChanged = { locate(0) }
        v.styles.setMenu(true)
        assertTrue(!guide.found)
        v.styles.setMenu(false)
        assertTrue(guide.found)
        v.updateState(s.copy(settings = s.settings.copy(markGrid = false)))
        assertEquals(null, locate(0))
        assertEquals(key, guide.choice?.key)
        v.updateState(s.copy(snapshot = s.snapshot!!.copy(myBlueSlot = 0)))
        assertEquals(null, guide.choice)
        v.updateState(states[3].second.copy(settings = s.settings))
        assertEquals(PipChoice("THUNDERFROGS", true), guide.choice)
        assertEquals(null, locate(0))
        val bans = gridTips(v.state)
        assertEquals(null, guide.locate(mapOf("VINCE" to cell), bans))
        assertEquals("THUNDERFROGS", guide.locate(mapOf("THUNDERFROGS" to cell), bans))
        v.updateState(s.copy(settings = s.settings.copy(overlayStyle = OverlayStyle.INSEL)))
        assertEquals(null, guide.choice)
    }

    @Test fun pipPreviewFindsAndReleases() {
        SlesLang.load(File("src/main/assets/sprachen.json").readText())
        SlesLang.set("it")
        try {
            assertEquals("Scegli Max!", PipChoice("MAX", false).label(true))
            assertEquals("Banna Colt!", PipChoice("COLT", true).label(true))
            assertEquals("Colt", PipChoice("COLT", true).label(false))
            val s = SlengineSettings(overlayStyle = OverlayStyle.PIP, markGrid = true).withLanguage("it")
            for (scene in listOf(PreviewScene.Next, PreviewScene.Ban)) {
                val preview = PreviewView(ctxForMarks(), false, false)
                preview.layout(0, 0, 1730, 798)
                fun frame(ms: Long, name: String): Bitmap {
                    ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
                    val b = Bitmap.createBitmap(1730, 798, Bitmap.Config.ARGB_8888)
                    preview.draw(Canvas(b))
                    System.getenv("SLES_SHOTS")?.let { dir ->
                        File(dir, "guide-$scene-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                    return b
                }
                preview.show(s, 1f, scene, true)
                val flight = frame(200, "flight")
                val hovering = frame(520, "hover")
                frame(900, "approach")
                val locked = frame(300, "lock")
                val hud = preview.getChildAt(0) as FloatingHudView
                assertTrue(hud.pip.found)
                assertTrue(!flight.sameAs(hovering) && !hovering.sameAs(locked))
                assertTrue(locked.sameAs(frame(700, "still")))
                frame(1800, "lost")
                assertTrue(!hud.pip.found)
                frame(1600, "approachAgain")
                assertTrue(locked.sameAs(frame(300, "return")))
                preview.show(s.copy(reduceMotion = true), 1f, scene, true)
                assertTrue(frame(0, "reduced").sameAs(frame(2400, "reducedLater")))
                assertTrue(hud.pip.found)
            }
        } finally {
            SlesLang.set("de")
        }
    }

    /** The marks in the game's grid, placed by the recognition itself. */
    @Test fun gridMarks() {
        com.slesdrafts.slengine.vision.TestAssets.loadReferences()
        val json = File("src/main/assets/grid-ref.json").readText()
        for ((name, tips) in listOf(
            "ipad-ban-empty-gemgrab-hardrockmine" to mapOf("GRIFF" to GridMark.BAN, "GALE" to GridMark.BAN, "PAM" to GridMark.BAN),
            "phone-wide-pick-brawlball-centerstage" to mapOf("MAX" to GridMark.BEST, "LOU" to GridMark.OTHER, "EDGAR" to GridMark.OTHER, "GUS" to GridMark.OTHER)
        )) {
            val f = TestAssets.liveFrame("$name.jpg")
            val a = com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer().analyze(com.slesdrafts.slengine.vision.core.RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }).areas!!
            val finder = com.slesdrafts.slengine.vision.GridFinder(json)
            fun find(frame: com.slesdrafts.slengine.vision.ArgbFrameBuffer) = finder.find(frame, a, tips.keys, emptyList())
            repeat(3) { find(f) }
            val found = find(f)
            assertEquals(name, tips.keys, found.map { it.key }.toSet())
            val suggestions = tips.mapValues { (key, mark) ->
                val i = tips.keys.indexOf(key)
                com.slesdrafts.slengine.service.GridTip(mark, 1f - i * (if (mark == GridMark.BAN) .4f else .28f), i + 1, "+4.6")
            }
            val button = finder.dividerButton(f, a)
            assertEquals(name, name.startsWith("ipad"), button != null)
            fun paint(on: Bitmap, shade: GridShade, style: com.slesdrafts.slengine.model.MarkStyle = com.slesdrafts.slengine.model.MarkStyle.BANNER,
                      pip: NormRect? = null) = Canvas(on).let { c ->
                val grid = finder.grid(a, on.width, on.height)!!
                val v = com.slesdrafts.slengine.service.GridMarks.MarkView(ctxForMarks(), on.width, on.height, grid)
                v.layout(0, 0, on.width, on.height)
                v.update(found.associate { it.key to it.cell }, suggestions, shade, button, style, pip?.let { tips.keys.first() }, pip)
                val area = shade.bounds(grid, on.width, on.height)
                if (pip == null) c.clipRect((area.x * on.width).toInt(), (area.y * on.height).toInt(), on.width, on.height)
                c.saveLayerAlpha(null, 204)
                v.draw(c)
                c.restore()
            }
            val first = tips.keys.first()
            val state = if (tips[first] == GridMark.BAN) states[3].second else states.first().second
            val hud = view(OverlayStyle.PIP, state.copy(
                snapshot = state.snapshot!!.let { it.copy(bluePicks = it.bluePicks.map { key -> if (key == first) "VINCE" else key }) },
                evaluation = state.evaluation!!.copy(
                    bans = listOf(BanRecommendation(first, first, "")),
                    picks = listOf(com.slesdrafts.slengine.model.PickRecommendation(first, first, .55))
                ),
                settings = state.settings.copy(markGrid = true, reduceMotion = true)
            ))
            hud.previewScale(.8f)
            val cells = found.associate { it.key to it.cell }
            assertEquals(first, hud.pip.locate(cells, suggestions))
            val sprite = windows(hud)
            val (px, py) = position(OverlayStyle.PIP, sprite, f.width, f.height)
            val pip = hud.screenRects(px, py, f.width, f.height).single()
            for (style in com.slesdrafts.slengine.model.MarkStyle.entries) {
                val original = Bitmap.createBitmap(f.width, f.height, Bitmap.Config.ARGB_8888)
                val hooked = original.copy(Bitmap.Config.ARGB_8888, true)
                paint(original, GridShade.OFF, style)
                paint(hooked, GridShade.OFF, style, pip)
                assertTrue(!original.sameAs(hooked))
                for (r in found.map { it.cell } + listOfNotNull(button)) {
                    val x = ((r.x + r.width * .25) * f.width).toInt()
                    val y = ((r.y + r.height * .25) * f.height).toInt()
                    val w = (r.width * .5 * f.width).toInt()
                    val h = (r.height * .5 * f.height).toInt()
                    assertTrue("$name $style center $r button=${r == button}", Bitmap.createBitmap(original, x, y, w, h)
                        .sameAs(Bitmap.createBitmap(hooked, x, y, w, h)))
                }
                val sample = Bitmap.createBitmap(f.pixels, f.width, f.height, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
                paint(sample, GridShade.LIGHT, style, pip)
                Canvas(sample).drawBitmap(sprite, px.toFloat(), py.toFloat(), null)
                val frame = com.slesdrafts.slengine.vision.ArgbFrameBuffer().also {
                    it.width = f.width; it.height = f.height
                    it.pixels = IntArray(f.width * f.height)
                    sample.getPixels(it.pixels, 0, f.width, 0, 0, f.width, f.height)
                }
                System.getenv("SLES_SHOTS")?.let { dir ->
                    File(dir, "hook-$name-$style.png").outputStream().use { sample.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                val tracked = finder.find(frame, a, tips.keys, listOf(pip), marks = cells)
                assertEquals("$name $style with hook", tips.keys, tracked.map { it.key }.toSet())
            }
            val white = Bitmap.createBitmap(f.width, f.height, Bitmap.Config.ARGB_8888)
            for (shade in GridShade.entries) {
                white.eraseColor(android.graphics.Color.WHITE)
                paint(white, shade)
                val plain = android.graphics.Color.WHITE
                val bottom = f.height - 2
                val divider = if (name.startsWith("ipad")) .345 else .332
                val shaded = white.getPixel(f.width - 2, bottom)
                assertEquals(shade == GridShade.OFF, shaded == plain)
                assertEquals("strip next to the divider", shaded, white.getPixel((f.width * (divider + .008)).toInt(), bottom))
                assertEquals("team panel", plain, white.getPixel((f.width * (divider - .008)).toInt(), bottom))
                assertEquals("header", plain, white.getPixel(f.width / 2, 0))
                if (button != null) {
                    val y = (f.height * 162 / 1335)
                    assertEquals("blue button", plain, white.getPixel(f.width * 786 / 2000, y))
                    assertEquals("next to button", shaded, white.getPixel(f.width * 800 / 2000, y))
                }
                assertEquals("upper team panel", plain, white.getPixel((f.width * divider).toInt(), f.height / 5))
            }
            // The recording shows our marks too: they must not hide the brawler from the next picture.
            val small = Bitmap.createBitmap(f.pixels, f.width, f.height, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
            paint(small, GridShade.LIGHT)
            val again = com.slesdrafts.slengine.vision.ArgbFrameBuffer().also { it.width = f.width; it.height = f.height; it.pixels = IntArray(f.width * f.height).also { p -> small.getPixels(p, 0, f.width, 0, 0, f.width, f.height) } }
            val motion = com.slesdrafts.slengine.vision.GridScroll()
            val shadedDraft = com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer().analyze(
                com.slesdrafts.slengine.vision.core.RgbaFrame().also { it.copyFromArgb(again.pixels, again.width, again.height) })
            assertTrue("$name shaded: ${shadedDraft.diagnosticSummary}", shadedDraft.isDraftScreen)
            for (frame in listOf(f, again, f)) {
                motion.next(f.width, f.height, finder.grid(a, f.width, f.height)!!, emptyList()) { x, y ->
                    val p = frame.pixels[y * f.width + x]
                    ((p shr 16 and 255) * 2 + (p shr 8 and 255) * 5 + (p and 255)) shr 3
                }
                assertEquals("Drawing or removing the marks must not move or lose the grid", listOf(0, 0, 0), listOf(motion.totalX, motion.total, motion.epoch))
            }
            System.getenv("SLES_SHOTS")?.let { d ->
                val big = BitmapFactory.decodeFile(File(TestAssets.screensDir, "$name.jpg").path).copy(Bitmap.Config.ARGB_8888, true)
                val full = big.copy(Bitmap.Config.ARGB_8888, true)
                paint(full, GridShade.LIGHT)
                File(d, "marks-full-$name.png").outputStream().use { full.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val plain = big.copy(Bitmap.Config.ARGB_8888, true)
                paint(plain, GridShade.OFF)
                File(d, "marks-plain-$name.png").outputStream().use { plain.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val ranks = big.copy(Bitmap.Config.ARGB_8888, true)
                paint(ranks, GridShade.OFF, com.slesdrafts.slengine.model.MarkStyle.RANK)
                File(d, "marks-ranks-$name.png").outputStream().use { ranks.compress(Bitmap.CompressFormat.PNG, 100, it) }
                paint(big, GridShade.DARK)
                File(d, "marks-$name.png").outputStream().use { big.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            assertEquals("$name with marks", tips.keys, finder.find(again, a, tips.keys, emptyList()).map { it.key }.toSet())
            assertEquals("$name with marks", tips.keys, com.slesdrafts.slengine.vision.GridFinder(json).let { g -> repeat(3) { g.find(again, a, tips.keys, emptyList()) }; g.find(again, a, tips.keys, emptyList()) }.map { it.key }.toSet())
        }
    }

    @Test fun teamExampleUsesTheActualPreviewRenderer() {
        val s = PreviewView.example(SlengineSettings(english = true, reduceMotion = true, overlayStyle = OverlayStyle.FROST), PreviewScene.Team)
        val tip = com.slesdrafts.slengine.service.teamTip(s)!!
        assertEquals("NEXT · TEAM · LOCAL", tip.label)
        assertEquals(listOf("MAX", "COLT"), tip.keys)
        assertTrue(tip.preview && s.evaluation == null && s.snapshot!!.currentTurnTeam == TeamColor.RED)
        assertTrue(s.quickTeam!!.board.currentTurnTeam == TeamColor.BLUE)
    }

    /** Test-only key for deliberately constructed UI fixtures; never used to trust real responses. */
    private fun taggedFrostFixture(state: OverlayHudState): OverlayHudState {
        val board = state.snapshot ?: return state
        return state.copy(strictLiveAdvice = true,
            evaluation = state.evaluation?.copy(requestKey = com.slesdrafts.slengine.engine.adviceRequestKey(state, board)),
            quickTeam = state.quickTeam?.let { it.copy(requestKey = com.slesdrafts.slengine.engine.adviceRequestKey(state, it.board)) }
        )
    }

    @Test fun frostKeepsRankedSuggestionsVisibleWhenTeamPreviewChanges() {
        assertEquals(OverlayStyle.FROST, OverlayStyle.of("frost"))
        assertEquals(OverlayStyle.INSEL, OverlayStyle.of("insel"))
        assertEquals(OverlayStyle.KLASSISCH, OverlayStyle.of(""))
        assertEquals("hud_scale_frost", OverlayStyle.FROST.scaleKey)
        val current = draft(1, 1).copy(myBlueSlot = 0)
        val next = current.copy(redPicks = listOf("NAJIA", "BERRY"))
        val recs = listOf("RICO", "LOU", "COLT").map {
            com.slesdrafts.slengine.model.PickRecommendation(it, BrawlerCatalog.displayName(it), .57)
        }
        val eval = com.slesdrafts.slengine.model.SlengineEvaluation(current.mapKey, .5, .8, TeamColor.RED, recs, emptyList())
        val ready = taggedFrostFixture(OverlayHudState(isLiveActive = true, snapshot = current, evaluation = eval,
            settings = SlengineSettings(english = true, reduceMotion = true, overlayStyle = OverlayStyle.FROST)))
        val v = view(OverlayStyle.FROST, ready)
        val initial = windows(v)
        assertEquals(3, v.styles.model().moves.size)
        val withTip = taggedFrostFixture(ready.copy(quickTeam = com.slesdrafts.slengine.engine.QuickTeam(current.changeSignature, next, listOf("MAX", "SANDY"))))
        val columns = com.slesdrafts.slengine.service.frostAdviceColumns(com.slesdrafts.slengine.engine.classifyDraftAdvice(withTip))
        assertEquals(null, columns.own)
        assertEquals("Max + Sandy", columns.teammates?.names)
        assertEquals("NEXT · TEAM · LOCAL", com.slesdrafts.slengine.service.teamTip(withTip)?.label)
        v.updateState(withTip)
        val shown = windows(v)
        shot("frost-gleich", v)
        assertEquals(initial.width to initial.height, shown.width to shown.height)
        assertTrue("The new advice must change the actual renderer", !initial.sameAs(shown))
        val panelY = kotlin.math.ceil(initial.height * 88.0 / 200.0).toInt()
        fun ranking(b: Bitmap) = Bitmap.createBitmap(b, 0, panelY, b.width, b.height - panelY)
        assertTrue("Team preview must not erase or cover the current ranking", ranking(initial).sameAs(ranking(shown)))
        v.updateState(ready)
        assertTrue("Stale team preview must clear immediately", initial.sameAs(windows(v)))
    }

    @Test fun frostKeepsPersonalRankingAndConfirmedDoublePickCardSeparate() {
        val board = draft(1, 2).copy(myBlueSlot = 1)
        val recs = listOf("RICO" to "LOU", "COLT" to "SANDY", "BYRON" to "GUS").map {
            com.slesdrafts.slengine.model.PickRecommendation(it.first, BrawlerCatalog.displayName(it.first), .57,
                partnerKey = it.second, partnerName = BrawlerCatalog.displayName(it.second))
        }
        val evaluation = com.slesdrafts.slengine.model.SlengineEvaluation(board.mapKey, .5, .8, TeamColor.BLUE, recs, emptyList())
        val s = taggedFrostFixture(OverlayHudState(isLiveActive = true, snapshot = board, evaluation = evaluation,
            settings = SlengineSettings(english = true, reduceMotion = true, overlayStyle = OverlayStyle.FROST)))
        val columns = com.slesdrafts.slengine.service.frostAdviceColumns(com.slesdrafts.slengine.engine.classifyDraftAdvice(s))
        assertEquals("Rico", columns.own?.names)
        assertEquals("Lou", columns.teammates?.names)
        assertEquals("YOU + MATE", com.slesdrafts.slengine.service.teamTip(s)?.label)
        val v = view(OverlayStyle.FROST, s)
        val actual = windows(v)
        assertEquals(3, v.styles.model().moves.size)
        val pixels = IntArray(actual.width * actual.height)
        actual.getPixels(pixels, 0, actual.width, 0, 0, actual.width, actual.height)
        assertTrue("Confirmed duo is drawn in the visible Frost window", pixels.any { p ->
            android.graphics.Color.alpha(p) > 180 && android.graphics.Color.red(p) > 140 &&
                android.graphics.Color.green(p) > 190 && android.graphics.Color.blue(p) < 135 })
        assertEquals(1, v.parts().size)
        // A confirmed pair is never replaced with the old card over the ranking.
        v.updateState(s.copy(isLiveActive = false))
        val personal = windows(v)
        val y = kotlin.math.ceil(actual.height * 88.0 / 200.0).toInt()
        assertTrue(Bitmap.createBitmap(actual, 0, y, actual.width, actual.height - y).sameAs(
            Bitmap.createBitmap(personal, 0, y, personal.width, personal.height - y)))
    }

    @Test fun frostKeepsChuckOwnedAndDoesNotInventTeammateForSingleChoice() {
        val board = draft(1, 2).copy(myBlueSlot = 1)
        val recs = listOf("CHUCK", "RICO", "LOU").map {
            com.slesdrafts.slengine.model.PickRecommendation(it, BrawlerCatalog.displayName(it), .57)
        }
        val eval = com.slesdrafts.slengine.model.SlengineEvaluation(board.mapKey, .5, .8, TeamColor.BLUE, recs, emptyList())
        val ready = taggedFrostFixture(OverlayHudState(isLiveActive = true, snapshot = board, evaluation = eval,
            settings = SlengineSettings(english = true, reduceMotion = true, overlayStyle = OverlayStyle.FROST)))
        val columns = com.slesdrafts.slengine.service.frostAdviceColumns(com.slesdrafts.slengine.engine.classifyDraftAdvice(ready))
        assertEquals("Chuck", columns.own?.names)
        assertEquals(null, columns.teammates)
        val v = view(OverlayStyle.FROST, ready)
        windows(v)
        assertEquals(listOf("CHUCK", "RICO", "LOU"), v.styles.model().moves.map { it.key })
        v.updateState(ready.copy(snapshot = board.copy(myBlueSlot = 0))) // old evaluation no longer belongs to the user's slot
        windows(v)
        assertTrue(v.styles.model().moves.isEmpty())
    }

    @Test fun frostUpdatesCurrentRankingImmediately() {
        val board = draft(2, 2)
        fun rec(key: String) = com.slesdrafts.slengine.model.PickRecommendation(key, BrawlerCatalog.displayName(key), .57)
        val eval = com.slesdrafts.slengine.model.SlengineEvaluation(board.mapKey, .5, .8, TeamColor.BLUE, listOf(rec("RICO"), rec("LOU")), emptyList())
        val first = taggedFrostFixture(OverlayHudState(isLiveActive = true, snapshot = board, evaluation = eval,
            settings = SlengineSettings(english = true, reduceMotion = false, overlayStyle = OverlayStyle.FROST)))
        val v = view(OverlayStyle.FROST, first)
        val before = windows(v)
        val changed = taggedFrostFixture(first.copy(evaluation = eval.copy(picks = listOf(rec("CHUCK"), rec("COLT")))))
        v.updateState(changed)
        val after = windows(v)
        assertEquals(listOf("CHUCK", "COLT"), v.styles.model().moves.map { it.key })
        assertTrue("First rendered frame contains updated ranking", !before.sameAs(after))
    }

    @Test fun frostDisplaysOnlyActualTopRankingReason() {
        val board = draft(2, 2)
        val top = com.slesdrafts.slengine.model.PickRecommendation("RICO", "Rico", .57)
        val alternative = com.slesdrafts.slengine.model.PickRecommendation("LOU", "Lou", .55, reasons = listOf("Alternative reason"))
        val evaluation = com.slesdrafts.slengine.model.SlengineEvaluation(board.mapKey, .5, .8, TeamColor.BLUE,
            listOf(top, alternative), emptyList())
        val plain = taggedFrostFixture(OverlayHudState(isLiveActive = true, snapshot = board, evaluation = evaluation,
            settings = SlengineSettings(english = true, reduceMotion = true, overlayStyle = OverlayStyle.FROST)))
        val v = view(OverlayStyle.FROST, plain)
        val noReason = windows(v)
        assertEquals("", v.styles.model().top.reason)
        val reasons = listOf(" ", "Strong on this map\nwith this team", "Other reason")
        v.updateState(taggedFrostFixture(plain.copy(evaluation = evaluation.copy(picks = listOf(top.copy(reasons = reasons), alternative)))))
        assertEquals("Strong on this map with this team · Other reason", v.styles.model().top.reason)
        val withReason = windows(v)
        assertEquals(noReason.width to noReason.height, withReason.width to withReason.height)
        val start = kotlin.math.floor(noReason.height * 127.0 / 200.0).toInt()
        val end = kotlin.math.ceil(noReason.height * 144.0 / 200.0).toInt()
        fun strip(b: Bitmap) = Bitmap.createBitmap(b, 0, start, b.width, end - start)
        assertTrue("Actual server reason is rendered between ranked rows", !strip(noReason).sameAs(strip(withReason)))
        fun above(b: Bitmap) = Bitmap.createBitmap(b, 0, 0, b.width, start)
        fun below(b: Bitmap) = Bitmap.createBitmap(b, 0, end, b.width, b.height - end)
        assertTrue("Reason must not change team advice or the top-ranked row", above(noReason).sameAs(above(withReason)))
        assertTrue("Reason must not cover the other ranked rows", below(noReason).sameAs(below(withReason)))
        v.updateState(plain)
        assertTrue("An absent reason clears the reserved line", noReason.sameAs(windows(v)))
    }

    /** Every brawler under every mark: one that is lost would make its mark flicker, and another one must never take its place. */
    @Test fun marksLoseNobody() {
        com.slesdrafts.slengine.vision.TestAssets.loadReferences()
        val json = File("src/main/assets/grid-ref.json").readText()
        val lost = ArrayList<String>()
        for ((name, names) in com.slesdrafts.slengine.vision.GridFinderTest().visible) {
            val f = TestAssets.liveFrame("$name.jpg")
            val a = com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer().analyze(com.slesdrafts.slengine.vision.core.RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }).areas!!
            val all = names.split(" ")
            val finder = com.slesdrafts.slengine.vision.GridFinder(json)
            repeat(4) { finder.find(f, a, all, emptyList()) }
            val found = finder.find(f, a, all, emptyList())
            for (style in com.slesdrafts.slengine.model.MarkStyle.entries) for (mark in GridMark.entries) for (shade in listOf(GridShade.OFF, GridShade.LIGHT)) {
                val on = Bitmap.createBitmap(f.pixels, f.width, f.height, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
                val v = com.slesdrafts.slengine.service.GridMarks.MarkView(ctxForMarks(), f.width, f.height, finder.grid(a, f.width, f.height)!!)
                v.layout(0, 0, f.width, f.height)
                v.update(found.associate { it.key to it.cell }, found.associate { it.key to com.slesdrafts.slengine.service.GridTip(mark, 1f, if (mark == GridMark.BEST) 1 else 2, "+4.6") }, shade, null, style)
                assertEquals(found.size, finder.find(f, a, all, emptyList()).size)
                val c = Canvas(on)
                c.saveLayerAlpha(null, 204); v.draw(c); c.restore()
                val again = com.slesdrafts.slengine.vision.ArgbFrameBuffer().also { it.width = f.width; it.height = f.height; it.pixels = IntArray(f.width * f.height).also { p -> on.getPixels(p, 0, f.width, 0, 0, f.width, f.height) } }
                val g = finder.find(again, a, all, emptyList(), marks = found.associate { it.key to it.cell }).associateBy { it.key }
                for (x in found) {
                    val y = g[x.key]
                    if (y == null) lost += "$name $style $mark $shade ${x.key}"
                    else if (Math.abs(y.cell.x - x.cell.x) > x.cell.width * .06 || Math.abs(y.cell.y - x.cell.y) > x.cell.height * .06) lost += "$name $style $mark $shade ${x.key} moved"
                }
            }
        }
        assertEquals(emptyList<String>(), lost)
    }

    @Test fun gridScoreMatchesTheHud() {
        val state = base(draft(2, 2), "pick", true)
        val evaluation = state.evaluation!!
        val pick = evaluation.picks.first()
        val tip = com.slesdrafts.slengine.service.gridTips(state).getValue(pick.key)
        assertEquals(GridMark.BEST, tip.mark)
        assertEquals("+6.1", tip.score)
        assertEquals("+6,1", com.slesdrafts.slengine.service.gridTips(state.copy(settings = state.settings.withLanguage("de"))).getValue(pick.key).score)
    }

    private fun ctxForMarks() = ApplicationProvider.getApplicationContext<Application>()

    /** Looks by players stand behind ours, each with the name of its maker. */
    @Test fun playersLooks() {
        val by = OverlayStyle.entries.map { it.by }
        assertTrue(by.dropWhile { it == null }.all { !it.isNullOrBlank() })
        assertEquals("Articuno227", OverlayStyle.of("frost").by)
    }

    /** The other looks keep what their users know: the team advice belongs to Frost. */
    @Test fun teamAdviceOnlyInFrost() {
        val board = draft(1, 2)
        val s = taggedFrostFixture(OverlayHudState(isLiveActive = true, snapshot = board, settings = SlengineSettings(english = true, reduceMotion = true),
            quickTeam = com.slesdrafts.slengine.engine.QuickTeam(board.changeSignature, board, listOf("RICO", "LOU"))))
        for (style in OverlayStyle.entries) {
            val own = s.copy(settings = s.settings.copy(overlayStyle = style))
            assertEquals(style.id, style == OverlayStyle.FROST, com.slesdrafts.slengine.service.teamTip(own) != null)
            if (style != OverlayStyle.FROST) assertTrue(style.id, windows(view(style, own)).sameAs(windows(view(style, own.copy(quickTeam = null)))))
        }
    }
}
