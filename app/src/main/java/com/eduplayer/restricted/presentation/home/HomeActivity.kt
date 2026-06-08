package com.android.kiosk.presentation.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.Html
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.kiosk.R
import com.android.kiosk.data.download.VideoDownloader
import com.android.kiosk.data.model.BlockedItem
import com.android.kiosk.security.KioskManager
import com.android.kiosk.data.model.Video
import com.android.kiosk.data.model.VideoCategory
import com.android.kiosk.data.model.VideoChannel
import com.android.kiosk.data.repository.BlockRepository
import com.android.kiosk.data.repository.PolicyRepository
import com.android.kiosk.notification.EmailNotificationManager
import com.android.kiosk.notification.NotificationPrefs
import com.android.kiosk.presentation.blocked.BlockedContentActivity
import com.android.kiosk.presentation.channels.ManageChannelsActivity
import com.android.kiosk.presentation.manage.ManageVideosActivity
import com.android.kiosk.presentation.player.PlayerActivity
import kotlinx.coroutines.launch

class HomeActivity : AppCompatActivity() {

    private lateinit var adapter            : VideoAdapter
    private lateinit var rvVideos           : RecyclerView
    private lateinit var policyRepository   : PolicyRepository
    private lateinit var blockRepo          : BlockRepository
    private lateinit var notifPrefs         : NotificationPrefs
    private lateinit var emailMgr           : EmailNotificationManager
    private lateinit var kioskMgr           : KioskManager
    private lateinit var chipGroup          : LinearLayout
    private lateinit var chipGroupChannels  : LinearLayout
    private lateinit var scrollChannelFilter: HorizontalScrollView
    private lateinit var etSearch           : EditText

    private var allVideos         : List<Video> = emptyList()
    private var filteredVideos    : List<Video> = emptyList()
    private var selectedCategory  : String      = VideoCategory.ALL
    private var selectedChannelId : String      = ""
    private var searchQuery       : String      = ""
    private var blockedVideoIds   : Set<String> = emptySet()
    private var blockedChannelIds : Set<String> = emptySet()
    private var isGridView        : Boolean     = true
    private var isLoadingVideos   : Boolean     = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        findViewById<ImageButton>(R.id.btn_overflow)
            .setOnClickListener { showOverflowMenu(it) }

        policyRepository    = PolicyRepository(this)
        blockRepo           = BlockRepository(this)
        notifPrefs          = NotificationPrefs(this)
        emailMgr            = EmailNotificationManager(this)
        kioskMgr            = KioskManager(this)
        chipGroup           = findViewById(R.id.chip_group_categories)
        chipGroupChannels   = findViewById(R.id.chip_group_channels)
        scrollChannelFilter = findViewById(R.id.scroll_channel_filter)
        etSearch            = findViewById(R.id.et_search)

        adapter = VideoAdapter(
            onItemClick = ::onVideoTapped,
            onDownload  = ::downloadVideo,
            onCopy      = ::copyVideoUrl
        )
        adapter.viewType = VideoAdapter.TYPE_GRID

        rvVideos = findViewById<RecyclerView>(R.id.recycler_videos).apply {
            layoutManager = GridLayoutManager(this@HomeActivity, 2)
            setHasFixedSize(true)
            adapter = this@HomeActivity.adapter
        }

