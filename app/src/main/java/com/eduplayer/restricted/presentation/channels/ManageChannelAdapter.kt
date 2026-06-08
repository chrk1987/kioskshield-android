package com.android.kiosk.presentation.channels

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.kiosk.R
import com.android.kiosk.data.model.VideoChannel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChannelUiModel(
    val channel: VideoChannel,
    val videoCount: Int = 0,
    val lastFetchMs: Long = 0L,
    val isRefreshing: Boolean = false
)

class ManageChannelAdapter(
    private val onRefresh: (VideoChannel) -> Unit,
    private val onDelete:  (VideoChannel) -> Unit
) : ListAdapter<ChannelUiModel, ManageChannelAdapter.ViewHolder>(DIFF) {

    companion object {
        private val DATE_FORMAT = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        private val DIFF = object : DiffUtil.ItemCallback<ChannelUiModel>() {
            override fun areItemsTheSame(a: ChannelUiModel, b: ChannelUiModel) =
                a.channel.channelId == b.channel.channelId
            override fun areContentsTheSame(a: ChannelUiModel, b: ChannelUiModel) = a == b
        }
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvTitle    : TextView     = view.findViewById(R.id.tv_channel_title)
        val tvId       : TextView     = view.findViewById(R.id.tv_channel_id)
        val tvMeta     : TextView     = view.findViewById(R.id.tv_channel_meta)
        val btnRefresh : ImageButton  = view.findViewById(R.id.btn_channel_refresh)
        val pbRefresh  : ProgressBar  = view.findViewById(R.id.pb_channel_refresh)
        val btnDelete  : ImageButton  = view.findViewById(R.id.btn_channel_delete)

        fun bind(item: ChannelUiModel) {
            tvTitle.text = item.channel.channelTitle.ifBlank { item.channel.channelId }
            tvId.text    = item.channel.channelId

            tvMeta.text = when {
                item.isRefreshing      -> itemView.context.getString(R.string.channel_fetching_videos)
                item.lastFetchMs == 0L -> itemView.context.getString(R.string.channel_not_fetched)
                item.videoCount == 0   -> "0 videos · Updated ${DATE_FORMAT.format(Date(item.lastFetchMs))}"
                else                   -> "${item.videoCount} video(s) · Updated ${DATE_FORMAT.format(Date(item.lastFetchMs))}"
            }

            btnRefresh.visibility = if (item.isRefreshing) View.GONE else View.VISIBLE
            pbRefresh.visibility  = if (item.isRefreshing) View.VISIBLE else View.GONE
            btnDelete.isEnabled   = !item.isRefreshing
            btnDelete.alpha       = if (item.isRefreshing) 0.4f else 1.0f

            btnRefresh.setOnClickListener { onRefresh(item.channel) }
            btnDelete.setOnClickListener  { onDelete(item.channel) }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false)
    )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) =
        holder.bind(getItem(position))
}
