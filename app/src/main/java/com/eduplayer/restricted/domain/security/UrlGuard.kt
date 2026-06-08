package com.android.kiosk.domain.security

import android.util.Log

/**
 * Central URL authorization gate — default-deny architecture.
 *
 * Decision order:
 *   1. Block dangerous URI schemes (intent://, javascript://, etc.)
 *   2. Allow if URL matches any ALLOWLIST pattern
 *   3. Block everything else
 *
 * Any new YouTube URL pattern that YouTube introduces is automatically blocked
 * until explicitly added to the allowlist. This is intentional.
 */
object UrlGuard {

    private const val TAG = "UrlGuard"

    // =========================================================================
    // ALLOWLIST — the ONLY URLs that may load in the restricted WebView
    // =========================================================================
    private val ALLOWLIST = listOf(
        // YouTube embed (standard) — our primary playback domain
        Regex("""^https://(www\.)?youtube\.com/embed/[a-zA-Z0-9_\-]{11}(\?.*)?$""", RegexOption.IGNORE_CASE),
        // YouTube embed (privacy-enhanced, no-cookie domain)
        Regex("""^https://(www\.)?youtube-nocookie\.com/embed/[a-zA-Z0-9_\-]{11}(\?.*)?$""", RegexOption.IGNORE_CASE),
        // Mobile YouTube embed
        Regex("""^https://m\.youtube\.com/embed/[a-zA-Z0-9_\-]{11}(\?.*)?$""", RegexOption.IGNORE_CASE),
        // Google Video CDN — actual video stream bytes
        Regex("""^https://[a-z0-9.\-]+\.googlevideo\.com/.*$""", RegexOption.IGNORE_CASE),
        // YouTube image / thumbnail CDN
        Regex("""^https://[a-z0-9.\-]+\.ytimg\.com/.*$""", RegexOption.IGNORE_CASE),
        Regex("""^https://i\.ytimg\.com/.*$""", RegexOption.IGNORE_CASE),
        // Google static resources (player JS, fonts, CSS)
        Regex("""^https://[a-z0-9.\-]+\.gstatic\.com/.*$""", RegexOption.IGNORE_CASE),
        // Google APIs (IFrame Player API JS)
        Regex("""^https://[a-z0-9.\-]+\.googleapis\.com/.*$""", RegexOption.IGNORE_CASE),
        // Google user content / profile photos
        Regex("""^https://[a-z0-9.\-]+\.ggpht\.com/.*$""", RegexOption.IGNORE_CASE),
        Regex("""^https://[a-z0-9.\-]+\.googleusercontent\.com/.*$""", RegexOption.IGNORE_CASE),
    )

    // URI schemes that can escape the WebView or launch external apps
    private val BLOCKED_SCHEMES = setOf(
        "intent", "vnd.youtube", "yt", "youtube", "ytmusic",
        "market", "javascript", "data", "file", "content",
        "ftp", "blob"
    )

    // =========================================================================
    // PUBLIC API
    // =========================================================================

    /** Returns true if the URL is permitted to load. */
    fun isAllowed(url: String?): Boolean {
        if (url.isNullOrBlank()) {
            Log.w(TAG, "BLOCKED — null/empty")
            return false
        }

        val scheme = url.substringBefore("://").lowercase()
        if (scheme in BLOCKED_SCHEMES) {
            Log.w(TAG, "BLOCKED [scheme=$scheme] $url")
            return false
        }

        for (pattern in ALLOWLIST) {
            if (pattern.matches(url)) {
                Log.d(TAG, "ALLOWED $url")
                return true
            }
        }

        Log.w(TAG, "BLOCKED [default-deny] $url")
        return false
    }

    /** Human-readable reason string for the toast shown to the student. */
    fun blockReason(url: String?): String = when {
        url == null                         -> "Access Restricted"
        url.contains("/shorts/")            -> "YouTube Shorts are not available"
        url.contains("/results") ||
        url.contains("search_query")        -> "Search is not available"
        url.contains("/channel/") ||
        url.contains("/@") ||
        url.contains("/user/") ||
        url.contains("/c/")                 -> "Channel pages are not available"
        url.contains("/feed/")              -> "YouTube feeds are not available"
        url.contains("/playlist")           -> "Playlists are not available"
        url.contains("youtube")             -> "Only approved videos are allowed"
        else                                -> "This content is not available in this app"
    }

    /** Extracts the 11-character YouTube video ID from any URL format. */
    fun extractVideoId(url: String): String? {
        if (url.isBlank()) return null
        // watch?v=ID  or  &v=ID
        Regex("""[?&]v=([a-zA-Z0-9_\-]{11})""").find(url)?.groupValues?.get(1)?.let { return it }
        // youtu.be/ID
        Regex("""youtu\.be/([a-zA-Z0-9_\-]{11})""").find(url)?.groupValues?.get(1)?.let { return it }
        // youtube.com/embed/ID  or  youtube-nocookie.com/embed/ID
        Regex("""youtube(?:-nocookie)?\.com/embed/([a-zA-Z0-9_\-]{11})""").find(url)?.groupValues?.get(1)?.let { return it }
        return null
    }
}
