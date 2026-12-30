package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.TeamColor
import kotlin.math.ceil

/**
 * By Articuno227 (github.com/Articuno227/slengine-frost), used with permission.
 * Session-only diagnostics. Nothing is written, transmitted, or logged here. Only the existing
 * user-initiated error report reads the journal. Snapshot references are held solely to correlate
 * recent work with the same board; no board contents, map keys, or identifiers enter the report.
 *
 * Times are caller-provided elapsedRealtime milliseconds. "Available" means a usable answer in
 * the observed state, not the time at which pixels appeared on the screen.
 */
internal class DraftDiagnostics(private val capacity: Int = 64, private val sampleEvery: Int = 4) {
    init {
        require(capacity > 0 && sampleEvery > 0)
    }

    private class Durations(capacity: Int) {
        private val values = LongArray(capacity)
        private var next = 0
        private var size = 0
        var count = 0L
            private set
        fun add(ms: Long) {
            if (ms < 0) return
            values[next] = ms
            next = (next + 1) % values.size
            size = minOf(size + 1, values.size)
            count++
        }
        fun clear() { size = 0; next = 0; count = 0 }
        fun summary(): String {
            if (size == 0) return "n=0"
            val sorted = values.copyOf(size).apply { sort() }
            fun percentile(p: Double) = sorted[(ceil(size * p).toInt() - 1).coerceAtLeast(0)]
            val tail = if (size >= 20) "p95=${percentile(.95)}ms" else "p95=n/a (<20 samples), max=${sorted.last()}ms"
            return "n=$size (total=$count), p50=${percentile(.50)}ms, $tail"
        }
    }

    private enum class Source { NONE, CURRENT_EVALUATION }
    private enum class Context { NO_DRAFT, MAP_UNKNOWN, CAPTURE_NO_PICTURE, CAPTURE_BLACK, CAPTURE_UNREADABLE, OBSTRUCTED, WAIT_BOARD, OTHER_TURN, OWN, ALLY, SLOT_UNKNOWN }
    private data class Event(val since: Long, val kind: String, val context: Context?, val source: Source?, val latency: Long?)
    private val events = arrayOfNulls<Event>(capacity)
    private var eventNext = 0
    private var eventSize = 0

    private val analyzer = Durations(capacity)
    private val frameToAnalysis = Durations(capacity)
    private val confirmedToAvailable = Durations(capacity)
    private val acceptedFrameToHandler = Durations(capacity)
    private val acceptedFrameToAvailable = Durations(capacity)
    private val contextEpisodes = LongArray(Context.entries.size)
    private var run = 0L
    private var startedAt = 0L
    private var active = false
    private var analyzed = 0L
    private var draftFrames = 0L
    private var flashes = 0L
    private var singleBlueConfirmations = 0L
    private var answered = 0L
    private var superseded = 0L
    private var unavailable = 0L

    private var pending: DraftSnapshot? = null
    private var pendingStart = 0L
    private var pendingFrame = 0L
    private var pendingCheck = false
    // Memoized relevant state inputs; e.g. a new unrelated elo estimate should not revalidate an answer.
    private var observedBoard: DraftSnapshot? = null
    private var observedEvaluation: Any? = null
    private var observedSettings: Any? = null
    private var observedAccountIdentity = 0
    private var observedMapUnknown = false
    private var observedCapture = CaptureWatch.Problem.NONE
    private var observedBlocked = false
    private var observedError = false
    private var observedWaiting = false
    private var lastContext: Context? = null
    private var lastSource: Source? = null
    private var lastExplanation: String? = null

    @Synchronized fun start(now: Long): Long {
        run++
        startedAt = now
        active = true
        analyzer.clear(); frameToAnalysis.clear(); confirmedToAvailable.clear()
        acceptedFrameToHandler.clear(); acceptedFrameToAvailable.clear()
        contextEpisodes.fill(0L)
        analyzed = 0; draftFrames = 0; flashes = 0
        singleBlueConfirmations = 0; superseded = 0; unavailable = 0
        answered = 0
        events.fill(null); eventNext = 0; eventSize = 0
        clearReferences()
        event(now, "start")
        return run
    }

    @Synchronized fun stop(token: Long, now: Long) {
        if (!active || token != run) return
        if (pending != null) {
            unavailable++
            event(now, "ended-without-observed-answer")
        }
        event(now, "stop")
        clearReferences()
        active = false
    }

    private fun clearReferences() {
        pending = null; pendingStart = 0L; pendingFrame = 0L; pendingCheck = false
        observedBoard = null; observedEvaluation = null
        observedSettings = null; observedAccountIdentity = 0
        observedMapUnknown = false; observedCapture = CaptureWatch.Problem.NONE; observedBlocked = false; observedError = false; observedWaiting = false
        lastContext = null; lastSource = null; lastExplanation = null
    }

