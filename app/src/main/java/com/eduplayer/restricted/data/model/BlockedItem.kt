package com.android.kiosk.data.model

import com.google.gson.annotations.SerializedName

data class BlockedItem(
    @SerializedName("type")    val type: String,  // TYPE_VIDEO or TYPE_CHANNEL
    @SerializedName("value")   val value: String, // video ID or channel ID
    @SerializedName("label")   val label: String, // human-readable display name
    @SerializedName("addedAt") val addedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val TYPE_VIDEO   = "video"
        const val TYPE_CHANNEL = "channel"
    }
}
