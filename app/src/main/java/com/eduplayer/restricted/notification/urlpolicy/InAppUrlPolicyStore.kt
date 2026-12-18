package com.android.kiosk.notification.urlpolicy

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Device-local storage of the in-app URL policy as a JSON file in the app's private storage
 * (files/in_app_url_policy.json). On first use it is seeded from the bundled asset of the same
 * name. When a new app version bundles a changed asset, the device copy is replaced — unless the
 * device copy was edited locally since it was seeded, in which case it is kept (and logged).
 * There is no remote sync.
 *
 * Two formats are accepted:
 *  - Format 2 (multi-application): "applications": [ { app_name, package_name, enabled,
 *      url_filtering { enabled, default_action, rules[ {rule_id, type, value, action, enabled} ] },
 *      youtube_filtering { enabled, default_action, allowlist[], blocklist[] },
 *      external_app_launch { action, allowed_packages[] } } ],
 *    plus optional "policy_version", "enabled", "global_filtering.social_media", "settings".
 *  - Format 1 (single application, earlier version): "application" + top-level "url_filtering".
 * Both share "enforcement" { accessibility_detection, external_browser_redirect,
 * show_block_notification, network_filtering (not supported) }.
 * Per rule, "enabled" (default true) and "rule_id" are optional. Rules support the BLOCK action.
 */
class InAppUrlPolicyStore(context: Context) {

