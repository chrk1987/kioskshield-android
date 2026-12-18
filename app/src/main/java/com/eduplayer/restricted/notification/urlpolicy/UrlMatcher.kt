package com.android.kiosk.notification.urlpolicy

import java.net.URI
import java.net.URISyntaxException

/**
 * Exact URL comparison for in-app URL policies.
 *
 * "Exact" means scheme, host, port, path and query must all be identical.
 * Only representation-level differences that do not change the resource are normalised:
 *   - surrounding whitespace
 *   - scheme / host letter case (case-insensitive per RFC 3986)
 *   - default port (:443 for https, :80 for http)
 *   - empty path ("https://host" == "https://host/")
 *   - fragment (#...) — never sent to the server, so it identifies the same page
 * Path case, trailing slashes on non-empty paths and query parameters/order are NOT normalised.
 */
object UrlMatcher {

    fun normalize(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        val uri = try { URI(s) } catch (_: URISyntaxException) { return null }

        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null

        val port = when (uri.port) {
            -1 -> ""
            443 -> if (scheme == "https") "" else ":443"
            80 -> if (scheme == "http") "" else ":80"
            else -> ":${uri.port}"
        }
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return "$scheme://$host$port$path$query"
    }

    /** Lower-cased host of an http(s) URL, or null. */
    fun hostOf(raw: String?): String? =
        normalize(raw)?.substringAfter("://")?.substringBefore('/')?.substringBefore(':')

    fun isExactMatch(candidate: String?, configured: String?): Boolean {
        val a = normalize(candidate) ?: return false
        val b = normalize(configured) ?: return false
        return a == b
    }
}
