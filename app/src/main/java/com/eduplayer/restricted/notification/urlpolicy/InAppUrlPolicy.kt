package com.android.kiosk.notification.urlpolicy

enum class Decision { ALLOW, BLOCK;
    companion object {
        fun parse(raw: String?, default: Decision): Decision? = when (raw?.trim()?.uppercase()) {
            null, "" -> default
            "ALLOW" -> ALLOW
            "BLOCK" -> BLOCK
            else -> null
        }
    }
}

/** Outcome of evaluating one URL, with the reason that decided it (for logs). */
data class Verdict(val decision: Decision, val reason: String, val evaluatedUrl: String) {
    val isBlock: Boolean get() = decision == Decision.BLOCK
}

/** "settings" block. */
data class PolicySettings(
    val caseInsensitive: Boolean = false,
    val normalizeUrls: Boolean = true,
    val detectShortUrls: Boolean = true,
    val eventDebounceMs: Long = DEFAULT_DEBOUNCE_MS
) {
    val matchOptions get() = MatchOptions(caseInsensitive, normalizeUrls)

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 300L
        const val MIN_DEBOUNCE_MS = 50L
        const val MAX_DEBOUNCE_MS = 5_000L
    }
}

/** "youtube_filtering" of one application. Only VIDEO_ID entries are supported. */
class YouTubeFilter(
    val enabled: Boolean,
    val defaultAction: Decision,
    val allowIds: Set<String>,
    val blockIds: Set<String>
) {
    /** Verdict for a YouTube URL; null if [url] is not a YouTube URL or the filter is off. */
    fun evaluate(url: String): Verdict? {
        if (!enabled || !YouTubeUrls.isYouTube(url)) return null
        val id = YouTubeUrls.videoId(url)
        return when {
            id != null && id in blockIds -> Verdict(Decision.BLOCK, "youtube_filtering blocklist VIDEO_ID=$id", url)
            id != null && id in allowIds -> Verdict(Decision.ALLOW, "youtube_filtering allowlist VIDEO_ID=$id", url)
            else -> Verdict(defaultAction,
                "youtube_filtering default_action=$defaultAction (${id?.let { "VIDEO_ID=$it" } ?: "no video id"})", url)
        }
    }
}

/**
 * "external_app_launch" of one application: what happens when another app's window is opened
 * directly from it (a link opening Chrome / YouTube / Facebook, an attachment viewer, the dialer…).
 * BLOCK closes any such window whose package is not in [allowedPackages]; ALLOW (default) leaves
 * it to the URL rules.
 */
class ExternalLaunchPolicy(val action: Decision, val allowedPackages: Set<String>) {
    fun isBlocked(pkg: String): Boolean = action == Decision.BLOCK && pkg !in allowedPackages
}

/** One entry of "applications". */
class AppPolicy(
    val appName: String,
    val packageName: String,
    val enabled: Boolean,
    val urlFilteringEnabled: Boolean,
    val defaultAction: Decision,
    val rules: List<UrlRule>,
    val youtube: YouTubeFilter?,
    val externalLaunch: ExternalLaunchPolicy? = null
) {
    private val order = compareBy<UrlRule>({ it.type.ordinal }, { it.index })
    private val urlRules = rules.filter { it.isBlock && !it.type.isTitle }.sortedWith(order)
    private val titleRules = rules.filter { it.isBlock && it.type.isTitle }.sortedWith(order)

    val isActive: Boolean get() = enabled
    val activeUrlRules: List<UrlRule> get() = urlRules
    val activeTitleRules: List<UrlRule> get() = titleRules

    fun matchUrlRule(url: String): UrlRule? =
        if (urlFilteringEnabled) urlRules.firstOrNull { it.matches(url) } else null

    fun matchTitle(title: String): UrlRule? =
        if (!urlFilteringEnabled || title.isBlank()) null else titleRules.firstOrNull { it.matches(title) }
}