    companion object {
        private const val TAG = "InAppUrlPolicyStore"
        const val FILE_NAME = "in_app_url_policy.json"
        private const val ASSET_NAME = "in_app_url_policy.json"
        /** SharedPreferences used by the earlier single-rule version; removed when the file is seeded. */
        private const val LEGACY_PREFS = "in_app_url_policy"
        /** Remembers the SHA-256 of the asset last copied to the device file. */
        private const val META_PREFS = "in_app_url_policy_meta"
        private const val KEY_SEEDED_SHA = "seeded_asset_sha256"
    }

    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, FILE_NAME)

    private val meta = appContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
    private var assetChecked = false
    private var cachedModified = -1L
    private var cached: InAppUrlPolicy? = null

    /** The current policy (re-parsed only when the file changes), or null if missing/invalid. */
    fun getPolicy(): InAppUrlPolicy? {
        if (!assetChecked) { assetChecked = true; syncWithAsset() }   // once per process
        if (!file.exists()) return null
        val modified = file.lastModified()
        if (modified == cachedModified) return cached
        cachedModified = modified
        cached = try {
            parse(file.readText())
        } catch (e: Exception) {
            Log.e(TAG, "Policy file $FILE_NAME is invalid — in-app URL policy inactive", e)
            null
        }
        return cached
    }

    private fun syncWithAsset() {
        val asset = try {
            appContext.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
                .also { JSONObject(it) }   // never copy an unparsable file
        } catch (e: Exception) {
            Log.e(TAG, "Bundled $ASSET_NAME missing or invalid — keeping device copy", e)
            return
        }
        val assetSha = sha256(asset)
        val seededSha = meta.getString(KEY_SEEDED_SHA, null)
        when {
            !file.exists() -> copyAsset(asset, assetSha, "Seeded")
            assetSha == seededSha -> Unit
            // seededSha == null: copied by an older build that did not record it — treat as unedited.
            seededSha == null || sha256(file.readText()) == seededSha ->
                copyAsset(asset, assetSha, "Updated from new bundled version:")
            else -> Log.w(TAG, "Bundled policy changed, but $FILE_NAME was edited on the device — keeping device copy")
        }
    }

    private fun copyAsset(json: String, sha: String, verb: String) {
        try {
            file.writeText(json)
            meta.edit().putString(KEY_SEEDED_SHA, sha).apply()
            appContext.deleteSharedPreferences(LEGACY_PREFS)
            Log.i(TAG, "$verb $FILE_NAME from bundled asset")
        } catch (e: Exception) {
            Log.e(TAG, "Could not write $FILE_NAME", e)
        }
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun parse(raw: String): InAppUrlPolicy {
        val root = JSONObject(raw)
        val rejected = ArrayList<String>()
        val settings = parseSettings(root.optJSONObject("settings"), rejected)
        val enforcement = root.optJSONObject("enforcement")

        // Format 2 ("applications" array) or format 1 (single "application" + top-level url_filtering).
        val apps = ArrayList<AppPolicy>()
        val appArray = root.optJSONArray("applications")
        if (appArray != null) {
            for (i in 0 until appArray.length()) {
                val a = appArray.optJSONObject(i)
                if (a == null) { rejected += "applications[$i]: not an object"; continue }
                parseApp(a, a.optJSONObject("url_filtering"), settings, rejected)?.let { apps += it }
            }
        } else {
            parseApp(root.getJSONObject("application"), root.optJSONObject("url_filtering"), settings, rejected)
                ?.let { apps += it }
        }

        val social = root.optJSONObject("global_filtering")?.optJSONObject("social_media")
        val categories = HashMap<String, Decision>()
        social?.optJSONObject("categories")?.let { c ->
            for (key in c.keys()) {
                val d = Decision.parse(c.optString(key), Decision.ALLOW)
                if (d == null) rejected += "social_media.$key: unknown action \"${c.optString(key)}\""
                else categories[key] = d
            }
        }

        return InAppUrlPolicy(
            name = root.optString("policy_name"),
            version = root.optString("policy_version", "1"),
            enabled = root.optBoolean("enabled", true),
            apps = apps,
            socialEnabled = social?.optBoolean("enabled", false) ?: false,
            categoryActions = categories,
            accessibilityDetection = enforcement?.optBoolean("accessibility_detection", true) ?: true,
            externalBrowserRedirectRequested = enforcement?.optBoolean("external_browser_redirect", false) ?: false,
            networkFilteringRequested = enforcement?.optBoolean("network_filtering", false) ?: false,
            showBlockNotification = enforcement?.optBoolean("show_block_notification", true) ?: true,
            settings = settings,
            rejected = rejected
        )
    }

    private fun parseSettings(s: JSONObject?, rejected: MutableList<String>): PolicySettings {
        if (s == null) return PolicySettings()
        var debounce = s.optLong("event_debounce_ms", PolicySettings.DEFAULT_DEBOUNCE_MS)
        if (debounce !in PolicySettings.MIN_DEBOUNCE_MS..PolicySettings.MAX_DEBOUNCE_MS) {
            rejected += "settings.event_debounce_ms=$debounce out of range " +
                "${PolicySettings.MIN_DEBOUNCE_MS}..${PolicySettings.MAX_DEBOUNCE_MS}; using ${PolicySettings.DEFAULT_DEBOUNCE_MS}"
            debounce = PolicySettings.DEFAULT_DEBOUNCE_MS
        }
        return PolicySettings(
            caseInsensitive = s.optBoolean("case_insensitive", false),
            normalizeUrls = s.optBoolean("normalize_urls", true),
            detectShortUrls = s.optBoolean("detect_short_urls", true),
            eventDebounceMs = debounce
        )
    }

    private fun parseApp(
        app: JSONObject, filtering: JSONObject?, settings: PolicySettings, rejected: MutableList<String>
    ): AppPolicy? {
        val pkg = app.optString("package_name")
        if (pkg.isBlank()) { rejected += "application \"${app.optString("app_name")}\": missing package_name"; return null }
        val label = app.optString("app_name").ifBlank { pkg }

        val defaultAction = Decision.parse(filtering?.optString("default_action"), Decision.ALLOW) ?: run {
            rejected += "$label: unknown default_action \"${filtering?.optString("default_action")}\"; using ALLOW"
            Decision.ALLOW
        }

        val rules = ArrayList<UrlRule>()
        val array = filtering?.optJSONArray("rules")
        for (i in 0 until (array?.length() ?: 0)) {
            val n = i + 1
            val r = array!!.optJSONObject(i)
            if (r == null) { rejected += "$label rule#$n: not an object"; continue }
            val id = r.optString("rule_id").ifBlank { "rule#$n" }
            val rawType = r.optString("type")
            val value = r.optString("value")
            val action = r.optString("action", UrlRule.ACTION_BLOCK)
            val type = UrlRuleType.parse(rawType)
            when {
                type == null -> rejected += "$label $id: unknown type \"$rawType\""
                !action.equals(UrlRule.ACTION_BLOCK, ignoreCase = true) ->
                    rejected += "$label $id: unsupported action \"$action\" (rules support BLOCK; use default_action for ALLOW)"
                else -> UrlRule.compile(n, rawType, type, value, action, r.optBoolean("enabled", true),
                        ruleId = id, options = settings.matchOptions)
                    .onSuccess { rules += it }
                    .onFailure { rejected += "$label $id $rawType \"$value\": ${it.message}" }
            }
        }

        return AppPolicy(
            appName = label,
            packageName = pkg,
            enabled = app.optBoolean("enabled", true),
            urlFilteringEnabled = filtering?.optBoolean("enabled", false) ?: false,
            defaultAction = defaultAction,
            rules = rules,
            youtube = app.optJSONObject("youtube_filtering")?.let { parseYouTube(label, it, rejected) },
            externalLaunch = app.optJSONObject("external_app_launch")?.let { parseExternalLaunch(label, it, rejected) }
        )
    }

    private fun parseExternalLaunch(label: String, e: JSONObject, rejected: MutableList<String>): ExternalLaunchPolicy {
        val action = Decision.parse(e.optString("action"), Decision.ALLOW) ?: run {
            rejected += "$label external_app_launch: unknown action \"${e.optString("action")}\"; using ALLOW"
            Decision.ALLOW
        }
        val allowed = HashSet<String>()
        e.optJSONArray("allowed_packages")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { allowed += it }
        }
        return ExternalLaunchPolicy(action, allowed)
    }

    private fun parseYouTube(label: String, y: JSONObject, rejected: MutableList<String>): YouTubeFilter {
        fun ids(key: String): Set<String> {
            val out = HashSet<String>()
            val arr = y.optJSONArray(key) ?: return out
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i)
                val type = e?.optString("type").orEmpty()
                val value = e?.optString("value").orEmpty().trim()
                when {
                    !type.equals("VIDEO_ID", ignoreCase = true) ->
                        rejected += "$label youtube_filtering.$key[$i]: unsupported type \"$type\" (only VIDEO_ID)"
                    value.isEmpty() -> rejected += "$label youtube_filtering.$key[$i]: empty VIDEO_ID"
                    else -> out += value
                }
            }
            return out
        }
        val default = Decision.parse(y.optString("default_action"), Decision.ALLOW) ?: run {
            rejected += "$label youtube_filtering: unknown default_action; using ALLOW"
            Decision.ALLOW
        }
        return YouTubeFilter(y.optBoolean("enabled", false), default, ids("allowlist"), ids("blocklist"))
    }
}
