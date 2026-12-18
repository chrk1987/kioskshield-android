package com.android.kiosk.notification.urlpolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mirrors the bundled policy (assets/in_app_url_policy.json). */
class InAppUrlPolicyTest {

    private val opts = MatchOptions(caseInsensitive = true)

    private fun rule(id: String, type: String, value: String, enabled: Boolean = true, i: Int = 1) =
        UrlRule.compile(i, type, UrlRuleType.parse(type)!!, value, "BLOCK", enabled, id, opts).getOrThrow()

    private val clock = AppPolicy("Google Clock", "com.google.android.deskclock", true, true, Decision.ALLOW,
        listOf(rule("CLOCK001", "URL_PATTERN", "https://support.google.com/android/thread/*"),
            rule("CLOCK008", "TITLE", "December Android Drop: Share moments with tap to share, video maker, and more", i = 8)),
        youtube = null)

    private val gmail = AppPolicy("Gmail", "com.google.android.gm", true, true, Decision.ALLOW,
        listOf(rule("GMAIL001", "DOMAIN", "facebook.com"), rule("GMAIL002", "DOMAIN", "instagram.com", i = 2)),
        YouTubeFilter(true, Decision.BLOCK, setOf("aaaaaaaaaa1", "aaaaaaaaaa2"), setOf("bbbbbbbbbb3")))

    private fun policy(enabled: Boolean = true, social: Boolean = true, apps: List<AppPolicy> = listOf(clock, gmail)) =
        InAppUrlPolicy("p", "1.0", enabled, apps, social,
            mapOf("social_networking" to Decision.BLOCK, "photo_sharing" to Decision.BLOCK,
                "short_video" to Decision.BLOCK, "video_sharing" to Decision.ALLOW, "messaging" to Decision.ALLOW),
            accessibilityDetection = true, externalBrowserRedirectRequested = false, networkFilteringRequested = true,
            showBlockNotification = true, settings = PolicySettings(caseInsensitive = true, eventDebounceMs = 500),
            rejected = emptyList())

    @Test fun appLookup_onlyConfiguredEnabledApps() {
        val p = policy()
        assertEquals("Gmail", p.appFor("com.google.android.gm")?.appName)
        assertNull(p.appFor("com.android.chrome"))
        assertNull(policy(enabled = false).appFor("com.google.android.gm"))
    }

    @Test fun clock_rulesAreScopedToClock() {
        val p = policy()
        val thread = "https://support.google.com/android/thread/479830019/december-android-drop?hl=en-US"
        assertTrue(p.evaluate(clock, thread).isBlock)
        assertEquals("CLOCK001 URL_PATTERN \"https://support.google.com/android/thread/*\"", p.evaluate(clock, thread).reason)
        assertFalse(p.evaluate(gmail, thread).isBlock)   // Gmail has no thread rule
    }

    @Test fun gmail_domainRules() {
        val p = policy()
        assertEquals("GMAIL001 DOMAIN \"facebook.com\"", p.evaluate(gmail, "https://facebook.com/x").reason)
        assertTrue(p.evaluate(gmail, "https://instagram.com/p/1").isBlock)
        assertFalse(p.evaluate(gmail, "https://example.com/").isBlock)
    }

    @Test fun socialCategories_blockSubdomainsAndShorts_allowMessaging() {
        val p = policy()
        val sub = p.evaluate(gmail, "https://m.facebook.com/someone")   // GMAIL001 is exact host → category catches it
        assertTrue(sub.isBlock)
        assertEquals("global_filtering.social_media category=social_networking", sub.reason)
        assertTrue(p.evaluate(gmail, "https://www.tiktok.com/@a").isBlock)
        assertTrue(p.evaluate(clock, "https://x.com/a").isBlock)              // global: every configured app
        assertFalse(p.evaluate(gmail, "https://wa.me/123").isBlock)            // messaging ALLOW
        assertFalse(policy(social = false).evaluate(clock, "https://x.com/a").isBlock)
    }

    @Test fun youtube_allowlistBlocklistDefault() {
        val p = policy()
        assertFalse(p.evaluate(gmail, "https://www.youtube.com/watch?v=aaaaaaaaaa1").isBlock)
        assertTrue(p.evaluate(gmail, "https://www.youtube.com/watch?v=bbbbbbbbbb3").isBlock)
        assertEquals("youtube_filtering default_action=BLOCK (VIDEO_ID=ccccccccccc)",
            p.evaluate(gmail, "https://youtu.be/ccccccccccc").reason)
        assertTrue(p.evaluate(gmail, "https://www.youtube.com/").isBlock)      // default BLOCK, no video id
        // Allowlisted video is allowed even though it is a YouTube URL; Clock has no YouTube filter.
        assertFalse(p.evaluate(clock, "https://www.youtube.com/watch?v=zzzzzzzzzzz").isBlock)
    }

    @Test fun youtubeShorts_areShortVideo_evenWhenAllowlisted() {
        // Allowlist decides first for YouTube; Shorts of a non-listed id hit the default (BLOCK).
        assertTrue(policy().evaluate(gmail, "https://www.youtube.com/shorts/ccccccccccc").isBlock)
        assertEquals("short_video", ContentCategories.categoryOf("https://youtube.com/shorts/ccccccccccc"))
    }

    @Test fun shortUrls_expandedOnDevice() {
        val p = policy()
        val v = p.evaluate(gmail, "https://fb.me/abc")
        assertTrue(v.isBlock)
        assertTrue(ShortUrls.isUnresolvable("https://bit.ly/xyz"))
        assertFalse(ShortUrls.isUnresolvable("https://youtu.be/aaaaaaaaaa1"))
        assertFalse(p.evaluate(gmail, "https://youtu.be/aaaaaaaaaa1").isBlock)   // allowlisted id via youtu.be
    }

    @Test fun externalAppLaunch_blockUnlessAllowed() {
        val e = ExternalLaunchPolicy(Decision.BLOCK, setOf("com.google.android.apps.docs", "com.google.android.dialer"))
        assertTrue(e.isBlocked("com.android.chrome"))
        assertTrue(e.isBlocked("com.google.android.youtube"))
        assertFalse(e.isBlocked("com.google.android.dialer"))
        assertFalse(ExternalLaunchPolicy(Decision.ALLOW, emptySet()).isBlocked("com.android.chrome"))
    }

    @Test fun summary_reportsUnsupportedNetworkFiltering() =
        assertTrue(policy().summary().contains("network_filtering=true is NOT SUPPORTED"))
}
