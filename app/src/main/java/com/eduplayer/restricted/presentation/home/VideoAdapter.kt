package com.android.kiosk.presentation.home

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.android.kiosk.R
import com.android.kiosk.data.model.Video
import com.android.kiosk.data.model.VideoCategory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VideoAdapter(
    private val onItemClick: (Video) -> Unit,
    private val onDownload: ((Video) -> Unit)? = null,
    private val onCopy: ((Video) -> Unit)? = null
) : ListAdapter<Video, VideoAdapter.BaseViewHolder>(DIFF) {

    companion object {
        const val TYPE_LIST = 1
        const val TYPE_GRID = 2

        private val DIFF = object : DiffUtil.ItemCallback<Video>() {
            override fun areItemsTheSame(a: Video, b: Video) = a.id == b.id && a.title == b.title
            override fun areContentsTheSame(a: Video, b: Video) = a == b
        }
        private val DATE_FORMAT = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    }

    var viewType: Int = TYPE_LIST
        set(value) { field = value; notifyDataSetChanged() }

    override fun getItemViewType(position: Int) = viewType

    // -------------------------------------------------------------------------

    abstract inner class BaseViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        abstract fun bind(video: Video)

        protected fun loadThumbnail(ivThumbnail: ImageView, tvPlayIcon: TextView, video: Video) {
            if (video.id.isNotBlank() && !video.isBlockTest) {
                ivThumbnail.load("https://i.ytimg.com/vi/${video.id}/mqdefault.jpg") {
                    crossfade(true)
                    listener(
                        onSuccess = { _, _ -> tvPlayIcon.visibility = View.GONE },
                        onError   = { _, _ -> tvPlayIcon.visibility = View.VISIBLE }
                    )
                }
            } else {
                ivThumbnail.setImageDrawable(null)
                tvPlayIcon.visibility = View.VISIBLE
            }
        }

        protected fun bindDuration(tvDuration: TextView, video: Video) {
            val dur = video.duration.trim()
            if (!video.isBlockTest && dur.isNotBlank() && dur != "--") {
                tvDuration.visibility = View.VISIBLE
                tvDuration.text = dur
            } else {
                tvDuration.visibility = View.GONE
            }
        }

        protected fun bindDownload(btnDownload: ImageButton, video: Video) {
            if (onDownload != null && !video.isBlockTest && video.id.isNotBlank()) {
                btnDownload.visibility = View.VISIBLE
                btnDownload.setOnClickListener { onDownload.invoke(video) }
            } else {
                btnDownload.visibility = View.GONE
            }
        }

        protected fun bindCopy(btnCopy: ImageButton, video: Video) {
            if (onCopy != null && !video.isBlockTest && video.id.isNotBlank()) {
                btnCopy.visibility = View.VISIBLE
                btnCopy.setOnClickListener { onCopy.invoke(video) }
            } else {
                btnCopy.visibility = View.GONE
            }
        }
    }

    // -------------------------------------------------------------------------
    // LIST view holder (full card)

    inner class ListViewHolder(view: View) : BaseViewHolder(view) {
        private val ivThumbnail    : ImageView   = view.findViewById(R.id.iv_thumbnail)
        private val tvPlayIcon     : TextView    = view.findViewById(R.id.tv_play_icon)
        private val tvTitle        : TextView    = view.findViewById(R.id.tv_video_title)
        private val tvDuration     : TextView    = view.findViewById(R.id.tv_duration)
        private val tvDurationInfo : TextView    = view.findViewById(R.id.tv_duration_info)
        private val tvDescription  : TextView    = view.findViewById(R.id.tv_url_preview)
        private val tvBadge        : TextView    = view.findViewById(R.id.tv_badge)
        private val tvCategory     : TextView    = view.findViewById(R.id.tv_category)
        private val tvAddedDate    : TextView    = view.findViewById(R.id.tv_added_date)
        private val tvChannelSource: TextView    = view.findViewById(R.id.tv_channel_source)
        private val btnDownload    : ImageButton = view.findViewById(R.id.btn_download)
        private val btnCopy        : ImageButton = view.findViewById(R.id.btn_copy)

        override fun bind(video: Video) {
            tvTitle.text       = video.title
            tvDescription.text = video.description
            tvBadge.visibility = if (video.isBlockTest) View.VISIBLE else View.GONE

            // Duration badge on thumbnail
            bindDuration(tvDuration, video)

            // Duration text in info area
            val dur = video.duration.trim()
            if (!video.isBlockTest && dur.isNotBlank() && dur != "--") {
                tvDurationInfo.visibility = View.VISIBLE
                tvDurationInfo.text = "⏱ $dur"
            } else {
                tvDurationInfo.visibility = View.GONE
            }

            loadThumbnail(ivThumbnail, tvPlayIcon, video)

            // Category badge
            val showCategory = !video.isBlockTest
                && video.category != VideoCategory.OTHER
                && video.category != VideoCategory.CHANNELS
            if (showCategory) {
                tvCategory.visibility = View.VISIBLE
                tvCategory.text = video.category
                tvCategory.backgroundTintList = ColorStateList.valueOf(categoryColor(video.category))
                tvCategory.background = roundedBadge(tvCategory)
            } else {
                tvCategory.visibility = View.GONE
            }

            // Added date
            if (video.isUserAdded && video.addedAt > 0L) {
                tvAddedDate.visibility = View.VISIBLE
                tvAddedDate.text = "Added ${DATE_FORMAT.format(Date(video.addedAt))}"
            } else {
                tvAddedDate.visibility = View.GONE
            }

            // Channel source badge
            if (video.channelId.isNotEmpty() && video.id.isNotBlank()) {
                tvChannelSource.visibility = View.VISIBLE
                tvChannelSource.text = video.id
                tvChannelSource.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(itemView.context, R.color.channelBadge)
                )
                tvChannelSource.background = roundedBadge(tvChannelSource)
                tvDescription.text = video.channelTitle.ifBlank { video.description }
            } else {
                tvChannelSource.visibility = View.GONE
            }

            itemView.setOnClickListener { onItemClick(video) }
            bindDownload(btnDownload, video)
            bindCopy(btnCopy, video)
        }

        private fun categoryColor(category: String): Int {
            val ctx = itemView.context
            return ContextCompat.getColor(ctx, when (category) {
                VideoCategory.EDUCATION   -> R.color.categoryEducation
                VideoCategory.SPORTS      -> R.color.categorySports
                VideoCategory.NEWS        -> R.color.categoryNews
                VideoCategory.RECOMMENDED -> R.color.categoryRecommended
                else                      -> R.color.categoryOther
            })
        }

        private fun roundedBadge(view: View): GradientDrawable {
            val cornerPx = (10 * view.resources.displayMetrics.density)
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
            }
        }
    }

    // -------------------------------------------------------------------------
    // GRID view holder (compact 2-column card)

    inner class GridViewHolder(view: View) : BaseViewHolder(view) {
        private val ivThumbnail : ImageView   = view.findViewById(R.id.iv_thumbnail)
        private val tvPlayIcon  : TextView    = view.findViewById(R.id.tv_play_icon)
        private val tvTitle     : TextView    = view.findViewById(R.id.tv_video_title)
        private val tvDuration  : TextView    = view.findViewById(R.id.tv_duration)
        private val tvBadge     : TextView    = view.findViewById(R.id.tv_badge)
        private val btnDownload : ImageButton = view.findViewById(R.id.btn_download)
        private val btnCopy     : ImageButton = view.findViewById(R.id.btn_copy)

        override fun bind(video: Video) {
            tvTitle.text = video.title
            tvBadge.visibility = if (video.isBlockTest) View.VISIBLE else View.GONE

            bindDuration(tvDuration, video)
            loadThumbnail(ivThumbnail, tvPlayIcon, video)

            itemView.setOnClickListener { onItemClick(video) }
            bindDownload(btnDownload, video)
            bindCopy(btnCopy, video)
        }
    }

    // -------------------------------------------------------------------------

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BaseViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_GRID -> GridViewHolder(
                inflater.inflate(R.layout.item_video_grid, parent, false)
            )
            else -> ListViewHolder(
                inflater.inflate(R.layout.item_video, parent, false)
            )
        }
    }

    override fun onBindViewHolder(holder: BaseViewHolder, position: Int) =
        holder.bind(getItem(position))
}
