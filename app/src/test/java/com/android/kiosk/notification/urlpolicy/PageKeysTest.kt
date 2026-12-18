package com.android.kiosk.notification.urlpolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageKeysTest {

    // Captured on-device from Clock → Help & feedback → Android Community
    private val linkUrl = "https://support.google.com/android/thread/479830019/" +
        "december-android-drop-share-moments-with-tap-to-share-video-maker-and-more" +
        "?hl=en-US&dark=1&sjid=985566167704213435-AP"
    private val pageTitle = "December Android Drop: Share moments with tap to share, video maker, and more"

    @Test fun titleKey_equalsUrlSlug() = assertEquals(PageKeys.ofUrl(linkUrl), PageKeys.ofText(pageTitle))

    @Test fun titleKey_equalsLabelKey() =
        assertEquals(PageKeys.ofText("  $pageTitle "), PageKeys.ofText(pageTitle))

    @Test fun noSlug_orShortText_givesNoKey() {
        assertNull(PageKeys.ofUrl("https://support.google.com/android/thread/479830019?hl=en"))
        assertNull(PageKeys.ofUrl("https://support.google.com/android/answer/3094742"))
        assertNull(PageKeys.ofText("Help"))
        assertNull(PageKeys.ofText("  ...  "))
    }
}
