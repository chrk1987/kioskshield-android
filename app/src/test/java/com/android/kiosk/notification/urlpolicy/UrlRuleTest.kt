package com.android.kiosk.notification.urlpolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlRuleTest {

    private val thread = "https://support.google.com/android/thread/479830019?hl=en"

    private fun rule(type: String, value: String, enabled: Boolean = true, index: Int = 1): UrlRule =
        UrlRule.compile(index, type, UrlRuleType.parse(type)!!, value, "BLOCK", enabled).getOrThrow()

    private fun invalid(type: String, value: String) =
        UrlRule.compile(1, type, UrlRuleType.parse(type)!!, value, "BLOCK", true).isFailure

    // ── Policy JSON rule: URL_PATTERN https://support.google.com/android/thread/* ──

    @Test fun urlPattern_isWildcardAlias() = assertEquals(UrlRuleType.WILDCARD, UrlRuleType.parse("URL_PATTERN"))

    @Test fun urlPattern_matchesAndroidThreads_anyQuery() {
        val r = rule("URL_PATTERN", "https://support.google.com/android/thread/*")
        assertTrue(r.matches(thread))
        assertTrue(r.matches("https://support.google.com/android/thread/479830019"))
        assertTrue(r.matches("https://support.google.com/android/thread/123?hl=de&sjid=1"))
        assertTrue(r.matches("HTTPS://Support.Google.com/android/thread/123#reply"))
        // Real link URL captured on-device from Clock Help (title slug segment + extra params)
        assertTrue(r.matches("https://support.google.com/android/thread/479830019/" +
            "december-android-drop-share-moments-with-tap-to-share-video-maker-and-more" +
            "?hl=en-US&dark=1&sjid=985566167704213435-AP"))
    }

    @Test fun urlPattern_doesNotMatchOtherPages() {
        val r = rule("URL_PATTERN", "https://support.google.com/android/thread/*")
        assertFalse(r.matches("https://support.google.com/android/answer/123"))
        assertFalse(r.matches("https://support.google.com/android/threadx/123"))
        assertFalse(r.matches("https://support.google.com/clock/thread/123"))
        assertFalse(r.matches("https://support.google.com.evil.com/android/thread/123"))
        assertFalse(r.matches("http://support.google.com/android/thread/123"))
    }

    // ── Other types ──

    @Test fun exact() {
        val r = rule("EXACT", thread)
        assertTrue(r.matches("https://support.google.com:443/android/thread/479830019?hl=en#x"))
        assertFalse(r.matches("https://support.google.com/android/thread/479830019?hl=de"))
    }

    @Test fun ignoreQuery() {
        val r = rule("IGNORE_QUERY", "https://support.google.com/android/thread/479830019")
        assertTrue(r.matches(thread))
        assertTrue(r.matches("https://support.google.com/android/thread/479830019"))
        assertFalse(r.matches("https://support.google.com/android/thread/479830018?hl=en"))
    }

    @Test fun prefix_respectsBoundary() {
        val r = rule("PREFIX", "https://support.google.com/android/thread/")
        assertTrue(r.matches(thread))
        assertFalse(r.matches("https://support.google.com/android/answer/1"))
        val noSlash = rule("PREFIX", "https://support.google.com/android/thread")
        assertTrue(noSlash.matches(thread))
        assertFalse(noSlash.matches("https://support.google.com/android/threadx/1"))
    }

    @Test fun wildcard_singleAndMultiSegment() {
        val any = rule("WILDCARD", "https://support.google.com/*/thread/*")
        assertTrue(any.matches(thread))
        assertTrue(any.matches("https://support.google.com/clock/thread/9"))
        assertFalse(any.matches("https://support.google.com/android/answer/9"))
        val mid = rule("WILDCARD", "https://support.google.com/*/thread")
        assertFalse(mid.matches("https://support.google.com/a/b/thread"))   // mid-pattern * = one segment
        val deep = rule("WILDCARD", "https://support.google.com/**/reply")
        assertTrue(deep.matches("https://support.google.com/android/thread/1/reply"))
        val withQuery = rule("WILDCARD", "https://support.google.com/android/thread/*?hl=en")
        assertTrue(withQuery.matches(thread))
        assertFalse(withQuery.matches("https://support.google.com/android/thread/1?hl=de"))
        val host = rule("WILDCARD", "https://*.google.com/**")
        assertTrue(host.matches(thread))
    }

    @Test fun domain() {
        val exactHost = rule("DOMAIN", "support.google.com")
        assertTrue(exactHost.matches(thread))
        assertFalse(exactHost.matches("https://www.google.com/"))
        val sub = rule("DOMAIN", "*.google.com")
        assertTrue(sub.matches(thread))
        assertTrue(sub.matches("https://google.com/"))
        assertFalse(sub.matches("https://notgoogle.com/"))
        assertFalse(sub.matches("https://google.com.evil.net/"))
    }

    @Test fun regex_fullMatch() {
        val r = rule("REGEX", """^https://support\.google\.com/[a-z]+/thread/\d+(\?.*)?$""")
        assertTrue(r.matches(thread))
        assertFalse(r.matches("https://support.google.com/android/answer/1"))
        val partial = rule("REGEX", "thread")
        assertFalse(partial.matches(thread))   // must match the whole URL
    }

    @Test fun titles() {
        val t = "December Android Drop: Share moments with tap to share, video maker, and more"
        assertTrue(rule("TITLE", t).matches("  $t "))
        assertFalse(rule("TITLE", t).matches(t.lowercase()))
        assertTrue(rule("TITLE_CONTAINS", "android drop").matches(t))
        assertFalse(rule("TITLE_CONTAINS", "android drop").matches("Help"))
    }

    @Test fun invalidValues_areRejected() {
        assertTrue(invalid("EXACT", "support.google.com/x"))
        assertTrue(invalid("PREFIX", "ftp://x.com/"))
        assertTrue(invalid("WILDCARD", "support.google.com/*"))
        assertTrue(invalid("DOMAIN", "https://support.google.com"))
        assertTrue(invalid("DOMAIN", "*"))
        assertTrue(invalid("REGEX", "(unclosed"))
        assertTrue(invalid("REGEX", "a".repeat(UrlRule.MAX_REGEX_LENGTH + 1)))
        assertTrue(invalid("TITLE_CONTAINS", "ab"))
        assertTrue(invalid("TITLE", "  "))
        assertNull(UrlRuleType.parse("ALLOW_LIST"))
    }

    @Test fun ruleId_usedInDescription() {
        val r = UrlRule.compile(1, "URL_PATTERN", UrlRuleType.WILDCARD,
            "https://support.google.com/android/thread/*", "BLOCK", true, ruleId = "CLOCK001").getOrThrow()
        assertEquals("CLOCK001 URL_PATTERN \"https://support.google.com/android/thread/*\"", r.describe())
    }

    @Test fun caseInsensitiveOption_matchesPathCase() {
        val ci = MatchOptions(caseInsensitive = true)
        val r = UrlRule.compile(1, "PREFIX", UrlRuleType.PREFIX,
            "https://support.google.com/android/thread/", "BLOCK", true, options = ci).getOrThrow()
        assertTrue(r.matches("https://support.google.com/Android/Thread/1"))
        assertFalse(rule("PREFIX", "https://support.google.com/android/thread/").matches("https://support.google.com/Android/Thread/1"))
    }
}
