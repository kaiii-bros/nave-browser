package com.nave.browser.utils

import java.net.URI
import java.net.URLEncoder

/** Pure functions (no Android types) so they run in JVM tests. */
object UrlUtils {
    private val host = Regex("""^(localhost|(\d{1,3}\.){3}\d{1,3}|([\p{L}\p{N}\p{M}_-]+\.)+(\p{L}[\p{L}\p{M}]+|xn--[a-z0-9-]+))(:\d{1,5})?$""",
        RegexOption.IGNORE_CASE)

    fun isWeb(url: String): Boolean =
        url.startsWith("http://", true) || url.startsWith("https://", true)

    /** Address bar input to a URL. Anything that is not clearly a web address becomes a search. */
    fun resolve(input: String, template: String): String? {
        val s = input.trim()
        if (s.isEmpty()) return null
        if (s.none { it.isWhitespace() }) {
            if (isWeb(s) && s.substringAfter("://").substringBefore('/').isNotEmpty()) return s
            // javascript:, file:, data: and friends never match the host rule, so they are searched.
            val authority = s.substringBefore('/').substringBefore('?').substringBefore('#')
            if (host.matches(authority)) return "https://$s"
        }
        return search(s, template)
    }

    fun search(query: String, template: String): String =
        template.replace("{query}", URLEncoder.encode(query, "UTF-8").replace("+", "%20"))

    fun validTemplate(t: String): Boolean {
        if (!isWeb(t) || !t.contains("{query}") || t.length > 2000) return false
        // The query must not be able to choose the host.
        val authority = t.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || '{' in authority || '@' in authority) return false
        return runCatching { URI(t.replace("{query}", "q")) }.isSuccess
    }

    fun hostOf(url: String): String =
        runCatching { URI(url.substringBefore('?').substringBefore('#')).host }.getOrNull()?.lowercase() ?: ""
}
