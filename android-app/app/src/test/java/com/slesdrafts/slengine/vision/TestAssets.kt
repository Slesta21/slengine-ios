package com.slesdrafts.slengine.vision

import java.io.File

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
        val (argb, w, h) = decode(File(screensDir, name))
        return RgbaFrame().also { FrameExtractor.fromArgb(argb, w, h, it, maxWidth) }
    }

    /**
     * Decodes JPEG/PNG with the JDK's ImageIO. Unit tests compile against android.jar, which has no
     * `javax.imageio` / `java.awt`, so the JDK classes are reached by reflection at runtime.
     */
    fun decode(file: File): Triple<IntArray, Int, Int> {
        val imageIO = Class.forName("javax.imageio.ImageIO")
        val img = imageIO.getMethod("read", File::class.java).invoke(null, file) ?: error("cannot read $file")
        val c = img.javaClass
        val w = c.getMethod("getWidth").invoke(img) as Int
        val h = c.getMethod("getHeight").invoke(img) as Int
        val getRgb = c.getMethod(
            "getRGB",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, IntArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        )
        val argb = getRgb.invoke(img, 0, 0, w, h, null, 0, w) as IntArray
        return Triple(argb, w, h)
    }
}