        val btnToggle = findViewById<ImageButton>(R.id.btn_toggle_view)
        btnToggle.setImageResource(R.drawable.ic_list_view)
        btnToggle.setOnClickListener { btn ->
            isGridView = !isGridView
            if (isGridView) {
                rvVideos.layoutManager = GridLayoutManager(this, 2)
                adapter.viewType = VideoAdapter.TYPE_GRID
                (btn as ImageButton).setImageResource(R.drawable.ic_list_view)
            } else {
                rvVideos.layoutManager = LinearLayoutManager(this)
                adapter.viewType = VideoAdapter.TYPE_LIST
                (btn as ImageButton).setImageResource(R.drawable.ic_grid_view)
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim() ?: ""
                applyFilter()
            }
        })

        buildCategoryChips()
        clearWebData()
        loadVideoList()
    }

    override fun onResume() {
        super.onResume()
        notifPrefs.lastActiveMs = System.currentTimeMillis()
        kioskMgr.hideSystemUI()
        loadVideoList()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Re-hide system UI every time this window gains focus.
        // This closes the bypass window where back-from-player briefly
        // exposes the nav bar before KioskHomeActivity reclaims focus.
        if (hasFocus) kioskMgr.hideSystemUI()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        kioskMgr.hideSystemUI()
        finish()  // Return to Kiosk home (which itself blocks back)
    }

    // -------------------------------------------------------------------------
    // CATEGORY CHIPS

    private fun buildCategoryChips() {
        chipGroup.removeAllViews()
        val dp     = resources.displayMetrics.density
        val hPad   = (14 * dp).toInt()
        val vPad   = (8 * dp).toInt()
        val margin = (6 * dp).toInt()

        VideoCategory.ALL_FILTER.forEach { category ->
            val chip = TextView(this).apply {
                text = category
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setPadding(hPad, vPad, hPad, vPad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).also { it.marginEnd = margin }
                background = createChipBackground(category == selectedCategory)
                setTextColor(
                    if (category == selectedCategory)
                        ContextCompat.getColor(context, android.R.color.white)
                    else
                        ContextCompat.getColor(context, R.color.chipUnselected)
                )
                setOnClickListener { selectCategory(category) }
            }
            chipGroup.addView(chip)
        }
    }

    private fun selectCategory(category: String) {
        selectedCategory = category
        buildCategoryChips()
        if (category == VideoCategory.CHANNELS) showChannelFilter()
        else hideChannelFilter()
        applyFilter()
    }

    // -------------------------------------------------------------------------
    // CHANNEL FILTER

    private fun showChannelFilter() {
        lifecycleScope.launch {
            val channels = policyRepository.getChannels()
            buildChannelChips(channels)
            scrollChannelFilter.visibility = View.VISIBLE
        }
    }

    private fun hideChannelFilter() {
        scrollChannelFilter.visibility = View.GONE
        selectedChannelId = ""
    }

    private fun buildChannelChips(channels: List<VideoChannel>) {
        chipGroupChannels.removeAllViews()
        val dp     = resources.displayMetrics.density
        val hPad   = (10 * dp).toInt()
        val vPad   = (4 * dp).toInt()
        val margin = (6 * dp).toInt()

        // Static "Channel ▸" label at the start of the row
        val label = TextView(this).apply {
            text = "Channel ▸"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@HomeActivity, R.color.textSecondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.marginEnd = (4 * dp).toInt() }
        }
        chipGroupChannels.addView(label)

        chipGroupChannels.addView(makeChannelChip(
            getString(R.string.channel_filter_all), "", selectedChannelId.isEmpty(),
            hPad, vPad, margin
        ))
        channels.forEach { ch ->
            chipGroupChannels.addView(makeChannelChip(
                ch.channelTitle, ch.channelId, selectedChannelId == ch.channelId,
                hPad, vPad, margin
            ))
        }
    }

    private fun makeChannelChip(
        label: String, channelId: String, selected: Boolean,
        hPad: Int, vPad: Int, margin: Int
    ): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        setTypeface(null, Typeface.BOLD)
        setPadding(hPad, vPad, hPad, vPad)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).also { it.marginEnd = margin }
        background = makeChannelChipBackground(selected)
        setTextColor(
            if (selected) ContextCompat.getColor(context, android.R.color.white)
            else ContextCompat.getColor(context, R.color.channelChipText)
        )
        setOnClickListener { selectChannel(channelId) }
    }

    private fun selectChannel(channelId: String) {
        selectedChannelId = channelId
        lifecycleScope.launch {
            buildChannelChips(policyRepository.getChannels())
        }
        applyFilter()
    }

    // -------------------------------------------------------------------------
    // FILTERING

    private fun applyFilter() {
        val query = searchQuery.lowercase()
        val filtered = allVideos
            .filter { video ->
                !blockedVideoIds.contains(video.id) &&
                (video.channelId.isBlank() || !blockedChannelIds.contains(video.channelId))
            }
            .filter { video ->
                query.isBlank()
                    || video.title.lowercase().contains(query)
                    || video.description.lowercase().contains(query)
                    || video.id.lowercase().contains(query)
                    || video.channelTitle.lowercase().contains(query)
            }
            .filter { video ->
                when (selectedCategory) {
                    VideoCategory.ALL      -> true
                    VideoCategory.CHANNELS -> video.channelId.isNotEmpty() &&
                        (selectedChannelId.isBlank() || video.channelId == selectedChannelId)
                    else -> video.category == selectedCategory
                }
            }
        filteredVideos = filtered
        adapter.submitList(filtered)
    }

    private fun createChipBackground(selected: Boolean): GradientDrawable {
        val cornerPx = (16 * resources.displayMetrics.density)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerPx
            setColor(
                ContextCompat.getColor(
                    this@HomeActivity,
                    if (selected) R.color.chipSelectedBg else R.color.chipUnselectedBg
                )
            )
        }
    }

    private fun makeChannelChipBackground(selected: Boolean): GradientDrawable {
        val cornerPx = (16 * resources.displayMetrics.density)
        val strokePx = (1.5f * resources.displayMetrics.density).toInt()
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerPx
            if (selected) {
                setColor(ContextCompat.getColor(this@HomeActivity, R.color.channelChipBgSelected))
            } else {
                setColor(Color.TRANSPARENT)
                setStroke(strokePx, ContextCompat.getColor(this@HomeActivity, R.color.colorPrimaryLight))
            }
        }
    }

    // -------------------------------------------------------------------------
    // VIDEO LIST

    private fun loadVideoList() {
        if (isLoadingVideos) return
        isLoadingVideos = true
        lifecycleScope.launch {
            try {
                val blockedItems = blockRepo.getBlockedItems()
                blockedVideoIds   = blockedItems.filter { it.type == BlockedItem.TYPE_VIDEO   }.map { it.value }.toSet()
                blockedChannelIds = blockedItems.filter { it.type == BlockedItem.TYPE_CHANNEL }.map { it.value }.toSet()

                allVideos = policyRepository.loadVideos()
                applyFilter()

                val refreshed = policyRepository.refreshStaleChannels()
                if (refreshed) {
                    allVideos = policyRepository.loadVideos()
                    applyFilter()
                }
            } finally {
                isLoadingVideos = false
            }
        }
    }

    private fun onVideoTapped(video: Video) {
        if (video.isBlockTest || video.id.isBlank()) {
            Toast.makeText(this, R.string.blocked_generic, Toast.LENGTH_SHORT).show()
            return
        }
        val playable      = filteredVideos.filter { !it.isBlockTest && it.id.isNotBlank() }
        val playableIndex = playable.indexOfFirst { it.id == video.id }.coerceAtLeast(0)
        startActivity(
            Intent(this, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_VIDEO_ID,    video.id)
                putExtra(PlayerActivity.EXTRA_VIDEO_TITLE, video.title)
                putStringArrayListExtra(PlayerActivity.EXTRA_PLAYLIST_IDS,    ArrayList(playable.map { it.id }))
                putStringArrayListExtra(PlayerActivity.EXTRA_PLAYLIST_TITLES, ArrayList(playable.map { it.title }))
                putExtra(PlayerActivity.EXTRA_PLAYLIST_INDEX, playableIndex)
            }
        )
    }

    private fun copyVideoUrl(video: Video) {
        if (video.isBlockTest || video.id.isBlank()) return
        val url = "https://www.youtube.com/watch?v=${video.id}"
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Video URL", url))
        Toast.makeText(this, "URL copied", Toast.LENGTH_SHORT).show()
    }

    // -------------------------------------------------------------------------
    // DOWNLOAD

    private fun downloadVideo(video: Video) {
        if (video.isBlockTest || video.id.isBlank()) return
        lifecycleScope.launch {
            val loadingDialog = AlertDialog.Builder(this@HomeActivity)
                .setMessage(getString(R.string.download_fetching_formats))
                .setCancelable(false)
                .create()
            loadingDialog.show()

            val formats = VideoDownloader.getFormats(video.id)
            loadingDialog.dismiss()

            if (formats.isEmpty()) {
                AlertDialog.Builder(this@HomeActivity)
                    .setTitle(getString(R.string.download_unavailable_title))
                    .setMessage(getString(R.string.download_unavailable_msg))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                return@launch
            }

            val labels = formats.map { f ->
                val sizeMb = if (f.contentLength > 0) " (~${f.contentLength / 1_048_576} MB)" else ""
                "${f.qualityLabel}$sizeMb"
            }.toTypedArray()

            var chosen = 0
            AlertDialog.Builder(this@HomeActivity)
                .setTitle(getString(R.string.download_select_quality))
                .setSingleChoiceItems(labels, 0) { _, which -> chosen = which }
                .setPositiveButton(getString(R.string.download_btn)) { _, _ ->
                    val format = formats[chosen]
                    VideoDownloader.enqueueDownload(this@HomeActivity, format, video.id, video.title)
                    Toast.makeText(
                        this@HomeActivity,
                        getString(R.string.download_started, format.qualityLabel),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    // -------------------------------------------------------------------------
    // MENU

    private fun showOverflowMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_home, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_manage_videos -> {
                    showPinGate { startActivity(Intent(this, ManageVideosActivity::class.java)) }
                    true
                }
                R.id.action_manage_channels -> {
                    showPinGate { startActivity(Intent(this, ManageChannelsActivity::class.java)) }
                    true
                }
                R.id.action_clear_cache -> {
                    clearWebData()
                    Toast.makeText(this, R.string.cache_cleared, Toast.LENGTH_SHORT).show()
                    true
                }
                R.id.action_edu_advantages -> {
                    val view = layoutInflater.inflate(R.layout.dialog_advantages, null)
                    view.findViewById<android.widget.TextView>(R.id.tv_advantages).text =
                        Html.fromHtml(getString(R.string.advantages_content), Html.FROM_HTML_MODE_LEGACY)
                    AlertDialog.Builder(this)
                        .setTitle(R.string.advantages_title)
                        .setView(view)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                    true
                }
                R.id.action_blocked_content -> {
                    startActivity(Intent(this, BlockedContentActivity::class.java))
                    true
                }
                R.id.action_about -> {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.about_title)
                        .setMessage(R.string.about_message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showPinGate(onSuccess: () -> Unit) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val etPin = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_enter)
        }
        val tvForgot = TextView(this).apply {
            text = getString(R.string.pin_forgot)
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@HomeActivity, R.color.colorPrimary))
            setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
            setOnClickListener { showRecoveryPinDialog(onSuccess) }
        }
        container.addView(etPin)
        container.addView(tvForgot)

        AlertDialog.Builder(this)
            .setTitle(R.string.pin_title)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (blockRepo.checkPin(etPin.text.toString())) {
                    notifPrefs.pinFailCount = 0
                    onSuccess()
                } else {
                    Toast.makeText(this, R.string.pin_wrong, Toast.LENGTH_SHORT).show()
                    val failCount = notifPrefs.pinFailCount + 1
                    notifPrefs.pinFailCount = failCount
                    if (notifPrefs.isConfigured() && notifPrefs.notifyPinFail
                            && failCount >= notifPrefs.pinFailThreshold) {
                        notifPrefs.pinFailCount = 0
                        lifecycleScope.launch {
                            emailMgr.sendEvent(
                                emailMgr.buildEvent(
                                    EmailNotificationManager.EventType.PIN_FAIL,
                                    "$failCount consecutive wrong PIN attempts"
                                )
                            )
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showRecoveryPinDialog(onSuccess: () -> Unit) {
        if (blockRepo.getRecoveryPin().isBlank()) {
            Toast.makeText(this, R.string.pin_recovery_not_set, Toast.LENGTH_LONG).show()
            return
        }
        val etRecovery = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_recovery_enter)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_recovery_title)
            .setView(etRecovery)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (blockRepo.checkRecoveryPin(etRecovery.text.toString())) {
                    notifPrefs.pinFailCount = 0
                    onSuccess()
                } else {
                    Toast.makeText(this, R.string.pin_wrong, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun clearWebData() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }
}