/**
 * The locally stored content-filtering policy.
 *
 * URL decision order for an app (first decisive step wins):
 *  1. the app's url_filtering BLOCK rules              → BLOCK
 *  2. the app's youtube_filtering (YouTube URLs only)   → blocklist BLOCK / allowlist ALLOW / default
 *  3. global_filtering.social_media category = BLOCK    → BLOCK
 *  4. the app's url_filtering default_action
 * With detect_short_urls, on-device expansions of a short URL are evaluated too (BLOCK if any blocks).
 * Everything applies only inside configured, enabled applications.
 */
class InAppUrlPolicy(
    val name: String,
    val version: String,
    val enabled: Boolean,
    val apps: List<AppPolicy>,
    val socialEnabled: Boolean,
    val categoryActions: Map<String, Decision>,
    val accessibilityDetection: Boolean,
    val externalBrowserRedirectRequested: Boolean,
    val networkFilteringRequested: Boolean,
    val showBlockNotification: Boolean,
    val settings: PolicySettings,
    /** Entries that could not be used, with the reason. */
    val rejected: List<String>
) {
    /** True if enforcement can run at all. */
    val isActive: Boolean get() = enabled && accessibilityDetection && apps.any { it.isActive }

    fun appFor(packageName: String): AppPolicy? =
        if (!isActive) null else apps.firstOrNull { it.isActive && it.packageName == packageName }

    fun evaluate(app: AppPolicy, url: String): Verdict {
        val candidates = buildList {
            add(url)
            if (settings.detectShortUrls) addAll(ShortUrls.expand(url))
        }
        var allow: Verdict? = null
        for (c in candidates) {
            val v = evaluateOne(app, c)
            if (v.isBlock) return v
            if (allow == null) allow = v
        }
        return allow!!
    }

    private fun evaluateOne(app: AppPolicy, url: String): Verdict {
        app.matchUrlRule(url)?.let { return Verdict(Decision.BLOCK, it.describe(), url) }
        app.youtube?.evaluate(url)?.let { return it }
        if (socialEnabled) {
            ContentCategories.categoryOf(url)?.let { cat ->
                if (categoryActions[cat] == Decision.BLOCK) {
                    return Verdict(Decision.BLOCK, "global_filtering.social_media category=$cat", url)
                }
            }
        }
        return Verdict(if (app.urlFilteringEnabled) app.defaultAction else Decision.ALLOW,
            "default_action", url)
    }

    fun summary(): String = buildString {
        append("\"$name\" v$version enabled=$enabled accessibility_detection=$accessibilityDetection active=$isActive. ")
        for (a in apps) {
            append("[${a.appName} ${a.packageName} enabled=${a.enabled} url_filtering=${a.urlFilteringEnabled} ")
            append("default=${a.defaultAction} rules=${a.activeUrlRules.size} URL/${a.activeTitleRules.size} title")
            val active = a.activeUrlRules + a.activeTitleRules
            if (active.isNotEmpty()) append(" (${active.joinToString("; ") { it.describe() }})")
            a.externalLaunch?.let {
                append(" external_app_launch=${it.action} allowed=${it.allowedPackages}")
            }
            a.youtube?.let {
                append(" youtube=${if (it.enabled) "on default=${it.defaultAction} allow=${it.allowIds.size} " +
                    "block=${it.blockIds.size}" else "off"}")
            }
            append("] ")
        }
        append("social_media=${if (socialEnabled) categoryActions.toString() else "off"}. ")
        append("show_block_notification=$showBlockNotification. settings=$settings.")
        if (rejected.isNotEmpty()) append(" REJECTED: ${rejected.joinToString("; ")}.")
        if (networkFilteringRequested) {
            append(" network_filtering=true is NOT SUPPORTED (accessibility-only enforcement; no VPN/proxy) and is ignored.")
        }
        if (externalBrowserRedirectRequested) {
            append(" external_browser_redirect=true is ignored: blocked pages are never redirected.")
        }
    }
}
