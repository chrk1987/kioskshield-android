package com.android.kiosk.presentation.manage

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.kiosk.R
import com.android.kiosk.data.model.BlockedItem
import com.android.kiosk.data.model.PolicyVideo
import com.android.kiosk.data.model.VideoCategory
import com.android.kiosk.data.repository.BlockRepository
import com.android.kiosk.data.repository.PolicyRepository
import com.android.kiosk.domain.security.UrlGuard
import com.android.kiosk.presentation.channels.ManageChannelsActivity
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch

class ManageVideosActivity : AppCompatActivity() {

    private lateinit var etUrl: TextInputEditText
    private lateinit var etTitle: TextInputEditText
    private lateinit var acvCategory: AutoCompleteTextView
    private lateinit var btnAdd: Button
    private lateinit var recycler: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var tvCount: TextView

    private lateinit var adapter: ManageVideoAdapter
    private lateinit var repository: PolicyRepository
    private lateinit var blockRepository: BlockRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_manage_videos)

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btn_overflow).setOnClickListener { showOverflowMenu(it) }

        etUrl       = findViewById(R.id.et_video_url)
        etTitle     = findViewById(R.id.et_video_title)
        acvCategory = findViewById(R.id.acv_category)
        btnAdd      = findViewById(R.id.btn_add_video)
        recycler    = findViewById(R.id.recycler_manage)
        tvEmpty     = findViewById(R.id.tv_empty)
        tvCount     = findViewById(R.id.tv_count)

        repository      = PolicyRepository(this)
        blockRepository = BlockRepository(this)
        adapter         = ManageVideoAdapter(onDelete = ::deleteVideo)

        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        setupCategoryDropdown()
        btnAdd.setOnClickListener { addVideo() }
        loadUserVideos()
    }

    private fun showOverflowMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_manage_videos, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_bulk_import     -> { showBulkImportDialog(); true }
                R.id.action_manage_channels -> {
                    startActivity(Intent(this, ManageChannelsActivity::class.java))
                    true
                }
                else -> false
            }
        }
        popup.show()
    }


    private fun setupCategoryDropdown() {
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, VideoCategory.SELECTABLE)
        acvCategory.setAdapter(adapter)
        acvCategory.setText(VideoCategory.OTHER, false)
    }

    private fun addVideo() {
        val input = etUrl.text?.toString()?.trim().orEmpty()
        if (input.isEmpty()) {
            Toast.makeText(this, R.string.error_empty_input, Toast.LENGTH_SHORT).show()
            return
        }
        val videoId = parseVideoId(input)
        if (videoId == null) {
            Toast.makeText(this, R.string.error_invalid_video_url, Toast.LENGTH_SHORT).show()
            return
        }
        val title    = etTitle.text?.toString()?.trim()?.ifBlank { null } ?: videoId
        val category = acvCategory.text?.toString()?.trim()?.ifBlank { VideoCategory.OTHER }
            ?: VideoCategory.OTHER
        val video = PolicyVideo(
            id       = videoId,
            title    = title,
            category = category,
            addedAt  = System.currentTimeMillis()
        )

        lifecycleScope.launch {
            if (repository.addUserVideo(video)) {
                etUrl.text?.clear()
                etTitle.text?.clear()
                acvCategory.setText(VideoCategory.OTHER, false)
                Toast.makeText(this@ManageVideosActivity, R.string.video_added, Toast.LENGTH_SHORT).show()
                loadUserVideos()
            } else {
                Toast.makeText(this@ManageVideosActivity, R.string.error_duplicate_video, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun deleteVideo(video: PolicyVideo) {
        lifecycleScope.launch {
            repository.removeUserVideo(video.id)
            Toast.makeText(this@ManageVideosActivity, R.string.video_removed, Toast.LENGTH_SHORT).show()
            loadUserVideos()
        }
    }

    private fun loadUserVideos() {
        lifecycleScope.launch {
            val videos = repository.getRawUserVideos()
            val blockedItems = blockRepository.getBlockedItems()
            adapter.blockedIds = blockedItems
                .filter { it.type == BlockedItem.TYPE_VIDEO }
                .map { it.value }
                .toSet()
            adapter.submitList(videos)
            tvCount.text = videos.size.toString()
            tvEmpty.visibility  = if (videos.isEmpty()) View.VISIBLE else View.GONE
            recycler.visibility = if (videos.isEmpty()) View.GONE   else View.VISIBLE
        }
    }

    // =========================================================================
    // BULK IMPORT
    // =========================================================================

    private fun showBulkImportDialog() {
        val dp = resources.displayMetrics.density
        val padding = (16 * dp).toInt()

        val editText = EditText(this).apply {
            hint    = getString(R.string.bulk_import_hint)
            minLines = 5
            maxLines = 12
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setBackgroundResource(android.R.drawable.edit_text)
        }

        val container = FrameLayout(this).apply {
            setPadding(padding, (padding * 0.5).toInt(), padding, 0)
            addView(editText)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.bulk_import_title)
            .setView(container)
            .setPositiveButton(R.string.bulk_import_confirm) { _, _ ->
                val text = editText.text?.toString() ?: return@setPositiveButton
                performBulkImport(text)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun performBulkImport(text: String) {
        lifecycleScope.launch {
            val lines = text.lines().flatMap { it.split(",") }
                .map { it.trim() }.filter { it.isNotBlank() }

            val videos  = mutableListOf<PolicyVideo>()
            var invalid = 0
            val ts = System.currentTimeMillis()

            for (line in lines) {
                val videoId = parseVideoId(line)
                if (videoId != null) {
                    videos.add(PolicyVideo(
                        id       = videoId,
                        title    = videoId,
                        category = VideoCategory.OTHER,
                        addedAt  = ts
                    ))
                } else {
                    invalid++
                }
            }

            if (videos.isEmpty()) {
                Toast.makeText(this@ManageVideosActivity, R.string.bulk_import_nothing, Toast.LENGTH_SHORT).show()
                return@launch
            }

            val (added, duplicates) = repository.addUserVideos(videos)
            val msg = getString(R.string.bulk_import_result, added, duplicates, invalid)
            Toast.makeText(this@ManageVideosActivity, msg, Toast.LENGTH_LONG).show()
            loadUserVideos()
        }
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    /**
     * Accepts full YouTube URLs (watch, youtu.be, embed) or a bare 11-character video ID.
     */
    private fun parseVideoId(input: String): String? {
        UrlGuard.extractVideoId(input)?.let { return it }
        val raw = input.trim()
        if (raw.length == 11 && raw.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return raw
        return null
    }
}
