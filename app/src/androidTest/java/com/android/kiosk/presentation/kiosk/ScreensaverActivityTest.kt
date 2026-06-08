package com.android.kiosk.presentation.kiosk

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.kiosk.R
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented UI tests for ScreensaverActivity.
 * Covers TC-01, TC-04, TC-05, TC-06 from the manual test plan.
 */
@RunWith(AndroidJUnit4::class)
class ScreensaverActivityTest {

    private lateinit var prefs: KioskSettingsPrefs
    private var scenario: ActivityScenario<ScreensaverActivity>? = null

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("kiosk_settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
        prefs = KioskSettingsPrefs(ctx)
        prefs.screensaverEnabled = true
        prefs.screensaverStyle   = 0
    }

    @After
    fun tearDown() {
        scenario?.close()
    }

    private fun launch(): ActivityScenario<ScreensaverActivity> {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(ctx, ScreensaverActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return ActivityScenario.launch<ScreensaverActivity>(intent).also { scenario = it }
    }

    // TC-01 — screensaver activity launches and clock is visible
    @Test fun tc01_clockIsVisible() {
        launch()
        onView(withId(R.id.tv_ss_clock)).check(matches(isDisplayed()))
    }

    // TC-01 — wake hint is present in the layout
    @Test fun tc01_wakeHintIsPresent() {
        launch()
        onView(withId(R.id.tv_ss_hint))
            .check(matches(withText("Tap anywhere to wake")))
    }

    // TC-04 — date view is visible
    @Test fun tc04_dateViewIsDisplayed() {
        launch()
        onView(withId(R.id.tv_ss_date)).check(matches(isDisplayed()))
    }

    // TC-04 — device name shows Build.MODEL when prefs are empty
    @Test fun tc04_deviceName_defaultsToBuildModel() {
        prefs.deviceName = ""
        launch()
        onView(withId(R.id.tv_ss_device))
            .check(matches(withText(android.os.Build.MODEL)))
    }

    // TC-04 — device name shows custom pref value
    @Test fun tc04_deviceName_showsCustomPrefValue() {
        prefs.deviceName = "Library Kiosk 01"
        launch()
        onView(withId(R.id.tv_ss_device))
            .check(matches(withText("Library Kiosk 01")))
    }

    // TC-05 — style 0 (Clock only): message view is GONE
    @Test fun tc05_styleClockOnly_messageGone() {
        prefs.screensaverStyle = 0
        launch()
        onView(withId(R.id.tv_ss_message))
            .check(matches(withEffectiveVisibility(Visibility.GONE)))
    }

    // TC-05 — style 1 with non-empty message: message view is visible and shows correct text
    @Test fun tc05_styleClockPlusMessage_messageVisible() {
        prefs.screensaverStyle   = 1
        prefs.screensaverMessage = "Welcome — Tap to continue"
        launch()
        onView(withId(R.id.tv_ss_message))
            .check(matches(isDisplayed()))
            .check(matches(withText("Welcome — Tap to continue")))
    }

    // TC-05 — style 1 with blank message: message view stays GONE
    @Test fun tc05_styleClockPlusMessage_emptyMessage_staysGone() {
        prefs.screensaverStyle   = 1
        prefs.screensaverMessage = ""
        launch()
        onView(withId(R.id.tv_ss_message))
            .check(matches(withEffectiveVisibility(Visibility.GONE)))
    }

    // TC-05 — style 2 (Ambient Glow): message view is GONE (style 2 has no message)
    @Test fun tc05_styleAmbientGlow_messageGone() {
        prefs.screensaverStyle = 2
        launch()
        onView(withId(R.id.tv_ss_message))
            .check(matches(withEffectiveVisibility(Visibility.GONE)))
    }

    // TC-06 — tapping the root view dismisses the screensaver
    @Test fun tc06_tapRoot_dismissesActivity() {
        val s = launch()
        onView(withId(R.id.ss_root)).perform(click())
        s.onActivity { activity ->
            assert(activity.isFinishing || activity.isDestroyed) {
                "Expected activity to be finishing after tap but isFinishing=${activity.isFinishing}"
            }
        }
    }
}
