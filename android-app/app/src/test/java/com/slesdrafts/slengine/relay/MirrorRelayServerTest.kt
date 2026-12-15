package com.slesdrafts.slengine.relay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Socket

class MirrorRelayServerTest {
    private val server = MirrorRelayServer(port = 0).apply { fallbackHostProvider = { "192.168.1.23" } }

    @After
    fun tearDown() = server.stop()

    private fun get(path: String, host: String? = "handy.example:47822"): Pair<String, ByteArray> {
        Socket("127.0.0.1", server.localPort).use { s ->
            s.soTimeout = 3000
            val hostLine = if (host != null) "Host: $host\r\n" else ""
            s.getOutputStream().write("GET $path HTTP/1.1\r\n${hostLine}Connection: close\r\n\r\n".toByteArray())
            val all = s.getInputStream().readBytes()
            val split = indexOf(all, "\r\n\r\n".toByteArray())
            return String(all, 0, split, Charsets.UTF_8) to all.copyOfRange(split + 4, all.size)
        }
    }

    private fun indexOf(a: ByteArray, b: ByteArray): Int {
        outer@ for (i in 0..a.size - b.size) {
            for (j in b.indices) if (a[i + j] != b[j]) continue@outer
            return i
        }
        return -1
    }

    @Test
    fun servesStatusFrameAndPages() {
        server.start()
        assertTrue(server.state.isRunning)
        assertEquals("{\"live\":false,\"fps\":0}", String(get("/status").second))
        assertTrue(get("/frame.jpg").first.startsWith("HTTP/1.1 204"))

        val jpeg = byteArrayOf(-1, -40, 1, 2, 3, -1, -39)
        server.isIngestActive = true
        server.pushJpeg(jpeg)
        assertTrue(String(get("/status").second).startsWith("{\"live\":true"))
        val (head, body) = get("/frame.jpg")
        assertTrue(head.contains("Content-Type: image/jpeg"))
        assertTrue(body.contentEquals(jpeg))

        assertEquals("ok", String(get("/health").second))
        val viewer = String(get("/").second)
        assertTrue(viewer.contains("Warte auf Handy-Bildschirmübertragung"))
        assertFalse("no iPad wording", viewer.contains("iPad"))
        assertTrue(String(get("/obs").second).contains("SLENGINE · LIVE"))
        assertTrue(get("/manifest.webmanifest").first.contains("application/manifest+json"))
    }

    @Test
    fun downloadsUseTheRequestHostNotTheRawIp() {
        server.start()
        val (head, bat) = get("/Slengine-Live.bat")
        assertTrue(head.contains("filename=\"Slengine-Live.bat\""))
        assertTrue(String(bat).contains("set \"URL=http://handy.example:47822/obs\""))
        assertTrue(String(bat).contains("--app=\"%URL%\""))
        val html = String(get("/Slengine-Live.html").second)
        assertTrue(html.contains("const BASE = 'http://handy.example:47822';"))
        // Without a Host header the phone's Wi-Fi address is the only way back.
        assertTrue(String(get("/Slengine-Live.bat", host = null).second).contains("http://192.168.1.23:"))
    }

    @Test
    fun mjpegStreamDeliversNewestFrame() {
        server.start()
        server.isIngestActive = true
        server.pushJpeg(byteArrayOf(1, 2, 3))
        Socket("127.0.0.1", server.localPort).use { s ->
            s.soTimeout = 3000
            s.getOutputStream().write("GET /stream HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
            val input = s.getInputStream()
            val head = readUntil(input, "\r\n\r\n")
            assertTrue(head, head.contains("multipart/x-mixed-replace; boundary=slengineframe"))
            val part1 = readUntil(input, "\r\n\r\n")
            assertTrue(part1, part1.contains("--slengineframe") && part1.contains("Content-Length: 3"))
            assertTrue(readN(input, 3).contentEquals(byteArrayOf(1, 2, 3)))
            Thread.sleep(100)
            assertEquals(1, server.state.viewerCount)
            server.pushJpeg(byteArrayOf(9, 9))
            readUntil(input, "\r\n") // CRLF after the first part
            val part2 = readUntil(input, "\r\n\r\n")
            assertTrue(part2, part2.contains("Content-Length: 2"))
            assertTrue(readN(input, 2).contentEquals(byteArrayOf(9, 9)))
        }
        Thread.sleep(200)
        assertEquals(0, server.state.viewerCount)
    }

    @Test
    fun stopClearsFrames() {
        server.start()
        server.pushJpeg(byteArrayOf(1))
        server.stop()
        assertFalse(server.state.isRunning)
        assertEquals(-1, server.localPort)
        assertNull(server.state.errorMessage)
    }

    @Test
    fun addressHelperPrefersWifiAndMasks() {
        assertEquals("http://•••.•••.•••.•••:47822", NetworkAddresses.maskedUrl())
        assertEquals("10.0.0.5", NetworkAddresses.pick(listOf("rmnet0" to "10.1.1.1", "swlan0" to "10.0.0.9", "wlan0" to "10.0.0.5")))
        assertEquals("192.168.43.1", NetworkAddresses.pick(listOf("rmnet_data0" to "10.1.1.1", "ap0" to "192.168.43.1")))
        assertNull(NetworkAddresses.pick(listOf("rmnet0" to "10.1.1.1")))
    }

    private fun readN(input: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(b, off, n - off)
            if (r < 0) break
            off += r
        }
        return b
    }

    private fun readUntil(input: InputStream, end: String): String {
        val out = ByteArrayOutputStream()
        val e = end.toByteArray()
        while (true) {
            val b = input.read()
            if (b < 0) break
            out.write(b)
            val a = out.toByteArray()
            if (a.size >= e.size && a.copyOfRange(a.size - e.size, a.size).contentEquals(e)) break
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
