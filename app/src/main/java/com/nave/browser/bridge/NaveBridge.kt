package com.nave.browser.bridge

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import com.nave.browser.MainActivity
import com.nave.browser.privacy.Incognito
import com.nave.browser.storage.jsonArray
import com.nave.browser.storage.keyList
import com.nave.browser.utils.UrlUtils
import org.json.JSONArray
import org.json.JSONObject

/**
 * The only channel between the Nave interface and native code. It is attached to the UI WebView only and
 * restricted to the local asset origin, so websites can never reach it.
 */
class NaveBridge(private val activity: MainActivity) {
    private var reply: JavaScriptReplyProxy? = null
    private var pending = false
    private val store get() = activity.store
    private val browser get() = activity.browser

    fun attach(ui: WebView) {
        WebViewCompat.addWebMessageListener(ui, "NaveNative", setOf(ORIGIN)) { _, message, source, isMainFrame, proxy ->
            if (!isMainFrame || source.toString() != ORIGIN) return@addWebMessageListener
            reply = proxy
            val command = runCatching { JSONObject(message.data ?: "") }.getOrNull() ?: return@addWebMessageListener
            runCatching { handle(command) }.onFailure { activity.toast("Something went wrong") }
        }
        this.ui = ui
    }

    private lateinit var ui: WebView

    fun send(event: String, data: JSONObject = JSONObject()) {
        reply?.postMessage(data.put("e", event).toString())
    }

    /** Loading fires many changes; send at most one state per frame or so. */
    fun pushState() {
        if (pending) return
        pending = true
        ui.postDelayed({ pending = false; sendState() }, 50)
    }

    fun pushFind(current: Int, total: Int) = send("find", JSONObject().put("current", current).put("total", total))

    private fun sendState() {
        val tabs = browser.tabs.ifEmpty { return }
        val list = JSONArray()
        tabs.forEach { t ->
            list.put(JSONObject().put("id", t.id.toString()).put("url", t.url).put("title", t.title)
                .put("favicon", t.favicon).put("thumbnail", t.thumbnail).put("loading", t.loading)
                .put("progress", t.progress).put("error", t.error).put("incognito", t.incognito)
                .put("desktop", t.desktop).put("back", t.web?.canGoBack() ?: false)
                .put("forward", t.web?.canGoForward() ?: false)
                .put("secure", t.url.startsWith("https://") && t.error.isEmpty())
                .put("bookmarked", store.bookmarks.any { it.optString("url") == t.url }))
        }
        send("state", JSONObject().put("tabs", list).put("active", browser.activeId.toString())
            .put("closed", browser.closedCount).put("settings", store.settings)
            .put("engines", jsonArray(store.engines)).put("shortcuts", jsonArray(store.shortcuts))
            .put("recent", jsonArray(store.history.asSequence().distinctBy { UrlUtils.hostOf(it.optString("url")) }.take(6).toList()))
            .put("privateSupported", Incognito.supported))
    }

    private fun library(what: String) {
        val items = when (what) {
            "bookmarks" -> jsonArray(store.bookmarks)
            "history" -> jsonArray(store.history)
            "downloads" -> activity.downloads.list()
            "permissions" -> jsonArray(store.permissions.keyList().sorted().map {
                JSONObject().put("id", it).put("allow", store.permissions.optBoolean(it))
            })
            else -> return
        }
        send(what, JSONObject().put("items", items))
    }

