package com.nave.browser.storage

import com.nave.browser.privacy.ContentBlocker
import com.nave.browser.utils.UrlUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
/** keys() is untyped in some org.json builds. */
fun JSONObject.keyList(): List<String> = keys().asSequence().map { it.toString() }.toList()
fun jsonArray(items: Collection<Any>): JSONArray = JSONArray().also { a -> items.forEach { a.put(it) } }

/** All persistent data: one JSON file per collection, replaced atomically. Call from the main thread. */
class Store(private val dir: File) {
    private val io = Executors.newSingleThreadExecutor()
    private var lastId = 0L

    val settings = JSONObject(DEFAULTS)
    var engines = defaultEngines()
    var bookmarks = mutableListOf<JSONObject>()
    var history = mutableListOf<JSONObject>()
    var shortcuts = mutableListOf<JSONObject>()
    var downloads = mutableListOf<Long>()
    val permissions = JSONObject()
    var tabs = JSONArray()

    init {
        dir.mkdirs()
        read("settings.json")?.let { applySettings(it) }
        read("data.json")?.let { d ->
            d.optJSONArray("engines")?.let { e -> cleanEngines(e).takeIf { it.isNotEmpty() }?.let { engines = it } }
            d.optJSONArray("bookmarks")?.let { bookmarks = cleanLinks(it) }
            d.optJSONArray("shortcuts")?.let { shortcuts = cleanLinks(it) }
            d.optJSONArray("downloads")?.let { a -> downloads = MutableList(a.length()) { a.optLong(it) } }
            d.optJSONObject("permissions")?.let { p -> p.keyList().forEach { permissions.put(it, p.optBoolean(it)) } }
        }
        read("history.json")?.optJSONArray("items")?.let { history = it.objects().toMutableList() }
        read("tabs.json")?.optJSONArray("items")?.let { tabs = it }
        applyBlocker()
    }

    fun id(): Long {
        lastId = maxOf(System.currentTimeMillis(), lastId + 1)
        return lastId
    }

    private fun read(name: String): JSONObject? {
        val f = File(dir, name)
        if (!f.exists()) return null
        return runCatching { JSONObject(f.readText()) }.getOrElse {
            f.renameTo(File(dir, "$name.bad")) // keep the damaged file, start from defaults
            null
        }
    }

    private fun write(name: String, value: JSONObject) {
        val text = value.toString()
        io.execute {
            runCatching {
                val tmp = File(dir, "$name.tmp")
                tmp.writeText(text)
                check(tmp.renameTo(File(dir, name)))
            }
        }
    }

    fun saveSettings() { applyBlocker(); write("settings.json", settings) }
    fun saveData() = write("data.json", backup().put("downloads", jsonArray(downloads)).put("permissions", permissions))
    fun saveHistory() = write("history.json", JSONObject().put("items", jsonArray(history)))
    fun saveTabs(items: JSONArray) { tabs = items; write("tabs.json", JSONObject().put("items", items)) }

    /** Blocks until queued writes are on disk (tests, app going to background). */
    fun flush() { runCatching { io.submit {}.get() } }

    private fun applyBlocker() {
        ContentBlocker.trackingProtection = settings.optBoolean("tracking")
        ContentBlocker.userDomains = ContentBlocker.parse(settings.optString("blocked") + "\n" + settings.optString("filters"))
    }

    /** Copies only known keys with the right type and value. Used for disk and imported data. */
    fun applySettings(from: JSONObject) {
        val d = JSONObject(DEFAULTS)
        d.keyList().forEach { k ->
            val v = from.opt(k) ?: return@forEach
            if (v.javaClass != d.get(k).javaClass) return@forEach
            val ok = when (k) {
                "theme" -> v in setOf("dark", "light", "system")
                "accent" -> Regex("^#[0-9a-fA-F]{6}$").matches(v as String)
                "homepage" -> v == "" || UrlUtils.isWeb(v as String)
                else -> true
            }
            if (ok) settings.put(k, v)
        }
    }

    private fun cleanLinks(a: JSONArray): MutableList<JSONObject> =
        a.objects().filter { UrlUtils.isWeb(it.optString("url")) }.map {
            JSONObject().put("id", it.optLong("id").takeIf { n -> n > 0 } ?: id())
                .put("title", it.optString("title")).put("url", it.optString("url"))
                .put("folder", it.optString("folder"))
        }.toMutableList()

