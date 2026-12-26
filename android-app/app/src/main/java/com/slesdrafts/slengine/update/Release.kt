package com.slesdrafts.slengine.update

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** What `android.json` next to the APK says about the newest release. */
data class Release(val code: Long, val name: String, val sha256: String?, val size: Long, val time: Long, val news: Map<String, String> = emptyMap()) {
    /** 0 = not known. */
    val megabytes: Int get() = if (size <= 0) 0 else ((size + 999_999) / 1_000_000).toInt()

    fun matchesFile(file: File) = (size == 0L || file.length() == size) &&
        (sha256 == null || Release.sha256(file) == sha256)

    fun matchesPackage(packageName: String, expected: String, version: Long, installed: Long) =
        packageName == expected && version == code && version > installed

    companion object {
        /** Null = nothing newer than [installed], or not readable. */
        fun newer(json: String, installed: Long): Release? = runCatching {
            val o = JSONObject(json)
            val name = o.getString("name")
            // Only in newer files. A sum that is there but broken must not count as "no sum".
            val sum = if (o.has("sha256")) o.getString("sha256").lowercase().also { require(it.matches(Regex("[0-9a-f]{64}"))) } else null
            val size = if (o.has("size")) o.getLong("size").also { require(it in 1..300_000_000L) } else 0L
            Release(o.getLong("code"), name, sum, size, o.optLong("time"), News.read(o.optJSONObject("news"))).takeIf { name.isNotBlank() && it.code > installed }
        }.getOrNull()

        fun sha256(f: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s ->
                val b = ByteArray(1 shl 16)
                while (true) {
                    val n = s.read(b)
                    if (n < 0) break
                    d.update(b, 0, n)
                }
            }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** What the start page and the window over it show about a newer release. */
data class AppUpdate(val name: String, val megabytes: Int = 0, val step: Step = Step.OFFER, val percent: Int = 0, val problem: Problem? = null,
    /** The big window; once per version, afterwards the line on the start page stays. */
    val popup: Boolean = false,
    /** Already on the phone: a tap only has to install it. */
    val ready: Boolean = false,
    /** What is new, per language; empty = only small fixes. */
    val news: Map<String, String> = emptyMap()
) {
    /** RIGHT: explains the one page of Android on which installing is allowed. DONE: the new version says hello. */
    enum class Step { OFFER, RIGHT, LOADING, INSTALLING, DONE }
    enum class Problem { NET, SPACE, DAMAGED, BLOCKED, OTHER }

    val busy get() = step == Step.LOADING || step == Step.INSTALLING
}

/** When an update may install itself without a tap. The app ends for a moment, so nobody may notice. */
object QuietTime {
    const val UNUSED_MS = 30 * 60_000L
    const val MAX_TRIES = 3

    /**
     * [releasedAt]: seconds, 0 = not known; [stage]: hours this device waits after a release (0 to 23, by chance). So a broken
     * release reaches a few devices first, and taking `android.json` off the release page stops it for everybody else.
     * [lastUsedMs]: when our app or Live was last in use.
     */
    fun now(nowMs: Long, releasedAt: Long, stage: Int, lastUsedMs: Long, live: Boolean, inFront: Boolean, screenOn: Boolean): Boolean = when {
        live || inFront || screenOn -> false
        // A clock that was set back must not hold updates up for ever.
        nowMs - lastUsedMs in 0 until UNUSED_MS -> false
        else -> ripe(nowMs, releasedAt, stage)
    }

    /** This device's turn has come. */
    fun ripe(nowMs: Long, releasedAt: Long, stage: Int) = releasedAt <= 0 || nowMs >= releasedAt * 1000 + stage * 3_600_000L

    /** Without the user it will not happen: then a notification says so. */
    fun needsUser(sdk: Int, allowed: Boolean, auto: Boolean, tries: Int) = sdk < 31 || !allowed || !auto || tries >= MAX_TRIES
}
