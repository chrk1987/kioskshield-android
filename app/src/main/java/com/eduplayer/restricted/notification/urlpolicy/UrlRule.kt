package com.android.kiosk.notification.urlpolicy

/**
 * Pattern types supported by in-app URL policy rules.
 *
 * URL types are matched against a URL normalised by [UrlMatcher.normalize]
 * (scheme/host lower-cased, default port and #fragment removed). Evaluation order is the
 * declaration order below; within a type, the order in the policy file. First match wins.
 *
 *  EXACT          https://h/p?q            that exact URL
 *  IGNORE_QUERY   https://h/p              that path with any (or no) query string
 *  PREFIX         https://h/p/             URLs starting with it, on a "/" or "?" boundary
 *  WILDCARD       https://h/ * /thread/ *  '*' = within one path segment, '**' = across segments,
 *                                          a final '*' = everything after (".../thread/ *" covers
 *                                          ".../thread/123/title-slug"); query ignored unless the
 *                                          pattern contains '?'.
 *                                          "URL_PATTERN" in the policy JSON is an alias.
 *  DOMAIN         h  or  *.h               that host; "*." also covers its subdomains
 *  REGEX          ^https://...$            full match; max [UrlRule.MAX_REGEX_LENGTH] chars
 *
 * [MatchOptions] (policy "settings") can make URL comparison case-insensitive and/or skip
 * normalisation (compare the trimmed raw URL).
 *
 * Title types are a fallback for hosts whose WebView does not expose the URL (Google Help):
 *  TITLE          exact page title (case-sensitive, trimmed)
 *  TITLE_CONTAINS page title contains the text (case-insensitive)
 */
enum class UrlRuleType(val isTitle: Boolean = false) {
    EXACT, IGNORE_QUERY, PREFIX, WILDCARD, DOMAIN, REGEX,
    TITLE(isTitle = true), TITLE_CONTAINS(isTitle = true);

    companion object {
        fun parse(raw: String): UrlRuleType? {
            val key = raw.trim().uppercase()
            if (key == "URL_PATTERN") return WILDCARD
            return values().firstOrNull { it.name == key }
        }
    }
}

/** Policy-wide matching options ("settings" in the policy JSON). */
data class MatchOptions(val caseInsensitive: Boolean = false, val normalize: Boolean = true) {

    /** The comparable form of an http(s) URL under these options, or null. */
    fun canonical(raw: String?): String? {
        val base = if (normalize) UrlMatcher.normalize(raw)
        else raw?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        return if (caseInsensitive) base?.lowercase() else base
    }
}

