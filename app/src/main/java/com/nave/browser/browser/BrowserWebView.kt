package com.nave.browser.browser

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.webkit.WebView

/** A tab's WebView with pull-to-refresh: only a drag that overscrolls the top of the page counts. */
class BrowserWebView(context: Context) : WebView(context) {
    var pullEnabled = true
    var onPull: (() -> Unit)? = null
    private var startY = 0f
    private var atTop = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { startY = event.y; atTop = false }
            MotionEvent.ACTION_POINTER_DOWN -> startY = Float.MAX_VALUE // pinch zoom, not a pull
            MotionEvent.ACTION_UP ->
                if (pullEnabled && atTop && event.y - startY > 140 * resources.displayMetrics.density) onPull?.invoke()
        }
        return super.onTouchEvent(event)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && scrollY == 0) atTop = true
    }
}
