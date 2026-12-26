package com.slesdrafts.slengine.update

import android.content.Context
import org.json.JSONObject

/**
 * One short line about what is new, per language: `neu.json` in the app, the same as "news" in `android.json`.
 * Nothing written = "Small fixes". The build empties it if the published version already said the same.
 */
object News {
    const val MAX = 110
    private var own: Map<String, String> = emptyMap()

    fun init(context: Context) { own = runCatching { read(JSONObject(context.assets.open("neu.json").use { it.readBytes().toString(Charsets.UTF_8) })) }.getOrDefault(emptyMap()) }

    /** What this version brought. */
    fun ofThisVersion() = own

    fun read(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        return o.keys().asSequence().mapNotNull { k -> (o.opt(k) as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { k to it.take(2 * MAX) } }.toMap()
    }

    /** Null = nothing to tell, only small fixes. */
    fun text(news: Map<String, String>, language: String): String? = news[language] ?: news["en"]
}
