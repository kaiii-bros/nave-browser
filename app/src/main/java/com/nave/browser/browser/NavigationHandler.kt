package com.nave.browser.browser

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.util.Base64
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.nave.browser.MainActivity
import com.nave.browser.privacy.ContentBlocker
import com.nave.browser.utils.UrlUtils
import java.io.ByteArrayOutputStream

fun Bitmap.dataUrl(): String {
    val out = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.PNG, 90, out)
    return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}

/** Page loading, external links, certificate and load errors, content blocking. */
class NavigationHandler(
    private val activity: MainActivity,
    private val controller: BrowserController,
    private val tab: BrowserTab,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        if (UrlUtils.isWeb(url)) {
            if (request.isForMainFrame) tab.pending = url
            return false
        }
        // Harmless in-page schemes that sites use for frames and generated files.
        val scheme = request.url.scheme
        if (scheme == "about" || scheme == "blob" || (scheme == "data" && !request.isForMainFrame)) return false
        if (request.isForMainFrame && request.hasGesture()) external(view, request.url)
        return true // javascript:, file:, content: and unknown schemes are never followed
    }

    private fun external(view: WebView, uri: Uri) {
        when (uri.scheme) {
            "intent" -> {
                val fallback = runCatching { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) }
                    .getOrNull()?.getStringExtra("browser_fallback_url")
                if (fallback != null && UrlUtils.isWeb(fallback)) view.loadUrl(fallback)
            }
            "mailto", "tel", "sms", "geo", "market" -> AlertDialog.Builder(activity)
                .setMessage("Open another app for this ${uri.scheme} link?")
                .setPositiveButton("Open") { _, _ ->
                    try {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (e: ActivityNotFoundException) {
                        activity.toast("No app can open this link")
                    }
                }
                .setNegativeButton("Cancel", null).show()
        }
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
        if (ContentBlocker.blocks(request.url.host ?: "", request.isForMainFrame))
            WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "Blocked by Nave".byteInputStream())
        else null

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        tab.url = url; tab.pending = url; tab.loading = true; tab.error = ""; tab.favicon = ""
        controller.changed()
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        tab.url = url // also covers single page apps that change the URL without loading
        controller.changed()
    }

    override fun onPageFinished(view: WebView, url: String) {
        tab.url = url; tab.loading = false; tab.title = view.title ?: url
        if (!tab.incognito && tab.error.isEmpty()) activity.store.addHistory(url, tab.title)
        controller.changed()
        controller.persist()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame) return
        tab.error = "This page can't be reached. Check your connection and the address.\n(${error.description})"
        tab.loading = false
        controller.changed()
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel() // never bypass certificate validation
        if (error.url == tab.pending || error.url == view.url) {
            tab.url = error.url
            tab.error = "Connection is not secure. The site's certificate is invalid, so Nave did not load it."
            tab.loading = false
            controller.changed()
        }
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        controller.discard(tab, keepState = false)
        tab.error = "This tab stopped working. Tap reload."
        controller.changed()
        return true
    }
}

/** Progress, title, favicon, popups, fullscreen, file upload and site permissions. */
class PageChrome(
    private val activity: MainActivity,
    private val controller: BrowserController,
    private val tab: BrowserTab,
) : WebChromeClient() {

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        tab.progress = newProgress
        controller.changed()
    }

    override fun onReceivedTitle(view: WebView, title: String?) {
        tab.title = title ?: ""
        controller.changed()
    }

    override fun onReceivedIcon(view: WebView, icon: Bitmap) {
        tab.favicon = Bitmap.createScaledBitmap(icon, 48, 48, true).dataUrl()
        controller.changed()
    }

    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
        if (!isUserGesture && activity.store.settings.optBoolean("popups")) {
            activity.toast("Popup blocked")
            return false
        }
        val child = controller.newTab(incognito = tab.incognito, url = null) ?: return false
        (resultMsg.obj as WebView.WebViewTransport).webView = controller.webFor(child)
        resultMsg.sendToTarget()
        return true
    }

    override fun onCloseWindow(window: WebView) = controller.close(tab.id)

    override fun onShowCustomView(view: View, callback: CustomViewCallback) = activity.enterFullscreen(view, callback)
    override fun onHideCustomView() = activity.exitFullscreen()

    override fun onShowFileChooser(
        webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, fileChooserParams: FileChooserParams,
    ): Boolean = activity.chooseFiles(filePathCallback, fileChooserParams)

    override fun onPermissionRequest(request: PermissionRequest) = activity.permissions.media(request, tab.incognito)

    override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
        activity.permissions.location(origin, callback, tab.incognito)
}
