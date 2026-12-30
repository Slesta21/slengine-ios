package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.SlengineSettings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The board and the preferences that actually change the answer, not the overlay's appearance. */
data class EvaluationKey(
    val board: String, val pool: PickPool?, val rankBlue: Int, val rankRed: Int,
    val model: String, val factors: String, val language: String
) {
    companion object {
        fun of(draft: DraftSnapshot, settings: SlengineSettings, ready: Set<String>?, favorites: Set<String>): EvaluationKey {
            val pool = if (PickPool.appliesTo(draft, draft.currentTurnTeam)) PickPool.of(settings, ready, favorites) else null
            return EvaluationKey(draft.changeSignature, pool, settings.rankBlue, settings.rankRed,
                settings.model, settings.factors, settings.language)
        }
    }
}

/** The board after one pick is also the board before the next pick. Share successful GETs with
 * grading, but apply the local filters and translations afresh. Never share mutable JSON objects. */
internal class DraftResponses(private val clock: () -> Long = System::nanoTime) {
    private class Entry {
        val lock = Mutex()
        var answer: String? = null
        var stored = 0L
    }

    private val entries = LinkedHashMap<String, Entry>(32, .75f, true)

    suspend fun get(url: String, load: suspend () -> String): String {
        val entry = synchronized(entries) {
            entries.getOrPut(url) { Entry() }.also {
                if (entries.size > 32) entries.remove(entries.keys.first())
            }
        }
        return entry.lock.withLock {
            entry.answer?.let { if (clock() - entry.stored < 300_000_000_000L) return it }
            val answer = load()
            entry.answer = answer.takeIf { it.length <= 128 * 1024 }
            entry.stored = clock()
            answer
        }
    }
}

/** When it is worth asking ahead: at once for a pick that is made; for a selected brawler only when it stays, and not for
 * everyone who is tried out. */
internal class EarlyAsk {
    private var board = ""
    private var last = ""
    private val asked = HashSet<String>()
    private var tried = 0
    private val retryOnLock = HashSet<String>()

    /** One second chance when a speculative hover failed and a check mark now backs it. */
    fun missed(now: String, coming: String) {
        if (board == now && coming in asked) retryOnLock.add(coming)
    }

    fun worth(now: String, coming: String, sure: Boolean, urgent: Boolean = false): Boolean {
        if (now != board) { board = now; asked.clear(); retryOnLock.clear(); tried = 0; last = "" }
        val stays = coming == last
        last = coming
        if (coming == now) return false
        if (coming in asked) return sure && retryOnLock.remove(coming)
        if (!sure && ((!urgent && !stays) || tried >= MAX_TRIED)) return false
        if (!sure) tried++
        asked.add(coming)
        return true
    }

    companion object { const val MAX_TRIED = 4 }
}
