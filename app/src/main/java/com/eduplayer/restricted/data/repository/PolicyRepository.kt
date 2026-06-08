package com.android.kiosk.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.android.kiosk.data.channel.ChannelFetcher
import com.android.kiosk.data.model.PolicyVideo
import com.android.kiosk.data.model.Video
import com.android.kiosk.data.model.VideoCategory
import com.android.kiosk.data.model.VideoChannel
import com.android.kiosk.data.model.VideoPolicy
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PolicyRepository(private val context: Context) {

    companion object {
        private const val TAG              = "PolicyRepository"
        private const val PREFS_NAME       = "edu_policy_cache"
        private const val KEY_POLICY       = "cached_policy"
        private const val KEY_USER_VIDEOS  = "user_videos"
        private const val KEY_CHANNELS     = "channels"
        private const val ASSET_FILENAME   = "policy.json"

        private const val CH_VIDEOS_PREFIX      = "ch_videos_"
        private const val CH_FETCH_PREFIX       = "ch_fetch_ms_"
        private const val CH_QUICK_CHECK_PREFIX = "ch_qcheck_ms_"
        private const val CACHE_MAX_AGE_MS      = 6 * 60 * 60 * 1000L  // 6 hours
        private const val QUICK_CHECK_AGE_MS    = 1 * 60 * 60 * 1000L  // 1 hour
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    /** Load the active policy: cached network update → bundled asset → hardcoded fallback. */
    suspend fun loadPolicy(): VideoPolicy = withContext(Dispatchers.IO) {
        loadCachedPolicy()
            ?: loadBundledPolicy()
            ?: hardcodedFallback()
    }

    /** Load approved videos as a flat list: policy + user-added + cached channel videos. */
    suspend fun loadVideos(): List<Video> = withContext(Dispatchers.IO) {
        val policyVideos = loadPolicy().toVideoList()
        val userVideos   = getRawUserVideos().map {
            Video(
                id          = it.id,
                title       = it.title,
                description = it.description,
                duration    = it.duration,
                category    = it.category.ifBlank { VideoCategory.OTHER },
                addedAt     = it.addedAt,
                isUserAdded = true
            )
        }
        val channelVideos = getChannels().flatMap { ch ->
            getCachedChannelVideos(ch.channelId).map { v ->
                Video(
                    id           = v.id,
                    title        = v.title,
                    description  = v.description,
                    duration     = v.duration,
                    category     = VideoCategory.CHANNELS,
                    channelId    = ch.channelId,
                    channelTitle = ch.channelTitle
                )
            }
        }
        (policyVideos + userVideos + channelVideos).distinctBy { it.id }
    }

    /** Returns only the videos the admin manually added via the Manage Videos screen. */
    suspend fun getRawUserVideos(): List<PolicyVideo> = withContext(Dispatchers.IO) {
        val json = prefs.getString(KEY_USER_VIDEOS, null) ?: return@withContext emptyList()
        try {
            gson.fromJson(json, Array<PolicyVideo>::class.java).toList()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse user videos", e)
            emptyList()
        }
    }

    /** Adds a single video to the user-managed list. Returns false if the ID already exists. */
    suspend fun addUserVideo(video: PolicyVideo): Boolean = withContext(Dispatchers.IO) {
        val current = getRawUserVideos().toMutableList()
        if (current.any { it.id == video.id }) return@withContext false
        current.add(video)
        prefs.edit().putString(KEY_USER_VIDEOS, gson.toJson(current)).commit()
        Log.i(TAG, "User video added: ${video.id}")
        true
    }

    /**
     * Bulk-adds a list of videos. Returns Pair(added, duplicates).
     * Invalid IDs must be filtered by the caller before passing here.
     */
    suspend fun addUserVideos(videos: List<PolicyVideo>): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val current = getRawUserVideos().toMutableList()
        var added = 0
        var duplicates = 0
        for (video in videos) {
            if (current.any { it.id == video.id }) {
                duplicates++
            } else {
                current.add(video)
                added++
            }
        }
        if (added > 0) {
            prefs.edit().putString(KEY_USER_VIDEOS, gson.toJson(current)).commit()
            Log.i(TAG, "Bulk import: $added added, $duplicates duplicates")
        }
        Pair(added, duplicates)
    }

    /** Removes a video from the user-managed list by ID. */
    suspend fun removeUserVideo(videoId: String) = withContext(Dispatchers.IO) {
        val current = getRawUserVideos().toMutableList()
        current.removeAll { it.id == videoId }
        prefs.edit().putString(KEY_USER_VIDEOS, gson.toJson(current)).commit()
        Log.i(TAG, "User video removed: $videoId")
    }

    // =========================================================================
    // CHANNEL MANAGEMENT
    // =========================================================================

    suspend fun getChannels(): List<VideoChannel> = withContext(Dispatchers.IO) {
        val json = prefs.getString(KEY_CHANNELS, null) ?: return@withContext emptyList()
        try {
            gson.fromJson(json, Array<VideoChannel>::class.java).toList()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse channels", e)
            emptyList()
        }
    }

    /** Returns false if the channel ID is already whitelisted. */
    suspend fun addChannel(channel: VideoChannel): Boolean = withContext(Dispatchers.IO) {
        val current = getChannels().toMutableList()
        if (current.any { it.channelId == channel.channelId }) return@withContext false
        current.add(channel)
        prefs.edit().putString(KEY_CHANNELS, gson.toJson(current)).commit()
        Log.i(TAG, "Channel added: ${channel.channelId} (${channel.channelTitle})")
        true
    }

    /** Removes a channel and clears its cached video data. */
    suspend fun removeChannel(channelId: String) = withContext(Dispatchers.IO) {
        val current = getChannels().toMutableList()
        current.removeAll { it.channelId == channelId }
        prefs.edit()
            .putString(KEY_CHANNELS, gson.toJson(current))
            .remove("$CH_VIDEOS_PREFIX$channelId")
            .remove("$CH_FETCH_PREFIX$channelId")
            .commit()
        Log.i(TAG, "Channel removed: $channelId")
    }

    suspend fun cacheChannelVideos(channelId: String, videos: List<PolicyVideo>) =
        withContext(Dispatchers.IO) {
            prefs.edit()
                .putString("$CH_VIDEOS_PREFIX$channelId", gson.toJson(videos))
                .putLong("$CH_FETCH_PREFIX$channelId", System.currentTimeMillis())
                .commit()
            Log.d(TAG, "Cached ${videos.size} videos for channel $channelId")
        }

    suspend fun getCachedChannelVideos(channelId: String): List<PolicyVideo> =
        withContext(Dispatchers.IO) {
            val json = prefs.getString("$CH_VIDEOS_PREFIX$channelId", null)
                ?: return@withContext emptyList()
            try {
                gson.fromJson(json, Array<PolicyVideo>::class.java).toList()
            } catch (e: Exception) {
                emptyList()
            }
        }

    fun getChannelLastFetchMs(channelId: String): Long =
        prefs.getLong("$CH_FETCH_PREFIX$channelId", 0L)

    private fun getChannelLastQuickCheckMs(channelId: String): Long =
        prefs.getLong("$CH_QUICK_CHECK_PREFIX$channelId", 0L)

    private fun setChannelLastQuickCheckMs(channelId: String, timeMs: Long) =
        prefs.edit().putLong("$CH_QUICK_CHECK_PREFIX$channelId", timeMs).commit()

    /**
     * Two-tier refresh:
     *  1. Every hour: quick RSS check (2-3 s) — if new video found, trigger full re-scrape.
     *  2. Every 6 hours: always do a full re-scrape regardless.
     *  3. Corrupted cache (>50 % of titles = junk UI string): always re-scrape.
     * Returns true if at least one channel was refreshed (caller should reload the list).
     */
    suspend fun refreshStaleChannels(): Boolean = withContext(Dispatchers.IO) {
        var anyRefreshed = false
        val now = System.currentTimeMillis()
        for (channel in getChannels()) {
            val lastFetch      = getChannelLastFetchMs(channel.channelId)
            val lastQuickCheck = getChannelLastQuickCheckMs(channel.channelId)

            val needsFullRefresh = now - lastFetch > CACHE_MAX_AGE_MS

            // If >50 % of videos share the exact same title the cache is corrupted
            // (parser picked up a UI-button label like "Share", "Save to playlist", etc.).
            val cached     = getCachedChannelVideos(channel.channelId)
            // Cache is corrupted if any video has a known UI-action string as its title
            val cacheCorrupted = cached.any { it.title in ChannelFetcher.JUNK_UI_STRINGS }

            // Quick RSS check every hour to catch newly published videos early
            val hasNewVideos = !needsFullRefresh
                && now - lastQuickCheck > QUICK_CHECK_AGE_MS
                && run {
                    setChannelLastQuickCheckMs(channel.channelId, now)
                    val cachedIds = cached.mapTo(HashSet()) { it.id }
                    ChannelFetcher.quickCheckHasNewVideos(channel.channelId, cachedIds)
                }

            if (needsFullRefresh || hasNewVideos || cacheCorrupted) {
                val videos = ChannelFetcher.fetchChannelVideos(
                    channel.channelId, channel.channelTitle
                )
                if (videos.isNotEmpty()) {
                    cacheChannelVideos(channel.channelId, videos)
                    anyRefreshed = true
                    Log.i(TAG, "Stale refresh: ${channel.channelId} → ${videos.size} videos")
                }
            }
        }
        anyRefreshed
    }

    // =========================================================================

    /** Persist a new policy received from a remote MDM/backend update. */
    fun updatePolicyFromJson(json: String): Result<VideoPolicy> = try {
        val policy = gson.fromJson(json, VideoPolicy::class.java)
        prefs.edit().putString(KEY_POLICY, json).apply()
        Log.i(TAG, "Policy updated — ${policy.allowedVideos.size} videos, v${policy.version}")
        Result.success(policy)
    } catch (e: JsonSyntaxException) {
        Log.e(TAG, "Invalid policy JSON", e)
        Result.failure(e)
    }

    fun clearCache() = prefs.edit().remove(KEY_POLICY).apply()

    // -------------------------------------------------------------------------

    private fun loadCachedPolicy(): VideoPolicy? {
        val json = prefs.getString(KEY_POLICY, null) ?: return null
        return try {
            gson.fromJson(json, VideoPolicy::class.java)
                .also { Log.d(TAG, "Loaded cached policy v${it.version}") }
        } catch (e: JsonSyntaxException) {
            Log.w(TAG, "Cached policy corrupted — falling back to asset", e)
            prefs.edit().remove(KEY_POLICY).apply()
            null
        }
    }

    private fun loadBundledPolicy(): VideoPolicy? = try {
        context.assets.open(ASSET_FILENAME).bufferedReader().use { it.readText() }
            .let { gson.fromJson(it, VideoPolicy::class.java) }
            .also { Log.d(TAG, "Loaded bundled policy v${it.version}") }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to load bundled policy", e)
        null
    }

    private fun hardcodedFallback() = VideoPolicy().also {
        Log.w(TAG, "Using hardcoded fallback policy")
    }
}
