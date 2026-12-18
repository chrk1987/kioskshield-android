package com.android.kiosk.notification.urlpolicy

import android.view.accessibility.AccessibilityNodeInfo

/**
 * Best-effort extraction of the *document* URL of a WebView from the accessibility node tree.
 *
 * Only the WebView node itself and Chromium's root web-area node are treated as document-level.
 * URLs found on nested nodes (hyperlinks, text that mentions a URL) are counted for diagnostics
 * but never returned, so a page that merely links to a blocked URL is not mistaken for it.
 *
 * Whether the URL is exposed at all depends on the WebView/Chromium version of the host app;
 * an empty [Result.documentUrls] with [Result.webViewFound] = true means "WebView present,
 * URL not exposed".
 */
object WebViewUrlExtractor {

    private const val MAX_NODES = 2_000
    private const val WEBVIEW_CLASS = "android.webkit.WebView"
    private const val CHROME_ROLE_KEY = "AccessibilityNodeInfo.chromeRole"
    private val ROOT_ROLES = setOf("rootWebArea", "webArea")
    /** HTML id of the Google Help community-thread container (exposed as the view id). */
    private const val THREAD_CONTAINER_ID = "rce-thread-container"
    private const val MAX_LINK_ANCESTORS = 4
    private val FULL_URL = Regex("""^https?://\S+$""", RegexOption.IGNORE_CASE)

    data class Candidate(val url: String, val source: String)

    /** A hyperlink inside the page: its URL and visible label (may be empty). */
    data class LinkInfo(val url: String, val label: String)

    private const val MAX_LINKS = 300
    private const val NEW_WINDOW_SUFFIX = " (Open in a new window)"

    /** Diagnostic snapshot of a document-level node: what it exposes besides a URL. */
    data class DocNode(val label: String, val text: String, val extras: Map<String, String>)

    data class Result(
        val webViewFound: Boolean,
        val documentUrls: List<Candidate>,
        val docNodes: List<DocNode>,
        val nestedUrlCount: Int,
        /** Hyperlinks in the page (nested nodes exposing a URL), with their labels. */
        val links: List<LinkInfo>,
        /** True if the page contains the community-thread container (a thread page). */
        val threadLayout: Boolean,
        val nodesVisited: Int,
        val truncated: Boolean
    )

    /** Walks [root]'s subtree. The caller still owns (and recycles) [root]. */
    fun extract(root: AccessibilityNodeInfo): Result {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()  // node, isInsideWebView
        queue.addLast(root to false)

        var webViewFound = false
        val docUrls = LinkedHashMap<String, Candidate>()
        val docNodes = ArrayList<DocNode>(2)
        var nested = 0
        var threadLayout = false
        val links = ArrayList<LinkInfo>()
        var visited = 0
        var truncated = false

        while (queue.isNotEmpty()) {
            val (node, inside) = queue.removeFirst()
            if (visited >= MAX_NODES) {
                truncated = true
                if (node !== root) recycle(node)
                continue
            }
            visited++

            val isWebView = node.className?.toString() == WEBVIEW_CLASS
            val isRootArea = inside && chromeRole(node) in ROOT_ROLES
            if (isWebView || isRootArea) {
                webViewFound = true
                val label = if (isWebView) "WebView" else "rootWebArea"
                docNodes += DocNode(label, node.text?.toString().orEmpty(), extrasSummary(node))
                urlFields(node).forEach { (field, url) ->
                    docUrls.putIfAbsent(url, Candidate(url, "$label.$field"))
                }
            } else if (inside) {
                val fields = urlFields(node)
                nested += fields.size
                if (fields.isNotEmpty() && links.size < MAX_LINKS) {
                    links += LinkInfo(fields.first().second, linkLabel(node))
                }
                if (!threadLayout && node.viewIdResourceName?.endsWith(THREAD_CONTAINER_ID) == true) {
                    threadLayout = true
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it to (inside || isWebView)) }
            }
            if (node !== root) recycle(node)
        }

