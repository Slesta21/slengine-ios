package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.service.FollowedMarks
import com.slesdrafts.slengine.service.GridDirection
import com.slesdrafts.slengine.vision.core.NormRect
import com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer
import com.slesdrafts.slengine.vision.core.RgbaFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.json.JSONObject

/** Real screenshots: every brawler that is reported must really be in the cell. */
class GridFinderTest {
    private val json = File("src/main/assets/grid-ref.json").readText()
    private val all = JSONObject(json).getJSONArray("p").let { p -> (0 until p.length()).map { p.getJSONObject(it).getString("k") }.toSet() }

    @Before fun load() = TestAssets.loadReferences()

    @Test fun pipOnlyPointsBackToKnownOffscreenCells() {
        val m = FollowedMarks()
        val area = NormRect(.3, .1, .7, .8)
        val cell = NormRect(.6, .4, .1, .2)
        fun direction(x: Int, y: Int) = m.direction("MAX", y, 500, area, x, 1000)
        assertEquals(null, direction(500, 0))
        m.found(mapOf("MAX" to cell), setOf("MAX"), 0, 500, area, emptyList(), width = 1000)
        assertEquals(null, direction(0, 0))
        assertEquals(GridDirection.LEFT, direction(-400, 0))
        assertEquals(GridDirection.RIGHT, direction(400, 0))
        assertEquals(GridDirection.UP, direction(0, -250))
        assertEquals(GridDirection.DOWN, direction(0, 250))
        m.clear()
        assertEquals(null, direction(0, 250))
    }

