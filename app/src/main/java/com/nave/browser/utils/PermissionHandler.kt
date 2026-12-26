package com.nave.browser.utils

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import com.nave.browser.MainActivity

/** Site permission = the user's per-site answer plus the Android runtime permission. */
class PermissionHandler(private val activity: MainActivity) {
    private var waiting: ((Boolean) -> Unit)? = null

    fun run(permissions: Array<String>, then: (Boolean) -> Unit) {
        val missing = permissions.filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return then(true)
        if (waiting != null) return then(false)
        waiting = then
        activity.requestPermissions(missing.toTypedArray(), REQUEST)
    }

    fun onResult(code: Int, permissions: Array<out String>) {
        if (code != REQUEST) return
        val then = waiting ?: return
        waiting = null
        // Coarse-only location is a valid answer, so one granted location permission is enough.
        val granted = permissions.filter { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        then(permissions.isNotEmpty() && granted.size == permissions.size || granted.contains(Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun ask(origin: String, kind: String, label: String, incognito: Boolean, answer: (Boolean) -> Unit) {
        val key = "${origin.trimEnd('/')} $kind"
        val saved = activity.store.permissions
        if (!incognito && saved.has(key)) return answer(saved.optBoolean(key))
        fun decide(allow: Boolean) {
            if (!incognito) { saved.put(key, allow); activity.store.saveData() }
            answer(allow)
        }
        AlertDialog.Builder(activity).setMessage("Allow $origin to use your $label?")
            .setPositiveButton("Allow") { _, _ -> decide(true) }
            .setNegativeButton("Block") { _, _ -> decide(false) }
            .setOnCancelListener { answer(false) }
            .show()
    }

    fun media(request: PermissionRequest, incognito: Boolean) {
        val wanted = request.resources.mapNotNull {
            when (it) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Triple(it, Manifest.permission.CAMERA, "camera")
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Triple(it, Manifest.permission.RECORD_AUDIO, "microphone")
                else -> null
            }
        }
        if (wanted.isEmpty()) return request.deny()
        val label = wanted.joinToString(" and ") { it.third }
        ask(request.origin.toString(), label, label, incognito) { allow ->
            if (!allow) request.deny()
            else run(wanted.map { it.second }.toTypedArray()) { ok ->
                if (ok) request.grant(wanted.map { it.first }.toTypedArray()) else request.deny()
            }
        }
    }

    fun location(origin: String, callback: GeolocationPermissions.Callback, incognito: Boolean) {
        ask(origin, "location", "location", incognito) { allow ->
            if (!allow) callback.invoke(origin, false, false)
            else run(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) {
                callback.invoke(origin, it, false)
            }
        }
    }

    private companion object { const val REQUEST = 40 }
}
