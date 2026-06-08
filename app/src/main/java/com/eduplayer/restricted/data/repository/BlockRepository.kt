package com.android.kiosk.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.android.kiosk.data.model.BlockedItem
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class BlockRepository(context: Context) {

    companion object {
        private const val TAG              = "BlockRepository"
        private const val PREFS_NAME       = "edu_block_list"
        private const val KEY_BLOCKS       = "blocked_items"
        private const val KEY_PIN          = "admin_pin"
        private const val KEY_RECOVERY_PIN = "recovery_pin"
        private const val DEFAULT_PIN      = "1234"
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    // -------------------------------------------------------------------------
    // Block list

    suspend fun getBlockedItems(): List<BlockedItem> = withContext(Dispatchers.IO) {
        val json = prefs.getString(KEY_BLOCKS, null) ?: return@withContext emptyList()
        try { gson.fromJson(json, Array<BlockedItem>::class.java).toList() }
        catch (e: Exception) { Log.e(TAG, "parse error", e); emptyList() }
    }

    suspend fun addBlockedItem(item: BlockedItem): Boolean = withContext(Dispatchers.IO) {
        val current = getBlockedItems().toMutableList()
        if (current.any { it.type == item.type && it.value == item.value }) return@withContext false
        current.add(item)
        prefs.edit().putString(KEY_BLOCKS, gson.toJson(current)).commit()
        Log.i(TAG, "Blocked ${item.type}: ${item.value}")
        true
    }

    suspend fun removeBlockedItem(item: BlockedItem) = withContext(Dispatchers.IO) {
        val current = getBlockedItems().toMutableList()
        current.removeAll { it.type == item.type && it.value == item.value }
        prefs.edit().putString(KEY_BLOCKS, gson.toJson(current)).commit()
        Log.i(TAG, "Unblocked ${item.type}: ${item.value}")
    }

    /** Returns true if a given video ID is on the block list. */
    suspend fun isVideoBlocked(videoId: String): Boolean = withContext(Dispatchers.IO) {
        getBlockedItems().any { it.type == BlockedItem.TYPE_VIDEO && it.value == videoId }
    }

    /** Returns true if a given channel ID is on the block list. */
    suspend fun isChannelBlocked(channelId: String): Boolean = withContext(Dispatchers.IO) {
        getBlockedItems().any { it.type == BlockedItem.TYPE_CHANNEL && it.value == channelId }
    }

    // -------------------------------------------------------------------------
    // Admin PIN

    fun getPin(): String = prefs.getString(KEY_PIN, DEFAULT_PIN) ?: DEFAULT_PIN

    fun setPin(newPin: String) {
        prefs.edit().putString(KEY_PIN, newPin).apply()
    }

    fun checkPin(attempt: String): Boolean = attempt == getPin()

    fun getRecoveryPin(): String = prefs.getString(KEY_RECOVERY_PIN, "") ?: ""

    fun setRecoveryPin(pin: String) {
        prefs.edit().putString(KEY_RECOVERY_PIN, pin).apply()
    }

    fun checkRecoveryPin(attempt: String): Boolean {
        val rp = getRecoveryPin()
        return rp.isNotBlank() && attempt == rp
    }
}
