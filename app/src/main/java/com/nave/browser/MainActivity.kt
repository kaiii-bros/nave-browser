package com.nave.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewFeature
import com.nave.browser.bridge.NaveBridge
import com.nave.browser.browser.BrowserController
import com.nave.browser.browser.Downloads
import com.nave.browser.privacy.Incognito
import com.nave.browser.storage.Store
import com.nave.browser.utils.PermissionHandler
import com.nave.browser.utils.UrlUtils
import java.io.File

/** Hosts the interface WebView and, above its content area, the tab WebViews. */
class MainActivity : Activity() {
    lateinit var store: Store
    lateinit var browser: BrowserController
    lateinit var bridge: NaveBridge
    lateinit var downloads: Downloads
    lateinit var permissions: PermissionHandler

    private lateinit var root: FrameLayout
    private lateinit var ui: WebView
    private lateinit var pages: FrameLayout
    private var fullscreen: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var ready = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            setContentView(TextView(this).apply {
                text = "Please update Android System WebView from the Play Store to use Nave."
                setPadding(64, 160, 64, 64)
            })
            return
        }
        runCatching { Incognito.purge() }
        store = Store(File(filesDir, "nave"))
        root = FrameLayout(this)
        ui = WebView(this)
        pages = FrameLayout(this)
        root.addView(ui, MATCH, MATCH)
        root.addView(pages, MATCH, MATCH)
        pages.visibility = View.GONE
        // Android 15+ draws apps edge to edge; keep content out from under the bars and keyboard.
        @Suppress("DEPRECATION")
        root.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(root)

        permissions = PermissionHandler(this)
        downloads = Downloads(this)
        bridge = NaveBridge(this)
        browser = BrowserController(this, pages)

        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        ui.settings.javaScriptEnabled = true
        ui.settings.allowFileAccess = false
        ui.settings.allowContentAccess = false
        ui.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assets.shouldInterceptRequest(request.url)
            // Tabs share the renderer process, so the interface must survive its crash too.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                recreate()
                return true
            }
            // The interface never navigates anywhere else.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
        bridge.attach(ui)
        applyTheme()
        ui.loadUrl(NaveBridge.ORIGIN + "/assets/nave/index.html")
        ready = true
        browser.restoreSession()
        if (savedInstanceState == null) openFrom(intent)
    }

    /** Links sent by other apps. Only http and https are accepted. */
    private fun openFrom(intent: Intent?) {
        val url = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return
        if (!UrlUtils.isWeb(url)) return
        if (browser.active.url.isNotEmpty()) browser.newTab(url = url) else browser.load(url)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (ready) openFrom(intent)
    }

    /** Positions the web page between the interface's bars. Sizes are CSS pixels, which equal dp. */
    fun layout(browsing: Boolean, top: Int, bottom: Int) {
        val density = resources.displayMetrics.density
        val params = pages.layoutParams as FrameLayout.LayoutParams
        params.setMargins(0, (top * density).toInt(), 0, (bottom * density).toInt())
        pages.layoutParams = params
        pages.visibility = if (browsing) View.VISIBLE else View.GONE
    }

    @Suppress("DEPRECATION")
    fun applyTheme() {
        val dark = when (store.settings.optString("theme")) {
            "light" -> false
            "system" -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            else -> true
        }
        val color = Color.parseColor(if (dark) "#101216" else "#f5f6f9")
        root.setBackgroundColor(color)
        ui.setBackgroundColor(color)
        // Dark icons on a light background.
        val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = if (dark) 0 else light
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ready) applyTheme()
    }

    fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    fun confirm(message: String, action: String, then: () -> Unit) {
        AlertDialog.Builder(this).setMessage(message)
            .setPositiveButton(action) { _, _ -> then() }
            .setNegativeButton("Cancel", null).show()
    }

    fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (fullscreen != null) return callback.onCustomViewHidden()
        fullscreen = view
        fullscreenCallback = callback
        view.setBackgroundColor(Color.BLACK)
        (window.decorView as ViewGroup).addView(view, MATCH, MATCH)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    fun exitFullscreen() {
        val view = fullscreen ?: return
        fullscreen = null
        (window.decorView as ViewGroup).removeView(view)
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        applyTheme()
    }

    @Deprecated("Needed while enableOnBackInvokedCallback is off")
    override fun onBackPressed() {
        when {
            fullscreen != null -> exitFullscreen()
            !ready -> finish()
            else -> bridge.send("back") // the interface closes its own panels first
        }
    }

    /** Back on a tab with no page history. */
    fun leaveOrClose() {
        val tab = browser.active
        when {
            tab.url.isNotEmpty() && browser.tabs.size > 1 -> browser.close(tab.id)
            tab.url.isNotEmpty() -> browser.home()
            else -> moveTaskToBack(true)
        }
    }

    fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCallback?.onReceiveValue(null)
        fileCallback = callback
        val intent = params.createIntent()
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        return start(intent, PICK_FILES).also { if (!it) { fileCallback = null } }
    }

    fun exportBackup() {
        start(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "nave-backup.json"), EXPORT)
    }

    fun importBackup() {
        start(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT)
    }

    private fun start(intent: Intent, code: Int): Boolean = try {
        startActivityForResult(intent, code); true
    } catch (e: ActivityNotFoundException) {
        toast("No file app found"); false
    }

    @Deprecated("Plain Activity result API keeps the app dependency free")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = if (resultCode == RESULT_OK) data?.data else null
        when (requestCode) {
            PICK_FILES -> {
                val clip = if (resultCode == RESULT_OK) data?.clipData else null
                val uris = if (clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri }
                    else uri?.let { arrayOf(it) }
                fileCallback?.onReceiveValue(uris)
                fileCallback = null
            }
            EXPORT -> if (uri != null) toast(if (runCatching {
                    contentResolver.openOutputStream(uri, "wt")!!.use { it.write(store.export().toByteArray()) }
                }.isSuccess) "Backup saved" else "Could not save the backup")
            IMPORT -> if (uri != null) {
                val text = runCatching {
                    contentResolver.openInputStream(uri)!!.use { input ->
                        val bytes = ByteArray(MAX_BACKUP + 1)
                        var size = 0
                        while (size < bytes.size) {
                            val n = input.read(bytes, size, bytes.size - size)
                            if (n < 0) break
                            size += n
                        }
                        if (size > MAX_BACKUP) "" else String(bytes, 0, size)
                    }
                }.getOrDefault("")
                if (store.import(text)) { browser.settingsChanged(); applyTheme(); bridge.pushState(); toast("Backup restored") }
                else toast("That file is not a Nave backup")
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        this.permissions.onResult(requestCode, permissions)
    }

    override fun onPause() {
        super.onPause()
        if (!ready) return
        browser.tabs.firstOrNull { it.id == browser.activeId }?.web?.onPause()
        browser.persist()
        store.flush()
        android.webkit.CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        if (ready) browser.tabs.firstOrNull { it.id == browser.activeId }?.web?.onResume()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (ready && level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) browser.trim(1)
    }

    override fun onDestroy() {
        if (ready) {
            fileCallback?.onReceiveValue(null)
            browser.destroy()
            root.removeView(ui)
            ui.destroy()
        }
        super.onDestroy()
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val PICK_FILES = 1
        const val EXPORT = 2
        const val IMPORT = 3
        const val MAX_BACKUP = 2_000_000
    }
}