    /** Called once per successful analyzer invocation; no per-frame event allocation. */
    @Synchronized fun analysis(token: Long, arrived: Long, began: Long, ended: Long, draft: Boolean, flash: Boolean) {
        if (!active || token != run || arrived < startedAt || began < arrived || ended < began) return
        analyzed++
        if (flash) flashes++
        if (!draft || flash) return
        draftFrames++
        if ((draftFrames - 1) % sampleEvery != 0L) return
        analyzer.add(ended - began)
        frameToAnalysis.add(ended - arrived)
    }

    private fun sameBoard(a: DraftSnapshot?, b: DraftSnapshot?): Boolean = a === b ||
        (a != null && b != null && a.mapKey == b.mapKey && a.phase == b.phase && a.firstPick == b.firstPick &&
            a.bluePicks == b.bluePicks && a.redPicks == b.redPicks && a.bans == b.bans)

    /**
     * Service calls this after the existing snapshot handler and supplies its entry time.
     * Only count a single newly accepted pick leading to a legal blue turn, not startup, hover,
     * a guessed owner slot, skipped locks, a board correction, or a rejected snapshot.
     */
    @Synchronized fun accepted(token: Long, before: DraftSnapshot?, after: DraftSnapshot?, arrived: Long, entry: Long, completedAt: Long) {
        if (!active || token != run || arrived < startedAt || entry < arrived || completedAt < entry || sameBoard(before, after)) return
        if (pending != null && !sameBoard(pending, after)) {
            superseded++
            event(completedAt, "superseded-without-observed-answer")
            pending = null
        }
        if (before == null || after == null || before.phase != DraftPhase.PICK || after.phase != DraftPhase.PICK ||
            before.mapKey != after.mapKey || before.firstPick != after.firstPick || before.bans != after.bans ||
            !before.fitsOrder || !after.fitsOrder || after.totalPicks != before.totalPicks + 1 ||
            after.currentTurnTeam != TeamColor.BLUE || !legalSingleLock(before, after)) return
        pending = after
        pendingCheck = true
        pendingStart = entry
        pendingFrame = arrived
        acceptedFrameToHandler.add(entry - arrived)
        singleBlueConfirmations++
        event(completedAt, "accepted-single-pick-to-blue")
    }

    /** Exactly one legal pick more. The list is in slot order: the right player of a pair may lock before the left one. */
    private fun legalSingleLock(a: DraftSnapshot, b: DraftSnapshot): Boolean {
        val (old, new) = when (a.currentTurnTeam) {
            TeamColor.BLUE -> if (a.redPicks == b.redPicks) a.bluePicks to b.bluePicks else return false
            TeamColor.RED -> if (a.bluePicks == b.bluePicks) a.redPicks to b.redPicks else return false
            null -> return false
        }
        val added = when {
            new.dropLast(1) == old -> new.last()
            old.isNotEmpty() && a.pickOrder.getOrNull(a.totalPicks - 1) == a.currentTurnTeam &&
                new.last() == old.last() && new.dropLast(2) == old.dropLast(1) -> new[old.lastIndex]
            else -> return false
        }
        return added.isNotBlank() && added !in a.bluePicks + a.redPicks + a.bans
    }

    /** Whether the answer on hand is one for the blue turn on this board. */
    private fun SlengineEvaluation?.answers(board: DraftSnapshot): Boolean =
        this != null && board.phase == DraftPhase.PICK && board.fitsOrder && board.currentTurnTeam == TeamColor.BLUE &&
            mapKey == board.mapKey && activeTeam == TeamColor.BLUE && without(board).picks.isNotEmpty()

    private fun context(s: DraftSnapshot?): Context = when {
        s == null -> Context.NO_DRAFT
        s.phase != DraftPhase.PICK || !s.fitsOrder -> Context.WAIT_BOARD
        s.currentTurnTeam != TeamColor.BLUE -> Context.OTHER_TURN
        s.myBlueSlot == null || s.myBlueSlot !in 0..2 -> Context.SLOT_UNKNOWN
        s.isMyOwnPickTurn -> Context.OWN
        else -> Context.ALLY
    }

