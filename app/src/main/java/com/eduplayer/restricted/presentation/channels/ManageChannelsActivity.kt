package com.android.kiosk.presentation.channels

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import android.widget.ImageButton
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.kiosk.R
import com.android.kiosk.data.channel.ChannelFetcher
import com.android.kiosk.data.model.VideoChannel
import com.android.kiosk.data.repository.PolicyRepository
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch

class ManageChannelsActivity : AppCompatActivity() {

    private lateinit var etChannelInput  : TextInputEditText
    private lateinit var btnAddChannel   : Button
    private lateinit var llAddingProgress: LinearLayout
    private lateinit var tvAddingStatus  : TextView
    private lateinit var tvCount         : TextView
    private lateinit var tvEmpty         : TextView
    private lateinit var recycler        : RecyclerView

    private lateinit var adapter    : ManageChannelAdapter
    private lateinit var repository : PolicyRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_manage_channels)

        findViewById<ImageButton>(R.id.btn_back)
            .setOnClickListener { finish() }

        etChannelInput   = findViewById(R.id.et_channel_input)
        btnAddChannel    = findViewById(R.id.btn_add_channel)
        llAddingProgress = findViewById(R.id.ll_adding_progress)
        tvAddingStatus   = findViewById(R.id.tv_adding_status)
        tvCount          = findViewById(R.id.tv_channel_count)
        tvEmpty          = findViewById(R.id.tv_channels_empty)
        recycler         = findViewById(R.id.recycler_channels)

        repository = PolicyRepository(this)
        adapter    = ManageChannelAdapter(
            onRefresh = ::refreshChannel,
            onDelete  = ::confirmDeleteChannel
        )

        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        btnAddChannel.setOnClickListener { addChannel() }
        loadChannels()
    }


    // =========================================================================

    private fun addChannel() {
        val input = etChannelInput.text?.toString()?.trim() ?: return
        if (input.isBlank()) {
            Toast.makeText(this, R.string.error_channel_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val parsed = ChannelFetcher.parseInput(input)
        if (parsed == null) {
            Toast.makeText(this, R.string.error_channel_invalid, Toast.LENGTH_SHORT).show()
            return
        }

        setAddingState(true, getString(R.string.channel_resolving))

        lifecycleScope.launch {
            val resolved = ChannelFetcher.resolve(parsed)
            if (resolved == null) {
                setAddingState(false)
                Toast.makeText(
                    this@ManageChannelsActivity,
                    R.string.error_channel_not_found,
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            val (channelId, channelTitle) = resolved
            val channel = VideoChannel(channelId, channelTitle, System.currentTimeMillis())

            if (!repository.addChannel(channel)) {
                setAddingState(false)
                Toast.makeText(
                    this@ManageChannelsActivity,
                    R.string.error_channel_duplicate,
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            // Phase 2: fetch videos (may take 30–120 s for large channels)
            setAddingState(true, getString(R.string.channel_fetching_videos))
            val videos = ChannelFetcher.fetchChannelVideos(channelId, channelTitle) { fetched, page ->
                runOnUiThread {
                    tvAddingStatus.text = getString(R.string.channel_fetching_page, page, fetched)
                }
            }
            if (videos.isNotEmpty()) repository.cacheChannelVideos(channelId, videos)

            setAddingState(false)
            etChannelInput.text?.clear()
            Toast.makeText(
                this@ManageChannelsActivity,
                getString(R.string.channel_added, channelTitle, videos.size),
                Toast.LENGTH_SHORT
            ).show()
            loadChannels()
        }
    }

    private fun refreshChannel(channel: VideoChannel) {
        // Immediately mark the row as refreshing so the spinner appears
        adapter.submitList(adapter.currentList.map { item ->
            if (item.channel.channelId == channel.channelId) item.copy(isRefreshing = true)
            else item
        })
        lifecycleScope.launch {
            val videos = ChannelFetcher.fetchChannelVideos(channel.channelId, channel.channelTitle)
            if (videos.isNotEmpty()) {
                repository.cacheChannelVideos(channel.channelId, videos)
                Toast.makeText(
                    this@ManageChannelsActivity,
                    getString(R.string.channel_refreshed, channel.channelTitle, videos.size),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    this@ManageChannelsActivity,
                    R.string.channel_refresh_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
            loadChannels()  // reloads with isRefreshing = false
        }
    }

    private fun confirmDeleteChannel(channel: VideoChannel) {
        AlertDialog.Builder(this)
            .setMessage("Remove \"${channel.channelTitle}\" from the whitelist?")
            .setPositiveButton(android.R.string.ok) { _, _ -> deleteChannel(channel) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteChannel(channel: VideoChannel) {
        lifecycleScope.launch {
            repository.removeChannel(channel.channelId)
            Toast.makeText(this@ManageChannelsActivity, R.string.channel_removed, Toast.LENGTH_SHORT).show()
            loadChannels()
        }
    }

    private fun loadChannels() {
        lifecycleScope.launch {
            val channels = repository.getChannels()
            val items = channels.map { ch ->
                ChannelUiModel(
                    channel      = ch,
                    videoCount   = repository.getCachedChannelVideos(ch.channelId).size,
                    lastFetchMs  = repository.getChannelLastFetchMs(ch.channelId)
                )
            }
            adapter.submitList(items)
            tvCount.text = channels.size.toString()
            tvEmpty.visibility   = if (channels.isEmpty()) View.VISIBLE else View.GONE
            recycler.visibility  = if (channels.isEmpty()) View.GONE   else View.VISIBLE
        }
    }

    private fun setAddingState(adding: Boolean, statusMsg: String = "") {
        btnAddChannel.isEnabled          = !adding
        llAddingProgress.visibility      = if (adding) View.VISIBLE else View.GONE
        if (statusMsg.isNotEmpty()) tvAddingStatus.text = statusMsg
    }
}
