package com.android.kiosk.data.model

import com.google.gson.annotations.SerializedName

data class VideoChannel(
    @SerializedName("channelId")    val channelId: String,
    @SerializedName("channelTitle") val channelTitle: String,
    @SerializedName("addedAt")      val addedAt: Long = 0L
)
