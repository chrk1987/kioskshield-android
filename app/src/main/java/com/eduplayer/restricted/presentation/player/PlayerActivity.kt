package com.android.kiosk.presentation.player

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.ContextMenu
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import com.android.kiosk.data.download.VideoDownloader
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.android.kiosk.R
import com.android.kiosk.data.repository.BlockRepository
import com.android.kiosk.security.AntiBypassManager
import com.android.kiosk.security.KioskManager

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_VIDEO_ID        = "extra_video_id"
        const val EXTRA_VIDEO_TITLE     = "extra_video_title"
        const val EXTRA_PLAYLIST_IDS    = "extra_playlist_ids"
        const val EXTRA_PLAYLIST_TITLES = "extra_playlist_titles"
        const val EXTRA_PLAYLIST_INDEX  = "extra_playlist_index"
        private const val CONTROLS_HIDE_DELAY_MS = 3000L
        private const val PREFS_PLAYER  = "edu_player_settings"
        private const val KEY_DATA_SAVER = "data_saver"
        private const val KEY_AUTOPLAY   = "autoplay"
    }

    private lateinit var webView          : WebView
    private lateinit var videoView        : VideoView
    private lateinit var progressBar      : ProgressBar
    private lateinit var errorView        : TextView
    private lateinit var kioskManager     : KioskManager
    private lateinit var antiBypass       : AntiBypassManager
    private lateinit var blockRepo        : BlockRepository

    private lateinit var controlsBrightness: LinearLayout
    private lateinit var controlsRight     : LinearLayout
    private lateinit var btnFullscreen     : ImageButton
    private lateinit var btnDataSaver      : ImageButton
    private lateinit var btnPrev           : ImageButton
    private lateinit var btnNext           : ImageButton
    private lateinit var btnAutoPlay       : ImageButton
    private lateinit var btnLock           : ImageButton

    private val hideHandler = Handler(Looper.getMainLooper())
    private lateinit var gestureDetector: GestureDetector

    private var isFullscreen    = true
    private var rotationState   = 0
    private var isPlayerLocked  = false

    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val playerPrefs  by lazy { getSharedPreferences(PREFS_PLAYER, MODE_PRIVATE) }

    private var dataSaverEnabled: Boolean
        get()      = playerPrefs.getBoolean(KEY_DATA_SAVER, false)
        set(value) { playerPrefs.edit().putBoolean(KEY_DATA_SAVER, value).apply() }

    private var autoPlayEnabled: Boolean
        get()      = playerPrefs.getBoolean(KEY_AUTOPLAY, false)
        set(value) { playerPrefs.edit().putBoolean(KEY_AUTOPLAY, value).apply() }

    private var playlistIds    : ArrayList<String> = arrayListOf()
    private var playlistTitles : ArrayList<String> = arrayListOf()
    private var currentIndex   : Int               = 0

    private var currentVideoId: String? = null
    // Guards against YouTube firing state=0 on load failure (error 152/153) triggering autoplay
    private var hasVideoStartedPlaying = false

    // Enter kiosk exactly once: before startLockTask, WebView renderer must be ready.
    // After unpinning, kioskModeEntered stays true but we're no longer in lock task,
    // so back button can navigate to HomeActivity.
    private var kioskModeEntered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        supportActionBar?.hide()

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        progressBar        = findViewById(R.id.progress_bar)
        errorView          = findViewById(R.id.tv_error)
        webView            = findViewById(R.id.web_view)
        videoView          = findViewById(R.id.video_view_local)
        controlsBrightness = findViewById(R.id.controls_brightness)
        controlsRight      = findViewById(R.id.controls_right)
        btnFullscreen      = findViewById(R.id.btn_fullscreen)
        btnDataSaver       = findViewById(R.id.btn_data_saver)
        btnPrev            = findViewById(R.id.btn_prev)
        btnNext            = findViewById(R.id.btn_next)
        btnAutoPlay        = findViewById(R.id.btn_autoplay)
        btnLock            = findViewById(R.id.btn_lock)

        kioskManager = KioskManager(this)
        antiBypass   = AntiBypassManager(this)
        blockRepo    = BlockRepository(this)

        // Build playlist from Intent extras
        val extras = intent
        playlistIds    = extras.getStringArrayListExtra(EXTRA_PLAYLIST_IDS)    ?: arrayListOf()
        playlistTitles = extras.getStringArrayListExtra(EXTRA_PLAYLIST_TITLES) ?: arrayListOf()
        currentIndex   = extras.getIntExtra(EXTRA_PLAYLIST_INDEX, 0)

        val singleId = extras.getStringExtra(EXTRA_VIDEO_ID)
        if (playlistIds.isEmpty() && !singleId.isNullOrBlank()) {
            playlistIds.add(singleId)
            playlistTitles.add(extras.getStringExtra(EXTRA_VIDEO_TITLE) ?: "")
        }

        setupControls()
        applyWindowInsets()
        configureWebView()
        antiBypass.applyWebViewRestrictions(webView)
        antiBypass.applyActivityRestrictions()

        updateDataSaverIcon()
        updateAutoPlayIcon()
        updateLockIcon()

        val videoId = if (playlistIds.isNotEmpty()) playlistIds.getOrNull(currentIndex) else singleId
        currentVideoId = videoId
        if (!videoId.isNullOrBlank()) loadVideo(videoId)
        else showError(getString(R.string.error_invalid_url))
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        if (!kioskModeEntered) {
            kioskModeEntered = true
            kioskManager.enterKioskMode()
        } else if (kioskManager.isInLockTaskMode()) {
            kioskManager.hideSystemUI()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) kioskManager.hideSystemUI()
    }

    override fun onPause()   { super.onPause();   webView.onPause() }

    override fun onDestroy() {
        hideHandler.removeCallbacksAndMessages(null)
        webView.run { stopLoading(); clearHistory(); clearCache(true); destroy() }
        videoView.stopPlayback()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isPlayerLocked) {
            showUnlockPinDialog(onUnlocked = null)
            return
        }
        // Do NOT stopLockTask() here — Lock Task is owned by KioskHomeActivity.
        // Stopping it here would drop the kiosk lock for the entire back stack,
        // leaving HomeActivity exposed with a live navigation bar.
        kioskManager.hideSystemUI()
        finish()
    }

    override fun onCreateContextMenu(menu: ContextMenu, v: View, info: ContextMenu.ContextMenuInfo?) {
        // suppress
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    // =========================================================================
    // CONTROLS
    // =========================================================================

    private fun setupControls() {
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (!isTouchInAnyPanel(e)) toggleControls()
                return true
            }
        })

        findViewById<ImageButton>(R.id.btn_brightness_decrease).setOnClickListener {
            onBrightnessDecrease(); resetHideTimer()
        }
        findViewById<ImageButton>(R.id.btn_brightness_increase).setOnClickListener {
            onBrightnessIncrease(); resetHideTimer()
        }
        findViewById<ImageButton>(R.id.btn_volume_down).setOnClickListener {
            onVolumeDown(); resetHideTimer()
        }
        findViewById<ImageButton>(R.id.btn_volume_up).setOnClickListener {
            onVolumeUp(); resetHideTimer()
        }
        findViewById<ImageButton>(R.id.btn_rotation).setOnClickListener {
            onRotation(); resetHideTimer()
        }
        btnFullscreen.setOnClickListener { onFullscreen() }
        btnDataSaver.setOnClickListener  { onDataSaverToggle(); resetHideTimer() }
        btnPrev.setOnClickListener       { onPrev(); resetHideTimer() }
        btnNext.setOnClickListener       { onNext(); resetHideTimer() }
        btnAutoPlay.setOnClickListener   { onAutoPlayToggle(); resetHideTimer() }
        btnLock.setOnClickListener       { onLockToggle() }
    }

    private fun applyWindowInsets() {
        val root = findViewById<FrameLayout>(R.id.player_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val dp8  = (8 * resources.displayMetrics.density).toInt()

            controlsBrightness.layoutParams =
                (controlsBrightness.layoutParams as FrameLayout.LayoutParams).also {
                    it.leftMargin = bars.left + dp8
                }

            controlsRight.layoutParams =
                (controlsRight.layoutParams as FrameLayout.LayoutParams).also {
                    it.rightMargin = bars.right + dp8
                }

            insets
        }
    }

    private fun showControls() {
        controlsBrightness.visibility = View.VISIBLE
        controlsRight.visibility      = View.VISIBLE
        updateNavButtonState()
        if (!isPlayerLocked) resetHideTimer()
    }

    private fun hideControls() {
        if (isPlayerLocked) return   // keep panels visible while locked
        controlsBrightness.visibility = View.GONE
        controlsRight.visibility      = View.GONE
    }

    private fun toggleControls() {
        if (controlsRight.visibility == View.VISIBLE) hideControls() else showControls()
    }

    private fun resetHideTimer() {
        hideHandler.removeCallbacksAndMessages(null)
        hideHandler.postDelayed(::hideControls, CONTROLS_HIDE_DELAY_MS)
    }

    private fun updateNavButtonState() {
        btnPrev.alpha = if (currentIndex > 0) 1f else 0.35f
        btnNext.alpha = if (currentIndex < playlistIds.size - 1) 1f else 0.35f
    }

    private fun isTouchInAnyPanel(ev: MotionEvent) =
        isTouchInView(controlsBrightness, ev) || isTouchInView(controlsRight, ev)

    private fun isTouchInView(view: View, ev: MotionEvent): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return ev.rawX >= loc[0] && ev.rawX <= loc[0] + view.width &&
               ev.rawY >= loc[1] && ev.rawY <= loc[1] + view.height
    }

    // =========================================================================
    // CONTROL ACTIONS
    // =========================================================================

    private fun onBrightnessDecrease() {
        val lp  = window.attributes
        val cur = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
        lp.screenBrightness = (cur - 0.15f).coerceIn(0.05f, 1.0f)
        window.attributes = lp
    }

    private fun onBrightnessIncrease() {
        val lp  = window.attributes
        val cur = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
        lp.screenBrightness = (cur + 0.15f).coerceIn(0.05f, 1.0f)
        window.attributes = lp
    }

    private fun onVolumeDown() {
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI
        )
    }

    private fun onVolumeUp() {
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI
        )
    }

    private fun onRotation() {
        rotationState = (rotationState + 1) % 3
        requestedOrientation = when (rotationState) {
            1    -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2    -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }

    private fun onFullscreen() {
        isFullscreen = !isFullscreen
        if (isFullscreen) {
            kioskManager.hideSystemUI()
            btnFullscreen.setImageResource(R.drawable.ic_fullscreen_exit)
        } else {
            kioskManager.showSystemUI()
            btnFullscreen.setImageResource(R.drawable.ic_fullscreen)
        }
        resetHideTimer()
    }

    private fun onDataSaverToggle() {
        dataSaverEnabled = !dataSaverEnabled
        updateDataSaverIcon()
        // Inject quality change directly — no page reload needed
        val qualityArgs = if (dataSaverEnabled) "'small','medium'" else "'hd720','hd1080'"
        webView.evaluateJavascript("""
            (function() {
                var f = document.querySelector('iframe');
                if (f && f.contentWindow) {
                    f.contentWindow.postMessage(
                        JSON.stringify({event:'command',func:'setPlaybackQualityRange',args:[$qualityArgs]}),
                        'https://www.youtube-nocookie.com'
                    );
                }
            })();
        """.trimIndent(), null)
    }

    private fun updateDataSaverIcon() {
        val color = if (dataSaverEnabled)
            resources.getColor(R.color.dataSaverActive, theme)
        else
            Color.WHITE
        btnDataSaver.imageTintList = ColorStateList.valueOf(color)
    }

    private fun onPrev() {
        if (currentIndex > 0) {
            currentIndex--
            loadVideo(playlistIds[currentIndex]).also { currentVideoId = playlistIds[currentIndex] }
        }
    }

    private fun onNext() {
        if (currentIndex < playlistIds.size - 1) {
            currentIndex++
            currentVideoId = playlistIds[currentIndex]
            loadVideo(playlistIds[currentIndex])
        }
    }

    private fun onAutoPlayToggle() {
        autoPlayEnabled = !autoPlayEnabled
        updateAutoPlayIcon()
        Toast.makeText(
            this,
            if (autoPlayEnabled) R.string.autoplay_on else R.string.autoplay_off,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateAutoPlayIcon() {
        val color = if (autoPlayEnabled)
            resources.getColor(R.color.autoPlayActive, theme)
        else
            Color.WHITE
        btnAutoPlay.imageTintList = ColorStateList.valueOf(color)
    }

    private fun onLockToggle() {
        if (isPlayerLocked) {
            showUnlockPinDialog(onUnlocked = null)
        } else {
            isPlayerLocked = true
            updateLockIcon()
            showControls()
            Toast.makeText(this, R.string.player_locked, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateLockIcon() {
        btnLock.setImageResource(
            if (isPlayerLocked) R.drawable.ic_lock else R.drawable.ic_lock_open
        )
        btnLock.imageTintList = ColorStateList.valueOf(
            if (isPlayerLocked)
                resources.getColor(R.color.lockedTint, theme)
            else
                Color.WHITE
        )
    }

    private fun showUnlockPinDialog(onUnlocked: (() -> Unit)?) {
        val etPin = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_enter)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_title)
            .setView(etPin)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (blockRepo.checkPin(etPin.text.toString())) {
                    isPlayerLocked = false
                    updateLockIcon()
                    onUnlocked?.invoke()
                } else {
                    Toast.makeText(this, R.string.pin_wrong, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // =========================================================================
    // WEBVIEW
    // =========================================================================

    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled                = true
            domStorageEnabled                = true
            loadWithOverviewMode             = true
            useWideViewPort                  = true
            builtInZoomControls              = false
            displayZoomControls              = false
            setSupportZoom(false)
            allowFileAccess                  = false
            allowContentAccess               = false
            @Suppress("DEPRECATION")
            savePassword                     = false
            saveFormData                     = false
            cacheMode                        = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            userAgentString = "Mozilla/5.0 (Linux; Android 10; Pixel 4) " +
                              "AppleWebKit/537.36 (KHTML, like Gecko) " +
                              "Chrome/124.0.0.0 Mobile Safari/537.36"
        }

        webView.addJavascriptInterface(YouTubeBridge(), "AndroidBridge")
        webView.webViewClient  = SecureWebViewClient(this, progressBar, errorView)
        webView.webChromeClient = SecureChromeClient(progressBar)
        webView.setOnLongClickListener { true }
        webView.isLongClickable = false

        CookieManager.getInstance().removeAllCookies(null)
        webView.clearCache(true)
        webView.clearHistory()
    }

    // =========================================================================
    // VIDEO LOADING
    // =========================================================================

    private fun loadVideo(videoId: String) {
        hasVideoStartedPlaying = false
        val localUri = VideoDownloader.getDownloadedFileUri(this, videoId)
        if (localUri != null) {
            loadLocalVideo(localUri)
            return
        }
        if (!isNetworkAvailable()) {
            showError(getString(R.string.error_no_internet))
            return
        }
        webView.loadDataWithBaseURL(
            "https://www.youtube-nocookie.com",
            buildPlayerPage(videoId),
            "text/html",
            "UTF-8",
            null
        )
    }

    private fun loadLocalVideo(uri: android.net.Uri) {
        progressBar.visibility = View.GONE
        webView.visibility     = View.GONE
        videoView.visibility   = View.VISIBLE

        val mc = MediaController(this)
        mc.setAnchorView(videoView)
        videoView.setMediaController(mc)
        videoView.setVideoURI(uri)
        videoView.setOnPreparedListener { mp: MediaPlayer ->
            mp.isLooping = false
            videoView.start()
        }
        videoView.setOnCompletionListener {
            if (autoPlayEnabled) runOnUiThread { onNext() }
        }
        videoView.setOnErrorListener { _, _, _ ->
            showError(getString(R.string.error_video_load_failed))
            true
        }
        videoView.requestFocus()
    }

    private fun buildPlayerPage(videoId: String): String {
        val baseParams = "rel=0&playsinline=1&controls=1&modestbranding=1&autoplay=1" +
                         "&origin=https://www.youtube-nocookie.com&enablejsapi=1"
        val embedUrl   = "https://www.youtube-nocookie.com/embed/$videoId?$baseParams"
        val dsEnabled  = dataSaverEnabled.toString() // "true" / "false" — injected as JS literal

        return """<!DOCTYPE html>
<html>
<head>
  <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
  <style>
    * { margin:0; padding:0; box-sizing:border-box; }
    html, body { width:100%; height:100%; background:#000; overflow:hidden; }
    iframe { position:absolute; top:0; left:0; width:100%; height:100%; border:0; }
  </style>
</head>
<body>
  <iframe
    src="$embedUrl"
    allow="autoplay; fullscreen; picture-in-picture; encrypted-media"
    allowfullscreen>
  </iframe>
  <script>
    var linked   = false;
    var attempts = 0;
    var dsEnabled = $dsEnabled;

    // Ping YouTube's iframe every 500 ms until it responds (subscription confirmed).
    // Two fixed timeouts were unreliable: if the iframe loads after the last timeout
    // the subscription is never established and no state events arrive.
    var pingHandle = setInterval(function() {
      if (linked || ++attempts > 40) { clearInterval(pingHandle); return; }
      var f = document.querySelector('iframe');
      if (f && f.contentWindow)
        f.contentWindow.postMessage(JSON.stringify({event:'listening', id:'p1'}),
                                    'https://www.youtube-nocookie.com');
    }, 500);

    window.addEventListener('message', function(e) {
      if (!e.data) return;
      try {
        var d = typeof e.data === 'string' ? JSON.parse(e.data) : e.data;

        if (d.event && !linked) {
          linked = true;
          if (dsEnabled) {
            var f = document.querySelector('iframe');
            if (f && f.contentWindow)
              f.contentWindow.postMessage(
                JSON.stringify({event:'command', func:'setPlaybackQualityRange',
                                args:['small','medium']}),
                'https://www.youtube-nocookie.com');
          }
        }

        var state = -1;
        if (d.event === 'onStateChange') {
          state = d.info;
        } else if ((d.event === 'infoDelivery' || d.event === 'initialDelivery') &&
                    d.info && typeof d.info.playerState === 'number') {
          // initialDelivery carries the current state when subscription is established
          // mid-playback — handle it so hasVideoStartedPlaying is set correctly.
          state = d.info.playerState;
        }
        if (state !== -1) AndroidBridge.onVideoStateChange(state);
      } catch(ex) {}
    });
  </script>
</body>
</html>"""
    }

    // =========================================================================
    // JAVASCRIPT BRIDGE
    // =========================================================================

    inner class YouTubeBridge {
        @JavascriptInterface
        fun onVideoStateChange(state: Int) {
            when (state) {
                1 -> hasVideoStartedPlaying = true
                0 -> if (autoPlayEnabled && hasVideoStartedPlaying) {
                    runOnUiThread { onNext() }
                }
            }
        }
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    private fun showError(message: String) {
        progressBar.visibility = View.GONE
        errorView.text = message
        errorView.visibility = View.VISIBLE
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            cm.getNetworkCapabilities(cm.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } else {
            @Suppress("DEPRECATION")
            cm.activeNetworkInfo?.isConnected == true
        }
    }
}
