package com.android.kiosk.data.model

data class Video(
    val id: String,
    val title: String,
    val description: String,
    val duration: String,
    val isBlockTest: Boolean = false,
    val category: String = VideoCategory.OTHER,
    val addedAt: Long = 0L,
    val isUserAdded: Boolean = false,
    val channelId: String = "",
    val channelTitle: String = ""
)

object VideoCategory {
    const val ALL         = "All"
    const val EDUCATION   = "Education"
    const val SPORTS      = "Sports"
    const val NEWS        = "News"
    const val RECOMMENDED = "Recommended"
    const val OTHER       = "Other"
    const val CHANNELS    = "Channels"

    val SELECTABLE = listOf(EDUCATION, SPORTS, NEWS, RECOMMENDED, OTHER)
    val ALL_FILTER = listOf(ALL, EDUCATION, SPORTS, NEWS, RECOMMENDED, CHANNELS)
}
