package com.android.kiosk.presentation.blocked

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.kiosk.R
import com.android.kiosk.data.model.BlockedItem
import com.android.kiosk.data.repository.BlockRepository
import com.android.kiosk.domain.security.UrlGuard
import kotlinx.coroutines.launch

class BlockedContentActivity : AppCompatActivity() {

    private lateinit var repo         : BlockRepository
    private lateinit var adapter      : BlockAdapter
    private lateinit var etInput      : EditText
    private lateinit var tvCount      : TextView
    private lateinit var tvEmpty      : TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_blocked_content)

        findViewById<ImageButton>(R.id.btn_back)
            .setOnClickListener { finish() }

        repo    = BlockRepository(this)
        etInput = findViewById(R.id.et_block_input)
        tvCount = findViewById(R.id.tv_blocked_count)
        tvEmpty = findViewById(R.id.tv_blocked_empty)

        adapter = BlockAdapter(onDelete = ::removeItem)
        findViewById<RecyclerView>(R.id.recycler_blocked).apply {
            layoutManager = LinearLayoutManager(this@BlockedContentActivity)
            adapter = this@BlockedContentActivity.adapter
        }

        findViewById<View>(R.id.btn_add_block).setOnClickListener { addItem() }
        loadList()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun addItem() {
        val raw = etInput.text.toString().trim()
        if (raw.isBlank()) {
            Toast.makeText(this, R.string.error_block_empty, Toast.LENGTH_SHORT).show()
            return
        }

        val (type, value, label) = resolveInput(raw) ?: run {
            Toast.makeText(this, R.string.error_block_invalid, Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch {
            val added = repo.addBlockedItem(BlockedItem(type = type, value = value, label = label))
            if (added) {
                etInput.text.clear()
                loadList()
                Toast.makeText(this@BlockedContentActivity, R.string.block_added, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@BlockedContentActivity, R.string.error_block_duplicate, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun removeItem(item: BlockedItem) {
        lifecycleScope.launch {
            repo.removeBlockedItem(item)
            loadList()
            Toast.makeText(this@BlockedContentActivity, R.string.block_removed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadList() {
        lifecycleScope.launch {
            val items = repo.getBlockedItems()
            adapter.submitList(items)
            if (items.isEmpty()) {
                tvCount.visibility = View.GONE
                tvEmpty.visibility = View.VISIBLE
            } else {
                tvCount.text = items.size.toString()
                tvCount.visibility = View.VISIBLE
                tvEmpty.visibility = View.GONE
            }
        }
    }

    /**
     * Resolves a raw input string to a (type, value, label) triple.
     * Accepts:
     *   - 11-char video ID or youtube.com/watch?v=... URL → video block
     *   - 24-char channel ID starting with UC, or youtube.com/channel/... or @handle → channel block
     */
    private fun resolveInput(raw: String): Triple<String, String, String>? {
        // Try video URL first
        val videoId = UrlGuard.extractVideoId(raw)
        if (videoId != null) {
            return Triple(BlockedItem.TYPE_VIDEO, videoId, "Video: $videoId")
        }

        // Bare 11-char video ID
        if (raw.matches(Regex("[a-zA-Z0-9_\\-]{11}"))) {
            return Triple(BlockedItem.TYPE_VIDEO, raw, "Video: $raw")
        }

        // Channel URL patterns
        val channelId = extractChannelId(raw)
        if (channelId != null) {
            return Triple(BlockedItem.TYPE_CHANNEL, channelId, "Channel: $channelId")
        }

        // Bare 24-char channel ID starting with UC
        if (raw.matches(Regex("UC[a-zA-Z0-9_\\-]{22}"))) {
            return Triple(BlockedItem.TYPE_CHANNEL, raw, "Channel: $raw")
        }

        return null
    }

    private fun extractChannelId(input: String): String? {
        Regex("youtube\\.com/channel/(UC[a-zA-Z0-9_\\-]{22})").find(input)
            ?.groupValues?.get(1)?.let { return it }
        Regex("youtube\\.com/@([a-zA-Z0-9_\\-.]+)").find(input)
            ?.groupValues?.get(1)?.let { return "@$it" }
        return null
    }

    // -------------------------------------------------------------------------

    class BlockAdapter(
        private val onDelete: (BlockedItem) -> Unit
    ) : ListAdapter<BlockedItem, BlockAdapter.VH>(DIFF) {

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<BlockedItem>() {
                override fun areItemsTheSame(a: BlockedItem, b: BlockedItem) =
                    a.type == b.type && a.value == b.value
                override fun areContentsTheSame(a: BlockedItem, b: BlockedItem) = a == b
            }
        }

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            private val tvLabel : TextView    = view.findViewById(R.id.tv_block_label)
            private val tvType  : TextView    = view.findViewById(R.id.tv_block_type)
            private val tvValue : TextView    = view.findViewById(R.id.tv_block_value)
            private val btnDel  : ImageButton = view.findViewById(R.id.btn_delete_block)

            fun bind(item: BlockedItem) {
                tvLabel.text = item.label
                tvValue.text = item.value
                tvType.text  = item.type.uppercase()

                val badgeColor = ContextCompat.getColor(
                    itemView.context,
                    if (item.type == BlockedItem.TYPE_VIDEO) R.color.categoryEducation
                    else R.color.channelBadge
                )
                tvType.backgroundTintList = ColorStateList.valueOf(badgeColor)
                tvType.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8 * itemView.resources.displayMetrics.density
                }

                btnDel.setOnClickListener { onDelete(item) }
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(
            LayoutInflater.from(parent.context)
                .inflate(R.layout.item_blocked, parent, false)
        )
        override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))
    }
}
