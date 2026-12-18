package com.android.kiosk.notification.urlpolicy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlMatcherTest {

    private val rule = "https://support.google.com/android/thread/479830019?hl=en"

    @Test fun identicalUrl_matches() = assertTrue(UrlMatcher.isExactMatch(rule, rule))

    @Test fun hostCaseWhitespaceFragmentAndDefaultPort_match() {
        assertTrue(UrlMatcher.isExactMatch("  HTTPS://Support.Google.com/android/thread/479830019?hl=en ", rule))
        assertTrue(UrlMatcher.isExactMatch("https://support.google.com/android/thread/479830019?hl=en#top", rule))
        assertTrue(UrlMatcher.isExactMatch("https://support.google.com:443/android/thread/479830019?hl=en", rule))
    }

    @Test fun differentThreadQueryPathOrScheme_doNotMatch() {
        assertFalse(UrlMatcher.isExactMatch("https://support.google.com/android/thread/479830018?hl=en", rule))
        assertFalse(UrlMatcher.isExactMatch("https://support.google.com/android/thread/479830019?hl=de", rule))
        assertFalse(UrlMatcher.isExactMatch("https://support.google.com/android/thread/479830019", rule))
        assertFalse(UrlMatcher.isExactMatch("https://support.google.com/android/thread/479830019?hl=en&x=1", rule))
        assertFalse(UrlMatcher.isExactMatch("https://support.google.com/android/thread/479830019/?hl=en", rule))
        assertFalse(UrlMatcher.isExactMatch("http://support.google.com/android/thread/479830019?hl=en", rule))
        assertFalse(UrlMatcher.isExactMatch("https://support.google.com/android/thread/479830019?hl=en.evil.com", rule))
    }

    @Test fun invalidOrNonHttp_doNotMatch() {
        assertFalse(UrlMatcher.isExactMatch(null, rule))
        assertFalse(UrlMatcher.isExactMatch("", rule))
        assertFalse(UrlMatcher.isExactMatch("support.google.com/android/thread/479830019?hl=en", rule))
        assertFalse(UrlMatcher.isExactMatch("javascript:alert(1)", rule))
    }
}