    private fun handle(c: JSONObject) {
        val id = c.optString("id")
        val url = c.optString("url")
        val title = c.optString("title").trim()
        when (c.optString("c")) {
            "ready" -> sendState()
            "layout" -> activity.layout(c.optBoolean("browsing"), c.optInt("top"), c.optInt("bottom"))
            "go" -> UrlUtils.resolve(c.optString("text"), store.engine().getString("url"))?.let { browser.load(it) }
            "open" -> if (UrlUtils.isWeb(url)) browser.load(url)
            "back" -> if (!browser.back()) activity.leaveOrClose()
            "pageBack" -> browser.back()
            "forward" -> browser.forward()
            "reload" -> browser.reload()
            "stop" -> browser.stop()
            "home" -> browser.home()
            "newTab" -> browser.newTab(c.optBoolean("incognito"))
            "selectTab" -> browser.select(id.toLong())
            "closeTab" -> browser.close(id.toLong())
            "restoreTab" -> browser.restoreClosed()
            "thumbnail" -> { browser.captureThumbnail(); sendState() }
            "desktop" -> browser.setDesktop(c.optBoolean("on"))
            "find" -> browser.active.web?.findAllAsync(c.optString("text"))
            "findNext" -> browser.active.web?.findNext(c.optBoolean("forward"))
            "findEnd" -> browser.active.web?.clearMatches()

            "share" -> activity.startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, browser.active.url), "Share"))
            "copy" -> {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("URL", browser.active.url))
                activity.toast("Link copied")
            }
            "external" -> if (UrlUtils.isWeb(browser.active.url))
                activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(browser.active.url)), "Open with"))

            "set" -> {
                val value = c.optJSONObject("value") ?: return
                store.applySettings(value); store.saveSettings(); browser.settingsChanged(); sendState()
                if (value.has("theme")) activity.applyTheme()
            }
            "saveEngine" -> {
                if (!store.saveEngine(id, c.optString("name"), url)) activity.toast("Use an http(s) address containing {query}")
                else send("engineSaved")
                sendState()
            }
            "deleteEngine" -> { store.deleteEngine(id); sendState() }
            "restoreEngines" -> { store.restoreEngines(); sendState() }

            "toggleBookmark" -> {
                val tab = browser.active
                if (!UrlUtils.isWeb(tab.url)) return
                if (!store.bookmarks.removeAll { it.optString("url") == tab.url }) {
                    store.bookmarks.add(0, link(store.id(), tab.title, tab.url, ""))
                    activity.toast("Bookmarked")
                } else activity.toast("Bookmark removed")
                store.saveData(); sendState(); library("bookmarks")
            }
            "saveBookmark" -> {
                val item = store.bookmarks.firstOrNull { it.optString("id") == id } ?: return
                if (!UrlUtils.isWeb(url)) return activity.toast("Address must start with http:// or https://")
                item.put("title", title).put("url", url).put("folder", c.optString("folder").trim())
                store.saveData(); sendState(); library("bookmarks")
            }
            "deleteBookmark" -> {
                store.bookmarks.removeAll { it.optString("id") == id }
                store.saveData(); sendState(); library("bookmarks")
            }
            "addShortcut" -> {
                val address = UrlUtils.resolve(url, store.engine().getString("url")) ?: return
                store.shortcuts.add(link(store.id(), title.ifEmpty { UrlUtils.hostOf(address) }, address, ""))
                store.saveData(); sendState()
            }
            "deleteShortcut" -> {
                store.shortcuts.removeAll { it.optString("id") == id }
                store.saveData(); sendState()
            }

            "list" -> library(c.optString("what"))
            "deleteHistory" -> {
                store.history.removeAll { it.optString("id") == id }
                store.saveHistory(); sendState(); library("history")
            }
            "clearHistory" -> activity.confirm("Delete history for this period?", "Delete") {
                store.deleteHistory(c.optLong("from"), c.optLong("to")); browser.forgetClosed(); sendState(); library("history")
            }
            "openDownload" -> activity.downloads.open(id.toLong())
            "removeDownload" -> activity.confirm("Delete this download and its file?", "Delete") {
                activity.downloads.remove(id.toLong()); library("downloads")
            }
            "forgetPermission" -> { store.permissions.remove(id); store.saveData(); library("permissions") }

            "clearData" -> activity.confirm("Clear the selected browsing data?", "Clear") {
                clear(c.optBoolean("history"), c.optBoolean("cookies"), c.optBoolean("cache"), c.optBoolean("permissions"))
            }
            "export" -> activity.exportBackup()
            "import" -> activity.importBackup()
            "reset" -> activity.confirm("Erase all Nave data, including bookmarks and settings?", "Erase") {
                clear(history = true, cookies = true, cache = true, permissions = true)
                store.reset()
                browser.reset()
                activity.applyTheme(); sendState(); activity.toast("Nave was reset")
            }
        }
    }

    private fun link(id: Long, title: String, url: String, folder: String) =
        JSONObject().put("id", id).put("title", title).put("url", url).put("folder", folder)

    private fun clear(history: Boolean, cookies: Boolean, cache: Boolean, permissions: Boolean) {
        if (history) { store.history.clear(); store.saveHistory(); browser.forgetClosed() }
        if (cookies) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData() // Nave's own interface keeps nothing in web storage
        }
        if (cache) ui.clearCache(true)
        if (permissions) {
            store.permissions.keyList().forEach { store.permissions.remove(it) }
            GeolocationPermissions.getInstance().clearAll()
            store.saveData()
        }
        activity.toast("Cleared")
        sendState()
    }

    companion object { const val ORIGIN = "https://appassets.androidplatform.net" }
}