    /** Observe live state even without an attached HUD. No pixels or render timestamps are collected. */
    @Synchronized fun observe(token: Long, state: OverlayHudState, now: Long) {
        if (!active || token != run || now < startedAt || !state.isLiveActive) return
        val board = state.snapshot
        val mapUnknown = state.readingMap || state.mapUnreadable
        val capture = state.captureProblem
        val blocked = state.notice?.blocking == true
        val error = state.evaluationError != null
        val wait = state.isEvaluating
        val accountIdentity = System.identityHashCode(state.account)
        val changed = lastContext == null || board !== observedBoard && board != observedBoard ||
            state.evaluation !== observedEvaluation ||
            state.settings != observedSettings || accountIdentity != observedAccountIdentity ||
            mapUnknown != observedMapUnknown || capture != observedCapture || blocked != observedBlocked || error != observedError || wait != observedWaiting
        if (!changed && !pendingCheck) return
        pendingCheck = false
        observedBoard = board; observedEvaluation = state.evaluation
        observedSettings = state.settings; observedAccountIdentity = accountIdentity
        observedMapUnknown = mapUnknown; observedCapture = capture; observedBlocked = blocked; observedError = error; observedWaiting = wait
        val ctx = when {
            capture == CaptureWatch.Problem.NO_PICTURE -> Context.CAPTURE_NO_PICTURE
            capture == CaptureWatch.Problem.BLACK -> Context.CAPTURE_BLACK
            capture == CaptureWatch.Problem.UNREADABLE -> Context.CAPTURE_UNREADABLE
            mapUnknown -> Context.MAP_UNKNOWN
            blocked -> Context.OBSTRUCTED
            board == null -> Context.NO_DRAFT
            else -> context(board)
        }
        val seen = capture == CaptureWatch.Problem.NONE && !mapUnknown && !blocked && board != null
        val currentSource = if (seen && state.evaluation.answers(board!!)) Source.CURRENT_EVALUATION else Source.NONE
        val explanation = when {
            (ctx != Context.OWN && ctx != Context.ALLY && ctx != Context.SLOT_UNKNOWN) || currentSource != Source.NONE -> "state"
            error -> "no-answer-error"
            wait -> "no-answer-pending"
            state.evaluation != null -> "no-usable-current-evaluation"
            else -> "no-current-evaluation"
        }
        if (changed && (ctx != lastContext || currentSource != lastSource || explanation != lastExplanation)) {
            if (ctx != lastContext) contextEpisodes[ctx.ordinal]++
            event(now, explanation, ctx, currentSource)
            lastContext = ctx; lastSource = currentSource; lastExplanation = explanation
        }
        if (pending != null && !sameBoard(pending, board) && now >= pendingStart) {
            superseded++
            event(now, "superseded-without-observed-answer")
            pending = null
        }
        if (pending != null && sameBoard(pending, board) && now >= pendingStart && currentSource != Source.NONE) {
            val ms = now - pendingStart
            confirmedToAvailable.add(ms)
            acceptedFrameToAvailable.add(now - pendingFrame)
            answered++
            event(now, "first-current-answer-observed", ctx, currentSource, ms)
            pending = null
        }
    }

    private fun event(now: Long, kind: String, context: Context? = null, source: Source? = null, latency: Long? = null) {
        events[eventNext] = Event((now - startedAt).coerceAtLeast(0L), kind, context, source, latency)
        eventNext = (eventNext + 1) % capacity
        eventSize = minOf(eventSize + 1, capacity)
    }

    @Synchronized fun report(): String = buildString {
        appendLine("Draft diagnostics (memory only; timings in ms)")
        if (run == 0L) { append("No Live session observed."); return@buildString }
        appendLine("Session: ${if (active) "active" else "stopped"}; analyzed=$analyzed, draft=$draftFrames, transient=$flashes")
        appendLine("Analyzer only (every $sampleEvery eligible draft frames, last $capacity samples): ${analyzer.summary()}")
        appendLine("Accepted frame arrival → analyzer complete: ${frameToAnalysis.summary()}")
        appendLine("Single accepted pick leading to blue: $singleBlueConfirmations, answered=$answered, superseded=$superseded, ended without=$unavailable, still waiting=${if (pending != null) 1 else 0}")
        appendLine("Accepted single-pick frame arrival → snapshot-handler entry: ${acceptedFrameToHandler.summary()}")
        appendLine("Accepted single-pick frame arrival → first observed current answer: ${acceptedFrameToAvailable.summary()}")
        appendLine("Snapshot-handler entry → first observed current answer: ${confirmedToAvailable.summary()}")
        appendLine("Context episodes observed (not frame counts): " + Context.entries.joinToString { "$it=${contextEpisodes[it.ordinal]}" })
        appendLine("Answered = usable evaluation in state (may be cached/prepared). Accepted frame = frame that produced the accepted board; earlier missed or unconfirmed frames are not included. State availability only; no render/display latency measured.")
        appendLine("Recent technical events (up to $capacity; relative ms):")
        repeat(eventSize) { i ->
            val e = events[(eventNext - eventSize + capacity + i) % capacity]!!
            append("+${e.since}ms ${e.kind}")
            e.context?.let { append(" context=$it") }
            e.source?.let { append(" source=$it") }
            e.latency?.let { append(" latency=${it}ms") }
            appendLine()
        }
    }.trimEnd()

    companion object {
        val live = DraftDiagnostics()
    }
}
