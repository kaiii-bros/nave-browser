package com.nave.browser.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import com.nave.browser.MainActivity
import com.nave.browser.privacy.Incognito
import com.nave.browser.storage.objects
import com.nave.browser.utils.UrlUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** Owns the tabs. Each tab has its own WebView; only a few stay alive to save memory. */
class BrowserController(private val activity: MainActivity, private val container: FrameLayout) {
    val tabs = mutableListOf<BrowserTab>()
    var activeId = 0L
        private set
    private val closed = ArrayDeque<Pair<String, String>>() // url, title; never private tabs
    val closedCount get() = closed.size

    val active: BrowserTab get() = tabs.first { it.id == activeId }

    fun tab(id: Long) = tabs.firstOrNull { it.id == id }

    fun changed() = activity.bridge.pushState()

    /** url == null creates an empty tab for a popup; "" shows the Nave home screen. */
    fun newTab(incognito: Boolean = false, url: String? = activity.store.settings.optString("homepage")): BrowserTab? {
        if (incognito && !Incognito.supported) {
            activity.toast("Private tabs need a newer Android System WebView. Please update it.")
            return null
        }
        val tab = BrowserTab(activity.store.id(), incognito)
        tabs.add(tab)
        select(tab.id)
        if (!url.isNullOrEmpty()) load(url)
        return tab
    }

    fun select(id: Long) {
        val next = tab(id) ?: return
        tab(activeId)?.web?.let { it.onPause(); it.visibility = View.GONE }
        activeId = id
        next.lastUsed = System.currentTimeMillis()
        if (next.web == null && next.url.isNotEmpty() && next.error.isEmpty()) restore(next)
        next.web?.let { it.visibility = View.VISIBLE; it.onResume() }
        trim(MAX_LIVE)
        changed()
    }

