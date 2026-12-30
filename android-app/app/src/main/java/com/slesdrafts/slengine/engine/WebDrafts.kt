package com.slesdrafts.slengine.engine

import android.content.Context
import com.slesdrafts.slengine.model.DraftSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * The drafts Slengine has read live, for the draft analysis on slesdrafts.com. They stay on the phone until the player
 * opens the analysis; from then on new ones follow by themselves. The server only knows a checksum of a random code
 * and the player tag, and [off] deletes everything there again.
 */
class WebDrafts(context: Context, private val scope: CoroutineScope, private val tag: () -> String?) {
    private val prefs = context.getSharedPreferences("slengine_web_drafts", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder().addInterceptor(SlesdraftsApp.interceptor)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val sending = Mutex()
    private var current: String? = null
    private var list: List<JSONObject> = load()

    val on: Boolean get() = prefs.getBoolean("on", false)
    val count: Int get() = list.size

    /** Called with every picture of a finished draft; a pick that is taken back replaces it. */
    fun finished(draft: DraftSnapshot, rank: Int?) {
        val old = list.firstOrNull { it.optString("id") == current }
        if (old != null && old.optString("ma") != draft.mapKey) current = null
        val id = current ?: UUID.randomUUID().toString()
        val start = list.firstOrNull { it.optString("id") == id }?.optLong("t0") ?: System.currentTimeMillis()
        val b = entry(id, draft, start, rank, tag().orEmpty()) ?: return
        if (old != null && current != null && old.optJSONArray("picks").toString() == b.optJSONArray("picks").toString()) return
        current = id
        save((listOf(b) + list.filterNot { it.optString("id") == id }).take(MAX))
    }

    /** The set of [draft] is over and all six brawlers were found in the battle log. */
    fun result(draft: DraftSnapshot, won: Boolean, score: String?) {
        val b = list.firstOrNull { it.optString("id") == current && it.optString("ma") == draft.mapKey } ?: return
        b.put("sieg", won).put("geprueft", true).put("neu", true)
        score?.let { b.put("stand", it) }
        save(list)
        send(all = true)
    }

    /** The last draft can no longer change. */
    fun newDraft() {
        if (current == null) return
        current = null
        send()
    }

    fun send(all: Boolean = false) {
        if (on) scope.launch { upload(all) }
    }

    /** Uploads everything and returns the address of the analysis, or null if that did not work. */
    suspend fun open(): String? {
        val t = clean(tag().orEmpty()).ifEmpty { return null }
        // Kept even if the upload fails: what may have arrived can still be deleted with it.
        val code = prefs.getString("code", null)
            ?: ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }.also { prefs.edit().putString("code", it).apply() }
        if (!upload(all = true)) return null
        prefs.edit().putBoolean("on", true).apply()
        return address(code, t)
    }

    /** [all] also takes the draft that could still be corrected; the server replaces it later. */
    private suspend fun upload(all: Boolean = false): Boolean = sending.withLock {
        val code = prefs.getString("code", null) ?: return false
        val mine = clean(tag().orEmpty())
        val open = list.filter { it.optBoolean("neu") && (all || it.optString("id") != current) }
        var ok = true
        for ((t, l) in open.groupBy { it.optString("tag").ifEmpty { mine } }) {
            if (t.isEmpty()) continue
            val sent = l.map { it.toString() }
            // Known before the first byte leaves, so that deleting later reaches every tag.
            prefs.edit().putStringSet("tags", tags() + t).apply()
            val body = JSONObject().put("c", code).put("tag", t).put("l", JSONArray(l.map(::outgoing)))
            if (withContext(Dispatchers.IO) { post(body) }) l.forEachIndexed { i, b -> if (b.toString() == sent[i]) b.put("tag", t).put("neu", false) } else ok = false
        }
        save(list)
        ok
    }

    /** Deletes the drafts on the server; those on the phone stay. */
    suspend fun off(): Boolean = sending.withLock {
        val code = prefs.getString("code", null) ?: return true
        for (t in tags()) if (!withContext(Dispatchers.IO) { post(JSONObject().put("c", code).put("tag", t).put("weg", true)) }) return false
        prefs.edit().remove("on").remove("code").remove("tags").apply()
        list.forEach { it.put("neu", true) }
        save(list)
        true
    }

    private fun tags(): Set<String> = prefs.getStringSet("tags", null)?.toSet().orEmpty()

    internal var post: (JSONObject) -> Boolean = ::toServer

    private fun toServer(body: JSONObject): Boolean = try {
        val req = Request.Builder().url(ENDPOINT).post(body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use { it.isSuccessful && JSONObject(it.body?.string().orEmpty()).optBoolean("ok") }
    } catch (_: Exception) {
        false
    }

    private fun save(l: List<JSONObject>) {
        list = l
        prefs.edit().putString("drafts", JSONArray(l).toString()).apply()
    }

    private fun load(): List<JSONObject> = try {
        val a = JSONArray(prefs.getString("drafts", "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    } catch (_: Exception) {
        emptyList()
    }

    companion object {
        const val ENDPOINT = "https://slesdrafts.com/.netlify/functions/bs-verlauf"
        /** The website shows and the server takes at most 200 at once. */
        const val MAX = 200

        internal fun clean(tag: String) = tag.uppercase().filter { it in '0'..'9' || it in 'A'..'Z' }

        internal fun address(code: String, tag: String) = "https://slesdrafts.com/#app=$code&t=$tag"

        /** The record of the website (`sd_drafts_v1`); `tag` and `neu` stay on the phone. Null if the order was not read. */
        internal fun entry(id: String, d: DraftSnapshot, startMs: Long, rank: Int?, tag: String): JSONObject? {
            if (d.totalPicks != 6) return null
            return DraftShare.body(id, d, startMs, rank, SlesdraftsApp.versionName, null)
                ?.put("man", d.mapName)?.put("fertig", true)?.put("app", 1)?.put("tag", clean(tag))?.put("neu", true)
        }

        internal fun outgoing(b: JSONObject) = JSONObject(b.toString()).apply { remove("tag"); remove("neu") }
    }
}
