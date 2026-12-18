package com.android.kiosk.notification.urlpolicy

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.android.kiosk.R
import com.android.kiosk.notification.EmailNotificationManager
import com.android.kiosk.notification.EventLogStore
import com.android.kiosk.notification.LogEntry
import com.android.kiosk.notification.NotificationPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Enforces the locally stored content-filtering policy ([InAppUrlPolicyStore]) for the configured
 * applications from the existing accessibility service.
 *
 * Scope
 *  - "App context": a window of a configured, enabled application is in the foreground. It also
 *    covers the Google Help host (Play services), where Google apps' Help & feedback runs.
 *  - "Hand-off": a window of another app opened DIRECTLY from an app context (e.g. Gmail → Chrome
 *    Custom Tab / YouTube). It is evaluated with the originating app's policy and ends when that
 *    window leaves the foreground. Apps used on their own are never inspected.
 *    If the app's external_app_launch action is BLOCK, a hand-off window whose package is not in
 *    allowed_packages is closed regardless of URL (basis EXTERNAL_APP_LAUNCH).
 *    System pass-through screens (app chooser, permission dialogs) neither start nor end a
 *    context, so the app chosen from them is still treated as opened from the configured app.
 *
 * URL evidence (every log line states the basis and the deciding rule/reason)
 *  1. URL_DOCUMENT        — a WebView in the app exposes its document URL.
 *  2. URL_TAPPED_LINK     — the user tapped a link whose URL is blocked; enforced as soon as the
 *                           linked page replaces the current one, or the hand-off window opens.
 *  3. URL_INFERRED        — (Google Help) the page title equals the label / URL title-slug of a
 *                           blocked link seen earlier in this session; covers taps Chromium does
 *                           not report.
 *  4. URL_ADDRESS_BAR     — hand-off browser window: the address shown in its address bar
 *                           (Custom Tabs often show only the host → host-level rules only).
 *  5. TITLE               — no URL exposed: the page title matches a TITLE rule of the app.
 *
 * Detection vs blocking
 *  - An accessibility service cannot intercept or cancel another app's navigation. Enforcement is
 *    always a post-load recovery: optional toast, GLOBAL_ACTION_BACK (retried once), then
 *    GLOBAL_ACTION_HOME as last resort. No browser is ever launched or redirected.
 *  - After each action the foreground is re-read and the actual outcome is logged:
 *    CONFIRMED_LEFT_PAGE, STILL_ON_PAGE (after the final attempt) or UNVERIFIED.
 */
