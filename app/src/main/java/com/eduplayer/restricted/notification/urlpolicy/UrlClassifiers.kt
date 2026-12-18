package com.android.kiosk.notification.urlpolicy

/** Recognises YouTube URLs and extracts the 11-character video id. Device-local, no network. */
object YouTubeUrls {

    private val HOSTS = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com",
        "youtube-nocookie.com", "www.youtube-nocookie.com", "youtu.be"
    )
    private val ID = "[A-Za-z0-9_-]{11}"
    private val PATTERNS = listOf(
        Regex("""[?&]v=($ID)(?:[&#]|$)"""),                            // watch?v=ID
        Regex("""^https?://[^/]*youtu\.be/($ID)(?:[/?#]|$)"""),         // youtu.be/ID
        Regex("""/(?:embed|shorts|live|v)/($ID)(?:[/?#]|$)""")          // /embed|shorts|live|v/ID
    )

    fun isYouTube(url: String): Boolean = UrlMatcher.hostOf(url) in HOSTS

    fun videoId(url: String): String? {
        if (!isYouTube(url)) return null
        val u = url.trim()
        for (p in PATTERNS) p.find(u)?.let { return it.groupValues[1] }
        return null
    }

    fun isShorts(url: String): Boolean = isYouTube(url) && "/shorts/" in url
}

/**
 * Built-in, device-local domain → category list for "global_filtering.social_media".
 * There is no remote categorisation service; unknown domains have no category.
 * A domain also covers its subdomains (m.facebook.com → facebook.com).
 */
object ContentCategories {

    const val SOCIAL_NETWORKING = "social_networking"
    const val PHOTO_SHARING = "photo_sharing"
    const val SHORT_VIDEO = "short_video"
    const val VIDEO_SHARING = "video_sharing"
    const val MESSAGING = "messaging"

    private val DOMAINS: Map<String, String> = buildMap {
        listOf("facebook.com", "fb.com", "fb.me", "twitter.com", "x.com", "t.co", "linkedin.com",
            "lnkd.in", "snapchat.com", "reddit.com", "threads.net", "tumblr.com")
            .forEach { put(it, SOCIAL_NETWORKING) }
        listOf("instagram.com", "instagr.am", "pinterest.com", "pin.it", "flickr.com", "imgur.com")
            .forEach { put(it, PHOTO_SHARING) }
        listOf("tiktok.com", "vm.tiktok.com", "likee.video", "triller.co")
            .forEach { put(it, SHORT_VIDEO) }
        listOf("youtube.com", "youtu.be", "youtube-nocookie.com", "vimeo.com", "dailymotion.com", "twitch.tv")
            .forEach { put(it, VIDEO_SHARING) }
        listOf("whatsapp.com", "wa.me", "t.me", "telegram.org", "telegram.me", "messenger.com",
            "m.me", "signal.org", "discord.com", "discord.gg")
            .forEach { put(it, MESSAGING) }
    }

    /** Category of [url], or null if its domain is not in the built-in list. */
    fun categoryOf(url: String): String? {
        if (YouTubeUrls.isShorts(url)) return SHORT_VIDEO   // YouTube Shorts are short-form video
        var host = UrlMatcher.hostOf(url) ?: return null
        while (true) {
            DOMAINS[host]?.let { return it }
            val dot = host.indexOf('.')
            if (dot < 0 || host.indexOf('.', dot + 1) < 0) return null   // stop at the registrable domain
            host = host.substring(dot + 1)
        }
    }
}

/**
 * "settings.detect_short_urls": recognises URL shorteners. Only shorteners whose destination is
 * derivable on-device are expanded; others are flagged, since resolving them needs a network
 * request, which this build does not make.
 */
object ShortUrls {

    private val SHORTENERS = setOf(
        "bit.ly", "t.co", "tinyurl.com", "goo.gl", "ow.ly", "buff.ly", "is.gd", "rebrand.ly",
        "cutt.ly", "shorturl.at", "rb.gy", "tiny.cc", "lnkd.in", "fb.me", "instagr.am", "youtu.be", "pin.it"
    )

    fun isShortUrl(url: String): Boolean = UrlMatcher.hostOf(url) in SHORTENERS

    /** On-device expansions of [url] (empty if it is not an expandable short URL). */
    fun expand(url: String): List<String> {
        val host = UrlMatcher.hostOf(url) ?: return emptyList()
        return when (host) {
            "youtu.be" -> listOfNotNull(YouTubeUrls.videoId(url)?.let { "https://www.youtube.com/watch?v=$it" })
            "fb.me" -> listOf("https://www.facebook.com/")      // host-level: path is not derivable
            "instagr.am" -> listOf("https://www.instagram.com/")
            else -> emptyList()
        }
    }

    /** True if [url] is a shortener whose destination cannot be determined on-device. */
    fun isUnresolvable(url: String): Boolean = isShortUrl(url) && expand(url).isEmpty()
}
