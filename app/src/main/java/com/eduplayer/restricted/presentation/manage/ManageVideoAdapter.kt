package com.android.kiosk.presentation.manage

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.kiosk.R
import com.android.kiosk.data.model.PolicyVideo
import com.android.kiosk.data.model.VideoCategory

class ManageVideoAdapter(
    private val onDelete: (PolicyVideo) -> Unit,
    var blockedIds: Set<String> = emptySet()
) : ListAdapter<PolicyVideo, ManageVideoAdapter.ViewHolder>(DIFF) {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvTitle      : TextView    = view.findViewById(R.id.tv_manage_title)
        val tvId         : TextView    = view.findViewById(R.id.tv_manage_id)
        val tvCategory   : TextView    = view.findViewById(R.id.tv_manage_category)
        val tvBlockedBadge: TextView   = view.findViewById(R.id.tv_blocked_badge)
        val btnDelete    : ImageButton = view.findViewById(R.id.btn_delete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(LayoutInflater.from(parent.context)
            .inflate(R.layout.item_manage_video, parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val video = getItem(position)
        holder.tvTitle.text = video.title.ifBlank { video.id }
        holder.tvId.text    = video.id
        holder.tvBlockedBadge.visibility = if (video.id in blockedIds) View.VISIBLE else View.GONE
        holder.btnDelete.setOnClickListener { onDelete(video) }

        if (video.category.isNotBlank() && video.category != VideoCategory.OTHER) {
            holder.tvCategory.visibility = View.VISIBLE
            holder.tvCategory.text = video.category
            val color = ContextCompat.getColor(holder.itemView.context, categoryColorRes(video.category))
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = (10 * holder.itemView.resources.displayMetrics.density)
                this.color = ColorStateList.valueOf(color)
            }
            holder.tvCategory.background = bg
        } else {
            holder.tvCategory.visibility = View.GONE
        }
    }

    private fun categoryColorRes(category: String) = when (category) {
        VideoCategory.EDUCATION   -> R.color.categoryEducation
        VideoCategory.SPORTS      -> R.color.categorySports
        VideoCategory.NEWS        -> R.color.categoryNews
        VideoCategory.RECOMMENDED -> R.color.categoryRecommended
        else                      -> R.color.categoryOther
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<PolicyVideo>() {
            override fun areItemsTheSame(old: PolicyVideo, new: PolicyVideo) = old.id == new.id
            override fun areContentsTheSame(old: PolicyVideo, new: PolicyVideo) = old == new
        }
    }
}