    fun close(id: Long) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return
        val tab = tabs.removeAt(index)
        if (!tab.incognito && tab.url.isNotEmpty()) {
            closed.addFirst(tab.url to tab.title)
            while (closed.size > 10) closed.removeLast()
        }
        discard(tab, keepState = false)
        if (tab.incognito && tabs.none { it.incognito }) Incognito.end()
        if (tabs.isEmpty()) newTab() else if (id == activeId) select(tabs[minOf(index, tabs.size - 1)].id) else changed()
        persist()
    }

    fun restoreClosed() {
        val (url, title) = closed.removeFirstOrNull() ?: return
        newTab(url = url)?.title = title
    }

    fun forgetClosed() = closed.clear()

    /** Closes every tab, leaving nothing to restore. */
    fun reset() {
        tabs.forEach { discard(it, keepState = false) }
        tabs.clear(); closed.clear()
        Incognito.end()
        newTab()
        persist()
    }

    /** Loads an already validated http(s) URL in the active tab. */
    fun load(url: String) {
        val tab = active
        if (!UrlUtils.isWeb(url)) return
        val now = System.currentTimeMillis()
        if (tab.loading && tab.url == url && now - tab.lastUsed < 500) return // double tap
        tab.lastUsed = now
        tab.url = url; tab.pending = url; tab.title = url; tab.error = ""; tab.loading = true
        val web = webFor(tab)
        web.visibility = View.VISIBLE
        web.loadUrl(url)
        changed()
    }

    fun back(): Boolean {
        val tab = active
        val web = tab.web ?: return false
        if (tab.error.isNotEmpty()) {
            tab.error = ""
            val shown = web.url
            // A rejected certificate never replaced the previous page, so just show it again.
            if (shown != null && shown != tab.url) { tab.url = shown; tab.title = web.title ?: shown; changed(); return true }
            if (!web.canGoBack()) { home(); return true }
        }
        if (!web.canGoBack()) return false
        web.goBack(); changed(); return true
    }

    fun forward() { active.web?.let { if (it.canGoForward()) it.goForward() }; changed() }

    fun reload() {
        val tab = active
        val web = tab.web
        tab.error = ""
        if (web == null || web.url != tab.url) load(tab.url) else web.reload()
        changed()
    }

    fun stop() { active.web?.stopLoading(); active.loading = false; changed() }

    fun home() {
        val tab = active
        discard(tab, keepState = false)
        tab.url = ""; tab.title = ""; tab.favicon = ""; tab.error = ""; tab.thumbnail = ""
        changed(); persist()
    }

    fun setDesktop(on: Boolean) {
        val tab = active
        tab.desktop = on
        tab.web?.let { applyAgent(it, on); it.reload() }
        changed()
    }

    private fun applyAgent(web: WebView, desktop: Boolean) {
        val standard = WebSettings.getDefaultUserAgent(activity)
        web.settings.userAgentString = if (!desktop) standard else
            standard.replace(Regex("\\(Linux;[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "")
    }

    fun webFor(tab: BrowserTab): BrowserWebView = tab.web ?: create(tab).also {
        tab.web = it
        container.addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (tab.id != activeId) it.visibility = View.GONE
    }

    private fun restore(tab: BrowserTab) {
        val web = webFor(tab)
        val state: Bundle? = tab.saved
        if (state == null || web.restoreState(state) == null) web.loadUrl(tab.url)
        tab.saved = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(tab: BrowserTab): BrowserWebView {
        val web = BrowserWebView(activity)
        if (tab.incognito) Incognito.attach(web) // must come first
        // No JavaScript bridge is ever added to these WebViews.
        web.settings.apply {
            domStorageEnabled = true
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setGeolocationEnabled(true)
        }
        applySettings(web, tab)
        applyAgent(web, tab.desktop)
        web.webViewClient = NavigationHandler(activity, this, tab)
        web.webChromeClient = PageChrome(activity, this, tab)
        web.onPull = { activity.toast("Refreshing"); reload() }
        web.setDownloadListener { url, userAgent, disposition, mime, _ ->
            activity.downloads.start(url, userAgent, disposition, mime, cookies(web, tab).getCookie(url), tab.incognito)
            if (web.copyBackForwardList().size == 0) web.post { close(tab.id) }
        }
        web.setFindListener { current, total, done -> if (done) activity.bridge.pushFind(current, total) }
        return web
    }

    private fun cookies(web: WebView, tab: BrowserTab) =
        if (tab.incognito) WebViewCompat.getProfile(web).cookieManager else android.webkit.CookieManager.getInstance()

    private fun applySettings(web: BrowserWebView, tab: BrowserTab) {
        val s = activity.store.settings
        web.settings.javaScriptEnabled = s.optBoolean("javascript")
        web.pullEnabled = s.optBoolean("pull")
        cookies(web, tab).setAcceptThirdPartyCookies(web, !s.optBoolean("tracking") && !tab.incognito)
    }

    fun settingsChanged() = tabs.forEach { t -> t.web?.let { applySettings(it, t) } }

    fun discard(tab: BrowserTab, keepState: Boolean) {
        val web = tab.web ?: return
        tab.saved = if (keepState) Bundle().also { web.saveState(it) } else null
        tab.web = null
        tab.loading = false
        container.removeView(web)
        if (tab.incognito && !keepState) web.clearCache(true)
        web.destroy()
    }

    /** Destroys the least recently used background WebViews. */
    fun trim(keep: Int) {
        tabs.filter { it.web != null && it.id != activeId }.sortedByDescending { it.lastUsed }
            .drop(keep - 1).forEach { discard(it, keepState = true) }
    }

    fun captureThumbnail() {
        val tab = tab(activeId) ?: return
        val web = tab.web ?: return
        if (web.width == 0 || web.height == 0 || !container.isShown) return
        runCatching {
            val bitmap = Bitmap.createBitmap(web.width / 4, web.height / 4, Bitmap.Config.RGB_565)
            val canvas = Canvas(bitmap)
            canvas.scale(0.25f, 0.25f)
            canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
            web.draw(canvas)
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 60, out)
            tab.thumbnail = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            bitmap.recycle()
        }
    }

    /** Saves normal tabs so they survive the app being killed. */
    fun persist() {
        val items = JSONArray()
        tabs.filter { !it.incognito }.forEach {
            items.put(JSONObject().put("url", it.url).put("title", it.title).put("active", it.id == activeId))
        }
        activity.store.saveTabs(items)
    }

    fun restoreSession() {
        val saved = activity.store.tabs.objects().filter { it.optString("url").let { u -> u.isEmpty() || UrlUtils.isWeb(u) } }
        var select = 0L
        saved.forEach {
            val tab = BrowserTab(activity.store.id(), false)
            tab.url = it.optString("url"); tab.title = it.optString("title")
            tabs.add(tab)
            if (it.optBoolean("active")) select = tab.id
        }
        if (tabs.isEmpty()) newTab() else select(if (select != 0L) select else tabs.last().id)
    }

    fun destroy() {
        tabs.forEach { discard(it, keepState = false) }
        if (tabs.any { it.incognito }) Incognito.end()
    }

    private companion object { const val MAX_LIVE = 5 }
}