    private fun areas(f: ArgbFrameBuffer) = DraftFrameAnalyzer().analyze(RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }).areas!!

    /** Checked by eye against the portraits. In the pick phase only those that are not darkened. */
    internal val visible = mapOf(
        "ipad-pick-brawlball-centerstage-shellyban" to "8BIT ASH BARLEY BEA BELLE BIBI BO BONNIE BROCK BULL CARL COLETTE COLT DARRYL DYNAMIKE EDGAR ELPRIMO EMZ FRANK GALE GRIFF GROM GUS HANK JACKY JESSIE LARRYLAWRIE LOLA MAISIE MANDY MEEPLE NANI NITA PAM PEARL PENNY PIPER POCO RICO ROSA SAM SHADE STU TICK",
        "phone-wide-pick-brawlball-centerstage" to "BONNIE BUZZ EDGAR ELPRIMO EMZ FRANK GUS JANET LOU LUMI MAX MELODIE MICO MINA MORTIS SHADE SPIKE STARRNOVA",
        "tablet-pick-gemgrab-undermine" to "BIBI DRACO ELPRIMO",
        "phone-portrait-ban-bounty-hideout" to "8BIT AMBER ASH BARLEY BEA BELLE BIBI BO BONNIE BROCK BULL BUZZ CARL COLETTE COLT DARRYL DYNAMIKE EDGAR ELPRIMO FRANK GALE GRIFF GROM GUS JACKY JANET JESSIE LILY LOLA LOU LUMI MANDY MAX MELODIE MICO MINA MORTIS NANI NITA PAM PENNY PIPER POCO RICO ROSA SAM SHADE SHELLY SPIKE STARRNOVA STU TICK",
        "tablet-ban-class-brawlball-pinballdreams" to "8BIT AMBER BERRY BO BYRON CARL CHARLIE CHUCK COLETTE COLT COSMO DOUG EMZ FINX GALE GENE GLOWY GRAY GRIFF GUS JAEYONG JESSIE KIT LOU MAX MEEPLE MRP NITA OTIS PAM PENNY POCO RICO RUFFS SANDY SHELLY SIRIUS SQUEAK WENDY WILLOW ZIGGY",
        // Without the darkened ones: SQUEAK FINX ZIGGY TARA RT MINA NAJIA.
        "tablet-pick-class-brawlball-pinballdreams" to "8BIT AMBER BO CARL CHARLIE CHESTER CLANCY COLETTE COLT COSMO EVE GALE GENE GRIFF JESSIE LOLA LOU LUMI MEEPLE MOE MRP NITA OTIS PEARL PENNY SANDY SHELLY SIRIUS SURGE VINCE WILLOW",
    )

    @Test fun findsTheGridWithoutMistakes() {
        for ((name, names) in visible) {
            val there = names.split(" ").toSet()
            val f = TestAssets.liveFrame("$name.jpg")
            val a = areas(f)
            val finder = GridFinder(json)
            var out = emptyList<GridFinder.Found>()
            repeat(4) { out = finder.find(f, a, all, emptyList()) }
            assertEquals(name, emptySet<String>(), out.map { it.key }.toSet() - there)
            assertTrue("$name: only ${out.size} of ${there.size}", out.size >= there.size * 0.9)
        }
    }

    /** The grid moved without us noticing: the mark lies on another brawler and has to go, whoever that is. */
    @Test fun aMarkOnTheWrongBrawlerGoes() {
        for ((name, names) in visible) {
            val f = TestAssets.liveFrame("$name.jpg")
            val a = areas(f)
            val there = names.split(" ")
            val finder = GridFinder(json)
            repeat(4) { finder.find(f, a, there, emptyList()) }
            val found = finder.find(f, a, there, emptyList())
            val gone = all.filter { it !in there }
            for ((i, x) in found.withIndex()) {
                val wrong = gone[i * 7 % gone.size]
                // The finder followed [x] and is told that its mark is the one of a brawler who is not there.
                val g = GridFinder(json).also { g -> repeat(4) { g.find(f, a, there + wrong, emptyList()) } }
                val out = g.find(f, a, listOf(wrong), emptyList(), marks = mapOf(wrong to x.cell))
                assertTrue("$name: $wrong on ${x.key}", out.none { kotlin.math.abs(it.cell.x - x.cell.x) < x.cell.width / 2 && kotlin.math.abs(it.cell.y - x.cell.y) < x.cell.height / 2 })
            }
        }
    }

    /** The emulator test marks this one: all of the ban picture is tinted. */
    @Test fun findsTheBestBanOfTheTintedPicture() {
        val f = TestAssets.liveFrame("ipad-ban-empty-gemgrab-hardrockmine.jpg")
        val a = areas(f)
        val finder = GridFinder(json)
        repeat(4) { finder.find(f, a, all, emptyList()) }
        val out = finder.find(f, a, all, emptyList())
        println("BANPIC " + out.map { it.key + " " + it.score })
        assertTrue(out.any { it.key == "RICO" })
    }

    @Test fun findsNothingOnTheOpenMap() {
        val f = TestAssets.liveFrame("tablet-map-open-brawlball-pinballdreams.jpg")
        val a = DraftFrameAnalyzer().analyze(RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }).areas ?: return
        val finder = GridFinder(json)
        repeat(4) { assertTrue(finder.find(f, a, all, emptyList()).isEmpty()) }
    }

    @Test fun dividerButtonOnDifferentLayouts() {
        val finder = GridFinder(json)
        for ((name, x, y) in listOf(
            Triple("phone-pick-gemgrab-empty", 688, 132),
            Triple("phone-portrait-ban-bounty-hideout", 760, 1632),
            Triple("ipad-ban-empty-gemgrab-hardrockmine", 761, 162)
        )) {
            val f = TestAssets.liveFrame("$name.jpg")
            val a = areas(f)
            val button = requireNotNull(finder.dividerButton(f, a)) { name }
            val grid = requireNotNull(finder.grid(a, f.width, f.height))
            if (name.startsWith("phone-portrait")) assertTrue(grid.y + grid.height in 0.64..0.68)
            assertEquals(name, x.toDouble(), (button.x + button.width / 2) * 2000, 5.0)
            assertEquals(name, y.toDouble(), (button.y + button.height / 2) * 2000 * f.height / f.width, 5.0)
        }
        val f = TestAssets.liveFrame("tablet-ban-class-brawlball-pinballdreams.jpg")
        assertEquals(null, finder.dividerButton(f, areas(f)))
    }

    @Test fun movingGridChecksTheLeadingEdgeAndRescansTheInteriorOnStop() {
        val f = TestAssets.liveFrame("ipad-ban-empty-gemgrab-hardrockmine.jpg")
        val a = areas(f)
        val finder = GridFinder(json)
        val keys = listOf("BROCK", "GALE", "BERRY")
        val original = f.pixels.clone()
        val gale = finder.find(f, a, keys, emptyList()).single { it.key == "GALE" }.cell
        for (y in (gale.y * f.height).toInt() until ((gale.y + gale.height) * f.height).toInt()) {
            f.pixels.fill(0, y * f.width + (gale.x * f.width).toInt(), y * f.width + ((gale.x + gale.width) * f.width).toInt())
        }
        val tracking = GridFinder(json)
        fun find(dx: Int) = tracking.find(f, a, keys, emptyList(), dx = dx).map { it.key }.toSet()
        assertEquals(setOf("BROCK", "BERRY"), find(0))
        // Move the rightmost portrait out, then back in across the edge.
        val shift = f.width / 9
        for (y in 0 until f.height) {
            val start = y * f.width
            f.pixels.copyInto(f.pixels, start + shift, start, start + f.width - shift)
        }
        assertEquals(setOf("BROCK"), find(shift))
        original.copyInto(f.pixels)
        assertEquals(setOf("BROCK", "BERRY"), find(-shift))
        assertEquals(keys.toSet(), find(0))
    }

    @Test fun framesTheCell() {
        val f = TestAssets.liveFrame("ipad-ban-empty-gemgrab-hardrockmine.jpg")
        val finder = GridFinder(json)
        val a = areas(f)
        var out = emptyList<GridFinder.Found>()
        repeat(4) { out = finder.find(f, a, listOf("BROCK", "GALE", "BERRY"), emptyList()) }
        for ((k, col, row) in listOf(Triple("BROCK", 0, 4), Triple("GALE", 3, 2), Triple("BERRY", 5, 4))) {
            val c = out.first { it.key == k }.cell
            assertEquals(k, 885 + 195.5 * col, c.x * 2000, 7.0)
            assertEquals(k, 152 + 136.8 * row, c.y * 1335, 7.0)
            assertEquals(k, 183.0, c.width * 2000, 7.0)
        }
        val gale = out.first { it.key == "GALE" }.cell
        assertTrue("under our window", finder.find(f, a, listOf("GALE"), listOf(gale)).isEmpty())
    }

    @Test fun marksFollowTheGrid() {
        val m = com.slesdrafts.slengine.service.FollowedMarks()
        val r = com.slesdrafts.slengine.vision.core.NormRect(0.5, 0.5, 0.1, 0.1)
        val area = com.slesdrafts.slengine.vision.core.NormRect(0.4, 0.2, 0.6, 0.8)
        fun miss(scroll: Int) = m.found(emptyMap(), setOf("GALE"), scroll, 1000, area, emptyList())
        fun at(scroll: Int) = m.at(scroll, 0.0, 1000, area, emptyList())
        m.found(mapOf("GALE" to r), setOf("GALE"), 100, 1000, area, emptyList())
        assertEquals(0.4, at(0).getValue("GALE").y, 1e-9)
        assertTrue("above the grid", at(-250).isEmpty())
        assertTrue("under our window", m.at(100, 0.0, 1000, area, listOf(r)).isEmpty())
        repeat(5) { miss(-250) }
        assertEquals("scrolled away and back: still known", 0.5, at(100).getValue("GALE").y, 1e-9)
        miss(100); assertTrue("missed once", at(100).isNotEmpty())
        miss(100); assertTrue("missed twice", at(100).isEmpty())
    }

    /** The size of the grid is kept from the last draft: every suggestion is there after one picture. */
    @Test fun findsAtOnceWithTheKnownSize() {
        for ((name, names) in visible) {
            val f = TestAssets.liveFrame("$name.jpg")
            val a = areas(f)
            val there = names.split(" ")
            val first = GridFinder(json)
            repeat(4) { first.find(f, a, there, emptyList()) }
            assertTrue(first.unit > 0)
            val out = GridFinder(json, first.unit).find(f, a, there, emptyList())
            assertTrue("$name: only ${out.size} of ${there.size}", out.size >= there.size * 0.9)
            // A wrong size from another screen is given up again.
            val wrong = GridFinder(json, first.unit * 1.12)
            var n = 0
            repeat(8) { n = wrong.find(f, a, there, emptyList()).size }
            assertTrue("$name: only $n with a wrong start", n >= there.size * 0.9)
        }
    }

    @Test fun horizontalMotionUsesTheCaptureWidth() {
        val m = com.slesdrafts.slengine.service.FollowedMarks()
        val cell = com.slesdrafts.slengine.vision.core.NormRect(.6, .5, .1, .1)
        val area = com.slesdrafts.slengine.vision.core.NormRect(.4, .2, .6, .8)
        m.found(mapOf("GALE" to cell), setOf("GALE"), 0, 670, area, emptyList(), 100, 1000)
        val moved = m.at(0, .0, 670, area, emptyList(), 20, -20.0, 1000).getValue("GALE")
        assertEquals(.5, moved.x, 1e-9)
        assertEquals(cell.y, moved.y, 1e-9)
        assertTrue(m.at(0, .0, 670, area, emptyList(), -200, .0, 1000).isEmpty())
    }

    @Test fun reusedCaptureDoesNotKeepMarksAfterPixelsOrRecommendationsChange() {
        val f = TestAssets.liveFrame("ipad-ban-empty-gemgrab-hardrockmine.jpg")
        val finder = GridFinder(json)
        val a = areas(f)
        fun visible(key: String) = finder.find(f, a, listOf(key), emptyList()).single().key
        repeat(3) { assertEquals("GALE", visible("GALE")) }
        assertEquals("GRIFF", visible("GRIFF"))
        val original = f.pixels.clone()
        f.pixels.fill(0)
        repeat(18) { assertTrue(finder.find(f, a, listOf("GRIFF"), emptyList()).isEmpty()) }
        original.copyInto(f.pixels)
        assertEquals("GRIFF", visible("GRIFF"))
    }

    @Test fun trackedFaceMustStillBeSelectableAfterMoving() {
        val f = TestAssets.liveFrame("ipad-ban-empty-gemgrab-hardrockmine.jpg")
        val finder = GridFinder(json)
        val a = areas(f)
        fun find(by: Int) = finder.find(f, a, listOf("GALE"), emptyList(), by)
        val start = find(0).single()
        val stride = 5 * f.width
        f.pixels.copyInto(f.pixels, stride, 0, f.pixels.size - stride)
        assertEquals(start.cell.y + 5.0 / f.height, find(5).single().cell.y, 1e-6)
        for (i in 0 until f.width * f.height - stride) {
            f.pixels[i] = (f.pixels[i + stride] ushr 2 and 0x3f3f3f) or 0xff000000.toInt()
        }
        assertTrue(find(-5).isEmpty())
    }
}