class UrlRule private constructor(
    /** 1-based position in its rule list, used in logs when there is no rule_id. */
    val index: Int,
    /** "rule_id" from the policy file, or "rule#<index>". */
    val ruleId: String,
    val type: UrlRuleType,
    /** Type as written in the policy file (e.g. URL_PATTERN), used in logs. */
    val rawType: String,
    val value: String,
    val action: String,
    val enabled: Boolean,
    private val test: (String) -> Boolean
) {
    val isBlock: Boolean get() = enabled && action.equals(ACTION_BLOCK, ignoreCase = true)

    /** [input] is a URL for URL types and a page title for title types. */
    fun matches(input: String): Boolean = try { test(input) } catch (_: Exception) { false }

    fun describe(): String = "$ruleId $rawType \"$value\""

    companion object {
        const val ACTION_BLOCK = "BLOCK"
        const val MAX_REGEX_LENGTH = 512
        private const val MIN_CONTAINS_LENGTH = 3

        /** Compiles a rule; fails with a readable message if [value] is invalid for [type]. */
        fun compile(
            index: Int, rawType: String, type: UrlRuleType,
            value: String, action: String, enabled: Boolean,
            ruleId: String? = null, options: MatchOptions = MatchOptions()
        ): Result<UrlRule> = runCatching {
            val v = value.trim()
            require(v.isNotEmpty()) { "empty value" }
            val o = options
            val test: (String) -> Boolean = when (type) {
                UrlRuleType.EXACT -> {
                    val target = requireUrl(v, o)
                    ({ o.canonical(it) == target })
                }
                UrlRuleType.IGNORE_QUERY -> {
                    val target = stripQuery(requireUrl(v, o))
                    ({ o.canonical(it)?.let(::stripQuery) == target })
                }
                UrlRuleType.PREFIX -> {
                    val prefix = requireUrl(v, o)
                    ({ url -> o.canonical(url)?.let { prefixMatches(it, prefix) } == true })
                }
                UrlRuleType.WILDCARD -> wildcardTest(v, o)
                UrlRuleType.DOMAIN -> domainTest(v)
                UrlRuleType.REGEX -> {
                    require(v.length <= MAX_REGEX_LENGTH) { "regex longer than $MAX_REGEX_LENGTH chars" }
                    val re = if (o.caseInsensitive) Regex(v, RegexOption.IGNORE_CASE) else Regex(v)
                    ({ url -> re.matches(url.trim()) || UrlMatcher.normalize(url)?.let(re::matches) == true })
                }
                UrlRuleType.TITLE ->
                    if (o.caseInsensitive) ({ it.trim().equals(v, ignoreCase = true) }) else ({ it.trim() == v })
                UrlRuleType.TITLE_CONTAINS -> {
                    require(v.length >= MIN_CONTAINS_LENGTH) { "text shorter than $MIN_CONTAINS_LENGTH chars" }
                    ({ it.contains(v, ignoreCase = true) })
                }
            }
            UrlRule(index, ruleId?.takeIf { it.isNotBlank() } ?: "rule#$index", type, rawType, v, action, enabled, test)
        }

        private fun requireUrl(v: String, o: MatchOptions): String =
            requireNotNull(o.canonical(v)) { "not a valid http(s) URL" }

        private fun stripQuery(normalized: String) = normalized.substringBefore('?')

        private fun prefixMatches(url: String, prefix: String): Boolean {
            if (!url.startsWith(prefix)) return false
            if (url.length == prefix.length) return true
            if (prefix.last() in "/?&=") return true
            return url[prefix.length] == '/' || url[prefix.length] == '?'
        }

        private fun wildcardTest(v: String, o: MatchOptions): (String) -> Boolean {
            val pattern = v.substringBefore('#')
            val schemeEnd = pattern.indexOf("://")
            require(schemeEnd > 0) { "pattern must start with http:// or https://" }
            val scheme = pattern.substring(0, schemeEnd).lowercase()
            require(scheme == "http" || scheme == "https") { "pattern must start with http:// or https://" }
            val hostEnd = pattern.indexOfAny(charArrayOf('/', '?'), schemeEnd + 3)
                .let { if (it < 0) pattern.length else it }
            require(hostEnd > schemeEnd + 3) { "pattern has no host" }
            // Lower-case scheme+host like the normalised URL; an empty path becomes "/".
            val rest = pattern.substring(hostEnd)
            val canonical = if (o.normalize) {
                pattern.substring(0, hostEnd).lowercase() +
                    (if (rest.isEmpty() || rest.startsWith("?")) "/$rest" else rest)
            } else pattern
            val withQuery = '?' in canonical

            val re = StringBuilder()
            var i = 0
            while (i < canonical.length) {
                val c = canonical[i]
                if (c == '*' && i + 1 < canonical.length && canonical[i + 1] == '*') {
                    re.append(".*"); i += 2
                } else if (c == '*' && i == canonical.length - 1 && !withQuery) {
                    re.append(".*"); i++          // trailing '*': everything below this point
                } else if (c == '*') {
                    re.append("[^/?#]*"); i++
                } else {
                    re.append(Regex.escape(c.toString())); i++
                }
            }
            val regex = if (o.caseInsensitive) Regex(re.toString(), RegexOption.IGNORE_CASE) else Regex(re.toString())
            return { url ->
                (if (o.normalize) UrlMatcher.normalize(url) else url.trim())
                    ?.let { if (withQuery) it else stripQuery(it) }
                    ?.let(regex::matches) == true
            }
        }

        private fun domainTest(v: String): (String) -> Boolean {
            val d = v.lowercase().removeSuffix(".")
            require("://" !in d && '/' !in d) { "domain must be a host name, without scheme or path" }
            val wildcard = d.startsWith("*.")
            val base = d.removePrefix("*.")
            require(base.isNotEmpty() && '*' !in base && '.' in base) { "invalid domain" }
            return { url ->
                UrlMatcher.hostOf(url)?.let { host ->
                    host == base || (wildcard && host.endsWith(".$base"))
                } == true
            }
        }
    }
}
