package com.nave.browser.browser

import android.os.Bundle

class BrowserTab(val id: Long, val incognito: Boolean) {
    var web: BrowserWebView? = null
    var saved: Bundle? = null
    var url = ""
    var pending = ""
    var title = ""
    var favicon = ""
    var thumbnail = ""
    var loading = false
    var progress = 0
    var error = ""
    var desktop = false
    var lastUsed = 0L
}
