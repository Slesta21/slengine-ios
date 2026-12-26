package com.slesdrafts.slengine.vision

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
                val out = GridFinder(json).let { g -> repeat(3) { g.find(f, a, listOf(wrong), emptyList(), 0, GridLight(mapOf(wrong to x.cell), 1f)) }; g.find(f, a, listOf(wrong), emptyList(), 0, GridLight(mapOf(wrong to x.cell), 1f)) }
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

    /** In the dark a brawler that can be picked is found, one the game itself has darkened is not. */
    @Test fun findsTheGridInTheDark() {
        for ((name, names) in visible) {
            val f = TestAssets.liveFrame("$name.jpg")
            val a = areas(f)
            fun dark(v: Int) = Math.round(v * .32f + 8 * .68f)
            val d = ArgbFrameBuffer().also { it.width = f.width; it.height = f.height; it.pixels = IntArray(f.pixels.size) { i -> val p = f.pixels[i]; (255 shl 24) or (dark(p shr 16 and 255) shl 16) or (dark(p shr 8 and 255) shl 8) or dark(p and 255) } }
            val finder = GridFinder(json)
            var out = emptyList<GridFinder.Found>()
            repeat(4) { out = finder.find(d, a, all, emptyList(), 0, GridLight(emptyMap(), .32f)) }
            val there = names.split(" ").toSet()
            assertEquals(name, emptySet<String>(), out.map { it.key }.toSet() - there)
            assertTrue("$name: only ${out.size} of ${there.size}", out.size >= there.size * 0.9)
        }
    }

    @Test fun findsNothingOnTheOpenMap() {
        val f = TestAssets.liveFrame("tablet-map-open-brawlball-pinballdreams.jpg")
        val a = DraftFrameAnalyzer().analyze(RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }).areas ?: return
        val finder = GridFinder(json)
        repeat(4) { assertTrue(finder.find(f, a, all, emptyList()).isEmpty()) }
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
}