        return Result(webViewFound, docUrls.values.toList(), docNodes, nested, links, threadLayout, visited, truncated)
    }

    /**
     * URL of a tapped link: checks [source] and up to [MAX_LINK_ANCESTORS] parents, because the
     * tap often lands on the link's inner text node. Stops at the WebView (document) boundary, so
     * a document-level value is never mistaken for a link. The caller still owns [source].
     */
    fun linkUrl(source: AccessibilityNodeInfo): Candidate? {
        var node: AccessibilityNodeInfo? = source
        var depth = 0
        while (node != null && depth <= MAX_LINK_ANCESTORS) {
            if (node.className?.toString() == WEBVIEW_CLASS) break
            val hit = urlFields(node).firstOrNull()
            if (hit != null) {
                if (node !== source) recycle(node)
                return Candidate(hit.second, "tappedLink[depth=$depth].${hit.first}")
            }
            val parent = node.parent
            if (node !== source) recycle(node)
            node = parent
            depth++
        }
        if (node != null && node !== source) recycle(node)
        return null
    }

    /** Page title as exposed by Chromium: the first non-blank text on a document-level node. */
    fun pageTitle(result: Result): String =
        result.docNodes.firstOrNull { it.text.isNotBlank() }?.text?.trim().orEmpty()

    /** key -> "Type:value" (value truncated) for every extra on [node]. Diagnostics only. */
    private fun extrasSummary(node: AccessibilityNodeInfo): Map<String, String> {
        val extras = node.extras ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (key in extras.keySet()) {
            @Suppress("DEPRECATION")
            val v = extras.get(key)
            out[key] = "${v?.javaClass?.simpleName ?: "null"}:${v.toString().take(120)}"
        }
        return out
    }

    /** View-id suffixes of browser address bars (Chrome, Custom Tabs, Chromium forks, Samsung Internet). */
    private val ADDRESS_BAR_IDS = listOf(":id/url_bar", ":id/location_bar_edit_text")
    private const val MAX_ADDRESS_SCAN_NODES = 400

    /** Address shown in a browser / Custom Tab window. [hostOnly] = no path was shown. */
    data class Address(val url: String, val hostOnly: Boolean, val raw: String)

    /** Reads the address bar of a browser window, or null if none is visible. Caller owns [root]. */
    fun browserAddress(root: AccessibilityNodeInfo): Address? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        var found: String? = null
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (found == null && visited < MAX_ADDRESS_SCAN_NODES) {
                visited++
                val id = node.viewIdResourceName
                if (id != null && ADDRESS_BAR_IDS.any { id.endsWith(it) }) {
                    found = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (found == null) {
                    for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
                }
            }
            if (node !== root) recycle(node)
        }
        return found?.let(::toAddress)
    }

    private fun toAddress(text: String): Address? {
        if (' ' in text) return null   // a search query, not an address
        if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
            val path = text.substringAfter("://").substringAfter('/', "")
            return Address(text, path.isEmpty(), text)
        }
        if ('.' !in text.substringBefore('/')) return null
        val hostOnly = '/' !in text
        return Address("https://$text", hostOnly, text)
    }

    /** Visible label of a link node: its text, description, or its first child's text. */
    private fun linkLabel(node: AccessibilityNodeInfo): String {
        node.text?.toString()?.takeIf { it.isNotBlank() && asUrl(it) == null }?.let { return it.trim() }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            ?.let { return it.removeSuffix(NEW_WINDOW_SUFFIX).trim() }
        if (node.childCount > 0) {
            val child = node.getChild(0) ?: return ""
            try { return child.text?.toString()?.trim().orEmpty() } finally { recycle(child) }
        }
        return ""
    }

    /** Returns (fieldName, url) for every node field whose entire value is an http(s) URL. */
    private fun urlFields(node: AccessibilityNodeInfo): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(2)
        node.extras?.let { extras ->
            for (key in extras.keySet()) {
                @Suppress("DEPRECATION")
                val v = extras.get(key) as? CharSequence ?: continue
                asUrl(v)?.let { out += "extras[$key]" to it }
            }
        }
        asUrl(node.text)?.let { out += "text" to it }
        asUrl(node.contentDescription)?.let { out += "contentDescription" to it }
        return out
    }

    private fun asUrl(value: CharSequence?): String? {
        val s = value?.toString()?.trim() ?: return null
        return if (FULL_URL.matches(s)) s else null
    }

    private fun chromeRole(node: AccessibilityNodeInfo): String? =
        node.extras?.getCharSequence(CHROME_ROLE_KEY)?.toString()

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo) {
        try { node.recycle() } catch (_: IllegalStateException) { }
    }
}
