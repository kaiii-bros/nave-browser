package com.nave.browser.privacy

import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Private tabs get their own WebView profile: separate cookies, storage and service workers. */
object Incognito {
    private const val PREFIX = "incognito-"
    private var name: String? = null

    /** False on old WebView versions; private tabs are then refused rather than faked. */
    val supported get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Must run before the WebView is used for anything else. */
    fun attach(web: WebView) {
        val profile = name ?: (PREFIX + System.currentTimeMillis()).also { name = it }
        ProfileStore.getInstance().getOrCreateProfile(profile)
        WebViewCompat.setProfile(web, profile)
    }

    /** Wipes the session when the last private tab closes. A loaded profile can only be deleted later. */
    fun end() {
        val current = name ?: return
        name = null
        val profile = ProfileStore.getInstance().getOrCreateProfile(current)
        profile.cookieManager.removeAllCookies(null)
        profile.webStorage.deleteAllData()
        profile.geolocationPermissions.clearAll()
    }

    /** Call at startup, before any profile is loaded, to delete leftovers of earlier sessions. */
    fun purge() {
        if (!supported) return
        val store = ProfileStore.getInstance()
        store.allProfileNames.filter { it.startsWith(PREFIX) }.forEach { runCatching { store.deleteProfile(it) } }
    }
}
