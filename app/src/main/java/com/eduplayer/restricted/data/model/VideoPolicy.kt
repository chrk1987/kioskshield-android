package com.android.kiosk.data.model

import com.google.gson.annotations.SerializedName

data class PolicyVideo(
    @SerializedName("id")          val id: String,
    @SerializedName("title")       val title: String,
    @SerializedName("description") val description: String = "",
    @SerializedName("duration")    val duration: String = "",
    @SerializedName("category")    val category: String = VideoCategory.OTHER,
    @SerializedName("addedAt")     val addedAt: Long = 0L
)

data class VideoPolicy(
    @SerializedName("version")       val version: Int = 1,
    @SerializedName("allowedVideos") val allowedVideos: List<PolicyVideo> = emptyList(),
    @SerializedName("updatedAt")     val updatedAt: Long = System.currentTimeMillis()
) {
    fun toVideoList(): List<Video> = allowedVideos.map {
        Video(
            id          = it.id,
            title       = it.title,
            description = it.description,
            duration    = it.duration,
            category    = it.category
        )
    }
}
