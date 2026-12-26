package com.slesdrafts.slengine.vision

import java.io.File

/** Test screenshots and reference vectors on the JVM (working dir = app module). */
object TestAssets {
    val screensDir = File("src/test/resources/screens")

    fun loadReferences() {
        ReferenceMatcher.loadFromJsonText(
            File("src/main/assets/sle-ref.json").readText(),
            File("src/main/assets/live-standard.json").readText(),
        )
    }

    /** Where the game puts its 2000×1397 draft grid on a screen of another shape. */
    enum class Fit { NATIVE, HEIGHT_LEFT, HEIGHT_CENTER, WIDTH_TOP, WIDTH_CENTER }

    /**
     * Screenshot → (optionally re-composed onto a [screenW]×[screenH] screen) → frame at the live capture
     * size, i.e. exactly what [com.slesdrafts.slengine.service.LiveOverlayService] hands to the analyzer.
     */
    fun liveFrame(name: String, screenW: Int = 0, screenH: Int = 0, fit: Fit = Fit.NATIVE): ArgbFrameBuffer {
        var (argb, w, h) = decode(File(screensDir, name))
        if (fit != Fit.NATIVE) {
            argb = compose(argb, w, h, screenW, screenH, fit)
            w = screenW
            h = screenH
        }
        val (tw, th) = LiveCaptureSize.fit(w, h)
        return ArgbFrameBuffer().also {
            it.pixels = boxScale(argb, w, h, tw, th)
            it.width = tw
            it.height = th
        }
    }

    private fun compose(src: IntArray, sw: Int, sh: Int, w: Int, h: Int, fit: Fit): IntArray {
        val out = IntArray(w * h) { 0xFF3C1414.toInt() }
        val gridH = sw * 1397.0 / 2000.0
        val scale = if (fit == Fit.HEIGHT_LEFT || fit == Fit.HEIGHT_CENTER) h / gridH else w.toDouble() / sw
        val dw = (sw * scale).toInt()
        val dh = (sh * scale).toInt()
        val ox = if (fit == Fit.HEIGHT_CENTER) (w - dw) / 2 else 0
        val oy = if (fit == Fit.WIDTH_CENTER) (h - (gridH * scale).toInt()) / 2 else 0
        for (y in 0 until dh) {
            val ty = y + oy
            if (ty < 0 || ty >= h) continue
            val sy = minOf(sh - 1, (y / scale).toInt())
            for (x in 0 until dw) {
                val tx = x + ox
                if (tx < 0 || tx >= w) continue
                out[ty * w + tx] = src[sy * sw + minOf(sw - 1, (x / scale).toInt())]
            }
        }
        return out
    }

    /** Area-average downscale (the GPU scales the virtual display on the phone). */
    fun boxScale(src: IntArray, sw: Int, sh: Int, tw: Int, th: Int): IntArray {
        if (tw == sw && th == sh) return src
        val out = IntArray(tw * th)
        for (y in 0 until th) {
            val y0 = (y.toLong() * sh / th).toInt()
            val y1 = maxOf(y0 + 1, ((y + 1).toLong() * sh / th).toInt())
            for (x in 0 until tw) {
                val x0 = (x.toLong() * sw / tw).toInt()
                val x1 = maxOf(x0 + 1, ((x + 1).toLong() * sw / tw).toInt())
                var r = 0L; var g = 0L; var b = 0L; var n = 0
                for (yy in y0 until minOf(y1, sh)) for (xx in x0 until minOf(x1, sw)) {
                    val p = src[yy * sw + xx]
                    r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF; n++
                }
                out[y * tw + x] = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
            }
        }
        return out
    }

    /** Draws [text] in the bundled game font like `GameFontRenderer` does on the phone (AWT by reflection). */
    fun renderGameFont(text: String, softTo: Float = 0f): com.slesdrafts.slengine.vision.core.SoftText? {
        val int = Int::class.javaPrimitiveType
        val float = Float::class.javaPrimitiveType
        val fontClass = Class.forName("java.awt.Font")
        val base = fontClass.getMethod("createFont", int, File::class.java).invoke(null, 0, File(if (text.any { it in 'Ѐ'..'ӿ' }) "src/main/res/font/inter_800.ttf" else "src/main/res/font/lilita_one.ttf"))
        val font = fontClass.getMethod("deriveFont", float).invoke(base, 64f)
        val w = 60 * text.length + 40
        val h = 102
        val imgClass = Class.forName("java.awt.image.BufferedImage")
        val img = imgClass.getConstructor(int, int, int).newInstance(w, h, 2)
        val g = imgClass.getMethod("createGraphics").invoke(img)
        val g2 = Class.forName("java.awt.Graphics2D")
        val hints = Class.forName("java.awt.RenderingHints")
        g2.getMethod("setRenderingHint", Class.forName("java.awt.RenderingHints\$Key"), Any::class.java)
            .invoke(g, hints.getField("KEY_ANTIALIASING").get(null), hints.getField("VALUE_ANTIALIAS_ON").get(null))
        g2.getMethod("setFont", fontClass).invoke(g, font)
        g2.getMethod("drawString", String::class.java, float, float).invoke(g, text, 10f, 72f)
        val argb = imgClass.getMethod("getRGB", int, int, int, int, IntArray::class.java, int, int)
            .invoke(img, 0, 0, w, h, null, 0, w) as IntArray
        if (softTo > 0f) { // letters only [softTo] px high, enlarged again
            val k = 64f / softTo
            val sw = (w / k).toInt()
            val sh = (h / k).toInt()
            val small = boxScale(IntArray(argb.size) { val a = argb[it] ushr 24; (a shl 16) or (a shl 8) or a }, w, h, sw, sh)
            return com.slesdrafts.slengine.vision.core.SoftText.fromAlpha(FloatArray(sw * sh) { (small[it] and 255) / 255f }, sw, sh)
        }
        return com.slesdrafts.slengine.vision.core.SoftText.reference(FloatArray(argb.size) { (argb[it] ushr 24) / 255f }, w, h)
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
