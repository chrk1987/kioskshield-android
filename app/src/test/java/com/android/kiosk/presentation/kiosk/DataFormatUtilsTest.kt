package com.android.kiosk.presentation.kiosk

import org.junit.Assert.assertEquals
import org.junit.Test

class DataFormatUtilsTest {

    // ── Bytes boundary ─────────────────────────────────────

    @Test fun bytes_zero()          = assertEquals("0B",    fmtBytes(0L))
    @Test fun bytes_one()           = assertEquals("1B",    fmtBytes(1L))
    @Test fun bytes_below_1k()      = assertEquals("1023B", fmtBytes(1_023L))

    // ── Kilobytes boundary ─────────────────────────────────

    @Test fun kilobytes_exactly_1k() = assertEquals("1K",   fmtBytes(1_024L))
    @Test fun kilobytes_512k()       = assertEquals("512K",  fmtBytes(512L * 1_024))
    @Test fun kilobytes_just_below_1m() = assertEquals("1023K", fmtBytes(1_023L * 1_024))

    // ── Megabytes boundary ─────────────────────────────────

    @Test fun megabytes_exactly_1m() = assertEquals("1.0M", fmtBytes(1_024L * 1_024))

    // 8.4 * 1024 * 1024 = 8,808,038.4 → floor = 8,808,038
    @Test fun megabytes_8_4m() = assertEquals("8.4M", fmtBytes(8_808_038L))

    // just below 1 GB
    @Test fun megabytes_1023m() = assertEquals("1023.0M", fmtBytes(1_023L * 1_024 * 1_024))

    // ── Gigabytes boundary ─────────────────────────────────

    @Test fun gigabytes_exactly_1g() = assertEquals("1.0G", fmtBytes(1_024L * 1_024 * 1_024))
    @Test fun gigabytes_2_5g()       = assertEquals("2.5G", fmtBytes(2_684_354_560L))   // 2.5 * 1024^3
    @Test fun gigabytes_10g()        = assertEquals("10.0G", fmtBytes(10L * 1_024 * 1_024 * 1_024))
}
