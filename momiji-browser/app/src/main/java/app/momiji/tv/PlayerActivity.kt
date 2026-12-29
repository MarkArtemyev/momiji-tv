package app.momiji.tv

import android.app.Activity
import android.app.AlertDialog
import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.graphics.Typeface
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommands
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as PlayerUi
import app.momiji.tv.PlayerPreferencePolicy.Kind
import java.net.URI
import java.util.Locale

/** Optional native playback for discoverable HTTP media; the web player remains the fallback. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerActivity : Activity(), RemoteControl.Target {
    private lateinit var view: PlayerView
    private lateinit var root: FrameLayout
    private lateinit var cursor: CursorView
    private lateinit var menu: TextView
    private lateinit var frameRate: FrameRateMatcher
    private var progressStore: PlaybackStore? = null
    private lateinit var homeHistory: HomeHistoryClient
    private lateinit var trackPreferences: PlayerTrackPreferences
    private var historySession: HomeHistoryClient.Session? = null
    private var historyResolved = false
    private var playbackScope = PlaybackScopePolicy.PENDING
    private var capturedProfile: String? = null
    private var capturedPage: String? = null
    private var started=false
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var position = 0L
    private var resumePlayback = true
    private var errorShown = false
    private var foreground = false
    private var seekOnReady = true
    private var handoffPending = true
    private var rewound = false
    private var preparedAt = 0L
    private var firstFrameMs = -1L
    private var bandwidthEstimate = 0L
    private var stats = PlaybackStatsListener(false, null)
    private var optionsDialog: AlertDialog? = null
    private var nextEpisodeDialog: AlertDialog? = null
    private var nextEpisodeAt = 0L
    private var pointerActive = false
    private var pointerX = Float.NaN
    private var pointerY = Float.NaN

    private val checkpoint = object : Runnable {
        override fun run() {
            if (!foreground) return
            saveProgress()
            root.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        handoffPending = state?.getBoolean("handoff_pending", true) ?: true
        rewound = state?.getBoolean("rewound", false) ?: false
        val uri = Uri.parse(intent.getStringExtra("url").orEmpty())
        if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) { finish(); return }
        val page = intent.getStringExtra("page")
        val saved = state?.let { PlaybackScopePolicy.Snapshot(it.getString("playback_scope"),
            it.getString("captured_profile"),it.getString("captured_page"),it.getLong("position").coerceAtLeast(0)) }
        val request = PlaybackScopePolicy.request(saved,page)
        val title = intent.getStringExtra("title").orEmpty()
        val episode = runCatching { PlaybackIdentity.episodeLabel(URI(uri.toString())) }.getOrNull()
        homeHistory = HomeHistoryClient(this)
        homeHistory.resolve(page,if (episode != null) "$episode · $title" else title,request.profile,
            captureActive=request.kind == PlaybackScopePolicy.RequestKind.FRESH,
            contentId=PlaybackIdentity.id(uri.toString()), details=intent.getBundleExtra("cinema_details")) { result ->
            if (isDestroyed || isFinishing) return@resolve
            val decision=PlaybackScopePolicy.decide(request,saved,uri.toString(),page,result.home,
                result.session?.profile,result.session?.page)
            historySession=result.session.takeIf { decision.useSession }
            capturedProfile=historySession?.profile
            capturedPage=historySession?.page
            playbackScope=decision.scope
            trackPreferences = PlayerTrackPreferences(this,
                PlayerPreferencePolicy.siteKey(page ?: uri.toString(), capturedProfile, decision.standalone))
            progressStore=decision.localKey?.let { PlaybackStore(this,it) }
            if (decision.standalone) migrateStandaloneProgress(uri.toString())
            position=when {
                decision.restorePosition -> saved?.position ?: 0L
                historySession != null -> historySession!!.position
                else -> progressStore?.position() ?: 0L
            }
            historyResolved=true
            if (started) startPlayer()
        }
        resumePlayback = state?.getBoolean("playing", true) ?: true
        view = PlayerView(this).apply {
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            controllerShowTimeoutMs = 4000
            setControllerAnimationEnabled(ValueAnimator.areAnimatorsEnabled())
            findViewById<View>(PlayerUi.id.exo_controls_background)?.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xbf071327.toInt(), 0x09071327, 0x00071327, 0x12071327, 0xc5071327.toInt()))
            // Both the TV menu and Media3's shortcuts go through the same track selection.
            findViewById<View>(PlayerUi.id.exo_subtitle)?.setOnClickListener { showTracks(Kind.TEXT) }
            findViewById<View>(PlayerUi.id.exo_settings)?.setOnClickListener { showOptions() }
            findViewById<View>(PlayerUi.id.exo_bottom_bar)?.setBackgroundColor(getColor(R.color.player_rail))
            findViewById<TextView>(PlayerUi.id.exo_position)?.setTextColor(getColor(R.color.snow))
            findViewById<TextView>(PlayerUi.id.exo_duration)?.setTextColor(getColor(R.color.hint))
            (findViewById<View>(PlayerUi.id.exo_progress) as? DefaultTimeBar)?.apply {
                setPlayedColor(getColor(R.color.vermilion))
                setBufferedColor(getColor(R.color.player_available))
                setUnplayedColor(getColor(R.color.player_remaining))
                setScrubberColor(getColor(R.color.snow))
            }
        }
        frameRate = FrameRateMatcher(this, view)
        root = FrameLayout(this)
        cursor = CursorView(this, null)
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        root.addView(cursor, FrameLayout.LayoutParams(-1, -1))
        val d = resources.displayMetrics.density
        menu = TextView(this).apply {
            setText(R.string.video_menu)
            setBackgroundResource(R.drawable.chip_bg)
            setTextColor(getColorStateList(R.color.chip_fg))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_tune, 0, 0, 0)
            compoundDrawableTintList = getColorStateList(R.color.chip_fg)
            compoundDrawablePadding = (9 * d).toInt()
            minHeight = (48 * d).toInt()
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding((18 * d).toInt(), (12 * d).toInt(), (18 * d).toInt(), (12 * d).toInt())
            isFocusable = true
            isClickable = true
            setOnFocusChangeListener { _, focused ->
                scaleX = if (focused) 1.05f else 1f
                scaleY = scaleX
            }
            setOnClickListener { showOptions() }
        }
        root.addView(menu, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = (18 * d).toInt(); rightMargin = (18 * d).toInt()
        })
        val heading = TextView(this).apply {
            text = title.take(160)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(getColor(R.color.snow))
            setShadowLayer(5 * d, 0f, d, 0xdd071327.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(heading, FrameLayout.LayoutParams(-1, (48 * d).toInt(), Gravity.TOP or Gravity.START).apply {
            topMargin = (18 * d).toInt()
            marginStart = (26 * d).toInt()
            marginEnd = (245 * d).toInt()
        })
        cursor.bringToFront()
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            val visible = visibility == View.VISIBLE
            if (!visible && menu.hasFocus()) view.requestFocus()
            menu.isFocusable = visible
            menu.isClickable = visible
            fadeOverlay(heading, visible)
            fadeOverlay(menu, visible)
        })
        heading.visibility = View.INVISIBLE
        menu.visibility = View.INVISIBLE
        setContentView(root)
        view.requestFocus()
    }

    private fun fadeOverlay(overlay: View, visible: Boolean) {
        overlay.animate().cancel()
        val target = if (visible) 1f else 0f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            overlay.visibility = if (visible) View.VISIBLE else View.INVISIBLE
            overlay.alpha = target
            return
        }
        if (visible && overlay.visibility != View.VISIBLE) {
            overlay.alpha = 0f
            overlay.visibility = View.VISIBLE
        }
        overlay.animate().alpha(target).setDuration(if (visible) 160L else 270L)
            .withEndAction { if (!visible) overlay.visibility = View.INVISIBLE }.start()
    }

    /** Previous versions hashed the complete URL, first without a scope and later with one.
     *  Only look up these keys when Home is genuinely absent. */
    private fun migrateStandaloneProgress(source: String) {
        val target=progressStore ?: return
        for (key in listOf("standalone|$source", source)) {
            val old=PlaybackStore(this,key)
            val previous=old.position()
            if (previous > 0) {
                if (target.position() == 0L) target.save(previous,Long.MAX_VALUE)
                old.clear()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        started=true
        startPlayer()
    }
    private fun startPlayer() {
        if (!::view.isInitialized || !historyResolved || player != null) return
        errorShown = false
        seekOnReady = true
        firstFrameMs = -1L
        bandwidthEstimate = 0L
        stats = PlaybackStatsListener(false, null)
        val stream = intent.getStringExtra("url") ?: return
        val http = MediaNetwork.httpFactory(this, intent.getStringExtra("ua"), intent.getStringExtra("referer"),
            intent.getStringExtra("page"), stream)
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 1_000, 2_500)
            .setTargetBufferBytes(32 * 1024 * 1024)
            .setBackBuffer(5_000, true).build()
        player = frameRate.configure(ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true)))
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setLoadControl(load).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build().also { p ->
                view.player = p
                frameRate.attach(p)
                p.setAudioAttributes(AudioAttributes.DEFAULT, true)
                p.setHandleAudioBecomingNoisy(true)
                p.addAnalyticsListener(stats)
                p.addAnalyticsListener(object : AnalyticsListener {
                    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                        if (firstFrameMs < 0) {
                            firstFrameMs = (SystemClock.elapsedRealtime() - preparedAt).coerceAtLeast(0L)
                            if (BuildConfig.DEBUG) android.util.Log.d("MomijiPlayer", "First frame rendered")
                        }
                    }
                    override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
                        bandwidthEstimate = bitrateEstimate.coerceAtLeast(0L)
                    }
                })
                p.addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        if (started && !isFinishing) trackPreferences.restore(p, tracks)
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) { view.keepScreenOn = isPlaying }
                    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                            rewound = newPosition.positionMs < PlaybackHandoff.MIN_PROGRESS_MS &&
                                (rewound || oldPosition.positionMs >= PlaybackHandoff.MIN_PROGRESS_MS)
                        }
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY && seekOnReady) {
                            seekOnReady = false
                            val session = historySession
                            if (session != null && session.legacyUpdated > 0 &&
                                !PlaybackHandoff.sameDuration(session.duration, p.duration)) {
                                // This older entry may belong to a different episode on the same page.
                                historySession = session.copy(legacyUpdated = 0, position = 0)
                                if (handoffPending) position = 0
                            }
                            if (handoffPending) {
                                val saved = position
                                position = PlaybackHandoff.start(saved, p.duration, intent.getBooleanExtra("from_home", false),
                                    stream, intent.getStringExtra("web_source"), intent.getIntExtra("web_choice_count", 1),
                                    intent.getLongExtra("web_position", -1), intent.getLongExtra("web_duration", -1))
                                if (foreground && saved > 0 && saved == position && p.isCurrentMediaItemSeekable && !p.isCurrentMediaItemLive) {
                                    val time = android.text.format.DateUtils.formatElapsedTime(position / 1_000)
                                    Toast.makeText(this@PlayerActivity, getString(R.string.playback_resume, time), Toast.LENGTH_SHORT).show()
                                }
                                handoffPending = false
                            }
                            if (!p.isCurrentMediaItemLive && p.isCurrentMediaItemSeekable &&
                                position > 0 && p.duration > position) p.seekTo(position)
                        }
                        if (playbackState == Player.STATE_ENDED && !seekOnReady && !p.isCurrentMediaItemLive) {
                            progressStore?.clear(); homeHistory.save(historySession,p.currentPosition,p.duration,ended=true)
                            if (intent.getBooleanExtra("has_next_episode", false)) showNextEpisode()
                        } else if (playbackState != Player.STATE_ENDED) {
                            nextEpisodeDialog?.dismiss()
                        }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        showPlayerError(error)
                    }
                })
                p.setMediaItem(MediaItem.Builder().setUri(stream)
                    .setMimeType(intent.getStringExtra("media_mime"))
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(intent.getStringExtra("title")?.take(200)).build())
                    .build())
                mediaSession = MediaSession.Builder(this, p)
                    .setId("native-player-" + System.identityHashCode(this))
                    .setCallback(PlaybackSessionCallback)
                    .build()
                preparedAt = SystemClock.elapsedRealtime()
                p.prepare()
                p.playWhenReady = resumePlayback
            }
    }

    override fun onPause() {
        foreground = false
        stopCountdown()
        RemoteControl.detach(this)
        if (::root.isInitialized) root.removeCallbacks(checkpoint)
        saveProgress()
        if (BuildConfig.DEBUG) player?.let { p ->
            java.io.File(filesDir,"native-playback-check.json").writeText(org.json.JSONObject()
                .put("position",p.currentPosition).put("duration",p.duration).put("resumeTarget",position)
                .put("firstFrameMs",firstFrameMs).put("profileCaptured",historySession != null)
                .put("profile",capturedProfile).put("scope",playbackScope).toString())
        }
        // A pause held for a display mode change is not the viewer's pause.
        player?.let { val held = frameRate.cancelHold(); resumePlayback = it.playWhenReady || held; if (!seekOnReady) position = it.currentPosition; it.pause() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        RemoteControl.attach(this)
        player?.playWhenReady = resumePlayback
        player?.playerError?.let(::showPlayerError)
        if (::root.isInitialized) { root.removeCallbacks(checkpoint); root.postDelayed(checkpoint, 30_000) }
    }

    override fun onStop() {
        started=false
        optionsDialog?.dismiss()
        optionsDialog = null
        releasePlayer()
        super.onStop()
    }

    private fun releasePlayer() {
        if (::view.isInitialized) {
            view.keepScreenOn = false
            view.player = null
        }
        if (::frameRate.isInitialized) frameRate.detach()
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
    }

    private object PlaybackSessionCallback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (!controller.isTrusted) return MediaSession.ConnectionResult.reject()
            val commands = Player.Commands.Builder().addAll(
                Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA
            ).build()
            return MediaSession.ConnectionResult.accept(SessionCommands.EMPTY, commands)
        }
    }
    override fun onDestroy() {
        if (::homeHistory.isInitialized) homeHistory.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("position", if (seekOnReady) position else player?.currentPosition ?: position)
        outState.putBoolean("playing", if (foreground) player?.playWhenReady ?: resumePlayback else resumePlayback)
        outState.putBoolean("handoff_pending", handoffPending)
        outState.putBoolean("rewound", rewound)
        outState.putString("playback_scope",playbackScope)
        outState.putString("captured_profile",capturedProfile)
        outState.putString("captured_page",capturedPage)
        super.onSaveInstanceState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        optionsDialog?.takeIf { it.isShowing }?.let { return it.dispatchKeyEvent(event) }
        if (event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode == KeyEvent.KEYCODE_INFO) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                if (event.keyCode == KeyEvent.KEYCODE_INFO) showStats() else showOptions()
            }
            return true
        }
        if (navigationKey(event.keyCode)) { pointerActive = false; cursor.hideNow() }
        if (event.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE || event.keyCode == KeyEvent.KEYCODE_MEDIA_STOP) frameRate.cancelHold()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (::cursor.isInitialized && event.source and InputDevice.SOURCE_CLASS_POINTER != 0) {
            pointerActive = false
            cursor.hideNow()
            root.requestFocusFromTouch()
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::cursor.isInitialized && event.actionMasked == MotionEvent.ACTION_DOWN) {
            pointerActive = false
            cursor.hideNow()
        }
        return super.dispatchTouchEvent(event)
    }

    private fun saveProgress() {
        val p = player ?: return
        if (!historyResolved || seekOnReady || p.isCurrentMediaItemLive || !p.isCurrentMediaItemSeekable ||
            p.playbackState == Player.STATE_ENDED || p.duration <= 0 || !PlaybackHandoff.shouldSave(p.currentPosition, rewound)) return
        progressStore?.save(p.currentPosition, p.duration)
        homeHistory.save(historySession,p.currentPosition,p.duration)
    }

    private fun showPlayerError(error: PlaybackException) {
        if (!foreground || isFinishing || errorShown) return
        errorShown = true
        val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
        val status = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        val message = when {
            status in setOf(401, 403, 404, 410) -> R.string.playback_expired
            status != null && status >= 500 -> R.string.playback_server
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                causes.any { it is java.net.UnknownHostException || it is java.net.SocketTimeoutException ||
                    it is java.net.ConnectException || it is java.net.NoRouteToHostException } -> R.string.playback_network
            error.errorCode in PlaybackException.ERROR_CODE_DRM_UNSPECIFIED..PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED ->
                R.string.playback_drm
            error.errorCode in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> R.string.playback_format
            else -> R.string.player_error
        }
        val dialog = AlertDialog.Builder(this).setTitle(R.string.player_error_title).setMessage(message)
            .setNegativeButton(R.string.player_return) { _, _ -> finish() }.setOnCancelListener { finish() }
        if (message == R.string.playback_expired) {
            dialog.setPositiveButton(R.string.playback_reload) { _, _ -> setResult(RESULT_FIRST_USER); finish() }
            dialog.setNeutralButton(R.string.player_retry) { _, _ -> retryPlayback() }
        } else {
            dialog.setPositiveButton(R.string.player_retry) { _, _ -> retryPlayback() }
        }
        showDialog(dialog.create())
    }

    private fun retryPlayback() {
        val current = player ?: return
        if (!foreground || isFinishing) return
        if (!seekOnReady) position = current.currentPosition.coerceAtLeast(0)
        resumePlayback = frameRate.cancelHold() || current.playWhenReady
        releasePlayer()
        startPlayer()
    }

    private fun showDialog(dialog: AlertDialog) {
        if (!foreground || isFinishing) return
        optionsDialog?.dismiss()
        optionsDialog = dialog
        dialog.setOnDismissListener {
            if (nextEpisodeDialog === dialog) {
                stopCountdown()
                nextEpisodeDialog = null
            }
            if (optionsDialog === dialog) { optionsDialog = null; attachCursor(root) }
        }
        dialog.setOnKeyListener { _, key, event ->
            if (nextEpisodeDialog === dialog && (key == KeyEvent.KEYCODE_MEDIA_PAUSE ||
                key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || key == KeyEvent.KEYCODE_MEDIA_STOP)) {
                if (event.action == KeyEvent.ACTION_DOWN) stopCountdown()
                return@setOnKeyListener true
            }
            if (navigationKey(key)) { pointerActive = false; cursor.hideNow() }
            false
        }
        dialog.show()
        attachCursor(pointerTarget())
    }

    private fun navigationKey(key: Int) = key in intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)

    private fun pointerTarget(): ViewGroup = optionsDialog?.takeIf { it.isShowing }?.window?.decorView as? ViewGroup ?: root

    private fun attachCursor(surface: ViewGroup) {
        if (cursor.parent !== surface) {
            (cursor.parent as? ViewGroup)?.removeView(cursor)
            surface.addView(cursor, ViewGroup.LayoutParams(-1, -1))
        }
        cursor.bringToFront()
        surface.post { placeCursor(); if (pointerActive) cursor.show() else cursor.hideNow() }
    }

    /** Keep remote coordinates in the activity's coordinate space, including while a dialog owns the cursor. */
    private fun placeCursor() {
        if (!pointerX.isFinite()) { pointerX = root.width / 2f; pointerY = root.height / 2f }
        val origin = IntArray(2); val overlay = IntArray(2)
        root.getLocationOnScreen(origin); cursor.getLocationOnScreen(overlay)
        cursor.moveTo(pointerX + origin[0] - overlay[0], pointerY + origin[1] - overlay[1])
    }

    private fun pointerCoordinates(surface: View): Pair<Float, Float> {
        val origin = IntArray(2); val target = IntArray(2)
        root.getLocationOnScreen(origin); surface.getLocationOnScreen(target)
        return Pair(pointerX + origin[0] - target[0], pointerY + origin[1] - target[1])
    }

    private fun activatePointer(surface: ViewGroup) {
        pointerActive = true
        surface.requestFocusFromTouch()
        placeCursor()
        cursor.show()
    }

    private fun hover(surface: ViewGroup, scroll: Float = 0f) {
        val (x, y) = pointerCoordinates(surface)
        val now = SystemClock.uptimeMillis()
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coordinates = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x; this.y = y
            if (scroll != 0f) setAxisValue(MotionEvent.AXIS_VSCROLL, scroll)
        })
        val event = MotionEvent.obtain(now, now, if (scroll == 0f) MotionEvent.ACTION_HOVER_MOVE else MotionEvent.ACTION_SCROLL,
            1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        surface.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    private fun stopCountdown() {
        if (::root.isInitialized) root.removeCallbacks(nextTick)
        nextEpisodeAt = 0L
        nextEpisodeDialog?.setMessage(getString(R.string.player_next_manual))
    }

    private fun openNextEpisode() {
        if (!foreground || isFinishing || player?.playbackState != Player.STATE_ENDED ||
            !intent.getBooleanExtra("has_next_episode", false)) return
        stopCountdown()
        setResult(RESULT_FIRST_USER + 40)
        finish()
    }

    private val nextTick = object : Runnable {
        override fun run() {
            val dialog = nextEpisodeDialog ?: return
            if (!dialog.isShowing || !foreground || isFinishing || nextEpisodeAt == 0L) return
            val left = nextEpisodeAt - SystemClock.elapsedRealtime()
            if (left <= 0L) {
                if (dialog.window?.decorView?.hasWindowFocus() == true) openNextEpisode() else stopCountdown()
                return
            }
            dialog.setMessage(getString(R.string.player_next_countdown, (left + 999L) / 1000L))
            root.postDelayed(this, minOf(1000L, left))
        }
    }

    private fun showNextEpisode() {
        if (!foreground || isFinishing || nextEpisodeDialog?.isShowing == true) return
        val dialog = AlertDialog.Builder(this).setTitle(R.string.player_episode_finished)
            .setMessage(R.string.player_next_manual)
            .setPositiveButton(R.string.player_next_episode) { _, _ -> openNextEpisode() }
            .setNegativeButton(R.string.player_stay, null).create()
        nextEpisodeDialog = dialog
        showDialog(dialog)
        if (intent.getBooleanExtra("auto_next", false)) {
            // OK alone cancels the timer. Pause, BACK or backgrounding cancels it too.
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
            nextEpisodeAt = SystemClock.elapsedRealtime() + 10_000L
            nextTick.run()
        }
    }

    private fun showOptions() {
        val p = player ?: return
        val actions = mutableListOf<Pair<Int, () -> Unit>>()
        fun option(label: Int, action: () -> Unit) { actions.add(label to action) }
        option(R.string.video_quality) { showTracks(Kind.VIDEO) }
        option(R.string.player_audio) { showTracks(Kind.AUDIO) }
        option(R.string.player_subtitles) { showTracks(Kind.TEXT) }
        option(R.string.player_speed) { showSpeed() }
        option(R.string.video_restart) {
            handoffPending = false
            progressStore?.clear()
            homeHistory.forget(historySession)
            position = 0L
            p.seekToDefaultPosition()
            p.play()
        }
        option(R.string.remote_title) { RemoteControl.showPairing(this) }
        option(R.string.video_stats) { showStats() }
        option(R.string.player_reset) {
            trackPreferences.reset(p)
            Toast.makeText(this, R.string.player_reset_done, Toast.LENGTH_SHORT).show()
        }
        showDialog(AlertDialog.Builder(this).setTitle(R.string.video_options)
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, choice -> actions[choice].second() }
            .setNegativeButton(android.R.string.cancel, null).create())
    }

    private fun showSpeed() {
        val p = player ?: return
        val rates = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        val labels = rates.map { if (it == 1f) getString(R.string.player_default_speed) else "${it.toString().replace('.', ',')}×" }
        showDialog(AlertDialog.Builder(this).setTitle(R.string.player_speed)
            .setSingleChoiceItems(labels.toTypedArray(), rates.indexOf(p.playbackParameters.speed)) { dialog, index ->
                p.setPlaybackSpeed(rates[index])
                dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel, null).create())
    }

    private fun formatLabel(format: Format): String {
        val size = if (format.height > 0) "${format.height}p" else format.sampleMimeType?.substringAfter('/') ?: getString(R.string.video_unknown)
        val fps = if (format.frameRate > 0) " · ${FrameRatePlan.number(format.frameRate)} fps" else ""
        val rate = if (format.bitrate > 0) " · ${getString(R.string.video_mbps, format.bitrate / 1_000_000.0)}" else ""
        return size + fps + rate
    }

    private fun trackLabel(kind: Kind, format: Format, index: Int): String {
        if (kind == Kind.VIDEO) return formatLabel(format)
        val parts = mutableListOf<String>()
        val language = format.language?.takeUnless { it.isBlank() || it == "und" }
        language?.let {
            val ru = Locale.forLanguageTag("ru")
            val name = Locale.forLanguageTag(it).getDisplayName(ru)
            parts += name.ifBlank { it }.replaceFirstChar { c -> c.titlecase(ru) }
        }
        format.label?.trim()?.take(64)?.takeIf { label ->
            label.isNotBlank() && parts.none { it.equals(label, ignoreCase = true) }
        }?.let { parts += it }
        if (parts.isEmpty()) parts += getString(R.string.video_track, index + 1)
        if (format.roleFlags and C.ROLE_FLAG_COMMENTARY != 0) parts += getString(R.string.player_commentary)
        if (format.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0) parts += getString(R.string.player_audio_description)
        if (kind == Kind.TEXT && format.selectionFlags and C.SELECTION_FLAG_FORCED != 0)
            parts += getString(R.string.player_forced)
        if (kind == Kind.AUDIO && format.channelCount > 0)
            parts += getString(R.string.player_channels, format.channelCount)
        return parts.joinToString(" · ")
    }

    private fun showTracks(kind: Kind) {
        val p = player ?: return
        val choices = trackPreferences.choices(p.currentTracks, kind)
        val title = when (kind) {
            Kind.VIDEO -> R.string.video_quality
            Kind.AUDIO -> R.string.player_audio
            Kind.TEXT -> R.string.player_subtitles
        }
        if (choices.isEmpty() && !trackPreferences.hasSaved(kind)) {
            val message = if (p.currentTracks.groups.isEmpty()) R.string.video_quality_loading else R.string.player_no_tracks
            showDialog(AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton(android.R.string.ok, null).create())
            return
        }
        val text = kind == Kind.TEXT
        val disabled = text && C.TRACK_TYPE_TEXT in p.trackSelectionParameters.disabledTrackTypes
        val overrides = p.trackSelectionParameters.overrides.values
        val current = choices.indexOfFirst { it.asOverride() in overrides }
        val auto = when {
            !disabled && current < 0 && trackPreferences.hasSaved(kind) -> R.string.player_match_unavailable
            !trackPreferences.canSave -> R.string.player_track_session
            capturedProfile == null -> R.string.player_track_standalone
            else -> R.string.player_track_note
        }
        val labels = mutableListOf(getString(R.string.video_quality_auto))
        if (text) labels += getString(R.string.player_text_off)
        val offset = labels.size
        val names = choices.mapIndexed { index, choice -> trackLabel(kind, choice.format, index) }
        val counts = names.groupingBy { it }.eachCount()
        names.forEachIndexed { index, label ->
            labels += if (counts.getValue(label) > 1) "$label · ${getString(R.string.video_track, index + 1)}" else label
        }
        val checked = when { disabled -> 1; current < 0 -> 0; else -> current + offset }
        val header = TextView(this).apply {
            val d = resources.displayMetrics.density
            setPadding((24*d).toInt(), (18*d).toInt(), (24*d).toInt(), (12*d).toInt())
            textSize = 15f
            setTextColor(getColor(R.color.hint))
            this.text = getString(title) + "\n" + getString(auto)
        }
        showDialog(AlertDialog.Builder(this).setCustomTitle(header)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                val result = trackPreferences.choose(p, kind, choices.getOrNull(which - offset), text && which == 1)
                dialog.dismiss()
                when (result) {
                    PlayerTrackPreferences.Result.SAVED -> Unit
                    PlayerTrackPreferences.Result.STALE ->
                        Toast.makeText(this, R.string.player_tracks_changed, Toast.LENGTH_SHORT).show()
                    PlayerTrackPreferences.Result.CURRENT_ONLY ->
                        Toast.makeText(this, R.string.player_current_only, Toast.LENGTH_LONG).show()
                }
            }.setNegativeButton(android.R.string.cancel, null).create())
    }

    private fun showStats() {
        val p = player ?: return
        val snapshot = stats.combinedPlaybackStats
        fun seconds(ms: Long) = if (ms >= 0) getString(R.string.video_seconds, ms / 1000.0) else getString(R.string.video_unknown)
        @Suppress("DEPRECATION")
        val refresh = (if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay)?.refreshRate
        val screen = when {
            refresh == null -> getString(R.string.video_unknown)
            !frameRate.active -> getString(R.string.video_screen, FrameRatePlan.number(refresh))
            else -> frameRate.requested?.let { getString(R.string.video_screen_matched, FrameRatePlan.number(refresh), FrameRatePlan.number(it)) }
                ?: getString(R.string.video_screen_measuring, FrameRatePlan.number(refresh))
        }
        val detail = getString(R.string.video_stats_values,
            seconds(firstFrameMs), p.videoFormat?.let(::formatLabel) ?: getString(R.string.video_unknown),
            seconds((p.bufferedPosition - p.currentPosition).coerceAtLeast(0L)), snapshot.totalRebufferCount,
            seconds(snapshot.totalRebufferTimeMs), snapshot.totalDroppedFrames,
            if (bandwidthEstimate > 0) getString(R.string.video_mbps, bandwidthEstimate / 1_000_000.0) else getString(R.string.video_unknown), screen)
        showDialog(AlertDialog.Builder(this).setTitle(R.string.video_stats).setMessage(detail)
            .setPositiveButton(android.R.string.ok, null).create())
    }

    /** Deliberately omit titles, origins, profile data, track labels and credentials.
     *  Read by the paired remote on the Android main thread only. */
    override fun remoteStatus(): org.json.JSONObject {
        val status = org.json.JSONObject().put("screen", "player")
        val p = player ?: return status.put("ready", false)
        val available = p.currentTracks.groups.filter { it.isSupported }.map { it.type }.toSet()
        val seekable = p.isCurrentMediaItemSeekable && !p.isCurrentMediaItemLive && p.duration > 0
        status.put("ready", p.playerError == null && p.playbackState != Player.STATE_IDLE)
            .put("playing", p.playWhenReady && p.playbackState != Player.STATE_ENDED)
            .put("seekable", seekable)
            .put("audio", C.TRACK_TYPE_AUDIO in available)
            .put("quality", C.TRACK_TYPE_VIDEO in available)
            .put("subtitles", C.TRACK_TYPE_TEXT in available)
            .put("next", nextEpisodeDialog?.isShowing == true)
        if (seekable) status.put("position", p.currentPosition.coerceIn(0L, p.duration)).put("duration", p.duration)
        return status
    }

    private fun togglePlayback(p: ExoPlayer) {
        if (p.playbackState == Player.STATE_ENDED) {
            nextEpisodeDialog?.dismiss()
            p.seekToDefaultPosition()
            p.play()
        } else if (frameRate.cancelHold() || p.playWhenReady) p.pause() else p.play()
    }

    override fun remoteInput(events: org.json.JSONArray) {
        val p = player ?: return
        for (i in 0 until events.length().coerceAtMost(20)) {
            if (!foreground || isFinishing || player !== p) return
            val e = events.optJSONObject(i) ?: continue
            when (e.optString("type")) {
                "move" -> {
                    val x = e.optDouble("x"); val y = e.optDouble("y")
                    if (!x.isFinite() || !y.isFinite()) continue
                    pointerX = x.toFloat().coerceIn(0f, 1f) * (root.width - 1).coerceAtLeast(0)
                    pointerY = y.toFloat().coerceIn(0f, 1f) * (root.height - 1).coerceAtLeast(0)
                    val surface = pointerTarget()
                    activatePointer(surface)
                    hover(surface)
                    if (surface === root) view.showController()
                }
                "click" -> {
                    val receiver = pointerTarget()
                    activatePointer(receiver)
                    val now = SystemClock.uptimeMillis()
                    val (x, y) = pointerCoordinates(receiver)
                    if (receiver !== root && (x < 0 || y < 0 || x >= receiver.width || y >= receiver.height)) {
                        optionsDialog?.cancel(); continue
                    }
                    val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                    receiver.dispatchTouchEvent(down); down.recycle()
                    receiver.postDelayed({
                        if (foreground && !isFinishing && receiver.isAttachedToWindow) {
                            val up = MotionEvent.obtain(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
                            receiver.dispatchTouchEvent(up); up.recycle()
                        }
                    }, 40)
                }
                "scroll" -> {
                    val y = e.optDouble("y", 0.0)
                    if (y.isFinite()) {
                        val receiver = pointerTarget()
                        if (receiver !== root) { activatePointer(receiver); hover(receiver, -y.toFloat().coerceIn(-6f, 6f)) }
                        else if (y > 0) p.seekForward() else if (y < 0) p.seekBack()
                    }
                }
                "seek" -> {
                    val fraction = e.optDouble("fraction")
                    if (fraction.isFinite() && fraction in 0.0..1.0 && p.duration > 0 &&
                        p.isCurrentMediaItemSeekable && !p.isCurrentMediaItemLive && p.playerError == null) {
                        p.seekTo((fraction * p.duration).toLong())
                        view.showController()
                    }
                }
                "command" -> when (e.optString("command")) {
                    "back" -> optionsDialog?.takeIf { it.isShowing }?.cancel() ?: finish()
                    "home" -> finish()
                    "menu" -> if (p.playerError == null) showOptions()
                    "play_pause" -> togglePlayback(p)
                    "seek_back" -> p.seekBack()
                    "seek_forward" -> p.seekForward()
                    "audio" -> if (p.playerError == null) showTracks(Kind.AUDIO)
                    "subtitles" -> if (p.playerError == null) showTracks(Kind.TEXT)
                    "quality" -> if (p.playerError == null) showTracks(Kind.VIDEO)
                    "speed" -> if (p.playerError == null) showSpeed()
                    "stats" -> if (p.playerError == null) showStats()
                    "next" -> if (nextEpisodeDialog?.isShowing == true) openNextEpisode()
                    "stay" -> nextEpisodeDialog?.dismiss()
                }
                "text" -> if (e.optString("text") == " ") togglePlayback(p)
                "key" -> {
                    val key = when (e.optString("key")) {
                        "ArrowLeft" -> KeyEvent.KEYCODE_DPAD_LEFT
                        "ArrowRight" -> KeyEvent.KEYCODE_DPAD_RIGHT
                        "ArrowUp" -> KeyEvent.KEYCODE_DPAD_UP
                        "ArrowDown" -> KeyEvent.KEYCODE_DPAD_DOWN
                        "Enter" -> KeyEvent.KEYCODE_DPAD_CENTER
                        "Escape" -> { optionsDialog?.takeIf { it.isShowing }?.cancel() ?: finish(); continue }
                        else -> continue
                    }
                    dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                    dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                }
            }
        }
    }
}
