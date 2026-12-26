import com.nave.browser.privacy.ContentBlocker
import com.nave.browser.storage.Store
import com.nave.browser.utils.UrlUtils
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

private var count = 0
private fun eq(expected: Any?, actual: Any?, what: String) {
    count++
    check(expected == actual) { "$what: expected <$expected> got <$actual>" }
}

fun main() {
    val g = "https://www.google.com/search?q={query}"
    fun r(s: String) = UrlUtils.resolve(s, g)
    eq("https://google.com", r("google.com"), "bare domain")
    eq("https://example.com", r(" example.com "), "trimmed")
    eq("https://www.google.com/search?q=hello%20world", r("hello world"), "search")
    eq("http://a.test/x?y=1", r("http://a.test/x?y=1"), "explicit http")
    eq("https://192.168.1.1:8080/a", r("192.168.1.1:8080/a"), "ip and port")
    eq("https://localhost:3000", r("localhost:3000"), "localhost")
    eq(null, r("   "), "blank")
    eq("https://www.google.com/search?q=what%3F", r("what?"), "question")
    eq("https://www.google.com/search?q=3.14", r("3.14"), "number is not a host")
    for (bad in listOf("javascript:alert(1)", "file:///sdcard/a", "data:text/html,x", "content://x", "intent://x", "http://"))
        eq(true, r(bad)!!.startsWith("https://www.google.com/search?q="), "never opened: $bad")
    eq("https://s.test/?a=a%26b%3Dc%2B", UrlUtils.search("a&b=c+", "https://s.test/?a={query}"), "encoding")

    eq(true, UrlUtils.validTemplate("https://example.com/search?q={query}"), "good template")
    for (bad in listOf("javascript:{query}", "file:///{query}", "https://example.com/", "https://{query}.com/",
        "https://u@evil.com/?q={query}", "ftp://x.com/{query}", "https://bad host/?q={query}"))
        eq(false, UrlUtils.validTemplate(bad), "bad template $bad")

    eq(setOf("a.com", "b.com", "c.com"), ContentBlocker.parse("! x\n# y\na.com\n0.0.0.0 b.com\n||c.com^\n||d.com/path\nnot a rule"), "parse")
    ContentBlocker.userDomains = setOf("mine.com"); ContentBlocker.trackingProtection = true
    eq(true, ContentBlocker.blocks("ads.doubleclick.net", false), "tracker subresource")
    eq(false, ContentBlocker.blocks("doubleclick.net", true), "tracker main frame allowed")
    eq(true, ContentBlocker.blocks("www.MINE.com", true), "user block")
    eq(false, ContentBlocker.blocks("notmine.com", false), "no partial label match")

    val dir = Files.createTempDirectory("nave").toFile()
    var s = Store(dir)
    eq(5, s.engines.size, "default engines")
    eq(true, s.saveEngine("", "Mine", "https://m.test/?q={query}"), "add engine")
    eq(false, s.saveEngine("", "Bad", "javascript:{query}"), "reject engine")
    val mine = s.engines.last().getString("id")
    s.saveEngine(mine, "Mine 2", "https://m.test/s?q={query}")
    s.deleteEngine("bing")
    s.settings.put("engine", mine); s.saveSettings()
    s.addHistory("https://a.test/", "A"); s.addHistory("https://a.test/", "A again")
    s.addHistory("file:///x", "no"); s.flush()
    s = Store(dir)
    eq(5, s.engines.size, "engines persisted")
    eq("Mine 2", s.engine().getString("name"), "edited default persisted")
    eq(1, s.history.size, "history deduped, non-web ignored")
    s.restoreEngines(); eq(6, s.engines.size, "restore keeps custom")
    s.deleteHistory(0, Long.MAX_VALUE); eq(0, s.history.size, "clear range")

    eq(false, s.import("not json"), "junk import")
    eq(false, s.import("""{"a":1}"""), "foreign import")
    s.bookmarks.add(JSONObject().put("id", 1).put("url", "https://keep.test/").put("title", "k"))
    eq(true, s.import("""{"app":"nave","settings":{"accent":"red;}body{","theme":"light","javascript":"no","homepage":"file:///x"},
        "bookmarks":[{"url":"javascript:alert(1)"},{"url":"https://new.test/","title":"n"}],
        "engines":[{"name":"x","url":"data:{query}"}]}"""), "import")
    eq("#7c8cff", s.settings.getString("accent"), "css injection rejected")
    eq("light", s.settings.getString("theme"), "valid setting applied")
    eq(true, s.settings.getBoolean("javascript"), "wrong type rejected")
    eq("", s.settings.getString("homepage"), "non-web homepage rejected")
    eq(2, s.bookmarks.size, "merged, bad url dropped")
    eq(6, s.engines.size, "bad engines ignored")

    s.flush()
    File(dir, "data.json").writeText("{broken")
    s = Store(dir)
    eq(5, s.engines.size, "corrupt file falls back")
    eq(true, File(dir, "data.json.bad").exists(), "corrupt file kept")
    s.reset(); eq(0, dir.listFiles()!!.size, "reset")
    dir.deleteRecursively()
    println("OK: $count checks passed")
    kotlin.system.exitProcess(0) // the Store writer thread is still alive
}
