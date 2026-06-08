package com.android.kiosk.presentation.kiosk

fun fmtBytes(bytes: Long): String = when {
    bytes < 1_024L                    -> "${bytes}B"
    bytes < 1_024L * 1_024            -> "${bytes / 1_024}K"
    bytes < 1_024L * 1_024 * 1_024    -> "${"%.1f".format(bytes / (1_024.0 * 1_024))}M"
    else                              -> "${"%.1f".format(bytes / (1_024.0 * 1_024 * 1_024))}G"
}
