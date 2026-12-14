package com.slesdrafts.slengine.vision

import java.io.File
import javax.imageio.ImageIO

/** Loads bundled reference vectors and test screenshots on the JVM (working dir = app module). */
object TestAssets {
    val matcher: ReferenceMatcher by lazy {
        ReferenceMatcher().also {
            check(it.loadRef(File("src/main/assets/sle-ref.json").readText())) { "sle-ref.json" }
            check(it.loadStandard(File("src/main/assets/live-standard.json").readText())) { "live-standard.json" }
        }
    }

    val screensDir = File("src/test/resources/screens")

    /** Screenshot → RGBA frame exactly like the iOS screenshot path (width ≤ 1200). */
    fun frame(name: String, maxWidth: Int = FrameExtractor.SCREENSHOT_MAX_WIDTH): RgbaFrame {
        val img = ImageIO.read(File(screensDir, name)) ?: error("cannot read $name")
        val argb = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        return RgbaFrame().also { FrameExtractor.fromArgb(argb, img.width, img.height, it, maxWidth) }
    }
}
