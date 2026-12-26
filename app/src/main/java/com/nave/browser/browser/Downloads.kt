package com.nave.browser.browser

import android.Manifest
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.webkit.URLUtil
import com.nave.browser.MainActivity
import com.nave.browser.utils.UrlUtils
import org.json.JSONArray
import org.json.JSONObject

/** Android's DownloadManager does the work: notifications, progress, retries and duplicate names. */
class Downloads(private val activity: MainActivity) {
    private val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun start(url: String, userAgent: String?, disposition: String?, mime: String?, cookie: String?, incognito: Boolean) {
        if (!UrlUtils.isWeb(url)) {
            activity.toast("This kind of download (${url.substringBefore(':')}) is not supported")
            return
        }
        val name = URLUtil.guessFileName(url, disposition, mime)
        val enqueue = {
            runCatching {
                val request = DownloadManager.Request(Uri.parse(url))
                    .setTitle(name)
                    .setMimeType(mime)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                if (userAgent != null) request.addRequestHeader("User-Agent", userAgent)
                if (cookie != null) request.addRequestHeader("Cookie", cookie)
                val id = manager.enqueue(request)
                // Private downloads are not listed in Nave, but the file itself stays on the device.
                if (!incognito) { activity.store.downloads.add(0, id); activity.store.saveData() }
                activity.toast(if (incognito) "Downloading. The file stays on your device." else "Downloading $name")
            }.onFailure { activity.toast("Download failed to start") }
            Unit
        }
        activity.confirm("Download $name?\nFrom ${UrlUtils.hostOf(url)}", "Download") {
            if (Build.VERSION.SDK_INT > 28) enqueue()
            else activity.permissions.run(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok ->
                if (ok) enqueue() else activity.toast("Storage permission is needed to download")
            }
        }
    }

    fun list(): JSONArray {
        val items = JSONArray()
        val ids = activity.store.downloads
        if (ids.isEmpty()) return items
        val found = HashMap<Long, JSONObject>()
        manager.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { c ->
            fun long(column: String) = c.getLong(c.getColumnIndexOrThrow(column))
            while (c.moveToNext()) {
                val id = long(DownloadManager.COLUMN_ID)
                val status = when (long(DownloadManager.COLUMN_STATUS).toInt()) {
                    DownloadManager.STATUS_SUCCESSFUL -> "done"
                    DownloadManager.STATUS_FAILED -> "failed"
                    DownloadManager.STATUS_PAUSED -> "paused"
                    DownloadManager.STATUS_PENDING -> "waiting"
                    else -> "running"
                }
                found[id] = JSONObject().put("id", id.toString()).put("status", status)
                    .put("title", c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)))
                    .put("done", long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    .put("total", long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            }
        }
        ids.forEach { id -> found[id]?.let { items.put(it) } }
        return items
    }

    fun open(id: Long) {
        val uri = manager.getUriForDownloadedFile(id) ?: return activity.toast("File is not available")
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, manager.getMimeTypeForDownloadedFile(id))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { activity.startActivity(intent) } catch (e: ActivityNotFoundException) { activity.toast("No app can open this file") }
    }

    /** Removes the entry and, as DownloadManager does, the downloaded file. */
    fun remove(id: Long) {
        manager.remove(id)
        activity.store.downloads.remove(id)
        activity.store.saveData()
    }
}
