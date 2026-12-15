package com.slesdrafts.slengine.relay

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Local Wi-Fi MJPEG relay (`http://<Handy-IP>:47822`), port of `WiFiStreamRelayServer.swift`.
 *
 * Mirrors the phone screen to a PC browser (Discord screen share, OBS). The capture service pushes
 * JPEG frames in-process ([pushJpeg]); there is no loopback ingest socket like on iOS because recording
 * and relay share one process. Routes and pages are the iOS ones:
 * `/stream` (multipart MJPEG), `/obs` (zero-UI page), `/Slengine-Live.bat` (browser app window without
 * address bar), `/Slengine-Live.html` (IP-free local player), `/status`, `/health`, `/frame.jpg`,
 * `/manifest.webmanifest`, and the viewer page for everything else.
 *
 * Pure JVM (java.net only), so it is covered by unit tests.
 */
class MirrorRelayServer(private val port: Int = RELAY_PORT) {

    data class State(
        val isRunning: Boolean = false,
        val viewerCount: Int = 0,
        val fps: Int = 0,
        val isReceivingFrames: Boolean = false,
        val errorMessage: String? = null,
    )

    /** Called on server threads whenever [state] changes. */
    @Volatile var onStateChange: ((State) -> Unit)? = null

    @Volatile var state: State = State()
        private set

    /** Fallback host for the `.bat` / `.html` downloads when a request has no Host header. */
    @Volatile var fallbackHostProvider: () -> String? = { NetworkAddresses.localWifiIPv4() }

    private val lock = Object()
    private var server: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var keepAliveThread: Thread? = null
    private val clients = ConcurrentHashMap.newKeySet<StreamClient>()

    // Guarded by [lock].
    private var latestJpeg: ByteArray? = null
    private var frameSeq = 0L
    private var lastFrameMs = 0L
    private var fpsCounter = 0
    private var fpsWindowStart = 0L
    private var reportedFps = 0
    private var lastFrameStateMs = 0L

    /** True while the screen recording runs (iOS: ingest socket connected), keeps `/status` live on still screens. */
    @Volatile var isIngestActive: Boolean = false

    val localPort: Int get() = server?.localPort ?: -1

    private inner class StreamClient(val socket: Socket) {
        @Volatile var sendStartedMs = 0L
        @Volatile var isSending = false
        var sentSeq = -1L
    }

    // ── Lifecycle ──

