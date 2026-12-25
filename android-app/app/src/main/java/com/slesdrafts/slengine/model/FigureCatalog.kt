package com.slesdrafts.slengine.model

import android.content.Context
import org.json.JSONObject

/** Full-body figures of the draft stage with their size in the game (same table as the website). */
object FigureCatalog {
    data class Figure(val url: String, val width: Float, val height: Float)

    private var sizes: Map<Int, Pair<Float, Float>> = emptyMap()
    private var own: Map<Int, String> = emptyMap()

    fun init(context: Context) {
        if (sizes.isEmpty()) runCatching { load(context.assets.open("figuren.json").use { it.readBytes().toString(Charsets.UTF_8) }) }
    }

    fun load(json: String) {
        val o = JSONObject(json)
        val m = o.getJSONObject("m")
        val u = o.getJSONObject("u")
        own = u.keys().asSequence().associate { it.toInt() to "https://slesdrafts.com/assets/" + u.getString(it) }
        sizes = m.keys().asSequence().associate { k -> k.toInt() to m.getJSONArray(k).let { it.getDouble(1).toFloat() to it.getDouble(0).toFloat() } }
    }

    fun of(brawlerKey: String): Figure? {
        val id = BrawlerCatalog.info(brawlerKey)?.brawlifyId ?: return null
        val (w, h) = sizes[id] ?: (560f to 700f)
        return Figure(own[id] ?: "https://cdn.brawlify.com/brawlers/model/$id.png", w, h)
    }
}