    private fun cleanEngines(a: JSONArray): MutableList<JSONObject> =
        a.objects().filter { it.optString("name").isNotBlank() && UrlUtils.validTemplate(it.optString("url")) }
            .map { JSONObject().put("id", it.optString("id").ifEmpty { id().toString() })
                .put("name", it.optString("name")).put("url", it.optString("url")) }
            .distinctBy { it.optString("id") }.toMutableList()

    fun engine(): JSONObject = engines.firstOrNull { it.optString("id") == settings.optString("engine") } ?: engines.first()

    fun saveEngine(engineId: String, name: String, url: String): Boolean {
        if (name.isBlank() || !UrlUtils.validTemplate(url)) return false
        val old = engines.firstOrNull { it.optString("id") == engineId }
        if (old != null) old.put("name", name.trim()).put("url", url)
        else engines.add(JSONObject().put("id", id().toString()).put("name", name.trim()).put("url", url))
        saveData()
        return true
    }

    fun deleteEngine(engineId: String) {
        if (engines.size > 1) engines.removeAll { it.optString("id") == engineId }
        saveData()
    }

    /** Puts missing or edited default engines back; keeps the user's own. */
    fun restoreEngines() {
        val defaults = defaultEngines()
        val ids = defaults.map { it.optString("id") }
        engines = (defaults + engines.filter { it.optString("id") !in ids }).toMutableList()
        saveData()
    }

    // shortcut: whole file rewritten per visit, capped at 2000 entries; move to SQLite if the cap must grow.
    fun addHistory(url: String, title: String) {
        if (!UrlUtils.isWeb(url)) return
        if (history.firstOrNull()?.optString("url") == url) history.removeAt(0)
        history.add(0, JSONObject().put("id", id()).put("url", url).put("title", title).put("time", System.currentTimeMillis()))
        while (history.size > 2000) history.removeAt(history.size - 1)
        saveHistory()
    }

    fun deleteHistory(from: Long, to: Long) {
        history.removeAll { it.optLong("time") in from..to }
        saveHistory()
    }

    fun backup(): JSONObject = JSONObject().put("engines", jsonArray(engines))
        .put("bookmarks", jsonArray(bookmarks)).put("shortcuts", jsonArray(shortcuts))

    fun export(): String = backup().put("app", "nave").put("settings", settings).toString(2)

    /** Returns false and changes nothing if the text is not a Nave backup. */
    fun import(text: String): Boolean {
        val d = runCatching { JSONObject(text) }.getOrNull() ?: return false
        if (d.optString("app") != "nave") return false
        d.optJSONObject("settings")?.let { applySettings(it) }
        d.optJSONArray("engines")?.let { e -> cleanEngines(e).takeIf { it.isNotEmpty() }?.let { engines = it } }
        // Bookmarks and shortcuts are merged so importing never destroys existing ones.
        d.optJSONArray("bookmarks")?.let { a -> merge(bookmarks, cleanLinks(a)) }
        d.optJSONArray("shortcuts")?.let { a -> merge(shortcuts, cleanLinks(a)) }
        saveSettings(); saveData()
        return true
    }

    private fun merge(into: MutableList<JSONObject>, from: List<JSONObject>) = from.forEach { n ->
        if (into.none { it.optString("url") == n.optString("url") }) into.add(n.put("id", id()))
    }

    fun reset() {
        flush()
        dir.listFiles()?.forEach { it.delete() }
        JSONObject(DEFAULTS).let { d -> d.keyList().forEach { settings.put(it, d.get(it)) } }
        engines = defaultEngines(); bookmarks.clear(); history.clear(); shortcuts.clear(); downloads.clear()
        permissions.keyList().forEach { permissions.remove(it) }
        tabs = JSONArray()
        applyBlocker()
    }

    companion object {
        private const val DEFAULTS = """{"engine":"google","theme":"dark","accent":"#7c8cff","homepage":"",
            "javascript":true,"tracking":true,"popups":true,"pull":true,"blocked":"","filters":""}"""

        private fun defaultEngines() = listOf(
            Triple("google", "Google", "https://www.google.com/search?q={query}"),
            Triple("bing", "Bing", "https://www.bing.com/search?q={query}"),
            Triple("ddg", "DuckDuckGo", "https://duckduckgo.com/?q={query}"),
            Triple("brave", "Brave Search", "https://search.brave.com/search?q={query}"),
            Triple("yahoo", "Yahoo", "https://search.yahoo.com/search?p={query}"),
        ).map { JSONObject().put("id", it.first).put("name", it.second).put("url", it.third) }.toMutableList()
    }
}