    @Synchronized
    fun start() {
        if (server != null) return
        val ss = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
        } catch (e: IOException) {
            update { State(isRunning = false, errorMessage = "Port $port belegt: ${e.message}") }
            return
        }
        server = ss
        update { State(isRunning = true) }
        acceptThread = Thread({ acceptLoop(ss) }, "slengine-relay-accept").apply { isDaemon = true; start() }
        keepAliveThread = Thread({ keepAliveLoop(ss) }, "slengine-relay-keepalive").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        val ss = server ?: return
        server = null
        try { ss.close() } catch (_: IOException) {}
        for (c in clients) closeQuietly(c.socket)
        clients.clear()
        synchronized(lock) {
            latestJpeg = null
            frameSeq++
            lastFrameMs = 0L
            reportedFps = 0
            lock.notifyAll()
        }
        acceptThread?.interrupt()
        keepAliveThread?.interrupt()
        acceptThread = null
        keepAliveThread = null
        update { State() }
    }

    fun restart() {
        stop()
        start()
    }

    // ── Frames ──

    /** Newest frame wins: slow PCs simply skip frames, nothing queues up. */
    fun pushJpeg(jpeg: ByteArray) {
        if (server == null) return
        val now = System.currentTimeMillis()
        var fpsUpdate = -1
        synchronized(lock) {
            latestJpeg = jpeg
            frameSeq++
            lastFrameMs = now
            fpsCounter++
            if (fpsWindowStart == 0L) fpsWindowStart = now
            val elapsed = (now - fpsWindowStart) / 1000.0
            if (elapsed >= 1.0) {
                reportedFps = max(1, (fpsCounter / elapsed).roundToInt())
                fpsCounter = 0
                fpsWindowStart = now
                fpsUpdate = reportedFps
            } else if (reportedFps == 0) {
                reportedFps = 12
                fpsUpdate = 12
            }
            lock.notifyAll()
        }
        if (fpsUpdate >= 0) {
            lastFrameStateMs = now
            update { it.copy(fps = fpsUpdate, isReceivingFrames = true) }
        }
    }

    // ── Threads ──

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val socket = try {
                ss.accept()
            } catch (e: IOException) {
                if (!ss.isClosed) update { it.copy(errorMessage = "Server-Fehler: ${e.message}") }
                break
            }
            Thread({ handle(socket) }, "slengine-relay-conn").apply { isDaemon = true; start() }
        }
    }

    /** iOS `startStaticKeepAliveOnQueue`: evict zombie viewers, re-send the last frame on still screens, reset FPS. */
    private fun keepAliveLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            try {
                Thread.sleep(1500)
            } catch (e: InterruptedException) {
                return
            }
            val now = System.currentTimeMillis()
            for (c in clients) {
                if (c.isSending && now - c.sendStartedMs > 8000) removeClient(c)
            }
            // Wake writers; each one re-sends the last frame if nothing new came for ≥ 1.4 s.
            synchronized(lock) { lock.notifyAll() }
            if (state.isReceivingFrames && now - lastFrameStateMs > 2500 && synchronized(lock) { now - lastFrameMs > 2500 }) {
                update { it.copy(isReceivingFrames = false, fps = 0) }
            }
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 5000
            val request = readRequest(socket.getInputStream()) ?: run { closeQuietly(socket); return }
            val lines = request.split("\r\n")
            val parts = lines.firstOrNull().orEmpty().split(" ")
            val path = if (parts.size >= 2) parts[1] else "/"
            val host = requestHost(lines)
            val out = socket.getOutputStream()
            when {
                path.startsWith("/stream") -> { streamTo(socket, out); return }
                path.startsWith("/obs") -> respond(out, "text/html; charset=utf-8", RelayPages.obs())
                path.startsWith("/Slengine-Live.bat") || path.startsWith("/launcher.bat") ->
                    respond(out, "application/octet-stream", RelayPages.windowsLauncherBat(host).toByteArray(), "Slengine-Live.bat")
                path.startsWith("/Slengine-Live.html") || path.startsWith("/player.html") ->
                    respond(out, "text/html; charset=utf-8", RelayPages.standaloneZeroIpHtml(host).toByteArray(), "Slengine-Live.html")
                path.startsWith("/health") -> respond(out, "text/plain", "ok".toByteArray(), cors = true)
                path.startsWith("/status") -> respond(out, "application/json", statusJson().toByteArray(), cors = true)
                path.startsWith("/manifest.webmanifest") -> respond(out, "application/manifest+json", RelayPages.MANIFEST.toByteArray())
                path.startsWith("/frame.jpg") -> {
                    val jpeg = synchronized(lock) { latestJpeg }
                    if (jpeg == null || jpeg.isEmpty()) {
                        out.write("HTTP/1.1 204 No Content\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
                    } else {
                        respond(out, "image/jpeg", jpeg, cors = true)
                    }
                }
                else -> respond(out, "text/html; charset=utf-8", RelayPages.viewer())
            }
            out.flush()
        } catch (_: IOException) {
        } finally {
            if (clients.none { it.socket === socket }) closeQuietly(socket)
        }
    }

    internal fun statusJson(): String {
        val now = System.currentTimeMillis()
        val (hasFrame, last, fps) = synchronized(lock) { Triple(latestJpeg != null, lastFrameMs, reportedFps) }
        val live = hasFrame && (isIngestActive || now - last < 30_000)
        val shown = if (live) max(1, fps) else 0
        return "{\"live\":$live,\"fps\":$shown}"
    }

    private fun streamTo(socket: Socket, out: OutputStream) {
        val client = StreamClient(socket)
        clients += client
        update { it.copy(viewerCount = clients.size) }
        try {
            socket.soTimeout = 0
            // A viewer never sends anything after its request; EOF means the browser tab is gone.
            Thread({
                try {
                    while (socket.getInputStream().read() >= 0) { /* ignore */ }
                } catch (_: IOException) {
                }
                removeClient(client)
                synchronized(lock) { lock.notifyAll() }
            }, "slengine-relay-eof").apply { isDaemon = true; start() }
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=$BOUNDARY\r\n" +
                    "Access-Control-Allow-Origin: *\r\nCache-Control: no-cache, no-store, must-revalidate\r\n" +
                    "Pragma: no-cache\r\nConnection: keep-alive\r\n\r\n").toByteArray()
            )
            out.flush()
            while (!socket.isClosed) {
                val jpeg: ByteArray
                synchronized(lock) {
                    while (true) {
                        if (socket.isClosed || server == null) return
                        val frame = latestJpeg
                        val fresh = frame != null && frameSeq != client.sentSeq
                        val still = frame != null && System.currentTimeMillis() - lastFrameMs >= 1400 && isIngestActive
                        if (fresh || still) {
                            jpeg = frame!!
                            client.sentSeq = frameSeq
                            break
                        }
                        lock.wait(1500)
                    }
                }
                client.isSending = true
                client.sendStartedMs = System.currentTimeMillis()
                out.write("--$BOUNDARY\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n".toByteArray())
                out.write(jpeg)
                out.write(CRLF)
                out.flush()
                client.isSending = false
            }
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
        } finally {
            removeClient(client)
        }
    }

    private fun removeClient(c: StreamClient) {
        closeQuietly(c.socket)
        if (clients.remove(c)) update { it.copy(viewerCount = clients.size) }
    }

    private fun requestHost(lines: List<String>): String {
        for (line in lines.drop(1)) {
            if (line.lowercase().startsWith("host:")) {
                val sanitized = line.substring(5).trim().filter { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' || it == ':' }
                if (sanitized.isNotEmpty()) return sanitized
            }
        }
        val ip = fallbackHostProvider() ?: "127.0.0.1"
        return "$ip:$port"
    }

    private fun update(f: (State) -> State) {
        val next: State
        synchronized(this) {
            next = f(state)
            if (next == state) return
            state = next
        }
        onStateChange?.invoke(next)
    }

    companion object {
        /** Same port as iOS (`LiveBridgeConfig.relayPort`). */
        const val RELAY_PORT = 47822
        private const val BOUNDARY = "slengineframe"
        private val CRLF = "\r\n".toByteArray()

        internal fun readRequest(input: InputStream): String? {
            val buf = ByteArray(8192)
            var n = 0
            while (n < buf.size) {
                val r = try { input.read(buf, n, buf.size - n) } catch (e: SocketException) { -1 }
                if (r <= 0) break
                n += r
                if (String(buf, 0, n, Charsets.ISO_8859_1).contains("\r\n\r\n")) break
            }
            return if (n == 0) null else String(buf, 0, n, Charsets.UTF_8)
        }

        private fun respond(out: OutputStream, type: String, body: ByteArray, attachment: String? = null, cors: Boolean = false) {
            val sb = StringBuilder("HTTP/1.1 200 OK\r\nContent-Type: ").append(type).append("\r\n")
            if (cors) sb.append("Access-Control-Allow-Origin: *\r\n")
            if (attachment != null) sb.append("Content-Disposition: attachment; filename=\"").append(attachment).append("\"\r\n")
            sb.append("Content-Length: ").append(body.size).append("\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
            out.write(sb.toString().toByteArray())
            out.write(body)
        }

        private fun respond(out: OutputStream, type: String, body: String) = respond(out, type, body.toByteArray())

        private fun closeQuietly(s: Socket) {
            try { s.close() } catch (_: IOException) {}
        }
    }
}
