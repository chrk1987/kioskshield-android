package com.android.kiosk.presentation.kiosk

import android.graphics.Color
import android.graphics.drawable.GradientDrawable

object KioskThemes {

    enum class Category { PLAIN, GRADIENT, SPLIT }

    data class Theme(
        val id: Int,
        val name: String,
        val category: Category,
        val color1: Int,
        val color2: Int,
        val orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM
    ) {
        // Header uses color1 darkened (plain) or raw color1 (gradient/split)
        val headerColor: Int get() = when (category) {
            Category.PLAIN -> shade(color1, 0.72f)
            else           -> color1
        }
        // Chip strip is always darkened color1
        val chipBarColor: Int get() = shade(color1, 0.65f)
        // Footer uses darkened color1 (plain) or raw color2 (gradient/split)
        val footerColor: Int get() = when (category) {
            Category.PLAIN -> shade(color1, 0.72f)
            else           -> color2
        }
        val sectionBgColor: Int get() = shade(color1, 0.80f)

        // Text colors — each zone computes from its own background luminance
        val headerTextColor: Int   get() = solid(headerColor)
        val headerSubtleColor: Int get() = subtle(headerColor)
        val bodyTextColor: Int get() {
            val r = (Color.red(color1) + Color.red(color2)) / 2
            val g = (Color.green(color1) + Color.green(color2)) / 2
            val b = (Color.blue(color1) + Color.blue(color2)) / 2
            return solid(Color.rgb(r, g, b))
        }
        val footerSubtleColor: Int  get() = subtle(footerColor)
        val sectionTextColor: Int   get() = subtle(sectionBgColor)

        private fun lum(c: Int) =
            (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255

        private fun solid(c: Int) =
            if (lum(c) < 0.5) Color.WHITE else Color.parseColor("#1A1A2E")

        private fun subtle(c: Int) =
            if (lum(c) < 0.5) 0xAAFFFFFF.toInt() else 0xBB1A1A2E.toInt()

        private fun shade(c: Int, f: Float) = Color.rgb(
            (Color.red(c)   * f).toInt().coerceIn(0, 255),
            (Color.green(c) * f).toInt().coerceIn(0, 255),
            (Color.blue(c)  * f).toInt().coerceIn(0, 255)
        )
    }

    private fun c(s: String) = Color.parseColor(s)
    private val LR = GradientDrawable.Orientation.LEFT_RIGHT

    val all: List<Theme> = listOf(
        // ── PLAIN ────────────────────────────────────────
        Theme(0,  "Default",     Category.PLAIN,    c("#1A1A2E"), c("#1A1A2E")),
        Theme(1,  "Midnight",    Category.PLAIN,    c("#000000"), c("#000000")),
        Theme(2,  "Navy",        Category.PLAIN,    c("#0D1B2A"), c("#0D1B2A")),
        Theme(3,  "Ocean",       Category.PLAIN,    c("#003153"), c("#003153")),
        Theme(4,  "Forest",      Category.PLAIN,    c("#0B3D0B"), c("#0B3D0B")),
        Theme(5,  "Plum",        Category.PLAIN,    c("#1A0A2E"), c("#1A0A2E")),
        Theme(6,  "Slate",       Category.PLAIN,    c("#1E2030"), c("#1E2030")),
        Theme(7,  "Charcoal",    Category.PLAIN,    c("#2C2C2C"), c("#2C2C2C")),
        Theme(8,  "Warm",        Category.PLAIN,    c("#1C1007"), c("#1C1007")),
        Theme(9,  "Cloud",       Category.PLAIN,    c("#F0F4F8"), c("#F0F4F8")),
        Theme(22, "Maroon",      Category.PLAIN,    c("#3D0000"), c("#3D0000")),
        Theme(23, "Dark Teal",   Category.PLAIN,    c("#003D33"), c("#003D33")),
        Theme(24, "Deep Indigo", Category.PLAIN,    c("#1A237E"), c("#1A237E")),
        Theme(25, "Coffee",      Category.PLAIN,    c("#1E0F05"), c("#1E0F05")),
        Theme(26, "Olive Night", Category.PLAIN,    c("#1A1F00"), c("#1A1F00")),
        Theme(27, "Mist",        Category.PLAIN,    c("#E8EFF5"), c("#E8EFF5")),
        Theme(28, "Warm Paper",  Category.PLAIN,    c("#F5EFE0"), c("#F5EFE0")),
        Theme(29, "Deep Rose",   Category.PLAIN,    c("#2D0A18"), c("#2D0A18")),
        Theme(30, "Steel Dark",  Category.PLAIN,    c("#1A2433"), c("#1A2433")),
        Theme(31, "Ash",         Category.PLAIN,    c("#202020"), c("#202020")),

        // ── GRADIENT (top → bottom) ───────────────────────
        Theme(10, "Sunset",      Category.GRADIENT, c("#FF416C"), c("#FF4B2B")),
        Theme(11, "Ocean Breeze",Category.GRADIENT, c("#2193B0"), c("#6DD5ED")),
        Theme(12, "Aurora",      Category.GRADIENT, c("#1A2980"), c("#26D0CE")),
        Theme(13, "Forest Dew",  Category.GRADIENT, c("#134E5E"), c("#71B280")),
        Theme(14, "Night Sky",   Category.GRADIENT, c("#0F0C29"), c("#302B63")),
        Theme(15, "Golden",      Category.GRADIENT, c("#7B4400"), c("#C97B00")),
        Theme(16, "Purple Wave", Category.GRADIENT, c("#4A1B7A"), c("#9B3C9B")),
        Theme(17, "Steel Blue",  Category.GRADIENT, c("#141E30"), c("#243B55")),
        Theme(32, "Amethyst",    Category.GRADIENT, c("#4A1B7A"), c("#AD1457")),
        Theme(33, "Deep Ocean",  Category.GRADIENT, c("#0D47A1"), c("#00BCD4")),
        Theme(34, "Tropical",    Category.GRADIENT, c("#004D40"), c("#F57F17")),
        Theme(35, "Lavender",    Category.GRADIENT, c("#4527A0"), c("#7B1FA2")),
        Theme(36, "Crimson Dawn",Category.GRADIENT, c("#7B0000"), c("#E53935")),
        Theme(37, "Mint Deep",   Category.GRADIENT, c("#003028"), c("#00695C")),
        Theme(38, "Sapphire",    Category.GRADIENT, c("#0A1628"), c("#1565C0")),
        Theme(39, "Ember",       Category.GRADIENT, c("#1A0700"), c("#BF360C")),

        // ── SPLIT (left → right dual-tone) ────────────────
        Theme(18, "Navy Teal",   Category.SPLIT, c("#0D1B2A"), c("#0D4C57"), LR),
        Theme(19, "Ink Storm",   Category.SPLIT, c("#1A1A2E"), c("#2C3E50"), LR),
        Theme(20, "Green Forest",Category.SPLIT, c("#0B3D0B"), c("#1A5C3A"), LR),
        Theme(21, "Ember Night", Category.SPLIT, c("#1C0A00"), c("#3D1A00"), LR),
        Theme(40, "Cosmic",      Category.SPLIT, c("#0D0047"), c("#004D40"), LR),
        Theme(41, "Rust Iron",   Category.SPLIT, c("#1A0500"), c("#1C2B3A"), LR),
        Theme(42, "Royal Violet",Category.SPLIT, c("#0B1652"), c("#3B0068"), LR),
        Theme(43, "Dusk Storm",  Category.SPLIT, c("#1C1F2A"), c("#2D1B3D"), LR),
        Theme(44, "Forest Mist", Category.SPLIT, c("#001A0A"), c("#003D40"), LR),
        Theme(45, "Copper Night",Category.SPLIT, c("#1A1000"), c("#0D2137"), LR)
    )

    fun getById(id: Int): Theme = all.getOrElse(id) { all[0] }
}
