package com.slesdrafts.slengine.vision

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * App-wide reference vectors (`sle-ref.json` + `live-standard.json` + `bs-live-muster`), backed by the
 * iOS-exact [ReferenceEngine].
 *
 * The previous loader expected objects keyed by brawler (`{"b":{…},"r":{…},"x":{…}}`), but the files are
 * `{"p":[{k,v:base64}],"pb":[…]}` and `{"p":[{k,v:[…]}],"b":[…]}`. It loaded 0 references, so every slot
 * was seen as "locked" but never matched to a brawler – only the map (OCR) was recognized.
 */
object ReferenceMatcher {
    /** Shared engine (also used directly by [com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer]). */
    val engine = ReferenceEngine()
    private var loadedBundled = false
    private var cacheDir: File? = null
    @Volatile private var lastRemoteMs = 0L

    private const val REF_URL = "https://slesdrafts.com/sle-ref.json?v=4"
    private const val STANDARD_URL = "https://slesdrafts.com/.netlify/functions/bs-live-muster?standard=1"
    private const val COMMUNITY_URL = "https://slesdrafts.com/.netlify/functions/bs-live-muster"
    private const val REMOTE_INTERVAL_MS = 6L * 60 * 60 * 1000

    val catalogVersion: Int get() = engine.catalogVersion

    val totalReferenceCount: Int get() = engine.referenceCount

    /** Cached network copies first (newer), bundled assets otherwise. */
    fun loadBundledIfNeeded(context: Context) {
        synchronized(this) {
            if (loadedBundled) return
            loadedBundled = true
            cacheDir = context.applicationContext.cacheDir
        }
        fun asset(name: String) = runCatching { context.assets.open(name).bufferedReader().use { it.readText() } }.getOrNull()
        if (readCache("sle-ref.json")?.let { engine.loadRef(it) } != true) {
            asset("sle-ref.json")?.let { engine.loadRef(it) }
        }
        // Bundled first, then the cache: a cached online set that is older than the bundled one is rejected.
        asset("live-standard.json")?.let { engine.loadStandard(it) }
        readCache("live-standard.json")?.let { engine.loadStandard(it) }
        readCache("community.json")?.let { engine.loadCommunity(it) }
    }

    /** JVM unit tests (no assets / Context). */
    fun loadFromJsonText(sleRef: String?, liveStandard: String?) {
        synchronized(this) { loadedBundled = true }
        sleRef?.let { engine.loadRef(it) }
        liveStandard?.let { engine.loadStandard(it) }
    }

    /** Fresh `sle-ref.json`, standard and community vectors, at most every 6 h (like iOS). */
    suspend fun refreshCommunityVectors() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (now - lastRemoteMs < REMOTE_INTERVAL_MS) return@withContext
        lastRemoteMs = now
        val client = OkHttpClient.Builder()
        .addInterceptor(com.slesdrafts.slengine.engine.SlesdraftsApp.interceptor)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        fun fetch(url: String): String? = runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()
        fetch(REF_URL)?.let { if (engine.loadRef(it)) writeCache("sle-ref.json", it) }
        fetch(STANDARD_URL)?.let { if (engine.loadStandard(it)) writeCache("live-standard.json", it) }
        fetch(COMMUNITY_URL)?.let { if (engine.loadCommunity(it)) writeCache("community.json", it) }
    }

    private fun readCache(name: String): String? = cacheDir?.let { File(it, "refs-$name") }?.takeIf { it.isFile }?.let {
        runCatching { it.readText() }.getOrNull()
    }

    private fun writeCache(name: String, text: String) {
        val dir = cacheDir ?: return
        runCatching { File(dir, "refs-$name").writeText(text) }
    }

    fun dotProduct(a: FloatArray, b: FloatArray): Float = ReferenceEngine.dotProduct(a, b)

    fun hasRealPortraitChannels(vec: FloatArray, isBlue: Boolean): Boolean = ReferenceEngine.hasRealPortraitChannels(vec, isBlue)

    fun matchPick(featureVectors: List<FloatArray>, isBlue: Boolean, excludedKeys: Set<String> = emptySet()): ReferenceMatch? =
        engine.matchPick(featureVectors, isBlue, excludedKeys)

    fun matchBan(featureVectors: List<FloatArray>, isBlueSide: Boolean, excludedKeys: Set<String> = emptySet()): ReferenceMatch? =
        engine.matchBan(featureVectors, emptyList(), isBlueSide, excludedKeys)

    fun matchMap(featureVectors: List<FloatArray>, modeColorHint: String?): ReferenceMatch? =
        engine.matchMap(featureVectors, modeColorHint)
}
