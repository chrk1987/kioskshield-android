package com.android.kiosk.notification.urlpolicy

/**
 * Keys used to recognise, by its title, a page whose URL was seen earlier as a link.
 *
 * Google Help thread links look like
 *   https://support.google.com/android/thread/479830019/december-android-drop-share-moments-…?hl=en-US
 * i.e. the last path segment is a slug of the page title, and the link's label is the title.
 */
object PageKeys {

    /** Keys shorter than this are too generic ("Help", "More") to identify a page. */
    const val MIN_KEY_LENGTH = 8

    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")

    /** "December Android Drop: Share…" → "december-android-drop-share…"; null if too short. */
    fun ofText(text: String): String? =
        text.lowercase().replace(NON_ALNUM, "-").trim('-').takeIf { it.length >= MIN_KEY_LENGTH }

    /** Title slug in the URL's last path segment, or null (e.g. a numeric id only). */
    fun ofUrl(url: String): String? {
        val path = UrlMatcher.normalize(url)
            ?.substringAfter("://")?.substringAfter('/', "")?.substringBefore('?') ?: return null
        val last = path.trimEnd('/').substringAfterLast('/').lowercase()
        return last.takeIf { it.length >= MIN_KEY_LENGTH && '-' in it && it.any(Char::isLetter) }
    }
}
