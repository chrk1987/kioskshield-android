package com.android.kiosk.presentation.kiosk

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented tests for screensaver SharedPreferences fields.
 * Covers TC-01, TC-02, TC-05, TC-08, TC-10 from the manual test plan.
 */
@RunWith(AndroidJUnit4::class)
class ScreensaverPrefsTest {

    private lateinit var prefs: KioskSettingsPrefs

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("kiosk_settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
        prefs = KioskSettingsPrefs(ctx)
    }

    // TC-01 — screensaverEnabled defaults to false
    @Test fun screensaverEnabled_defaultsFalse() {
        assertFalse(prefs.screensaverEnabled)
    }

    // TC-01 — enabling persists
    @Test fun screensaverEnabled_setTrue_readsBack() {
        prefs.screensaverEnabled = true
        assertTrue(prefs.screensaverEnabled)
    }

    // TC-02 — idle timeout defaults to 5 minutes
    @Test fun screensaverTimeoutMins_defaultsFive() {
        assertEquals(5, prefs.screensaverTimeoutMins)
    }

    // TC-02 — timeout change persists
    @Test fun screensaverTimeoutMins_change_persists() {
        prefs.screensaverTimeoutMins = 10
        assertEquals(10, prefs.screensaverTimeoutMins)
    }

    // TC-02 — all valid timeout values persist correctly
    @Test fun screensaverTimeoutMins_allValidValues() {
        for (v in listOf(1, 2, 5, 10, 30)) {
            prefs.screensaverTimeoutMins = v
            assertEquals(v, prefs.screensaverTimeoutMins)
        }
    }

    // TC-05 — style defaults to 0 (Clock only)
    @Test fun screensaverStyle_defaultsZero() {
        assertEquals(0, prefs.screensaverStyle)
    }

    // TC-05 — style 1 (Clock + Message) persists
    @Test fun screensaverStyle_clockPlusMessage_persists() {
        prefs.screensaverStyle = 1
        assertEquals(1, prefs.screensaverStyle)
    }

    // TC-05 — style 2 (Ambient Glow) persists
    @Test fun screensaverStyle_ambientGlow_persists() {
        prefs.screensaverStyle = 2
        assertEquals(2, prefs.screensaverStyle)
    }

    // TC-05 — message defaults to empty
    @Test fun screensaverMessage_defaultsEmpty() {
        assertEquals("", prefs.screensaverMessage)
    }

    // TC-05 — custom message persists
    @Test fun screensaverMessage_customValue_persists() {
        prefs.screensaverMessage = "Welcome — Please tap to continue"
        assertEquals("Welcome — Please tap to continue", prefs.screensaverMessage)
    }

    // TC-08 — disabling after enabling clears the flag
    @Test fun screensaverEnabled_disableAfterEnable() {
        prefs.screensaverEnabled = true
        prefs.screensaverEnabled = false
        assertFalse(prefs.screensaverEnabled)
    }

    // TC-10 — all screensaver prefs survive a new KioskSettingsPrefs instance (force-stop simulation)
    @Test fun screensaverPrefs_persistAcrossInstances() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        prefs.screensaverEnabled    = true
        prefs.screensaverTimeoutMins = 30
        prefs.screensaverStyle       = 2
        prefs.screensaverMessage     = "Kiosk Mode Active"

        val fresh = KioskSettingsPrefs(ctx)
        assertTrue(fresh.screensaverEnabled)
        assertEquals(30,                   fresh.screensaverTimeoutMins)
        assertEquals(2,                    fresh.screensaverStyle)
        assertEquals("Kiosk Mode Active",  fresh.screensaverMessage)
    }
}
