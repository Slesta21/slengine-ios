package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.L
import com.slesdrafts.slengine.model.SlesLang
import com.slesdrafts.slengine.model.tx
import android.content.Context
import android.graphics.Bitmap
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.vision.ArgbFrameBuffer
import com.slesdrafts.slengine.vision.DraftFrameAnalyzer
import com.slesdrafts.slengine.vision.DraftStateTracker
import com.slesdrafts.slengine.vision.MapOcrRecognizer
import com.slesdrafts.slengine.vision.ReferenceMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Central state hub connecting LiveOverlayService (MediaProjection + Floating HUD) and the Jetpack Compose UI.
 */
object SlengineSessionStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var appContext: Context
    lateinit var accountService: AccountEloService
        private set

    private val _state = MutableStateFlow(OverlayHudState())
    val state: StateFlow<OverlayHudState> = _state.asStateFlow()

    private var evalJob: Job? = null
    private var lastEvalSignature: String = ""
    private var lastEvalFailMs = 0L
    private const val EVAL_RETRY_MS = 8_000L
    private const val EVAL_RETRIES = 20
    private var draftRun = 0
    /** Picks known when the lobby search of this draft started (0 = not started). */
    private var polledPickCount = 0
    private var lastDraftMapKey: String? = null
    private var manualMyBlueSlot: Int? = null

    lateinit var archive: DraftArchive
        private set

    fun toggleComfort(key: String) {
        archive.toggleComfort(key)
        _state.update { it.copy(comfortKeys = archive.comfortKeys) }
    }

    fun deleteSaved(timeMs: Long) {
        archive.delete(timeMs)
        _state.update { it.copy(savedDrafts = archive.drafts) }
    }

    /** Takes back the last pick, or the last ban while there is no pick. */
    fun undo() {
        val d = _state.value.snapshot ?: return
        val n = d.totalPicks
        if (n == 0) {
            if (d.bans.isEmpty()) return
            val bans = d.bans.dropLast(1)
            applyManualDraft(d.copy(phase = DraftPhase.BAN, bans = bans, blueBans = bans.take(3), redBans = bans.drop(3)))
            return
        }
        val planned = d.pickOrder[(n - 1).coerceAtMost(5)]
        val team = if ((if (planned == TeamColor.BLUE) d.bluePicks else d.redPicks).isEmpty()) planned.opponent else planned
        val gone = (if (team == TeamColor.BLUE) d.bluePicks else d.redPicks).last()
        _state.update { s -> s.copy(pickHistory = s.pickHistory.filterNot { it.team == team && it.brawlerKey == BrawlerCatalog.canonicalKey(gone) }) }
        applyManualDraft(
            d.copy(
                phase = DraftPhase.PICK,
                bluePicks = if (team == TeamColor.BLUE) d.bluePicks.dropLast(1) else d.bluePicks,
                redPicks = if (team == TeamColor.RED) d.redPicks.dropLast(1) else d.redPicks
            )
        )
    }

    /** Fills the next free slot by hand. */
    fun placeNext(key: String, asBan: Boolean) {
        val d = _state.value.snapshot ?: return
        if (asBan) {
            if (d.bans.size >= 6) return
            val bans = d.bans + key
            val phase = if (bans.size >= 6) DraftPhase.PICK else DraftPhase.BAN
            applyManualDraft(d.copy(phase = phase, bans = bans, blueBans = bans.take(3), redBans = bans.drop(3)))
            return
        }
        val team = d.copy(phase = DraftPhase.PICK).currentTurnTeam ?: return
        val blue = if (team == TeamColor.BLUE) d.bluePicks + key else d.bluePicks
        val red = if (team == TeamColor.RED) d.redPicks + key else d.redPicks
        applyManualDraft(d.copy(bluePicks = blue, redPicks = red, phase = if (blue.size + red.size >= 6) DraftPhase.FINISHED else DraftPhase.PICK))
    }

    fun setBanPhase(ban: Boolean) {
        val d = _state.value.snapshot ?: return
        if (d.totalPicks == 0) applyManualDraft(d.copy(phase = if (ban) DraftPhase.BAN else DraftPhase.PICK))
    }

    /** Opens a saved draft again. */
    fun openSaved(draft: SavedDraft) {
        startDraftRun()
        val snap = draft.toSnapshot()
        lastDraftMapKey = snap.mapKey
        archive.markKnown(snap)
        _state.update { it.copy(snapshot = snap, pickHistory = draft.history) }
        gradeMissingPicks(snap)
        triggerEvaluate(snap, force = true)
    }

    /** Saves a finished draft once all numbers for exactly this draft are there. */
    private fun archiveIfFinished() {
        val s = _state.value
        val d = s.snapshot ?: return
        val e = s.evaluation ?: return
        if (!::archive.isInitialized || d.totalPicks < 6 || s.isEvaluating || e.activeTeam != null || e.mapKey != d.mapKey || s.pickHistory.size < 6) return
        archive.record(d, e.bluePercent, s.pickHistory)
        _state.update { it.copy(savedDrafts = archive.drafts) }
    }

    fun init(context: Context) {
        try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
            SlesdraftsApp.setVersion(pi.versionName, code)
        } catch (_: Exception) {
        }
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        MapCatalog.init(appContext)
        com.slesdrafts.slengine.model.FigureCatalog.init(appContext)
        ReferenceMatcher.loadBundledIfNeeded(appContext)
        accountService = AccountEloService(appContext)
        archive = DraftArchive(appContext.getSharedPreferences("slengine_archive", Context.MODE_PRIVATE))
        refreshBoost(appContext)

        SlesLang.init(appContext)
        val settings = loadSettings()
        SlesLang.set(settings.language)
        accountService.syncFallbackRank(settings.rankBlue)
        val initialDraft = emptyDraft()
        _state.value = OverlayHudState(
            snapshot = initialDraft,
            settings = settings,
            account = accountService.activeAccount,
            eloEstimate = accountService.lobbyEloEstimate,
            comfortKeys = archive.comfortKeys,
            savedDrafts = archive.drafts
        )

        scope.launch {
            launch { SlengineApiClient.refreshMapCatalog() }
            launch { SlengineApiClient.loadBanPlansIfNeeded() }
            launch { refreshAccount(onlyIfOld = true) }
            launch { MapCatalog.refreshMapImageUrls(appContext) }
            launch { ReferenceMatcher.refreshCommunityVectors() }
        }
        triggerEvaluate(initialDraft, force = true)
    }

    fun setUpdate(change: (com.slesdrafts.slengine.update.AppUpdate?) -> com.slesdrafts.slengine.update.AppUpdate?) =
        _state.update { it.copy(update = change(it.update)) }

    fun setLiveActive(active: Boolean, statusText: String) {
        com.slesdrafts.slengine.update.AppUpdater.used()
        _state.update {
            // A board without a single pick or ban is only the start of the page. Over the game it looked like a (wrong) reading.
            val empty = it.snapshot == null || it.snapshot.totalPicks == 0 && it.snapshot.bans.isEmpty()
            it.copy(
                isLiveActive = active, statusText = statusText, notice = null, readingMap = false,
                captureProblem = com.slesdrafts.slengine.service.CaptureWatch.Problem.NONE,
                snapshot = if (!empty) it.snapshot else if (active) null else emptyDraft(),
                evaluation = if (empty) null else it.evaluation,
            )
        }
        if (_state.value.snapshot == null) dropEvaluation()
        if (!active) _state.value.snapshot?.let { triggerEvaluate(it, force = false) }
    }

    /** No draft, no answer: one still on its way (or its error message) belongs to the draft before. */
    private fun dropEvaluation() {
        evalJob?.cancel()
        lastEvalSignature = ""
        _state.update { it.copy(evaluation = null, isEvaluating = false, evaluationError = null) }
    }

    fun setNotice(notice: com.slesdrafts.slengine.service.HudNotice?) {
        if (_state.value.notice != notice) _state.update { it.copy(notice = notice) }
    }

    fun updateLiveStatus(statusText: String, diagnostic: String = "", readingMap: Boolean = false, mapUnreadable: Boolean = false) {
        _state.update { it.copy(statusText = statusText, diagnosticText = diagnostic, readingMap = readingMap, mapUnreadable = mapUnreadable) }
    }

    /** The next draft runs and its map cannot be read: neither the old board nor the old map may stand there any longer. */
    fun dropOldDraft() {
        if (_state.value.snapshot == null) return
        newDraftSeenSince = 0L
        lastDraftMapKey = "" // whatever map comes now starts a new draft
        evalJob?.cancel()
        lastEvalSignature = ""
        _state.update { it.copy(snapshot = null, evaluation = null, isEvaluating = false, evaluationError = null, pickHistory = emptyList()) }
    }

    fun setCaptureProblem(problem: com.slesdrafts.slengine.service.CaptureWatch.Problem) {
        if (_state.value.captureProblem != problem) _state.update { it.copy(captureProblem = problem) }
    }

    private fun emptyDraft(): DraftSnapshot {
        val map = MapCatalog.maps.firstOrNull() ?: MapCatalog.defaultMaps.first()
        return DraftSnapshot(
            mapKey = map.key, mapName = map.name, modeKey = map.modeKey, phase = DraftPhase.PICK, firstPick = TeamColor.BLUE,
            bluePicks = emptyList(), redPicks = emptyList(), bans = emptyList()
        )
    }

    fun onLiveSnapshot(snapshot: DraftSnapshot, diagnostic: String) {
        val effectiveSnap = if (manualMyBlueSlot != null) {
            snapshot.copy(myBlueSlot = manualMyBlueSlot)
        } else snapshot

        val isNewMap = lastDraftMapKey != null && lastDraftMapKey != effectiveSnap.mapKey
        val prev = _state.value.snapshot
        // iOS `LiveDraftHold`: after the draft the finished board stays until a really new draft shows up.
        if (prev != null && (prev.phase == DraftPhase.FINISHED || prev.totalPicks >= 6) && !isSameDraft(prev, effectiveSnap)) {
            // iOS 33e9be4/003f2f4: a complete held draft is replaced only when shouldKeepHeld says so for
            // ≥ 3 s without a gap > 3 s; every "keep" frame starts over. The same draft passes at once.
            val now = System.currentTimeMillis()
            if (shouldKeepHeld(prev, effectiveSnap)) {
                newDraftSeenSince = 0L
                _state.update { it.copy(diagnosticText = diagnostic) }
                return
            }
            if (newDraftSeenSince == 0L || now - lastNewDraftSeenAt > 3_000L) newDraftSeenSince = now
            lastNewDraftSeenAt = now
            // The tracker has already made sure of a ban phase over several pictures.
            if (effectiveSnap.phase != DraftPhase.BAN && now - newDraftSeenSince < 3_000L) {
                _state.update { it.copy(diagnosticText = diagnostic) }
                return
            }
            newDraftSeenSince = 0L
        }
        val isFreshReset = (prev != null && prev.totalPicks > 0 && effectiveSnap.totalPicks == 0)
        if (isNewMap || isFreshReset) {
            lastDraftMapKey = effectiveSnap.mapKey
            startDraftRun()
            accountService.stopPolling()
            accountService.markDraftStarted()
            _state.update {
                it.copy(
                    pickHistory = emptyList(),
                    evaluation = null,
                    newDraftBannerMap = MapCatalog.shownName(effectiveSnap.mapKey, effectiveSnap.mapName),
                    eloEstimate = accountService.lobbyEloEstimate
                )
            }
            scope.launch {
                delay(2600L)
                _state.update { it.copy(newDraftBannerMap = null) }
            }
        } else if (lastDraftMapKey == null) {
            lastDraftMapKey = effectiveSnap.mapKey
        }

        gradeMissingPicks(effectiveSnap)

        _state.update {
            it.copy(
                snapshot = effectiveSnap,
                readingMap = false,
                evaluation = it.evaluation?.without(effectiveSnap),
                diagnosticText = diagnostic,
                statusText = when (effectiveSnap.phase) {
                    DraftPhase.BAN -> "${MapCatalog.shownName(effectiveSnap.mapKey, effectiveSnap.mapName)} · " + tx("Ban-Phase", "Ban Phase")
                    DraftPhase.FINISHED -> "${MapCatalog.shownName(effectiveSnap.mapKey, effectiveSnap.mapName)} · " + tx("Draft fertig", "Draft done")
                    else -> "${MapCatalog.shownName(effectiveSnap.mapKey, effectiveSnap.mapName)} · Live (${effectiveSnap.totalPicks}/6)"
                }
            )
        }

        // iOS: from 4 picks on (a late pick may be missed), once more when the draft is complete. Not on every
        // frame: that restarted the search again and again while the finished board was visible.
        val picks = effectiveSnap.totalPicks
        if (accountService.activeAccount != null && ((picks >= 4 && polledPickCount == 0) || (picks == 6 && polledPickCount < 6))) {
            polledPickCount = picks
            accountService.startPostMatchPolling(scope, effectiveSnap) { est, status ->
                _state.update { it.copy(eloEstimate = est?.takeIf { e -> e.isExactLobby }, statusText = status ?: it.statusText) }
            }
        }

        triggerEvaluate(effectiveSnap, force = false)
    }

    /** iOS 50c9453: boost.json at start (no cache, with x-sd-app); cached in prefs, old list kept offline / on 404. */
    private fun refreshBoost(ctx: Context) {
        val prefs = ctx.getSharedPreferences("slengine_boost", Context.MODE_PRIVATE)
        prefs.getString("boost_v1", null)?.let { com.slesdrafts.slengine.model.BoostCatalog.load(it) }
        scope.launch(Dispatchers.IO) {
            if (SlesdraftsApp.isPaused) return@launch
            try {
                val client = okhttp3.OkHttpClient.Builder()
                    .addInterceptor(SlesdraftsApp.interceptor)
                    .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val req = okhttp3.Request.Builder().url(com.slesdrafts.slengine.model.BoostCatalog.URL)
                    .header("Cache-Control", "no-cache").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    if (com.slesdrafts.slengine.model.BoostCatalog.load(body)) {
                        prefs.edit().putString("boost_v1", body).apply()
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private var newDraftSeenSince = 0L
    private var lastNewDraftSeenAt = 0L

    private fun heldKeys(d: DraftSnapshot) = (d.bluePicks + d.redPicks + d.bans + d.blueBans + d.redBans)
        .map { BrawlerCatalog.canonicalKey(it) }.toSet()

    /** iOS 003f2f4 `LiveDraftHold.isSameDraft`: same map, same pick count, content a non-empty subset. */
    internal fun isSameDraft(held: DraftSnapshot, incoming: DraftSnapshot): Boolean {
        val inKeys = heldKeys(incoming)
        return inKeys.isNotEmpty() && heldKeys(held).containsAll(inKeys) &&
            incoming.totalPicks == held.totalPicks && incoming.mapKey == held.mapKey
    }

    /**
     * iOS 003f2f4 `LiveDraftHold.shouldKeepHeld` (website `lvSperren`, live-ui.js Build 336): a complete draft
     * is released only by a ban phase, or, if that was missed, by another map with brawlers the held draft
     * doesn't have. The map name is read only every second or so, so a frame without it says nothing: asking for it in
     * every frame held the old result for good.
     */
    internal fun shouldKeepHeld(held: DraftSnapshot, incoming: DraftSnapshot): Boolean {
        if (held.totalPicks == 0) return false
        if (incoming.mapKey.isEmpty()) return true
        if (incoming.phase == DraftPhase.BAN) return false
        val inKeys = heldKeys(incoming)
        if (held.mapKey.isNotEmpty() && held.mapKey != incoming.mapKey && inKeys.isNotEmpty() &&
            !heldKeys(held).containsAll(inKeys)) return false
        return true
    }

    fun applyManualDraft(snapshot: DraftSnapshot) {
        val prev = _state.value.snapshot
        if (prev != null && prev.mapKey != snapshot.mapKey) {
            startDraftRun()
            _state.update { it.copy(pickHistory = emptyList()) }
        }
        gradeMissingPicks(snapshot)
        lastDraftMapKey = snapshot.mapKey
        _state.update { it.copy(snapshot = snapshot, evaluation = it.evaluation?.without(snapshot)) }
        triggerEvaluate(snapshot, force = true)
    }

    fun selectMap(map: DraftMapInfo) {
        val cur = _state.value.snapshot
        val next = DraftSnapshot(
            mapKey = map.key,
            mapName = map.name,
            modeKey = map.modeKey,
            phase = DraftPhase.PICK,
            firstPick = cur?.firstPick ?: TeamColor.BLUE,
            bluePicks = emptyList(),
            redPicks = emptyList(),
            bans = emptyList(),
            myBlueSlot = manualMyBlueSlot
        )
        startDraftRun()
        lastDraftMapKey = map.key
        accountService.stopPolling()
        accountService.markDraftStarted()
        _state.update { it.copy(snapshot = next, pickHistory = emptyList(), eloEstimate = accountService.lobbyEloEstimate) }
        triggerEvaluate(next, force = true)
    }

    fun toggleFirstPick() {
        val cur = _state.value.snapshot ?: return
        applyManualDraft(cur.copy(firstPick = cur.firstPick.opponent))
    }

    fun resetDraft() {
        if (_state.value.isLiveActive) {
            startDraftRun()
            lastDraftMapKey = null
            _state.update { it.copy(snapshot = null, evaluation = null, pickHistory = emptyList()) }
            dropEvaluation()
            return
        }
        val cur = _state.value.snapshot
        val map = cur?.let { MapCatalog.mapForKey(it.mapKey) } ?: MapCatalog.maps.first()
        selectMap(map)
    }

    fun toggleManualMyBlueSlot(slot: Int) {
        manualMyBlueSlot = if (manualMyBlueSlot == slot) null else slot
        val cur = _state.value.snapshot ?: return
        applyManualDraft(cur.copy(myBlueSlot = manualMyBlueSlot))
    }

    fun updateSettings(transform: (SlengineSettings) -> SlengineSettings) {
        val updated = transform(_state.value.settings)
        saveSettings(updated)
        SlesLang.set(updated.language)
        accountService.syncFallbackRank(updated.rankBlue)
        _state.update { it.copy(settings = updated, eloEstimate = accountService.lobbyEloEstimate) }
        _state.value.snapshot?.let { triggerEvaluate(it, force = true) }
    }

    suspend fun connectAccount(rawTag: String): Result<ConnectedAccount> {
        val res = accountService.connect(rawTag)
        res.onSuccess { acc ->
            polledPickCount = 0
            _state.update { it.copy(account = acc, eloEstimate = accountService.lobbyEloEstimate) }
            _state.value.snapshot?.let { triggerEvaluate(it, force = true) }
        }
        return res
    }

    /** Upgrades since the last visit: without this, "Only Power 11" kept the list of the day the tag was entered. */
    suspend fun refreshAccount(onlyIfOld: Boolean): Boolean {
        val acc = accountService.activeAccount ?: return false
        if (onlyIfOld && System.currentTimeMillis() - acc.loadedAtMs < REFRESH_ACCOUNT_MS) return false
        val new = accountService.connect(acc.tag, refresh = true).getOrNull() ?: return false
        _state.update { if (it.account?.tag == new.tag) it.copy(account = new, eloEstimate = accountService.lobbyEloEstimate) else it }
        _state.value.snapshot?.let { triggerEvaluate(it, force = false) }
        return true
    }

    private const val REFRESH_ACCOUNT_MS = 6 * 3_600_000L

    fun disconnectAccount() {
        accountService.disconnect()
        _state.update { it.copy(account = null, eloEstimate = accountService.lobbyEloEstimate) }
        _state.value.snapshot?.let { triggerEvaluate(it, force = true) }
    }

    /** Instant single-shot screenshot analyzer (pick any screenshot from Gallery!). */
    suspend fun analyzeScreenshot(bitmap: Bitmap): String = withContext(Dispatchers.Default) {
        ReferenceMatcher.loadBundledIfNeeded(appContext)
        val buf = ArgbFrameBuffer()
        if (!buf.loadFromBitmap(bitmap, 960)) return@withContext tx("Bild zu klein.", "Image too small.")
        val analyzer = DraftFrameAnalyzer()
        val analysis = analyzer.analyze(buf)
        if (!analysis.isDraftScreen) {
            return@withContext tx("Kein Draft im Bild gefunden. Nimm einen Screenshot, auf dem der ganze Draft zu sehen ist.", "No draft found. Use a screenshot that shows the whole draft.")
        }

        val ocr = MapOcrRecognizer()
        val byName = runCatching {
            com.slesdrafts.slengine.vision.MapNameMatcher(com.slesdrafts.slengine.vision.GameFontRenderer(appContext))
                .match(analysis.mapNameText, analysis.modeColorHint)
        }.getOrNull()
        var mapRes = byName?.takeIf { it.sure }?.let {
            com.slesdrafts.slengine.vision.MapRecognitionResult(it.map, it.score, it.map.name)
        } ?: analysis.mapHeaderNormalizedRect?.let { rect ->
            buf.cropBitmap(rect)?.let { crop ->
                try {
                    ocr.recognizeMap(crop, analysis.modeColorHint)
                } finally {
                    if (!crop.isRecycled) crop.recycle()
                }
            }
        }
        if (mapRes == null && byName != null) {
            mapRes = com.slesdrafts.slengine.vision.MapRecognitionResult(byName.map, byName.score, byName.map.name)
        }
        if (mapRes == null && analysis.mapTextVectors.isNotEmpty()) {
            ReferenceMatcher.matchMap(analysis.mapTextVectors, analysis.modeColorHint)?.let { m ->
                MapCatalog.mapForKey(m.key)?.let { info ->
                    mapRes = com.slesdrafts.slengine.vision.MapRecognitionResult(info, m.score.toDouble(), info.name)
                }
            }
        }

        val fallbackMap = mapRes?.map
            ?: _state.value.snapshot?.let { MapCatalog.mapForKey(it.mapKey) }
            ?: MapCatalog.maps.first()
        val tracker = DraftStateTracker()
        var snap = tracker.update(
            analysis,
            mapRes ?: com.slesdrafts.slengine.vision.MapRecognitionResult(fallbackMap, 0.7, fallbackMap.name),
            immediate = true
        ) ?: return@withContext tx("Draft konnte nicht ausgewertet werden.", "The draft could not be read.")

        // Also detect connected player's Blue slot (`DU`) in screenshot!
        val playerName = accountService.activeAccount?.name
        if (!playerName.isNullOrBlank() && analysis.blueNameNormalizedRects.size == 3) {
            val strips = analysis.blueNameNormalizedRects.mapNotNull { buf.cropBitmap(it) }
            try {
                if (strips.size == 3) {
                    ocr.recognizePlayerSlot(strips, playerName)?.let { slot ->
                        snap = snap.copy(myBlueSlot = slot)
                    }
                }
            } finally {
                strips.forEach { if (!it.isRecycled) it.recycle() }
            }
        }

        ocr.close()
        withContext(Dispatchers.Main) {
            applyManualDraft(snap)
            _state.update { it.copy(diagnosticText = analysis.diagnosticSummary) }
        }
        if (mapRes == null) tx("Map nicht erkannt. Tippe oben auf die Map und wähle sie aus.", "Map not recognized. Tap the map above to choose it.") else ""
    }

    /** Team + brawler whose rating is being loaded (main thread only). */
    private val gradesInFlight = HashSet<String>()

    /**
     * What each rating was calculated from. Live, a ban or the First Pick is sometimes read a moment later than
     * the picks; the rating is then calculated once more instead of keeping the first number.
     */
    private val gradeBasis = HashMap<String, String>()

    private fun basis(before: DraftSnapshot) =
        "${before.mapKey}|${before.firstPick}|${before.bluePicks}|${before.redPicks}|${before.bans.sorted()}"

    private fun gradeId(key: String, team: TeamColor) = team.name + BrawlerCatalog.canonicalKey(key)

    /**
     * iOS d48a607: every pick of both teams without a rating gets one, also double picks, a start in the middle
     * of a draft and after a failed request (3 tries). Before, only a single new pick per frame was rated.
     */
    private fun gradeMissingPicks(draft: DraftSnapshot) {
        class Job(val id: String, val key: String, val team: TeamColor, val before: DraftSnapshot, val after: DraftSnapshot)
        val rated = _state.value.pickHistory.map { gradeId(it.brawlerKey, it.team) }.toSet()
        val missing = (draft.bluePicks.map { it to TeamColor.BLUE } + draft.redPicks.map { it to TeamColor.RED }).mapNotNull { (key, team) ->
            val id = gradeId(key, team)
            if (id in gradesInFlight) return@mapNotNull null
            draft.stateAround(key, team)?.let { (before, after) -> Job(id, key, team, before, after) }
                ?.takeUnless { id in rated && gradeBasis[id].let { b -> b == null || b == basis(it.before) } }
        }
        if (missing.isEmpty()) return
        val ids = missing.map { it.id }
        gradesInFlight += ids
        val run = draftRun
        val settings = _state.value.settings
        scope.launch {
            try {
                var open = missing
                for (attempt in 0 until 3) {
                    if (attempt > 0) delay(4_000L)
                    val failed = ArrayList<Job>()
                    for (job in open) {
                        if (run != draftRun) return@launch
                        val entry = SlengineApiClient.gradePick(job.before, job.after, job.key, job.team, job.after.totalPicks, settings, _state.value.comfortKeys)
                        if (run != draftRun) return@launch
                        if (entry == null) { failed.add(job); continue }
                        gradeBasis[job.id] = basis(job.before)
                        _state.update { cur ->
                            cur.copy(pickHistory = withGrade(cur.pickHistory, entry, cur.snapshot))
                        }
                        archiveIfFinished()
                    }
                    open = failed
                    if (open.isEmpty()) break
                }
            } finally {
                if (run == draftRun) gradesInFlight -= ids.toSet()
            }
        }
    }

    /**
     * Adds a rating. If a pick was first read wrongly, the rating of the wrong brawler goes at the same moment:
     * not earlier, because a pick can disappear from the reading for a second.
     */
    internal fun withGrade(history: List<PickHistoryEntry>, entry: PickHistoryEntry, now: DraftSnapshot?): List<PickHistoryEntry> {
        val id = gradeId(entry.brawlerKey, entry.team)
        val there = now?.let { d -> (d.bluePicks.map { gradeId(it, TeamColor.BLUE) } + d.redPicks.map { gradeId(it, TeamColor.RED) }).toSet() }
        return (history.filterNot { h ->
            val old = gradeId(h.brawlerKey, h.team)
            old == id || (there != null && id in there && h.team == entry.team && old !in there)
        } + entry).sortedBy { it.pickNumber }
    }

    /** A new draft: ratings still being loaded for the old one are dropped. */
    private fun startDraftRun() {
        draftRun++
        gradesInFlight.clear()
        gradeBasis.clear()
        polledPickCount = 0
    }

    private fun triggerEvaluate(snapshot: DraftSnapshot, force: Boolean, attempt: Int = 0) {
        val curSettings = _state.value.settings
        val p11Keys = _state.value.account?.readyKeys(curSettings.minBuffies) ?: emptySet()
        val favKeys = curSettings.favoriteBrawlerKeys.map { BrawlerCatalog.canonicalKey(it) }.toSet()
        val sig = "${snapshot.changeSignature}|${snapshot.myBlueSlot}|${PickPool.of(curSettings, p11Keys, favKeys)}|${curSettings.rankBlue}|${curSettings.rankRed}|${curSettings.model}|${curSettings.factors}|${curSettings.english}"
        // Same draft: skip, unless the last request failed more than 8 s ago (retry without hammering).
        val retryFailed = _state.value.evaluationError != null && System.currentTimeMillis() - lastEvalFailMs > EVAL_RETRY_MS
        if (!force && sig == lastEvalSignature && !retryFailed) return
        lastEvalSignature = sig

        evalJob?.cancel()
        evalJob = scope.launch {
            _state.update { it.copy(isEvaluating = true) }
            try {
                val eval = SlengineApiClient.evaluate(snapshot, curSettings, p11Keys, favKeys)
                _state.update { it.copy(evaluation = eval, isEvaluating = false, evaluationError = null) }
                archiveIfFinished()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastEvalFailMs = System.currentTimeMillis()
                val msg = e.message.orEmpty()
                val text = when {
                    e is SlesdraftsApp.PausedException || SlesdraftsApp.isPaused ->
                        tx("Slengine pausiert · neuer Versuch in 5 Min.", "Slengine paused · retrying in 5 min.")
                    "403" in msg -> tx("Slengine lehnt gerade ab (403)", "Slengine refused the request (403)")
                    else -> tx("Keine Verbindung zur Slengine", "No connection to the Slengine")
                }
                _state.update { it.copy(isEvaluating = false, evaluationError = text) }
                // By hand nothing asks again on its own, so the message would stay until the next tap.
                if (attempt < EVAL_RETRIES && e is java.io.IOException && !SlesdraftsApp.isPaused && "403" !in msg) {
                    delay(EVAL_RETRY_MS)
                    if (sig == lastEvalSignature && _state.value.snapshot?.changeSignature == snapshot.changeSignature)
                        triggerEvaluate(snapshot, force = true, attempt = attempt + 1)
                }
            }
        }
    }

    private fun saveSettings(s: SlengineSettings) {
        val prefs = appContext.getSharedPreferences("slengine_settings", Context.MODE_PRIVATE)
        val obj = JSONObject().apply {
            put("model", s.model)
            put("factors", s.factors)
            put("rankBlue", s.rankBlue)
            put("rankRed", s.rankRed)
            put("english", s.english)
            put("lang", s.lang)
            put("onlyPower11", s.onlyPower11)
            put("minBuffies", s.minBuffies)
            put("onlyFavorites", s.onlyFavorites)
            put("favorites", JSONArray(s.favoriteBrawlerKeys))
            put("compactOverlay", s.compactOverlay)
            put("overlayFigures", s.overlayFigures)
            put("overlayMix", s.overlayMix)
            put("hideInMatch", s.hideInMatch)
            put("overlayColors", s.overlayColors)
            put("overlayNames", s.overlayNames)
            put("pickMessage", s.pickMessage)
            put("tapThrough", s.tapThrough)
            put("tapFade", s.tapFade)
            put("glass", s.glass)
            put("seeThrough", s.seeThrough)
            put("markGrid", s.markGrid)
            put("markStyle", s.markStyle.id)
            put("markDim", s.markDim)
            put("liveReminder", s.liveReminder)
            put("reduceMotion", s.reduceMotion)
            put("autoUpdate", s.autoUpdate)
            put("overlayStyle", s.overlayStyle.id)
        }
        prefs.edit().putString("json", obj.toString()).apply()
    }

    private fun loadSettings(): SlengineSettings {
        val prefs = appContext.getSharedPreferences("slengine_settings", Context.MODE_PRIVATE)
        val raw = prefs.getString("json", null) ?: return SlengineSettings().withLanguage(SlesLang.deviceLanguage())
        return try {
            val o = JSONObject(raw)
            val favs = mutableListOf<String>()
            o.optJSONArray("favorites")?.let { arr ->
                for (i in 0 until arr.length()) favs.add(arr.optString(i))
            }
            SlengineSettings(
                model = o.optString("model", "kombi"),
                factors = o.optString("factors", "").takeIf { it.matches(Regex("[01]{6}")) } ?: com.slesdrafts.slengine.model.ALL_FACTORS,
                rankBlue = o.optInt("rankBlue", 0),
                rankRed = o.optInt("rankRed", 0),
                english = o.optBoolean("english", false),
                lang = o.optString("lang", ""),
                onlyPower11 = o.optBoolean("onlyPower11", false),
                minBuffies = o.optInt("minBuffies", 0).coerceIn(0, 3),
                onlyFavorites = o.optBoolean("onlyFavorites", false),
                favoriteBrawlerKeys = favs,
                compactOverlay = o.optBoolean("compactOverlay", false),
                overlayFigures = o.optBoolean("overlayFigures", false),
                overlayMix = o.optBoolean("overlayMix", false),
                hideInMatch = o.optBoolean("hideInMatch", true),
                overlayColors = o.optBoolean("overlayColors", false),
                overlayNames = o.optBoolean("overlayNames", true),
                pickMessage = o.optBoolean("pickMessage", true),
                tapThrough = o.optBoolean("tapThrough", false),
                tapFade = o.optInt("tapFade", SlengineSettings.MIN_FADE).coerceIn(SlengineSettings.MIN_FADE, SlengineSettings.MAX_FADE),
                glass = o.optInt("glass", 0).coerceIn(0, SlengineSettings.MAX_GLASS),
                seeThrough = o.optBoolean("seeThrough", false),
                markGrid = o.optBoolean("markGrid", false),
                markStyle = com.slesdrafts.slengine.model.MarkStyle.of(o.optString("markStyle", "")),
                markDim = o.optBoolean("markDim", true),
                liveReminder = o.optBoolean("liveReminder", false),
                reduceMotion = o.optBoolean("reduceMotion", false),
                autoUpdate = o.optBoolean("autoUpdate", true),
                overlayStyle = com.slesdrafts.slengine.model.OverlayStyle.of(o.optString("overlayStyle", ""))
            )
        } catch (_: Exception) {
            SlengineSettings()
        }
    }
}