class InAppUrlBlocker(
    private val service: AccessibilityService,
    private val store: InAppUrlPolicyStore,
    private val scope: CoroutineScope
) {

    companion object {
        private const val TAG = "InAppUrlBlocker"

        /** Package that hosts Google Help & feedback activities launched by Google apps. */
        private const val GOOGLE_HELP_HOST = "com.google.android.gms"

        /** Foreground changes from these packages neither start nor end a context. */
        private val TRANSIENT_PACKAGES = setOf(
            "com.android.systemui",
            // System pass-through screens between an app and the app it opens:
            "android", "com.android.intentresolver",                                  // "Open with" chooser
            "com.google.android.permissioncontroller", "com.android.permissioncontroller"
        )

        /** Faster polling while a blocked tapped link is navigating, to act as soon as it commits. */
        private const val PENDING_SCAN_THROTTLE_MS = 80L
        private const val VERIFY_DELAY_MS = 900L
        private const val MAX_BACK_ATTEMPTS = 2   // then one HOME attempt
        private const val TAPPED_LINK_TIMEOUT_MS = 15_000L
        private const val MAX_KNOWN_LINKS = 500

        // EventLogStore entry types
        private const val LOG_CONFIG = "URL_POLICY_CONFIG"
        private const val LOG_DETECTED = "URL_DETECTED"
        private const val LOG_NOT_EXPOSED = "URL_NOT_EXPOSED"
        private const val LOG_POLICY = "URL_POLICY"
        private const val LOG_ENFORCE = "URL_ENFORCE"
        private const val LOG_RESULT = "URL_ENFORCE_RESULT"

        private const val BASIS_DOCUMENT = "URL_DOCUMENT"
        private const val BASIS_TAPPED = "URL_TAPPED_LINK"
        private const val BASIS_INFERRED = "URL_INFERRED (link seen earlier, page matched by title)"
        private const val BASIS_ADDRESS = "URL_ADDRESS_BAR"
        private const val BASIS_TITLE = "TITLE (URL not exposed)"
        private const val BASIS_EXTERNAL = "EXTERNAL_APP_LAUNCH"
    }

    /** A running enforcement. [windowPkg] is set when the blocked content is in a hand-off window. */
    private data class Enforcement(
        val target: String,
        val basis: String,
        val reason: String,
        val app: AppPolicy,
        val pageTitle: String,
        val previousTitle: String,
        val windowPkg: String?,
        /** True: the whole hand-off window is blocked (external_app_launch), whatever it shows. */
        val wholeWindow: Boolean = false,
        var attempt: Int = 0
    )

    /** A blocked tapped link, enforced once its page/window replaces the current one. */
    private data class PendingLink(
        val url: String, val verdict: Verdict, val titleAtTap: String, val atMs: Long
    )

    /** A blocked link seen in a Google Help page. */
    private data class KnownLink(val url: String, val label: String, val verdict: Verdict)

    /** A window of another app opened directly from [origin]'s context. */
    private data class Handoff(val origin: AppPolicy, val pkg: String)

    private val handler = Handler(Looper.getMainLooper())
    private val notifPrefs = NotificationPrefs(service)
    private val eventLog = EventLogStore(service)
    private val launcherPackages: Set<String> = resolveLaunchers()

    private var lastConfigSummary: String? = null   // must be initialised before `policy`
    private var policy: InAppUrlPolicy? = loadPolicy()

    private var activeApp: AppPolicy? = null
    private var handoff: Handoff? = null
    private var lastScanMs = 0L
    private var scanPending = false
    private var lastEvaluatedUrl: String? = null
    /** "title|decision" of the last page logged without a URL — one log entry per page state. */
    private var lastPageKey: String? = null
    private var handoffNoAddressLogged = false
    private var pendingLink: PendingLink? = null
    private var enforcement: Enforcement? = null

    /** PageKeys of blocked links seen in Google Help pages this session. Insertion-ordered, bounded. */
    private val knownLinks = object : LinkedHashMap<String, KnownLink>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, KnownLink>?) =
            size > MAX_KNOWN_LINKS
    }

    private val scanRunnable = Runnable { scanPending = false; scan() }
    private val verifyRunnable = Runnable { verify() }

    /** Called for every accessibility event, before the service's own handling. */
    fun onEvent(event: AccessibilityEvent) {
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            type != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        val pkg = event.packageName?.toString() ?: return

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            updateContext(pkg, event.className?.toString().orEmpty())
        }
        when {
            activeApp != null && isHostPackage(pkg) ->
                if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) onClick(event) else requestScan()
            handoff?.pkg == pkg && type != AccessibilityEvent.TYPE_VIEW_CLICKED -> requestScan()
        }
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
    }

    // ── Policy + context tracking ─────────────────────────────────────────

    /** Loads the policy and logs its effective configuration whenever it changes. */
    private fun loadPolicy(): InAppUrlPolicy? {
        val p = store.getPolicy()
        val summary = p?.summary() ?: "policy file ${InAppUrlPolicyStore.FILE_NAME} missing or invalid — inactive"
        if (summary != lastConfigSummary) {
            lastConfigSummary = summary
            record(LOG_CONFIG, summary)
        }
        return p
    }

    private fun resolveLaunchers(): Set<String> = try {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        service.packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet() +
            service.packageName
    } catch (_: Exception) { setOf(service.packageName) }

    private fun updateContext(pkg: String, cls: String) {
        if (pkg != activeApp?.packageName && policy?.apps?.any { it.packageName == pkg } == true) {
            policy = loadPolicy()   // pick up local policy changes whenever a configured app opens
        }
        val app = policy?.appFor(pkg)
        val current = activeApp
        when {
            app != null -> {
                handoff = null
                if (current?.packageName != pkg) enterContext(app)
            }
            pkg == GOOGLE_HELP_HOST && current != null ->
                Log.d(TAG, "Help host window inside ${current.appName} context: $cls")
            // Back from a hand-off window (e.g. after it was blocked) into the origin app's Help
            // screen: that is still the origin app's context, so re-arm it.
            pkg == GOOGLE_HELP_HOST && handoff != null -> {
                val origin = handoff!!.origin
                handoff = null
                enterContext(origin)
                Log.i(TAG, "Returned from hand-off to ${origin.appName} Help — context restored")
            }
            pkg in TRANSIENT_PACKAGES -> Unit
            handoff?.pkg == pkg -> Unit
            current != null && pkg !in launcherPackages -> startHandoff(current, pkg)
            else -> if (current != null || handoff != null) exitContext(pkg)
        }
    }

    private fun enterContext(app: AppPolicy) {
        resetSessionState()
        activeApp = app
        Log.i(TAG, "${app.appName} active (${app.packageName}) — content-filtering policy armed")
    }

    /** [origin]'s context hands off to a window of [pkg] opened directly from it. */
    private fun startHandoff(origin: AppPolicy, pkg: String) {
        val pl = pendingLink
        resetSessionState()
        activeApp = null
        handoff = Handoff(origin, pkg)
        Log.i(TAG, "Hand-off: $pkg opened directly from ${origin.appName} — evaluated with its policy")
        when {
            pl != null && System.currentTimeMillis() - pl.atMs <= TAPPED_LINK_TIMEOUT_MS ->
                // The blocked link that was just tapped opened in this window: block it immediately.
                startEnforcement(Enforcement(pl.url, BASIS_TAPPED, pl.verdict.reason, origin, "", "", pkg))
            origin.externalLaunch?.isBlocked(pkg) == true -> {
                val reason = "external_app_launch action=BLOCK ($pkg not in allowed_packages)"
                record(LOG_DETECTED, "${origin.appName} → $pkg: another app was opened directly from ${origin.appName}")
                record(LOG_POLICY, "MATCH $reason basis=$BASIS_EXTERNAL app=${origin.appName} window=$pkg")
                startEnforcement(Enforcement(pkg, BASIS_EXTERNAL, reason, origin, "", "", pkg, wholeWindow = true))
            }
            origin.externalLaunch != null ->
                Log.i(TAG, "external_app_launch: $pkg allowed for ${origin.appName}; URL rules still apply")
        }
    }

    private fun exitContext(newPkg: String) {
        Log.i(TAG, "Context ended (foreground=$newPkg)")
        resetSessionState()
        activeApp = null
        handoff = null
        // An in-flight enforcement keeps its verify callback so the actual result is still logged.
    }

    private fun resetSessionState() {
        lastEvaluatedUrl = null
        lastPageKey = null
        handoffNoAddressLogged = false
        pendingLink = null
        knownLinks.clear()
        handler.removeCallbacks(scanRunnable)
        scanPending = false
    }

    private fun isHostPackage(pkg: String) =
        pkg == activeApp?.packageName || pkg == GOOGLE_HELP_HOST

    // ── Detection: tapped link (URL evidence before the page renders) ─────

    private fun onClick(event: AccessibilityEvent) {
        val p = policy ?: return
        val app = activeApp ?: return
        if (enforcement != null) return
        val source = event.source ?: return
        val link = try { WebViewUrlExtractor.linkUrl(source) } finally { recycle(source) }
        if (link == null) {
            Log.d(TAG, "Tap in ${event.packageName} without an exposed link URL (class=${event.className})")
            return
        }

        val verdict = p.evaluate(app, link.url)
        record(LOG_DETECTED, "${app.appName}: tapped link url=${link.url} source=${link.source}${shortUrlNote(p, link.url)}")
        record(LOG_POLICY, policyLine(verdict, BASIS_TAPPED, link.url,
            if (verdict.isBlock) " — enforcing as soon as the linked page or window opens" else ""))
        if (verdict.isBlock) {
            pendingLink = PendingLink(link.url, verdict, currentPageTitle().orEmpty(), System.currentTimeMillis())
            requestScan()
        }
    }

    private fun currentPageTitle(): String? {
        val root = service.rootInActiveWindow ?: return null
        return try {
            WebViewUrlExtractor.pageTitle(WebViewUrlExtractor.extract(root))
        } finally { recycle(root) }
    }

    // ── Detection + policy matching on the displayed page ─────────────────

    private fun requestScan() {
        if (enforcement != null || scanPending) return
        val throttle = if (pendingLink != null) PENDING_SCAN_THROTTLE_MS
            else policy?.settings?.eventDebounceMs ?: PolicySettings.DEFAULT_DEBOUNCE_MS
        val wait = throttle - (System.currentTimeMillis() - lastScanMs)
        if (wait <= 0) scan() else { scanPending = true; handler.postDelayed(scanRunnable, wait) }
    }

    /** Polls even without new events, so a navigation that commits quietly is still caught. */
    private fun requestScanSoon() {
        if (enforcement != null || scanPending) return
        scanPending = true
        handler.postDelayed(scanRunnable, PENDING_SCAN_THROTTLE_MS)
    }

    private fun scan() {
        lastScanMs = System.currentTimeMillis()
        val p = policy ?: return
        if (enforcement != null) return
        val root = service.rootInActiveWindow ?: return
        try {
            val fgPkg = root.packageName?.toString() ?: return
            val h = handoff
            val app = activeApp
            when {
                h != null && fgPkg == h.pkg -> scanHandoff(p, h, root)
                app != null && isHostPackage(fgPkg) -> scanHost(p, app, fgPkg, root)
            }
        } finally { recycle(root) }
    }

    /** Hand-off window (e.g. Chrome Custom Tab opened from Gmail): read its address bar. */
    private fun scanHandoff(p: InAppUrlPolicy, h: Handoff, root: AccessibilityNodeInfo) {
        val address = WebViewUrlExtractor.browserAddress(root)
        if (address == null) {
            if (!handoffNoAddressLogged) {
                handoffNoAddressLogged = true
                record(LOG_NOT_EXPOSED, "${h.origin.appName} → ${h.pkg}: window opened from ${h.origin.appName} " +
                    "shows no readable address bar; only a tapped-link URL can be evaluated here")
            }
            return
        }
        if (address.url == lastEvaluatedUrl) return
        lastEvaluatedUrl = address.url
        val verdict = p.evaluate(h.origin, address.url)
        val scopeNote = if (address.hostOnly) " (address bar shows host only: path rules cannot apply)" else ""
        record(LOG_DETECTED, "${h.origin.appName} → ${h.pkg}: address bar=\"${address.raw}\" url=${address.url}" +
            scopeNote + shortUrlNote(p, address.url))
        record(LOG_POLICY, policyLine(verdict, BASIS_ADDRESS, address.url, ""))
        if (verdict.isBlock) {
            startEnforcement(Enforcement(address.url, BASIS_ADDRESS, verdict.reason, h.origin, "", "", h.pkg))
        }
    }

    /** Window of the app itself or of the Google Help host. */
    private fun scanHost(p: InAppUrlPolicy, app: AppPolicy, hostPkg: String, root: AccessibilityNodeInfo) {
        val result = WebViewUrlExtractor.extract(root)
        if (!result.webViewFound) return   // regular app UI — nothing to evaluate
        val title = WebViewUrlExtractor.pageTitle(result)
        val inHelp = hostPkg == GOOGLE_HELP_HOST
        if (inHelp) rememberBlockedLinks(p, app, result.links)

        // 1. Document URL exposed by the WebView.
        if (result.documentUrls.isNotEmpty()) {
            lastPageKey = null
            val verdicts = result.documentUrls.map { it to p.evaluate(app, it.url) }
            val (candidate, verdict) = verdicts.firstOrNull { it.second.isBlock } ?: verdicts.first()
            if (candidate.url != lastEvaluatedUrl) {
                lastEvaluatedUrl = candidate.url
                record(LOG_DETECTED, "${app.appName}: url=${candidate.url} source=${candidate.source} host=$hostPkg" +
                    shortUrlNote(p, candidate.url))
                record(LOG_POLICY, policyLine(verdict, BASIS_DOCUMENT, candidate.url, ""))
            }
            if (verdict.isBlock) {
                startEnforcement(Enforcement(candidate.url, BASIS_DOCUMENT, verdict.reason, app, title, "", null))
            }
            return
        }

        // 2. A blocked link was tapped: enforce once the new document has replaced the old one.
        pendingLink?.let { pl ->
            when {
                System.currentTimeMillis() - pl.atMs > TAPPED_LINK_TIMEOUT_MS -> {
                    pendingLink = null
                    record(LOG_RESULT, "NOT_ENFORCED ${pl.verdict.reason} url=${pl.url} — tapped blocked link, " +
                        "but no new page or window appeared within ${TAPPED_LINK_TIMEOUT_MS / 1000}s")
                }
                // The linked page's document has replaced the old one (title may still be empty:
                // content not rendered yet) — the earliest point at which BACK leaves the blocked page.
                title != pl.titleAtTap -> {
                    pendingLink = null
                    startEnforcement(Enforcement(pl.url, BASIS_TAPPED, pl.verdict.reason, app, title, pl.titleAtTap, null))
                    return
                }
                else -> { requestScanSoon(); return }   // old page still shown — keep polling
            }
        }

        // 3. Google Help: this page's title identifies a blocked link seen earlier.
        val known = if (inHelp) inferFromLinks(title) else null
        if (known != null) {
            record(LOG_DETECTED, "${app.appName} Help: url=${known.url} inferred — page title \"$title\" " +
                "matches link \"${known.label}\" seen earlier in this session (WebView exposes no page URL)")
            record(LOG_POLICY, policyLine(known.verdict, BASIS_INFERRED, known.url, ""))
            lastPageKey = null
            startEnforcement(Enforcement(known.url, BASIS_INFERRED, known.verdict.reason, app, title, "", null))
            return
        }

        // 4. Fallback: no URL exposed → the app's TITLE rules (title is exposed before the body).
        val titleRule = app.matchTitle(title)
        val pageKey = "$title|${titleRule?.ruleId}"
        if (pageKey != lastPageKey) {
            lastPageKey = pageKey
            lastEvaluatedUrl = null
            record(LOG_NOT_EXPOSED,
                "${app.appName}: no document URL exposed by WebView in $hostPkg; URL rules cannot be evaluated " +
                "for this page. title=\"${title.ifEmpty { "<none yet>" }}\" (link URLs=${result.nestedUrlCount}, " +
                "nodes=${result.nodesVisited}${if (result.truncated) ", truncated" else ""})")
            if (title.isNotEmpty() && app.activeTitleRules.isNotEmpty()) {
                record(LOG_POLICY,
                    titleRule?.let { "MATCH ${it.describe()} basis=$BASIS_TITLE action=${it.action} title=\"$title\" " +
                        "— page identified by title, not by URL" }
                        ?: "NO_MATCH basis=$BASIS_TITLE title=\"$title\" — allowed")
            }
        }
        titleRule?.let { startEnforcement(Enforcement(title, BASIS_TITLE, it.describe(), app, title, "", null)) }
    }

    /** Remembers blocked links, keyed by label and by the URL's title slug. */
    private fun rememberBlockedLinks(p: InAppUrlPolicy, app: AppPolicy, links: List<WebViewUrlExtractor.LinkInfo>) {
        var added = 0
        for (link in links) {
            val verdict = p.evaluate(app, link.url)
            if (!verdict.isBlock) continue
            val known = KnownLink(link.url, link.label, verdict)
            for (key in listOfNotNull(PageKeys.ofText(link.label), PageKeys.ofUrl(link.url))) {
                if (knownLinks.put(key, known) == null) added++
            }
        }
        if (added > 0) Log.d(TAG, "Remembered $added key(s) of blocked links (total ${knownLinks.size})")
    }

    private fun inferFromLinks(title: String): KnownLink? {
        if (title.isEmpty()) return null
        val key = PageKeys.ofText(title) ?: return null
        return knownLinks[key]
    }

    private fun policyLine(v: Verdict, basis: String, url: String, suffix: String): String =
        if (v.isBlock) "MATCH ${v.reason} basis=$basis action=BLOCK url=$url" +
            (if (v.evaluatedUrl != url) " (via expansion ${v.evaluatedUrl})" else "") + suffix
        else "NO_MATCH basis=$basis url=$url decided_by=${v.reason} — allowed"

    private fun shortUrlNote(p: InAppUrlPolicy, url: String): String = when {
        !p.settings.detectShortUrls || !ShortUrls.isShortUrl(url) -> ""
        ShortUrls.isUnresolvable(url) -> " [SHORT_URL: destination unknown on-device; evaluated only if " +
            "the opened page/window exposes it]"
        else -> " [SHORT_URL: expanded on-device to ${ShortUrls.expand(url).joinToString()}]"
    }

    // ── Enforcement (post-load recovery) + verification ───────────────────

    private fun startEnforcement(e: Enforcement) {
        if (enforcement != null) return
        enforcement = e
        nextAttempt()
    }

    private fun nextAttempt() {
        val e = enforcement ?: return
        e.attempt++
        if (e.attempt == 1 && policy?.showBlockNotification != false) {
            Toast.makeText(service, R.string.in_app_url_blocked_toast, Toast.LENGTH_LONG).show()
        }
        val (action, name) =
            if (e.attempt <= MAX_BACK_ATTEMPTS) AccessibilityService.GLOBAL_ACTION_BACK to "BACK"
            else AccessibilityService.GLOBAL_ACTION_HOME to "HOME"
        val dispatched = service.performGlobalAction(action)
        record(LOG_ENFORCE,
            "attempt=${e.attempt} action=$name dispatched=$dispatched app=${e.app.appName} " +
            "${e.windowPkg?.let { "window=$it " } ?: ""}reason=${e.reason} basis=${e.basis} target=${e.target}. " +
            "Navigation was NOT cancelled (accessibility cannot intercept another app's loads); " +
            "this is a post-load recovery action.")
        handler.postDelayed(verifyRunnable, VERIFY_DELAY_MS)
    }

    private fun verify() {
        val e = enforcement ?: return
        val root = service.rootInActiveWindow
        if (root == null) {
            finish(e, "UNVERIFIED", "no readable active window after attempt ${e.attempt}")
            return
        }
        val fgPkg = root.packageName?.toString()
        val stillOnPage: Boolean?
        val now: String
        try {
            if (e.windowPkg != null) {
                // Hand-off window: still blocked while that window is in front without an allowed address.
                if (fgPkg != e.windowPkg) {
                    finish(e, "CONFIRMED_LEFT_PAGE", "foreground is now $fgPkg (attempts=${e.attempt})"); return
                }
                val addr = if (e.wholeWindow) null else WebViewUrlExtractor.browserAddress(root)
                stillOnPage = e.wholeWindow || addr == null || policy?.evaluate(e.app, addr.url)?.isBlock != false
                now = addr?.url ?: "window $fgPkg"
            } else {
                if (fgPkg == null || (fgPkg != e.app.packageName && fgPkg != GOOGLE_HELP_HOST)) {
                    finish(e, "CONFIRMED_LEFT_PAGE", "foreground is now $fgPkg (attempts=${e.attempt})"); return
                }
                val result = WebViewUrlExtractor.extract(root)
                if (!result.webViewFound) {
                    finish(e, "CONFIRMED_LEFT_PAGE", "no WebView in active window $fgPkg (attempts=${e.attempt})"); return
                }
                // Re-identify the page with the best evidence available: URL if exposed, else title.
                val title = WebViewUrlExtractor.pageTitle(result)
                stillOnPage = when {
                    result.documentUrls.isNotEmpty() ->
                        result.documentUrls.any { policy?.evaluate(e.app, it.url)?.isBlock == true }
                    title.isEmpty() -> null                                              // cannot identify yet
                    e.previousTitle.isNotEmpty() && title == e.previousTitle -> false   // back where the link was tapped
                    e.app.matchTitle(title) != null -> true
                    e.pageTitle.isNotEmpty() -> title == e.pageTitle
                    else -> null
                }
                now = result.documentUrls.firstOrNull()?.url ?: "title=\"$title\""
            }
        } finally { recycle(root) }

        when (stillOnPage) {
            false -> finish(e, "CONFIRMED_LEFT_PAGE", "now on $now (attempts=${e.attempt})")
            true ->
                if (e.attempt < MAX_BACK_ATTEMPTS + 1) nextAttempt()
                else finish(e, "STILL_ON_PAGE", "blocked content still displayed after ${e.attempt} attempts — enforcement FAILED")
            null -> finish(e, "UNVERIFIED", "page now shown ($now) cannot be identified (attempts=${e.attempt})")
        }
    }

    private fun finish(e: Enforcement, outcome: String, detail: String) {
        record(LOG_RESULT, "$outcome app=${e.app.appName} reason=${e.reason} basis=${e.basis} target=${e.target} — $detail")
        enforcement = null
        lastEvaluatedUrl = null   // re-opening the page is detected and enforced again
        lastPageKey = null
    }

    // ── Logging ───────────────────────────────────────────────────────────

    private fun record(type: String, detail: String) {
        if (type == LOG_RESULT && !detail.startsWith("CONFIRMED")) Log.e(TAG, "$type: $detail")
        else Log.w(TAG, "$type: $detail")
        if (!notifPrefs.logsEnabled) return
        val ctx = service.applicationContext
        val now = System.currentTimeMillis()
        scope.launch {
            val entry = LogEntry(
                ms = now,
                type = type,
                device = EmailNotificationManager.getDeviceId(ctx),
                detail = detail,
                sent = false
            )
            synchronized(eventLog) { eventLog.append(entry) }   // append + trim must not interleave
        }
    }

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo) {
        try { node.recycle() } catch (_: IllegalStateException) { }
    }
}
