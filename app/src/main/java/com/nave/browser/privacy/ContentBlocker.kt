package com.nave.browser.privacy

/** Domain blocking. Pure Kotlin so it is testable; read from WebView background threads. */
object ContentBlocker {
    private val trackers = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com",
        "googletagservices.com", "adnxs.com", "adsrvr.org", "criteo.com", "criteo.net", "taboola.com",
        "outbrain.com", "scorecardresearch.com", "quantserve.com", "hotjar.com", "mixpanel.com",
        "amplitude.com", "segment.io", "appsflyer.com", "adjust.com", "moatads.com", "pubmatic.com",
        "rubiconproject.com", "openx.net", "casalemedia.com", "popads.net", "popcash.net",
        "propellerads.com", "exoclick.com", "mgid.com", "clarity.ms",
    )

    @Volatile var trackingProtection = true
    @Volatile var userDomains: Set<String> = emptySet()

    /** Accepts "domain.com", hosts-file lines and "||domain.com^". Other filter syntax is ignored. */
    fun parse(text: String): Set<String> = text.lineSequence().mapNotNull { raw ->
        var line = raw.trim().lowercase()
        if (line.startsWith("!") || line.startsWith("#")) return@mapNotNull null
        line = line.substringBefore(" #").removePrefix("0.0.0.0 ").removePrefix("127.0.0.1 ").trim()
        if (line.startsWith("||")) {
            if (!line.endsWith("^")) return@mapNotNull null
            line = line.substring(2, line.length - 1)
        }
        line.takeIf { Regex("^([a-z0-9_-]+\\.)+[a-z0-9-]{2,}$").matches(it) }
    }.toSet()

    private fun matches(host: String, set: Set<String>): Boolean {
        var h = host
        while (h.contains('.')) {
            if (h in set) return true
            h = h.substringAfter('.')
        }
        return false
    }

    /** The built-in list never blocks a page the user opens directly; the user's own list does. */
    fun blocks(host: String, mainFrame: Boolean): Boolean {
        val h = host.lowercase()
        return matches(h, userDomains) || (trackingProtection && !mainFrame && matches(h, trackers))
    }
}
