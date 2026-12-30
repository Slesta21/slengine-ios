package com.slesdrafts.slengine.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.map.Mapper
import com.slesdrafts.slengine.engine.SavedDraft
import com.slesdrafts.slengine.engine.SlengineApiClient
import com.slesdrafts.slengine.model.BanRecommendation
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.EloEstimate
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.SlesLang
import com.slesdrafts.slengine.model.TeamColor
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import androidx.compose.foundation.layout.fillMaxSize
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real screens from real server answers. With SLES_SHOTS=<dir> the pictures are saved there,
 * with SLES_PORTRAITS / SLES_FIGURES / SLES_MAPS=<dir> the pictures come from local files (`<brawlifyId>.png`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h1750dp-xhdpi")
class MainScreenShotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val blue = listOf("MANDY", "MAX", "VINCE")
    private val red = listOf("NAJIA", "BERRY", "BROCK")
    private val bans = listOf("MORTIS", "CROW", "EDGAR", "GRAY", "PIPER")

    @Before fun images() {
        fun dir(url: String) = System.getenv(if ("/model/" in url || "/figur-" in url) "SLES_FIGURES" else if ("/maps/" in url) "SLES_MAPS" else "SLES_PORTRAITS") ?: "/nirgends"
        com.slesdrafts.slengine.engine.BuildAdvice.load(File("src/main/assets/builds.json").readText())
        com.slesdrafts.slengine.model.FigureCatalog.load(File("src/main/assets/figuren.json").readText())
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        Coil.setImageLoader(
            ImageLoader.Builder(ctx).allowHardware(false).dispatcher(Dispatchers.Unconfined).interceptorDispatcher(Dispatchers.Unconfined).components {
                add(Mapper<String, File> { url, _ -> if (url.startsWith("http")) File(dir(url), url.substringAfterLast('/')) else null })
            }.build()
        )
    }

    private fun draft(a: Int, b: Int, ban: Int = 5) = DraftSnapshot(
        "BELLESROCK", "Belle's Rock", "KNOCKOUT", if (a + b == 6) DraftPhase.FINISHED else if (a + b == 0) DraftPhase.BAN else DraftPhase.PICK, TeamColor.BLUE,
        blue.take(a), red.take(b), bans.take(ban), bans.take(minOf(3, ban)), bans.take(ban).drop(3), myBlueSlot = 2
    )

    private fun eval(file: String, d: DraftSnapshot, english: Boolean = false): SlengineEvaluation {
        val json = javaClass.getResource("/ui/$file.json")!!.readText()
        return SlengineApiClient.parseGetResponse(JSONObject(json), d, d.currentTurnTeam, SlengineSettings(english = english))
    }

    private val history = listOf(
        PickHistoryEntry("MANDY", TeamColor.BLUE, 1, PickGrade.BRILL, 1, 2.1, null, 0.0, 0.521),
        PickHistoryEntry("NAJIA", TeamColor.RED, 2, PickGrade.FEHL, 14, -9.6, "THUNDERFROGS", 0.096, 0.571),
        PickHistoryEntry("BERRY", TeamColor.RED, 3, PickGrade.OK, 6, 1.9, null, 0.02, 0.552),
        PickHistoryEntry("MAX", TeamColor.BLUE, 4, PickGrade.KOMF, 9, 0.9, "EDGAR", 0.05, 0.561),
        PickHistoryEntry("VINCE", TeamColor.BLUE, 5, PickGrade.BEST, 1, 6.1, null, 0.001, 0.62),
        PickHistoryEntry("BROCK", TeamColor.RED, 6, PickGrade.UNG, 8, -4.4, "LOU", 0.06, 0.664)
    )

    private val account = ConnectedAccount("TEST", "Testspieler", 61234, 9400, 7, mapOf("MANDY" to 11, "MAX" to 11), emptySet())

    /** Draws until the texts in the previews have faded in. */
    private fun settle() = repeat(12) {
        rule.runOnUiThread { rule.activity.window.decorView.run { draw(android.graphics.Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))) } }
        org.robolectric.shadows.ShadowLooper.idleMainLooper(60, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun shot(name: String, state: OverlayHudState, expect: String, panel: Panel = Panel.None, tab: Tab = Tab.Draft) {
        rule.setContent { SlengineTheme(state.settings.english, state.settings.language) { MainContent(state, true, null, MainActions(), panel, tab) } }
        rule.waitForIdle()
        assertTrue("„$expect“ fehlt", rule.onAllNodesWithText(expect, substring = true).fetchSemanticsNodes().isNotEmpty())
        picture(name)
    }

    private fun picture(name: String) {
        val out = System.getenv("SLES_SHOTS") ?: return
        settle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun connect() = shot("ich-neu", OverlayHudState(), "Dein Profil", tab = Tab.Me)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun waiting() {
        val update = com.slesdrafts.slengine.update.AppUpdate("1.1.99", popup = true)
        shot("warten", OverlayHudState(isLiveActive = true, update = update), "Live läuft", tab = Tab.Live)
        rule.onNodeWithText("Jetzt aktualisieren").assertDoesNotExist()
        rule.onNodeWithText("Neue Version da").assertDoesNotExist()
    }
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun startPhone() = shot("start-handy", OverlayHudState(), "Live starten", tab = Tab.Live)
    private fun update(name: String, u: com.slesdrafts.slengine.update.AppUpdate, expect: String) = shot("update-$name", OverlayHudState(update = u), expect, tab = Tab.Live)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun updateOffer() = update("da", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18), "Aktualisieren")
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun popupOffer() = update("popup", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, popup = true), "Jetzt aktualisieren")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun popupRight() = update("popup-recht", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, com.slesdrafts.slengine.update.AppUpdate.Step.RIGHT, popup = true), "Später")
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun popupLoads() = update("popup-laden", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, com.slesdrafts.slengine.update.AppUpdate.Step.LOADING, 43, popup = true), "43 %")
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun popupInstalls() = update("popup-install", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, com.slesdrafts.slengine.update.AppUpdate.Step.INSTALLING, 100, popup = true), "Fast fertig")
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun popupDone() = update("popup-fertig", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 0, com.slesdrafts.slengine.update.AppUpdate.Step.DONE, popup = true), "Slengine ist aktuell")
    @Test @Config(qualifiers = "w800dp-h360dp-land-xhdpi") fun popupSideways() = update("popup-quer", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, popup = true), "Jetzt aktualisieren")
    @Test fun noPopupOverADraft() {
        val u = com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, popup = true)
        update("popup-draft", OverlayHudState(snapshot = draft(2, 2), update = u))
        assertTrue(rule.onAllNodesWithText("Jetzt aktualisieren").fetchSemanticsNodes().isEmpty())
    }
    private fun update(name: String, s: OverlayHudState) = shot(name, s, "Slesdrafts")
    @Test @Config(qualifiers = "w320dp-h700dp-xhdpi") fun updateRight() = update("recht", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, com.slesdrafts.slengine.update.AppUpdate.Step.RIGHT), "Weiter")
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun updateLoads() = update("laden", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, com.slesdrafts.slengine.update.AppUpdate.Step.LOADING, 43), "43 %")
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun updateFails() = update("fehler", com.slesdrafts.slengine.update.AppUpdate("1.1.140", 18, problem = com.slesdrafts.slengine.update.AppUpdate.Problem.BLOCKED), "Nochmal")
    @Test @Config(qualifiers = "w820dp-h1180dp-xhdpi") fun tablet() = draft(2, 2).let { shot("tablet", OverlayHudState(snapshot = it, evaluation = eval("pick", it), pickHistory = history.take(4)), "Matchups") }
    @Test @Config(qualifiers = "w1280dp-h800dp-land-hdpi") fun tabletWide() = draft(2, 2).let { shot("tablet-quer", OverlayHudState(snapshot = it, evaluation = eval("pick", it), pickHistory = history.take(4), account = account), "Matchups") }
    @Test @Config(qualifiers = "w1280dp-h800dp-land-hdpi") fun tabletWideStart() = shot("tablet-quer-start", OverlayHudState(), "Live starten", tab = Tab.Live)
    @Test @Config(qualifiers = "w1280dp-h800dp-land-hdpi") fun tabletWideSettings() = shot("tablet-quer-einst", OverlayHudState(account = account), "Einstellungen", tab = Tab.Settings)
    @Test @Config(qualifiers = "w1280dp-h800dp-land-hdpi") fun tabletWideOverlay() = shot("tablet-quer-overlay", OverlayHudState(), "Verhalten", tab = Tab.Overlay)
    /** The label stands under exactly one look: Island on phones, also held sideways, Classic on tablets. */
    private fun recommended(name: String, style: String, other: String) {
        language("it") { shot(name, OverlayHudState(settings = SlengineSettings().withLanguage("it")), "Consigliato", tab = Tab.Overlay) }
        val tag = rule.onAllNodesWithText("Consigliato", substring = true).fetchSemanticsNodes()
        assertEquals(1, tag.size)
        val text = tag.single().config.toString()
        assertTrue(text, text.contains(style) && !text.contains(other))
    }
    @Test @Config(qualifiers = "sw400dp-w400dp-h1500dp-xhdpi") fun recommendedPhone() = recommended("stile-telefono", "Isola", "Classico")
    @Test @Config(qualifiers = "sw800dp-w800dp-h1500dp-hdpi") fun recommendedTablet() = recommended("stile-tablet", "Classico", "Isola")

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun largeOverlayControls() = language("it") {
        val s = SlengineSettings(overlayStyle = OverlayStyle.SOCKEL, reduceMotion = true).withLanguage("it")
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                SlengineTheme(s.english, s.language) { MainContent(OverlayHudState(settings = s), true, null, MainActions(), initialTab = Tab.Overlay) }
            }
        }
        rule.onNodeWithText("Pick").assertIsSelected().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("Valutazione").assertIsDisplayed()
        rule.onNodeWithText("Stile").assertIsSelected().assertIsDisplayed()
        picture("stile-grande")
    }

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun compareLooks() = language("it") {
        var s by mutableStateOf(SlengineSettings().withLanguage("it"))
        rule.setContent { SlengineTheme(s.english, s.language) { OverlayPage(s) { s = it(s) } } }
        rule.onNodeWithText("Fase ban").performClick()
        rule.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(5)
        rule.onNodeWithText("Stratega").performClick()
        rule.waitForIdle()
        assertEquals(OverlayStyle.STRATEGE, s.overlayStyle)
        rule.onNodeWithText("Fase ban").assertIsSelected().assertIsDisplayed()
        rule.onNodeWithContentDescription("Anteprima overlay: Stratega").assertIsDisplayed()
        rule.onNodeWithText("Il tuo pick").performClick()
        rule.onNodeWithText("Il tuo pick").assertIsSelected()
        rule.onNodeWithText("Fase ban").performClick()
        rule.onNodeWithText("Fase ban").assertIsSelected()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-hdpi") fun tabletWideHistory() = shot("tablet-quer-verlauf", OverlayHudState(savedDrafts = saved()), "Letzte Drafts", tab = Tab.History)
    @Test @Config(qualifiers = "w800dp-h1280dp-hdpi") fun tabletStart() = shot("tablet-start", OverlayHudState(), "Live starten", tab = Tab.Live)
    @Test fun start() = shot("start", OverlayHudState(snapshot = draft(0, 0, 0)), "Live starten", tab = Tab.Live)

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayHome() = language("it") {
        val settings = SlengineSettings(markGrid = true, overlayStyle = OverlayStyle.INSEL).withLanguage("it")
        shot("live-it", OverlayHudState(settings = settings), "Avvia live", tab = Tab.Live)
        assertTrue(rule.onAllNodesWithText("Manuale").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("Migliore in grande").assertIsSelected().assertHeightIsAtLeast(48.dp)
        rule.onAllNodesWithText("Fase ban").onLast().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Fase ban").assertIsSelected()
        picture("live-ban-it")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun overlayHomeLargeText() = language("it") {
        val settings = SlengineSettings(markGrid = true, overlayStyle = OverlayStyle.STRATEGE).withLanguage("it")
        var state by mutableStateOf(OverlayHudState(settings = settings))
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                SlengineTheme(settings.english, settings.language) { MainContent(state, true, null, MainActions()) }
            }
        }
        rule.onNodeWithText("Avvia live").assertIsDisplayed()
        rule.onNodeWithText("Recenti").assertIsDisplayed()
        rule.onNodeWithText("Opzioni").assertIsDisplayed()
        rule.onNodeWithText("Il tuo pick").assertIsSelected().assertHeightIsAtLeast(48.dp)
        picture("live-large-it")
        state = state.copy(isLiveActive = true)
        rule.onNodeWithText("Interrompi").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("Mostra overlay").assertIsDisplayed()
        picture("live-large-on-it")
    }

    @Test @Config(qualifiers = "ldrtl-w360dp-h800dp-xhdpi") fun overlayHomeArabic() = language("ar") {
        val settings = SlengineSettings(markGrid = true, overlayStyle = OverlayStyle.INSEL).withLanguage("ar")
        shot("live-home-ar", OverlayHudState(settings = settings), "ابدأ البث", tab = Tab.Live)
        val ban = rule.onNodeWithText("مرحلة الحظر").fetchSemanticsNode()
        val pick = rule.onNodeWithText("اختيارك").fetchSemanticsNode()
        assertTrue(ban.boundsInRoot.left > pick.boundsInRoot.left)
    }

    @Test @Config(qualifiers = "w800dp-h1280dp-hdpi") fun overlayHomePortraitTablet() = language("it") {
        val settings = SlengineSettings(markGrid = true, overlayStyle = OverlayStyle.KLASSISCH).withLanguage("it")
        shot("live-portrait-it", OverlayHudState(settings = settings), "Avvia live", tab = Tab.Live)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-hdpi") fun overlayHomeTablet() = language("it") {
        val settings = SlengineSettings(markGrid = true, markDim = true, overlayStyle = OverlayStyle.KLASSISCH).withLanguage("it")
        shot("live-tablet-it", OverlayHudState(settings = settings), "Avvia live", tab = Tab.Live)
    }

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayRunning() = language("it") {
        val d = draft(2, 2)
        val settings = SlengineSettings(markGrid = true, overlayStyle = OverlayStyle.STRATEGE).withLanguage("it")
        shot("live-on-it", OverlayHudState(isLiveActive = true, settings = settings, snapshot = d, evaluation = eval("pick", d)), "Mostra overlay", tab = Tab.Live)
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun liveControlsFollowCapture() = language("en") {
        val settings = SlengineSettings(english = true)
        var state by mutableStateOf(OverlayHudState(settings = settings))
        var allowed by mutableStateOf(false)
        val calls = mutableListOf<String>()
        val actions = MainActions(onRequestOverlayPermission = { calls += "permission" }, onStartLive = { calls += "start" },
            onOpenGame = { calls += "game" }, onShowOverlay = { calls += "show" }, onStopLive = { calls += "stop" })
        rule.setContent { SlengineTheme(true, "en") { MainContent(state, allowed, null, actions) } }
        fun tap(label: String) = rule.onAllNodesWithText(label).onLast().performClick()
        tap("Start live")
        allowed = true
        tap("Start live")
        state = state.copy(isLiveActive = true, captureProblem = com.slesdrafts.slengine.service.CaptureWatch.Problem.BLACK)
        assertTrue(rule.onAllNodesWithText("Restart Live and share the whole screen").fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Your pick").fetchSemanticsNodes().isEmpty())
        state = state.copy(snapshot = draft(2, 2), captureProblem = com.slesdrafts.slengine.service.CaptureWatch.Problem.NONE)
        tap("Open Brawl Stars")
        tap("Show overlay")
        tap("Stop")
        state = state.copy(isLiveActive = false)
        assertTrue(rule.onAllNodesWithText("Stop").fetchSemanticsNodes().isEmpty())
        assertEquals(listOf("permission", "start", "game", "show", "stop"), calls)
    }

    @Test fun live() {
        val d = draft(2, 2)
        shot("live", OverlayHudState(isLiveActive = true, statusText = "Liest den Draft", snapshot = d, evaluation = eval("pick", d), pickHistory = history.take(4), account = account), "Bester Zug")
    }

    @Test fun double() {
        val d = draft(1, 2)
        shot("duo", OverlayHudState(snapshot = d, evaluation = eval("duo", d), pickHistory = history.take(3)), "Weitere Picks")
    }

    @Test fun enemyEnglish() {
        val d = draft(3, 2)
        shot("gegner", OverlayHudState(snapshot = d, evaluation = eval("p6", d, true), pickHistory = history.take(5), settings = SlengineSettings(english = true)), "Enemy turn")
    }

    private fun language(code: String, body: () -> Unit) {
        SlesLang.load(File("src/main/assets/sprachen.json").readText()); SlesLang.set(code)
        try { body() } finally { SlesLang.set("de") }
    }

    private fun live(code: String, expect: String) = language(code) {
        val d = draft(2, 2)
        val s = SlengineSettings().withLanguage(code)
        shot("live-$code", OverlayHudState(isLiveActive = true, statusText = "", snapshot = d, evaluation = eval("pick", d, true), pickHistory = history.take(4), account = account, settings = s), expect)
    }

    @Test fun polish() = live("pl", "%")
    @Test fun japanese() = live("ja", "%")
    @Test fun chinese() = live("zh", "%")
    @Test fun chineseSettings() = language("zh") { shot("einst-zh", OverlayHudState(snapshot = draft(0, 0, 0), settings = SlengineSettings().withLanguage("zh")), "简体中文", tab = Tab.Settings) }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun japaneseOverlay() = language("ja") { shot("overlay-ja", OverlayHudState(snapshot = draft(0, 0, 0), settings = SlengineSettings().withLanguage("ja")), "オーバーレイ", tab = Tab.Overlay) }
    @Test fun korean() = live("ko", "%")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun koreanSettings() = language("ko") { shot("einst-ko", OverlayHudState(snapshot = draft(0, 0, 0), settings = SlengineSettings().withLanguage("ko")), "한국어", tab = Tab.Settings) }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun koreanOverlay() = language("ko") { shot("overlay-ko", OverlayHudState(snapshot = draft(0, 0, 0), settings = SlengineSettings().withLanguage("ko")), "오버레이", tab = Tab.Overlay) }
    @Test fun arabic() = live("ar", "%")
    @Test fun arabicKeepsTheSignInFront() = language("ar") {
        assertEquals("\u200E+2.1\u200E", shownPoints(0.021, true))
        SlesLang.set("en")
        assertEquals("+2.1", shownPoints(0.021, true))
    }
    @Test fun russian() = live("ru", "%")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun russianSettings() = language("ru") { shot("einst-ru", OverlayHudState(snapshot = draft(0, 0, 0), settings = SlengineSettings().withLanguage("ru")), "Русский", tab = Tab.Settings) }
    @Test fun spanishStart() = language("es") { shot("start-es", OverlayHudState(snapshot = draft(0, 0, 0), settings = SlengineSettings().withLanguage("es")), "Iniciar en vivo", tab = Tab.Live) }
    @Test fun ukrainianSettings() = language("uk") { shot("einst-uk", OverlayHudState(snapshot = draft(0, 0, 0), settings = SlengineSettings().withLanguage("uk")), "Українська", tab = Tab.Settings) }

    @Test fun hudTurkish() = language("tr") {
        val d = draft(2, 2)
        hud("hud-tr", OverlayHudState(isLiveActive = true, snapshot = d, evaluation = eval("pick", d, true), pickHistory = history.take(4), settings = SlengineSettings().withLanguage("tr")))
    }
    @Test fun hudRussian() = language("ru") {
        val d = draft(2, 2)
        hud("hud-ru", OverlayHudState(isLiveActive = true, snapshot = d, evaluation = eval("pick", d, true), pickHistory = history.take(4), settings = SlengineSettings().withLanguage("ru")))
    }
    @Test fun hudArabic() = language("ar") {
        com.slesdrafts.slengine.model.MapCatalog.loadShownNames(File("src/main/assets/map-namen.json").readText())
        val d = draft(2, 2)
        hud("hud-ar", OverlayHudState(isLiveActive = true, snapshot = d, evaluation = eval("pick", d, true), pickHistory = history.take(4), settings = SlengineSettings().withLanguage("ar")))
    }

    @Test fun ban() {
        val d = draft(0, 0, 3)
        val b = listOf("THUNDERFROGS", "VINCE", "EDGAR", "BROCK").map { BanRecommendation(it, BrawlerCatalog.displayName(it), "stark auf dieser Map", 0.2) }
        shot("ban", OverlayHudState(snapshot = d, evaluation = eval("ban", d).copy(picks = emptyList(), bans = b)), "Gute Bans")
    }

    @Test fun finished() {
        val d = draft(3, 3)
        shot("fertig", OverlayHudState(snapshot = d, evaluation = eval("ende", d), pickHistory = history, account = account, eloEstimate = EloEstimate(listOf(48, 31, -22, -41), true, "")), "Draft-Zeugnis")
    }

    private fun hud(name: String, state: OverlayHudState, before: OverlayHudState = state) {
        rule.setContent { }
        val v = com.slesdrafts.slengine.service.FloatingHudView(rule.activity, { _, _ -> }, { _, _ -> }, {}, {}, {}, {})
        rule.runOnUiThread { v.updateState(before); v.updateState(state) }
        repeat(10) { Thread.sleep(80); org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS) }
        rule.runOnUiThread {
            val (w, h) = v.desiredSizePx()
            v.layout(0, 0, w, h)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            System.getenv("SLES_SHOTS")?.let { File(it, "$name.png").outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) } }
        }
    }

    /** The notice over the game: both buttons work, and it fits a small phone held upright in the longest language. */
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun liveOffNotice() {
        SlesLang.load(File("src/main/assets/sprachen.json").readText())
        for (l in listOf("de", "en", "it", "uk", "fr", "ru")) for (width in listOf(420, 296)) {
            SlesLang.set(l)
            var started = 0; var closed = 0
            rule.runOnUiThread {
                val v = com.slesdrafts.slengine.service.LiveOffNotice(rule.activity, width < 376, { started++ }, { closed++ })
                v.measure(android.view.View.MeasureSpec.makeMeasureSpec(v.dp(width), android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
                v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                val close = v.getChildAt(v.childCount - 1)
                v.getChildAt(v.childCount - 2).performClick(); close.performClick()
                assertEquals("close stays inside", true, close.right <= v.width)
                val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                v.draw(android.graphics.Canvas(bmp))
                System.getenv("SLES_SHOTS")?.let { File(it, "live-aus-$l-$width.png").outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) } }
            }
            assertEquals(1 to 1, started to closed)
        }
        SlesLang.set("de")
    }

    @Test fun hudPick() = draft(2, 2).let { hud("hud-pick", OverlayHudState(isLiveActive = true, snapshot = it, evaluation = eval("pick", it), pickHistory = history.take(4))) }
    @Test fun hudCompact() = draft(2, 2).let { hud("hud-kompakt", OverlayHudState(isLiveActive = true, snapshot = it, evaluation = eval("pick", it), account = account, settings = SlengineSettings(compactOverlay = true, favoriteBrawlerKeys = listOf("MAX")))) }
    @Test fun hudDouble() = draft(1, 2).let { hud("hud-duo", OverlayHudState(isLiveActive = true, snapshot = it, evaluation = eval("duo", it), account = account, pickHistory = history.take(3), settings = SlengineSettings(onlyPower11 = true, favoriteBrawlerKeys = listOf("MAX")))) }
    @Test fun hudHover() = draft(2, 2).copy(hoveringBlue = "EDGAR").let { hud("hud-auswahl", OverlayHudState(isLiveActive = true, snapshot = it, evaluation = eval("pick", it), pickHistory = history.take(4))) }
    @Test fun hudFigures() = draft(1, 2).let { hud("hud-figuren", OverlayHudState(isLiveActive = true, snapshot = it, evaluation = eval("duo", it), pickHistory = history.take(3), settings = SlengineSettings(overlayFigures = true))) }
    /** Right after an enemy pick: message with its rating for a few seconds. */
    @Test fun hudFresh() = draft(1, 1).let {
        val s = OverlayHudState(isLiveActive = true, snapshot = it, evaluation = eval("duo", it), pickHistory = history.take(2))
        hud("hud-frisch", s, s.copy(pickHistory = history.take(1)))
    }
    @Test fun hudBan() = draft(0, 0, 3).let { d ->
        val b = listOf("THUNDERFROGS", "VINCE", "EDGAR", "BROCK").map { BanRecommendation(it, BrawlerCatalog.displayName(it), "stark auf dieser Map", 0.2) }
        hud("hud-ban", OverlayHudState(isLiveActive = true, snapshot = d, evaluation = eval("ban", d).copy(picks = emptyList(), bans = b)))
    }
    @Test fun hudFinished() = draft(3, 3).let { hud("hud-fertig", OverlayHudState(eloEstimate = EloEstimate(listOf(48, 31, -22, -41), true, ""), isLiveActive = true, snapshot = it, evaluation = eval("ende", it), pickHistory = history)) }

    private fun covered(name: String, n: com.slesdrafts.slengine.service.HudNotice, compact: Boolean = false) = draft(2, 2).let {
        hud(name, OverlayHudState(isLiveActive = true, notice = n, snapshot = it, evaluation = eval("pick", it), pickHistory = history.take(4), settings = SlengineSettings(compactOverlay = compact)))
    }
    @Test fun hudMapUnreadable() = hud("hud-map-unlesbar", OverlayHudState(isLiveActive = true, readingMap = true, mapUnreadable = true))
    @Test fun hudCovered() = covered("hud-verdeckt", com.slesdrafts.slengine.service.HudNotice(com.slesdrafts.slengine.service.HudNotice.Kind.PICK))
    @Test fun hudCoveredMissing() = covered("hud-verdeckt-fehlt", com.slesdrafts.slengine.service.HudNotice(com.slesdrafts.slengine.service.HudNotice.Kind.PICK, 2, true))
    @Test fun hudUnreadable() = covered("hud-unlesbar", com.slesdrafts.slengine.service.HudNotice(com.slesdrafts.slengine.service.HudNotice.Kind.UNREADABLE))
    @Test fun hudCoveredCompact() = covered("hud-verdeckt-kompakt", com.slesdrafts.slengine.service.HudNotice(com.slesdrafts.slengine.service.HudNotice.Kind.BAN, 2), true)

    private fun saved() = listOf(1766480000000, 1766400000000).mapIndexed { i, t ->
        val d = draft(3, 3)
        SavedDraft(t, d.mapKey, d.mapName, d.modeKey, d.firstPick, blue, red, bans, bans.take(3), bans.drop(3), if (i == 0) 66 else 41, history)
    }

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun historyPage() = shot("verlauf", OverlayHudState(snapshot = draft(0, 0, 0), savedDrafts = saved()), "Letzte Drafts", tab = Tab.History)
    @Test @Config(qualifiers = "w400dp-h1300dp-xhdpi") fun settingsPage() = shot("einstellungen", OverlayHudState(snapshot = draft(0, 0, 0), account = account), "Einstellungen", tab = Tab.Settings)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun mePage() = shot("account", OverlayHudState(snapshot = draft(0, 0, 0), account = account), "Masters", tab = Tab.Me)
    private val pro = account.copy(loadedAtMs = System.currentTimeMillis() - 3 * 3_600_000L, brawlerPowers = listOf("EDGAR", "BROCK", "COLT", "MAX", "MANDY", "POCO").associateWith { 11 }, brawlerTrophies = mapOf("EDGAR" to 900, "BROCK" to 1100, "COLT" to 700, "NITA" to 1300))
    private fun filtered(p11: Boolean, fav: Boolean, vararg favs: String) = SlengineSettings(onlyPower11 = p11, onlyFavorites = fav, favoriteBrawlerKeys = favs.toList())
    private fun own(s: SlengineSettings): OverlayHudState {
        val d = draft(2, 2)
        val e = SlengineApiClient.parseGetResponse(JSONObject(javaClass.getResource("/ui/pick.json")!!.readText()), d, d.currentTurnTeam, s, pro.ownedP11Keys, s.favoriteBrawlerKeys.toSet())
        return OverlayHudState(isLiveActive = true, statusText = "Liest den Draft", snapshot = d, evaluation = e, pickHistory = history.take(4), account = pro, settings = s)
    }
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun connectPhone() = shot("ich-verbinden", OverlayHudState(), "Einfügen", tab = Tab.Me)
    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi") fun meFiltered() = shot("ich-filter", own(filtered(true, true, "EDGAR", "NITA", "COLT")), "2 Brawler zur Wahl", tab = Tab.Me)
    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi") fun meBuffies() = own(filtered(true, false).copy(minBuffies = 2)).let {
        val b = it.account!!.copy(brawlerBuffies = mapOf("EDGAR" to 3, "COLT" to 1, "BROCK" to 0))
        shot("ich-buffies", it.copy(account = b), "${b.readyKeys(it.settings)!!.size} Brawler zur Wahl", tab = Tab.Me)
    }
    /** "Must have" and the build on the suggestions, on an account that says what it owns. */
    private fun equipped(s: SlengineSettings) = own(s).let { it.copy(account = it.account!!.copy(brawlerPowers = pro.brawlerPowers + mapOf("VINCE" to 11), brawlerBuffies = mapOf("EDGAR" to 3, "COLT" to 1, "VINCE" to 1, "BROCK" to 0), brawlerMissing = mapOf("COLT" to "h", "VINCE" to "sG", "BROCK" to "g"))) }
    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi") fun meMustHave() = shot("ich-muss", equipped(SlengineSettings(needGadget = true, needStarPower = true, minBuffies = 1)), "Muss haben", tab = Tab.Me)
    @Test @Config(qualifiers = "w320dp-h900dp-xhdpi") fun meMustHaveSpanish() = language("es") { shot("ich-muss-es", equipped(SlengineSettings(needHypercharge = true).withLanguage("es")), "Debe tener", tab = Tab.Me) }
    @Test fun liveBuild() = shot("live-build", equipped(SlengineSettings()), "Star Power fehlt dir")
    @Test @Config(qualifiers = "w320dp-h1500dp-xhdpi") fun liveBuildRussian() = language("ru") { shot("live-build-ru", equipped(SlengineSettings().withLanguage("ru")), "Нет звёздной силы") }
    @Test fun liveBuildOff() {
        val s = equipped(SlengineSettings(showBuild = false))
        rule.setContent { SlengineTheme(false, "de") { MainContent(s, true, null, MainActions(), Panel.None, Tab.Draft) } }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("fehlt dir", substring = true).fetchSemanticsNodes().size)
    }
    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi") fun meNothingLeft() = shot("ich-filter-leer", own(filtered(true, true, "NITA")), "Keiner deiner Favoriten", tab = Tab.Me)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun favoritesSheet() = shot("favoriten", own(filtered(false, true, "EDGAR", "COLT")), "Meine Top 4", Panel.Favorites, tab = Tab.Me)
    @Test @Config(qualifiers = "w400dp-h1300dp-xhdpi") fun liveFavorite() = shot("live-favorit", own(filtered(false, true, "EDGAR", "COLT", "BROCK")), "Dein Favorit")
    @Test @Config(qualifiers = "w400dp-h1300dp-xhdpi") fun liveNobodyFits() = shot("live-keiner", own(filtered(false, true, "MANDY")), "Kein Favorit passt hier")

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun historyEmpty() = shot("verlauf-leer", OverlayHudState(), "Von Hand", tab = Tab.History)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun languageSheet() = shot("sprache", OverlayHudState(), "Українська", Panel.Language, tab = Tab.Settings)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun manualPage() = draft(2, 2).let { shot("hand", OverlayHudState(snapshot = it, evaluation = eval("pick", it), pickHistory = history.take(4)), "Von Hand") }
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayClassic() = overlay(OverlayStyle.KLASSISCH)
    /** The whole page at once, every picture and option on it. */
    /** Any state in any order on the start page: nothing may end the app. */
    private fun chaos(seed: Int, manual: Boolean) {
        val rnd = kotlin.random.Random(seed)
        val all = BrawlerCatalog.all.map { it.key }
        val evals = listOf(eval("pick", draft(2, 2)), eval("duo", draft(1, 2)), eval("p6", draft(3, 2)), eval("ende", draft(3, 3)), eval("ban", draft(0, 0, 3)))
        fun one(): OverlayHudState {
            val a = rnd.nextInt(4); val b = rnd.nextInt(4); val k = all.shuffled(rnd); val ban = rnd.nextInt(7)
            val phase = if (rnd.nextInt(4) == 0) DraftPhase.entries.random(rnd) else if (a + b == 6) DraftPhase.FINISHED else if (a + b == 0) DraftPhase.BAN else DraftPhase.PICK
            val d = DraftSnapshot("BELLESROCK", "Belle's Rock", "KNOCKOUT", phase, TeamColor.entries.random(rnd), k.take(a), k.drop(3).take(b), k.drop(6).take(ban), k.drop(6).take(minOf(3, ban)), k.drop(6).take(ban).drop(3), hoveringBlue = k[20].takeIf { rnd.nextBoolean() }, myBlueSlot = rnd.nextInt(4).takeIf { it < 3 })
            val e = evals.random(rnd).let { e -> e.copy(blueWinChance = listOf(.01, .5, .99).random(rnd), activeTeam = if (rnd.nextInt(3) > 0) d.currentTurnTeam else null, picks = e.picks.shuffled(rnd).take(listOf(0, 1, 3, 40).random(rnd)), bans = k.take(rnd.nextInt(4)).map { BanRecommendation(it, it, "", .0) }) }
            return OverlayHudState(isLiveActive = !manual, snapshot = d.takeIf { manual || rnd.nextInt(9) > 0 }, evaluation = e.takeIf { rnd.nextInt(6) > 0 }, pickHistory = history.shuffled(rnd).take(rnd.nextInt(7)), isEvaluating = rnd.nextBoolean(),
                evaluationError = "x".takeIf { rnd.nextInt(4) == 0 }, account = account.takeIf { rnd.nextBoolean() }, eloEstimate = EloEstimate(listOf(48, 31, -22, -41).take(rnd.nextInt(5)), rnd.nextBoolean(), "").takeIf { rnd.nextBoolean() }, comfortKeys = k.take(3).toSet())
        }
        var s by mutableStateOf(one())
        rule.setContent { SlengineTheme(true, "en") { MainContent(s, true, null, MainActions(), Panel.None, if (manual) Tab.Draft else Tab.Live) } }
        repeat(60) { n ->
            val next = one()
            try { s = next; rule.waitForIdle(); if (n % 4 == 0) settle() } catch (e: Throwable) {
                throw AssertionError("seed $seed n $n ${next.snapshot} eval ${next.evaluation?.activeTeam} ${next.evaluation?.picks?.size}/${next.evaluation?.bans?.size} history ${next.pickHistory.size} elo ${next.eloEstimate}", e)
            }
        }
    }
    @Test @Config(qualifiers = "w400dp-h2400dp-xhdpi") fun chaosLive() = chaos(1, false)
    @Test @Config(qualifiers = "w400dp-h2400dp-xhdpi") fun chaosByHand() = chaos(2, true)
    @Test @Config(qualifiers = "w820dp-h1180dp-xhdpi") fun chaosTablet() = chaos(3, false)

    @Test @Config(qualifiers = "w400dp-h1500dp-xhdpi") fun overlayPage() = overlayPage(false)
    @Test @Config(qualifiers = "w400dp-h1500dp-xhdpi") fun overlayPageEnglish() = overlayPage(true)
    @Test @Config(qualifiers = "w360dp-h1500dp-420dpi") fun overlayPageSmallPhone() = overlayPage(true, "klein")
    @Test @Config(qualifiers = "w412dp-h1500dp-420dpi") fun overlayPagePixel() = overlayPage(true, "pixel")

    /** A page tall enough for all looks: those by players have a heading and the name of their maker. */
    @Test @Config(qualifiers = "w400dp-h1900dp-xhdpi") fun looksByPlayers() {
        var s by mutableStateOf(SlengineSettings(overlayStyle = OverlayStyle.FROST))
        rule.setContent { SlengineTheme(false, s.language) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(SlesColors.Background)) { OverlayPage(s) { s = it(s) } } } }
        settle()
        rule.onNodeWithText("Von Spielern").assertIsDisplayed()
        rule.onNodeWithText("von Articuno227").assertIsDisplayed()
        val out = System.getenv("SLES_SHOTS") ?: return
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        File(out, "seite-spieler.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Goes through the page like a finger: every look, on every tab, then every switch. */
    private fun overlayPage(en: Boolean, name: String = if (en) "en" else "de") {
        var s by mutableStateOf(SlengineSettings(english = en))
        rule.setContent { SlengineTheme(en, s.language) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(SlesColors.Background)) { OverlayPage(s) { s = it(s) } } } }
        fun tap(de: String, eng: String) { rule.onAllNodesWithText(if (en) eng else de).onLast().performClick(); rule.waitForIdle() }
        fun picture(what: String) {
            settle()
            val out = System.getenv("SLES_SHOTS") ?: return
            val view = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
            File(out, "seite-$name-$what.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        for (look in OverlayStyle.entries) {
            tap("Stil", "Style")
            tap(look.labelDe, look.labelEn)
            assertEquals(look, s.overlayStyle)
            if (look == OverlayStyle.UEBERTRAGUNG) picture("stil")
            if (look == OverlayStyle.PIP) {
                rule.onNodeWithText(if (en) "Mark in the game" else "Im Spiel markieren").assertIsDisplayed()
                tap("Anzeige", "Display")
                rule.onNodeWithText("Mix").assertDoesNotExist()
                rule.onNodeWithText(if (en) "Without names" else "Ohne Namen").assertDoesNotExist()
                continue
            }
            tap("Anzeige", "Display")
            tap("Mix", "Mix"); assertTrue(s.overlayFigures && s.overlayMix); tap("Brawler-Farben", "Brawler colors"); assertTrue(s.overlayColors); picture("mix-${look.id}"); tap("Brawler-Farben", "Brawler colors"); tap("3D", "3D"); assertTrue(s.overlayFigures && !s.overlayMix); tap("Brawler-Namen", "Brawler names")
            if (look == OverlayStyle.SOCKEL) picture("anzeige") else settle()
            tap("Flach", "Flat"); tap("Brawler-Namen", "Brawler names")
        }
        tap("Verhalten", "Behavior")
        tap("Durchtippen", "Tap through"); assertTrue(s.tapThrough); picture("verhalten")
        // The test device has hardly any memory: the warning comes first, and nothing is on without a yes.
        tap("Markieren", "Marks"); picture("markieren-aus"); tap("Mit Rang", "With ranks"); assertTrue(!s.markGrid)
        tap("Auslassen", "Leave it off"); assertTrue(!s.markGrid)
        tap("Mit Rang", "With ranks"); tap("Trotzdem einschalten", "Turn on anyway"); assertTrue(s.markGrid && !s.markDim)
        tap("Bester groß", "Best one large"); assertEquals(com.slesdrafts.slengine.model.MarkStyle.BANNER, s.markStyle)
        picture("markieren")
        tap("Rest abdunkeln", "Darken the rest"); assertTrue(s.markDim)
        tap("Aus", "Off"); assertTrue(!s.markGrid)
        tap("Verhalten", "Behavior")
        tap("Durch das Fenster lesen", "Read through the window"); assertTrue(s.seeThrough); settle()
        tap("Reduzierte Animationen", "Reduced animations"); assertTrue(s.reduceMotion); settle()
        tap("Overlay zurücksetzen", "Reset overlay"); assertTrue(s.reduceMotion)
        tap("Wirklich zurücksetzen?", "Really reset?"); assertTrue(!s.reduceMotion && !s.seeThrough && !s.tapThrough)
        tap("Stil", "Style"); tap(OverlayStyle.INSEL.labelDe, OverlayStyle.INSEL.labelEn); settle()
        assertEquals(OverlayStyle.INSEL, s.overlayStyle)
    }
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayBroadcast() = overlay(OverlayStyle.UEBERTRAGUNG)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayCards() = overlay(OverlayStyle.KARTEN)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayIsland() = overlay(OverlayStyle.INSEL)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayDock() = overlay(OverlayStyle.SOCKEL)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayRail() = overlay(OverlayStyle.FUGE)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayInGame() = overlay(OverlayStyle.SPIEL)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun overlayTurned() {
        rule.setContent { SlengineTheme { OverlayPreview(SlengineSettings(), OverlayStyle.KARTEN, null, androidx.compose.ui.Modifier.fillMaxSize(), true) } }
        rule.waitForIdle()
        val out = System.getenv("SLES_SHOTS") ?: return
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
        File(out, "overlay-gross.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun overlay(s: OverlayStyle) = shot("overlay-${s.id}", OverlayHudState(settings = SlengineSettings(overlayStyle = s, tapThrough = s == OverlayStyle.INSEL)), "Verhalten", tab = Tab.Overlay)
    /** The notice before the first use: in every language both buttons are on the screen, on a small phone too. */
    @Test @Config(qualifiers = "w320dp-h480dp-xhdpi") fun ownRiskNotice() {
        SlesLang.load(File("src/main/assets/sprachen.json").readText())
        var lang by mutableStateOf("en"); var accepted = 0; var left = 0
        rule.setContent { SlengineTheme(lang != "de", lang) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) { androidx.compose.runtime.key(lang) { OwnRiskCard({ accepted++ }, { left++ }) } } } }
        for (l in listOf("en", "de", "fr", "uk", "ja", "ar", "ru", "zh", "ko")) {
            SlesLang.set(l); lang = l; rule.waitForIdle()
            rule.onAllNodesWithText(com.slesdrafts.slengine.model.tx("Weiter", "Continue")).onLast().performClick()
            assertEquals("nothing without the tick", accepted, left)
            rule.onAllNodesWithText(com.slesdrafts.slengine.model.tx("Ich habe das gelesen und nutze Slengine auf eigene Gefahr.", "I have read this and use Slengine at my own risk.")).onLast().performClick()
            rule.onAllNodesWithText(com.slesdrafts.slengine.model.tx("Weiter", "Continue")).onLast().performClick()
            rule.onAllNodesWithText(com.slesdrafts.slengine.model.tx("App schließen", "Close app")).onLast().performClick()
            rule.waitForIdle()
            System.getenv("SLES_SHOTS")?.let { out ->
                val view = rule.activity.window.decorView
                val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                rule.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
                File(out, "hinweis-$l.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        SlesLang.set("de")
        assertEquals(9 to 9, accepted to left)
    }
    @Test @Config(qualifiers = "w320dp-h560dp-xhdpi") fun heatWarning() {
        SlesLang.load(File("src/main/assets/sprachen.json").readText())
        var lang by mutableStateOf("de"); var yes = 0; var no = 0
        rule.setContent { SlengineTheme(lang != "de", lang) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) { androidx.compose.runtime.key(lang) { HeatCard({ yes++ }, { no++ }) } } } }
        for (l in listOf("de", "en", "fr", "uk", "ja", "ar", "ru", "zh", "ko")) {
            SlesLang.set(l); lang = l; rule.waitForIdle()
            rule.onAllNodesWithText(com.slesdrafts.slengine.model.tx("Trotzdem einschalten", "Turn on anyway")).onLast().performClick()
            rule.onAllNodesWithText(com.slesdrafts.slengine.model.tx("Auslassen", "Leave it off")).onLast().performClick()
            rule.waitForIdle()
            System.getenv("SLES_SHOTS")?.let { out ->
                val view = rule.activity.window.decorView
                val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                rule.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
                File(out, "hitze-$l.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        SlesLang.set("de")
        assertEquals(9 to 9, yes to no)
    }
    @Test @Config(qualifiers = "w400dp-h640dp-xhdpi") fun termsOfUse() {
        SlesLang.load(File("src/main/assets/sprachen.json").readText()); SlesLang.set("en")
        rule.setContent { SlengineTheme(true, "en") { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) { OwnRiskCard({}, {}) } } }
        fun picture(name: String) {
            rule.waitForIdle()
            val view = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
            System.getenv("SLES_SHOTS")?.let { File(it, "$name.png").outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) } }
        }
        picture("bedingungen-zu")
        rule.onAllNodesWithText("Terms of use").onLast().performClick(); picture("bedingungen-auf")
        assertTrue(rule.onAllNodesWithText("If you are under 18, ask your parents first.").fetchSemanticsNodes().isNotEmpty())
        rule.onAllNodesWithText("Back").onLast().performClick()
        assertTrue(rule.onAllNodesWithText("Terms of use").fetchSemanticsNodes().isNotEmpty())
        SlesLang.set("de")
    }
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun mapSheet() = shot("map", OverlayHudState(snapshot = draft(0, 0, 0)), "Map wählen", Panel.Map)
    @Test @Config(qualifiers = "w320dp-h1500dp-xhdpi") fun narrow() {
        val d = draft(2, 2)
        shot("schmal", OverlayHudState(snapshot = d, evaluation = eval("pick", d), pickHistory = history.take(4)), "Matchups")
    }
}
