package com.slesdrafts.slengine.model

import android.content.Context
import org.json.JSONObject

/**
 * App language. German and English are written in the code; the others come from `sprachen.json`
 * (English text → translation, `#` = number, `$` = name), the same format as on the website.
 */
object SlesLang {
    val all = listOf(
        "de" to "Deutsch", "en" to "English", "es" to "Español", "pt" to "Português", "pl" to "Polski", "fr" to "Français",
        "it" to "Italiano", "uk" to "Українська", "ru" to "Русский", "ja" to "日本語", "ko" to "한국어", "zh" to "简体中文", "tr" to "Türkçe", "ar" to "العربية"
    )

    private class Pattern(val regex: Regex, val tokens: String, val target: String)

    private var file: JSONObject? = null
    private var code = "de"
    private var table: Map<String, String> = emptyMap()
    private var patterns: List<Pattern> = emptyList()
    private val cache = HashMap<String, String>()

    val current: String @Synchronized get() = code

    /** First start: the phone's language if the app has it, else English. */
    fun deviceLanguage(tag: String = java.util.Locale.getDefault().language): String = all.firstOrNull { it.first == tag }?.first ?: "en"

    fun init(context: Context) {
        if (file == null) load(context.assets.open("sprachen.json").use { it.readBytes().toString(Charsets.UTF_8) })
    }

    @Synchronized
    fun load(json: String) {
        file = JSONObject(json)
        val c = code
        code = "de"
        set(c)
    }

    @Synchronized
    fun set(newCode: String) {
        if (newCode == code) return
        code = newCode
        cache.clear()
        val o = file?.optJSONObject(newCode)
        table = o?.keys()?.asSequence()?.associateWith { o.getString(it) } ?: emptyMap()
        // Longer keys first: the most specific pattern wins.
        patterns = table.filterKeys { '#' in it || '$' in it }.entries
            .sortedWith(compareByDescending<Map.Entry<String, String>> { it.key.length }.thenByDescending { it.key })
            .map { (rawKey, rawTarget) ->
                val key = protect(rawKey)
                val target = protect(rawTarget)
                val source = key.map { c ->
                    when (c) {
                        '#' -> "([+\\-−]?\\d[\\d.,]*)"
                        '$' -> "(.+?)"
                        HASH -> "#"
                        else -> Regex.escape(c.toString())
                    }
                }.joinToString("")
                Pattern(Regex("^$source$"), key.filter { it == '#' || it == '$' }, target)
            }
    }

    @Synchronized
    fun translate(text: String): String {
        if (table.isEmpty()) return text
        return cache.getOrPut(text) {
            val core = text.trim(' ')
            val hit = if (core.isEmpty()) null else find(core)
            if (cache.size > 800) cache.clear()
            if (hit == null) text else text.takeWhile { it == ' ' } + hit + text.takeLastWhile { it == ' ' }
        }
    }

    /** "#1" is written text (best pick), only a "#" without a digit behind it stands for a number. */
    private fun protect(s: String) = s.replace(Regex("#(?=\\d)"), HASH.toString())

    private const val HASH = '\uE000'

    private fun find(core: String): String? {
        // Two-line title: the break stays after the first sentence.
        if ('\n' in core) return find(core.replace('\n', ' '))?.replaceFirst(Regex("([.。]) ?"), "$1\n")
        table[core]?.let { return it }
        for (p in patterns) {
            val m = p.regex.find(core) ?: continue
            val numbers = ArrayDeque<String>()
            val names = ArrayDeque<String>()
            p.tokens.forEachIndexed { i, t -> (if (t == '#') numbers else names).addLast(m.groupValues[i + 1]) }
            return buildString {
                p.target.forEach { c ->
                    when {
                        c == '#' && numbers.isNotEmpty() -> append(numbers.removeFirst())
                        c == '$' && names.isNotEmpty() -> append(names.removeFirst())
                        c == HASH -> append('#')
                        else -> append(c)
                    }
                }
            }
        }
        return null
    }
}

/** German / English text outside of Compose, in the chosen app language. */
fun tx(de: String, en: String): String = if (SlesLang.current == "de") de else SlesLang.translate(en)

/** English text in the chosen app language. Untranslated texts stay English. */
fun L(english: String): String = SlesLang.translate(english)
