package com.rittme.theofficer

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import android.widget.ArrayAdapter
import androidx.core.content.ContextCompat
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.rittme.theofficer.audio.NightAudioController
import com.rittme.theofficer.audio.NightAudioStrength
import com.rittme.theofficer.network.ApiService
import com.rittme.theofficer.ui.PlayerUiState
import com.rittme.theofficer.ui.PlayerViewModel
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.PlayerView
import com.rittme.theofficer.data.EpisodeInfo
import java.io.File


class PlayerActivity : AppCompatActivity() {
    private val SEEK_TIME_MS: Long = 30000L // 30 seconds

    private lateinit var playerView: PlayerView
    private var exoPlayer: ExoPlayer? = null
    private lateinit var episodeDescription: TextView
    private var mediaSession: MediaSession? = null
    private var playlistEpisodeIds: List<String> = emptyList()

    private val apiService by lazy {
        val prefs = getSharedPreferences(SetupActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val url = prefs.getString(SetupActivity.KEY_SERVER_URL, "") ?: ""
        val key = prefs.getString(SetupActivity.KEY_API_KEY, "") ?: ""
        ApiService.create(url, key)
    }
    private val viewModel: PlayerViewModel by viewModels {
        PlayerViewModel.PlayerViewModelFactory(apiService)
    }

    private var playlistMediaItems: List<MediaItem> = emptyList()
    private var dimOverlayView: View? = null
    private var dimAlpha = 0.0f
    private var episodePickerOverlay: View? = null
    private var episodePickerList: ListView? = null
    private var episodePickerTitle: TextView? = null
    private var episodePickerBack: Button? = null
    private var episodePickerClose: Button? = null
    private var episodePickerMode = EpisodePickerMode.SEASONS
    private var episodePickerSeasons: List<SeasonGroup> = emptyList()
    private var currentSeasonGroup: SeasonGroup? = null
    private var episodePickerSelectedIndex = 0
    private var shutdownTimerButton: ImageButton? = null
    private var nightAudioButton: ImageButton? = null
    private val nightAudio = NightAudioController()

    private var shutdownActive = false
    private var shutdownFadeJob: Job? = null
    private var lastShutdownTimerMinutes: Int? = DEFAULT_SLEEP_MINUTES
    private var stillWatchingDialog: AlertDialog? = null
    private var preFadeVolume: Float? = null
    private var preFadeBrightness: Float? = null

    private var autoSkipJob: Job? = null
    private var skippedIntroForEpisode: String? = null
    private var skippedOutroForEpisode: String? = null

    companion object {
        private const val TAG = "PlayerActivity"
        private const val DEBUG_SHUTDOWN_PRESSES = 5
        private const val DEBUG_SHUTDOWN_WINDOW_MS = 3_000L
        private const val AUTO_HIDE_DELAY_MS = 4000L
        private const val DIM_STEP = 0.1f
        private const val DIM_MAX = 0.9f
        private const val TIMER_ACTIVE_COLOR = 0xFFFF9800.toInt() // Orange/amber color
        private const val SHUTDOWN_FADE_DURATION_MS = 120_000L
        private const val DEFAULT_SLEEP_MINUTES = 60
        private const val SHUTDOWN_FADE_TICK_MS = 250L
        private const val SHUTDOWN_MIN_BRIGHTNESS = 0.01f
        private const val AUTO_SKIP_TICK_MS = 500L
        private const val PREFS_NAME = "theofficer_prefs"
        private const val KEY_NIGHT_AUDIO_ENABLED = "night_audio_enabled"
        private const val KEY_NIGHT_AUDIO_STRENGTH = "night_audio_strength"
    }

    private enum class EpisodePickerMode {
        SEASONS,
        EPISODES
    }

    private data class SeasonGroup(
        val seasonNumber: Int?,
        val label: String,
        val episodes: List<EpisodeInfo>
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences(SetupActivity.PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(SetupActivity.KEY_SERVER_URL, "").isNullOrEmpty()) {
            startActivity(Intent(this, SetupActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.player_view)
        episodeDescription = findViewById(R.id.episode_description)

        showLastCrashIfAny()
        initializePlayer()
        setupDimOverlay()
        setupOpacityControls()
        setupEpisodePicker()
        setupShutdownTimer()
        setupNightAudio()
        setupControllerVisibilityListener()
        setupViewModelObservers()
        startSleepTimer(DEFAULT_SLEEP_MINUTES)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun initializePlayer() {
        try {
            // Initialize ExoPlayer with software decoder fallback enabled
            val renderersFactory = DefaultRenderersFactory(this)
                .forceEnableMediaCodecAsynchronousQueueing()
                .setEnableDecoderFallback(true)

            exoPlayer = ExoPlayer.Builder(this, renderersFactory)
                .setSeekBackIncrementMs(SEEK_TIME_MS)
                .setSeekForwardIncrementMs(SEEK_TIME_MS)
                .build()
                .also { player ->
                    playerView.player = player
                    playerView.useController = true
                    playerView.setControllerShowTimeoutMs(AUTO_HIDE_DELAY_MS.toInt())
                    playerView.setShowNextButton(true)
                    playerView.setShowPreviousButton(true)
                    playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)

                    // Apply focus backgrounds to all control buttons (TV-friendly)
                    applyFocusBackgroundToControlButtons()

                    // Add player event listener
                    player.addListener(playerListener)
                    // Push initial audio session id; subsequent changes arrive via the listener.
                    nightAudio.onAudioSessionId(player.audioSessionId)
                }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize ExoPlayer", e)
            Toast.makeText(this, getString(R.string.error_player_init), Toast.LENGTH_LONG).show()
        }
    }

    private fun applyFocusBackgroundToControlButtons() {
        // Center control button IDs from Media3 UI library
        val centerButtonIds = listOf(
            androidx.media3.ui.R.id.exo_prev,
            androidx.media3.ui.R.id.exo_rew_with_amount,
            androidx.media3.ui.R.id.exo_play_pause,
            androidx.media3.ui.R.id.exo_ffwd_with_amount,
            androidx.media3.ui.R.id.exo_next
        )

        // Bottom bar button IDs from Media3 UI library
        val bottomBarMedia3Ids = listOf(
            androidx.media3.ui.R.id.exo_vr,
            androidx.media3.ui.R.id.exo_shuffle,
            androidx.media3.ui.R.id.exo_repeat_toggle,
            androidx.media3.ui.R.id.exo_subtitle,
            androidx.media3.ui.R.id.exo_fullscreen,
            androidx.media3.ui.R.id.exo_overflow_show
        )

        // Bottom bar button IDs from app (custom buttons)
        val bottomBarAppIds = listOf(
            R.id.exo_opacity_down,
            R.id.exo_opacity_up,
            R.id.exo_episode_picker,
            R.id.exo_shutdown_timer,
            R.id.exo_night_audio
        )

        val allButtonIds = centerButtonIds + bottomBarMedia3Ids + bottomBarAppIds

        allButtonIds.forEach { buttonId ->
            playerView.findViewById<View>(buttonId)?.background =
                AppCompatResources.getDrawable(this, R.drawable.controls_focus_background)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_ENDED -> {
                    Log.d(TAG, "Episode ended.")
                }
                Player.STATE_READY -> {
                    if (exoPlayer?.isPlaying == true) {
                        viewModel.startProgressUpdates { exoPlayer?.currentPosition ?: 0L }
                    }
                    val player = exoPlayer
                    if (player != null) {
                        Log.d(
                            TAG,
                            "Player ready. items=${player.mediaItemCount} index=${player.currentMediaItemIndex} " +
                                "hasNext=${player.hasNextMediaItem()} hasPrev=${player.hasPreviousMediaItem()} " +
                                "commands=${player.availableCommands}"
                        )
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                setPreventAmbientMode(true)
                viewModel.startProgressUpdates { exoPlayer?.currentPosition ?: 0L }
                startAutoSkipLoop()
            } else {
                setPreventAmbientMode(false)
                viewModel.stopProgressUpdates()
                stopAutoSkipLoop()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "ExoPlayer Error: ${error.message}", error)
            Toast.makeText(this@PlayerActivity, "Player Error: ${error.message}", Toast.LENGTH_LONG).show()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val index = exoPlayer?.currentMediaItemIndex ?: C.INDEX_UNSET
            val episodes = viewModel.uiState.value?.allEpisodes.orEmpty()
            if (index != C.INDEX_UNSET && index in episodes.indices) {
                viewModel.syncToEpisodeIndex(index)
            }
            // New episode - re-arm auto-skip.
            skippedIntroForEpisode = null
            skippedOutroForEpisode = null
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            nightAudio.onAudioSessionId(audioSessionId)
        }
    }

    private fun initializeMediaSession() {
        val player = exoPlayer
        if (player == null) {
            Log.w(TAG, "MediaSession not created because player is null.")
            return
        }
        mediaSession = MediaSession.Builder(this, player).build()
    }

    private fun updatePlayback() {
        exoPlayer?.currentPosition?.let { currentTime ->
            viewModel.updatePlaybackState(currentTime / 1000L)
        }
    }

    private fun setupViewModelObservers() {
        viewModel.uiState.observe(this) { state ->
            state.error?.let {
                Log.e(TAG, "UI State Error: $it")
                Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            }

            state.currentEpisode?.let { episode ->
                Log.d(TAG, "Setting media item: ${episode.videoUrl}, start: ${state.startPositionMs}ms")
                ensurePlaylistAndPlay(state, episode)
                updateEpisodeInfo(episode.id, episode.title)
            } ?: run {
                if (!state.isLoading && state.allEpisodes.isEmpty()) {
                    Toast.makeText(this, getString(R.string.error_no_episodes), Toast.LENGTH_LONG).show()
                }
            }

            updateShutdownTimerIndicator(state.shutdownTimerRemainingMinutes)
        }
    }

    private fun updateEpisodeInfo(episodeId: String, title: String?) {
        val displayText = if (title != null) {
            "$episodeId - $title"
        } else {
            episodeId
        }
        episodeDescription.text = displayText
    }

    private fun ensurePlaylistAndPlay(state: PlayerUiState, episode: EpisodeInfo) {
        val episodes = state.allEpisodes
        if (episodes.isEmpty()) return

        val desiredIndex = episodes.indexOfFirst { it.id == episode.id }.coerceAtLeast(0)
        val newPlaylistIds = episodes.map { it.id }
        val playlistChanged = newPlaylistIds != playlistEpisodeIds

        if (playlistChanged) {
            playlistEpisodeIds = newPlaylistIds
            playlistMediaItems = episodes.map { buildMediaItem(it) }
            exoPlayer?.setMediaItems(playlistMediaItems, desiredIndex, state.startPositionMs)
            exoPlayer?.prepare()
            exoPlayer?.play()
            Log.d(TAG, "Playlist set. items=${playlistMediaItems.size} startIndex=$desiredIndex")
            return
        }

        val currentIndex = exoPlayer?.currentMediaItemIndex ?: C.INDEX_UNSET
        if (currentIndex != desiredIndex) {
            exoPlayer?.seekTo(desiredIndex, state.startPositionMs)
            exoPlayer?.play()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun buildMediaItem(episode: EpisodeInfo): MediaItem {
        try {
            // Build MediaItem with subtitle if available
            val mediaItemBuilder = MediaItem.Builder()
                .setUri(Uri.parse(episode.videoUrl))

            val displayTitle = episode.title ?: episode.id
            val mediaMetadata = MediaMetadata.Builder()
                .setTitle(displayTitle)
                .setSubtitle(episode.id)
                .build()
            mediaItemBuilder.setMediaMetadata(mediaMetadata)

            // Add subtitle track if available
            episode.subtitleUrl?.let { subtitleUrl ->
                Log.d(TAG, "Adding subtitle track: $subtitleUrl")
                val subtitle = MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitleUrl))
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP) // Assuming SRT format
                    .setLanguage("en")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
                mediaItemBuilder.setSubtitleConfigurations(listOf(subtitle))
            }

            return mediaItemBuilder.build()
        } catch (e: Exception) {
            Log.e(TAG, "Error playing media: ${episode.videoUrl}", e)
            Toast.makeText(this, "Failed to play media: ${e.message}", Toast.LENGTH_LONG).show()
            return MediaItem.Builder().setUri(Uri.parse(episode.videoUrl)).build()
        }
    }

    private fun setupControllerVisibilityListener() {
        playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility: Int ->
                if (visibility == View.VISIBLE) {
                    episodeDescription.visibility = View.VISIBLE
                } else {
                    episodeDescription.visibility = View.GONE
                }
            }
        )
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun setupDimOverlay() {
        val overlayFrame = playerView.overlayFrameLayout ?: return
        val overlay = View(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            alpha = dimAlpha
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        overlayFrame.addView(overlay, 0)
        dimOverlayView = overlay
    }

    private fun setupOpacityControls() {
        playerView.findViewById<ImageButton?>(R.id.exo_opacity_down)?.setOnClickListener {
            adjustDim(DIM_STEP)
        }
        playerView.findViewById<ImageButton?>(R.id.exo_opacity_up)?.setOnClickListener {
            adjustDim(-DIM_STEP)
        }
    }

    private fun setupEpisodePicker() {
        episodePickerOverlay = findViewById(R.id.episode_picker_overlay)
        episodePickerList = findViewById(R.id.episode_picker_list)
        episodePickerTitle = findViewById(R.id.episode_picker_title)
        episodePickerBack = findViewById(R.id.episode_picker_back)
        episodePickerClose = findViewById(R.id.episode_picker_close)

        findViewById<View?>(R.id.episode_picker_panel)?.setOnClickListener {
            // Consume clicks so only the background dismisses.
        }
        episodePickerOverlay?.setOnClickListener { hideEpisodePicker() }

        episodePickerBack?.setOnClickListener {
            if (episodePickerMode == EpisodePickerMode.EPISODES) {
                showSeasonMenu()
            } else {
                hideEpisodePicker()
            }
        }
        episodePickerClose?.setOnClickListener { hideEpisodePicker() }

        episodePickerList?.setOnItemClickListener { _, _, position, _ ->
            when (episodePickerMode) {
                EpisodePickerMode.SEASONS -> {
                    episodePickerSeasons.getOrNull(position)?.let { season ->
                        showEpisodeMenu(season)
                    }
                }
                EpisodePickerMode.EPISODES -> {
                    val seasonGroup = currentSeasonGroup ?: return@setOnItemClickListener
                    val episode = seasonGroup.episodes.getOrNull(position) ?: return@setOnItemClickListener
                    val allEpisodes = viewModel.uiState.value?.allEpisodes.orEmpty()
                    val index = allEpisodes.indexOfFirst { it.id == episode.id }
                    if (index != -1) {
                        viewModel.syncToEpisodeIndex(index)
                    }
                    hideEpisodePicker()
                }
            }
        }

        playerView.findViewById<ImageButton?>(R.id.exo_episode_picker)?.setOnClickListener {
            showSeasonMenu()
        }
    }

    private fun setupShutdownTimer() {
        shutdownTimerButton = playerView.findViewById(R.id.exo_shutdown_timer)
        shutdownTimerButton?.setOnClickListener {
            showShutdownTimerDialog()
        }
    }

    private fun setupNightAudio() {
        val button = playerView.findViewById<ImageButton?>(R.id.exo_night_audio) ?: return
        nightAudioButton = button

        if (!nightAudio.isSupported) {
            button.visibility = View.GONE
            return
        }

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val initialEnabled = prefs.getBoolean(KEY_NIGHT_AUDIO_ENABLED, false)
        val initialStrength =
            NightAudioStrength.fromName(prefs.getString(KEY_NIGHT_AUDIO_STRENGTH, null))

        nightAudio.setStrength(initialStrength)
        nightAudio.setEnabled(initialEnabled)
        updateNightAudioIndicator(initialEnabled)

        button.setOnClickListener {
            val newEnabled = !getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_NIGHT_AUDIO_ENABLED, false)
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(KEY_NIGHT_AUDIO_ENABLED, newEnabled)
                .apply()
            nightAudio.setEnabled(newEnabled)
            updateNightAudioIndicator(newEnabled)
            val msgRes = if (newEnabled) R.string.night_audio_on else R.string.night_audio_off
            Toast.makeText(this, getString(msgRes), Toast.LENGTH_SHORT).show()
        }

        button.setOnLongClickListener {
            showNightAudioStrengthDialog()
            true
        }
    }

    private fun updateNightAudioIndicator(enabled: Boolean) {
        val button = nightAudioButton ?: return
        button.imageTintList = if (enabled) {
            ColorStateList.valueOf(TIMER_ACTIVE_COLOR)
        } else {
            null
        }
    }

    private fun showNightAudioStrengthDialog() {
        val options = arrayOf(
            getString(R.string.night_audio_strength_mild),
            getString(R.string.night_audio_strength_medium),
            getString(R.string.night_audio_strength_strong)
        )
        val values = arrayOf(
            NightAudioStrength.MILD,
            NightAudioStrength.MEDIUM,
            NightAudioStrength.STRONG
        )
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val current = NightAudioStrength.fromName(prefs.getString(KEY_NIGHT_AUDIO_STRENGTH, null))
        val checkedIndex = values.indexOf(current).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.night_audio_strength_title))
            .setSingleChoiceItems(options, checkedIndex) { dialog, which ->
                val chosen = values[which]
                prefs.edit().putString(KEY_NIGHT_AUDIO_STRENGTH, chosen.name).apply()
                nightAudio.setStrength(chosen)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showShutdownTimerDialog() {
        val timerOptions = arrayOf(
            getString(R.string.shutdown_timer_off),
            "5 minutes",
            getString(R.string.shutdown_timer_15),
            getString(R.string.shutdown_timer_30),
            getString(R.string.shutdown_timer_45),
            getString(R.string.shutdown_timer_60),
            getString(R.string.shutdown_timer_120)
        )
        val timerValues = arrayOf(0, 5, 15, 30, 45, 60, 120)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.shutdown_timer_title))
            .setItems(timerOptions) { _, which ->
                val selectedMinutes = timerValues[which]
                if (selectedMinutes == 0) {
                    viewModel.cancelShutdownTimer()
                    cancelShutdownFadeOut()
                    lastShutdownTimerMinutes = null
                    shutdownActive = false
                    restoreSystemBrightness()
                    Toast.makeText(this, getString(R.string.shutdown_timer_cancelled), Toast.LENGTH_SHORT).show()
                } else {
                    startSleepTimer(selectedMinutes)
                    Toast.makeText(
                        this,
                        getString(R.string.shutdown_timer_set, timerOptions[which]),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .show()
    }

    private fun startSleepTimer(minutes: Int) {
        lastShutdownTimerMinutes = minutes
        viewModel.startShutdownTimer(minutes) { startShutdownFadeOut() }
    }

    private fun showStillWatchingDialog() {
        stillWatchingDialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.still_watching_title))
            .setPositiveButton(getString(R.string.still_watching_confirm)) { _, _ -> handleShutdownFadeInterrupt() }
            .setOnCancelListener { handleShutdownFadeInterrupt() }
            // Dialog is its own window: the Activity's key handlers don't see these presses.
            .setOnKeyListener { _, _, event ->
                if (event.action == KeyEvent.ACTION_DOWN) handleShutdownFadeInterrupt()
                true
            }
            .show()
    }

    private fun dismissStillWatchingDialog() {
        stillWatchingDialog?.dismiss()
        stillWatchingDialog = null
    }

    private fun startShutdownFadeOut() {
        if (shutdownFadeJob?.isActive == true) return
        Log.d(TAG, "Starting shutdown fade-out over ${SHUTDOWN_FADE_DURATION_MS}ms")
        showStillWatchingDialog()

        preFadeVolume = exoPlayer?.volume
        preFadeBrightness = window.attributes.screenBrightness

        val startVolume = preFadeVolume ?: 1f
        val startBrightness = preFadeBrightness?.takeIf { it in 0f..1f } ?: 1f
        val startDim = dimAlpha

        shutdownFadeJob = lifecycleScope.launch {
            val startTime = System.currentTimeMillis()
            while (true) {
                val elapsed = System.currentTimeMillis() - startTime
                val progress = (elapsed.toFloat() / SHUTDOWN_FADE_DURATION_MS).coerceIn(0f, 1f)

                exoPlayer?.volume = startVolume * (1f - progress)
                dimOverlayView?.alpha = startDim + (1f - startDim) * progress
                val newBrightness = startBrightness + (SHUTDOWN_MIN_BRIGHTNESS - startBrightness) * progress
                window.attributes = window.attributes.apply {
                    screenBrightness = newBrightness
                }

                if (progress >= 1f) break
                delay(SHUTDOWN_FADE_TICK_MS)
            }
            Log.d(TAG, "Fade-out complete; entering hard sleep")
            dismissStillWatchingDialog()
            executeDeviceSleep()
        }
    }

    private fun cancelShutdownFadeOut(): Boolean {
        dismissStillWatchingDialog()
        val job = shutdownFadeJob ?: return false
        if (!job.isActive) return false
        Log.d(TAG, "Cancelling shutdown fade-out")
        job.cancel()
        shutdownFadeJob = null

        exoPlayer?.volume = preFadeVolume ?: 1f
        preFadeVolume = null
        dimOverlayView?.alpha = dimAlpha
        restoreSystemBrightness()
        return true
    }

    private fun handleShutdownFadeInterrupt(): Boolean {
        if (!cancelShutdownFadeOut()) return false
        val minutes = lastShutdownTimerMinutes
        if (minutes != null && minutes > 0) startSleepTimer(minutes)
        Toast.makeText(this, getString(R.string.shutdown_canceled), Toast.LENGTH_SHORT).show()
        return true
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (shutdownFadeJob?.isActive == true) {
            handleShutdownFadeInterrupt()
        }
    }

    private fun restoreSystemBrightness() {
        window.attributes = window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        preFadeBrightness = null
    }

    private fun executeDeviceSleep() {
        Log.d(TAG, "Executing device sleep")
        shutdownActive = true

        try {
            exoPlayer?.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping player", e)
        }
        playerView.player = null
        releasePlayer()

        mediaSession?.release()
        mediaSession = null

        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = SHUTDOWN_MIN_BRIGHTNESS
        }
        dimOverlayView?.alpha = 1.0f
        hideSystemUi()

        // Ask the server to turn the TV/projector off first. Locking first could
        // make the TV report "off" and the server would skip the power key.
        lifecycleScope.launch {
            if (viewModel.requestPowerOff()) {
                Log.d(TAG, "Device powered off by server")
            } else if (shutdownActive) {
                lockScreenFallback()
            }
        }
    }

    private fun lockScreenFallback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (SleepAccessibilityService.lockScreen()) {
                Log.d(TAG, "Screen locked via accessibility service")
            } else {
                Log.w(TAG, "Accessibility service not bound; relying on dark-screen fallback")
            }
        }
    }

    private fun showPlayerOptionsDialog() {
        AlertDialog.Builder(this)
            .setItems(arrayOf(getString(R.string.menu_server_settings))) { _, which ->
                if (which == 0) navigateToSetup()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun navigateToSetup() {
        startActivity(Intent(this, SetupActivity::class.java))
        finish()
    }

    private fun updateShutdownTimerIndicator(remainingMinutes: Int?) {
        val button = shutdownTimerButton ?: return
        if (remainingMinutes != null && remainingMinutes > 0) {
            button.imageTintList = ColorStateList.valueOf(TIMER_ACTIVE_COLOR)
            button.contentDescription = getString(R.string.shutdown_timer_active, remainingMinutes)
        } else {
            button.imageTintList = null
            button.contentDescription = getString(R.string.shutdown_timer)
        }
    }

    private fun showSeasonMenu() {
        val episodes = viewModel.uiState.value?.allEpisodes.orEmpty()
        if (episodes.isEmpty()) {
            Toast.makeText(this, getString(R.string.error_no_episodes), Toast.LENGTH_LONG).show()
            return
        }

        episodePickerSeasons = buildSeasonGroups(episodes)
        episodePickerMode = EpisodePickerMode.SEASONS
        currentSeasonGroup = null
        episodePickerTitle?.setText(R.string.episode_picker_season_title)
        episodePickerBack?.visibility = View.INVISIBLE

        val currentSeasonNumber = viewModel.uiState.value?.currentEpisode?.let { parseSeasonNumber(it.id) }
        episodePickerSelectedIndex = episodePickerSeasons.indexOfFirst {
            it.seasonNumber != null && it.seasonNumber == currentSeasonNumber
        }.takeIf { it >= 0 } ?: 0

        val items = episodePickerSeasons.map { formatSeasonDisplay(it) }
        updateEpisodePickerList(items)
        showEpisodePicker()
    }

    private fun showEpisodeMenu(seasonGroup: SeasonGroup) {
        episodePickerMode = EpisodePickerMode.EPISODES
        currentSeasonGroup = seasonGroup
        episodePickerTitle?.setText(R.string.episode_picker_episode_title)
        episodePickerBack?.visibility = View.VISIBLE

        val currentEpisodeId = viewModel.uiState.value?.currentEpisode?.id
        episodePickerSelectedIndex = seasonGroup.episodes.indexOfFirst { it.id == currentEpisodeId }
            .takeIf { it >= 0 } ?: 0

        val items = seasonGroup.episodes.map { formatEpisodeDisplay(it) }
        updateEpisodePickerList(items)
        showEpisodePicker()
    }

    private fun showEpisodePicker() {
        episodePickerOverlay?.visibility = View.VISIBLE
        episodePickerOverlay?.bringToFront()
        episodePickerList?.requestFocus()
        episodePickerList?.setSelection(episodePickerSelectedIndex)
        episodePickerList?.setItemChecked(episodePickerSelectedIndex, true)
    }

    private fun hideEpisodePicker() {
        episodePickerOverlay?.visibility = View.GONE
    }

    private fun updateEpisodePickerList(items: List<String>) {
        episodePickerList?.adapter = ArrayAdapter(
            this,
            R.layout.episode_picker_list_item,
            items
        )
        episodePickerList?.choiceMode = ListView.CHOICE_MODE_SINGLE
        episodePickerList?.setSelection(episodePickerSelectedIndex)
        episodePickerList?.setItemChecked(episodePickerSelectedIndex, true)
    }

    private fun moveEpisodePickerSelection(delta: Int) {
        val list = episodePickerList ?: return
        val count = list.adapter?.count ?: 0
        if (count == 0) return
        episodePickerSelectedIndex = (episodePickerSelectedIndex + delta).coerceIn(0, count - 1)
        list.setSelection(episodePickerSelectedIndex)
        list.setItemChecked(episodePickerSelectedIndex, true)
    }

    private fun activateEpisodePickerSelection() {
        val position = episodePickerSelectedIndex
        when (episodePickerMode) {
            EpisodePickerMode.SEASONS -> {
                episodePickerSeasons.getOrNull(position)?.let { season ->
                    showEpisodeMenu(season)
                }
            }
            EpisodePickerMode.EPISODES -> {
                val seasonGroup = currentSeasonGroup ?: return
                val episode = seasonGroup.episodes.getOrNull(position) ?: return
                val allEpisodes = viewModel.uiState.value?.allEpisodes.orEmpty()
                val index = allEpisodes.indexOfFirst { it.id == episode.id }
                if (index != -1) {
                    viewModel.syncToEpisodeIndex(index)
                }
                hideEpisodePicker()
            }
        }
    }

    private fun buildSeasonGroups(episodes: List<EpisodeInfo>): List<SeasonGroup> {
        val grouped = episodes.groupBy { parseSeasonNumber(it.id) }
        return grouped.entries.map { (seasonNumber, groupEpisodes) ->
            val label = if (seasonNumber != null) "Season $seasonNumber" else "Season ?"
            val sortedEpisodes = groupEpisodes.sortedWith(
                compareBy<EpisodeInfo> { parseEpisodeNumber(it.id) ?: Int.MAX_VALUE }
                    .thenBy { it.id }
            )
            SeasonGroup(seasonNumber, label, sortedEpisodes)
        }.sortedWith(compareBy<SeasonGroup> { it.seasonNumber ?: Int.MAX_VALUE })
    }

    private fun parseSeasonNumber(episodeId: String): Int? {
        val match = Regex("S(\\d{1,2})E(\\d{1,2})", RegexOption.IGNORE_CASE).find(episodeId)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun parseEpisodeNumber(episodeId: String): Int? {
        val match = Regex("S(\\d{1,2})E(\\d{1,2})", RegexOption.IGNORE_CASE).find(episodeId)
        return match?.groupValues?.getOrNull(2)?.toIntOrNull()
    }

    private fun formatSeasonDisplay(seasonGroup: SeasonGroup): String {
        return "${seasonGroup.label} (${seasonGroup.episodes.size})"
    }

    private fun formatEpisodeDisplay(episode: EpisodeInfo): String {
        val episodeNumber = parseEpisodeNumber(episode.id)
        val prefix = if (episodeNumber != null) {
            "E${episodeNumber.toString().padStart(2, '0')}"
        } else {
            episode.id
        }
        return if (!episode.title.isNullOrBlank()) {
            "$prefix - ${episode.title}"
        } else {
            prefix
        }
    }

    // Debug builds only: pressing Up 5 times quickly runs the sleep-timer shutdown now.
    private val debugUpPresses = ArrayDeque<Long>()

    private fun isDebugShutdownSequence(): Boolean {
        val now = System.currentTimeMillis()
        debugUpPresses.addLast(now)
        while (debugUpPresses.isNotEmpty() && now - debugUpPresses.first() > DEBUG_SHUTDOWN_WINDOW_MS) {
            debugUpPresses.removeFirst()
        }
        if (debugUpPresses.size >= DEBUG_SHUTDOWN_PRESSES) {
            debugUpPresses.clear()
            return true
        }
        return false
    }

    private fun triggerDebugShutdown() {
        Log.d(TAG, "Debug shortcut: triggering shutdown now")
        Toast.makeText(this, "Debug: turning off…", Toast.LENGTH_SHORT).show()
        viewModel.cancelShutdownTimer()
        cancelShutdownFadeOut()
        executeDeviceSleep()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && shutdownFadeJob?.isActive == true) {
            if (handleShutdownFadeInterrupt()) return true
        }
        val overlayVisible = episodePickerOverlay?.visibility == View.VISIBLE
        if (BuildConfig.DEBUG && !overlayVisible && event.action == KeyEvent.ACTION_DOWN &&
            event.keyCode == KeyEvent.KEYCODE_DPAD_UP && event.repeatCount == 0 &&
            isDebugShutdownSequence()) {
            triggerDebugShutdown()
            return true
        }
        if (overlayVisible && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    moveEpisodePickerSelection(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    moveEpisodePickerSelection(1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (episodePickerMode == EpisodePickerMode.EPISODES) {
                        showSeasonMenu()
                    } else {
                        hideEpisodePicker()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER -> {
                    activateEpisodePickerSelection()
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    hideEpisodePicker()
                    return true
                }
            }
        } else if (!overlayVisible &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.keyCode == KeyEvent.KEYCODE_BACK) {
            @UnstableApi
            if (playerView.isControllerFullyVisible) {
                playerView.hideController()
                return true
            } else {
                showPlayerOptionsDialog()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun adjustDim(delta: Float) {
        dimAlpha = (dimAlpha + delta).coerceIn(0.0f, DIM_MAX)
        dimOverlayView?.alpha = dimAlpha
        Log.d(TAG, "Dim opacity set to $dimAlpha")
    }

    private fun hideSystemUi() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, playerView).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun showLastCrashIfAny() {
        val crashFile = File(filesDir, CrashReportingApp.CRASH_FILE_NAME)
        if (!crashFile.exists()) return
        val crashText = runCatching { crashFile.readText() }.getOrNull() ?: return

        val messageView = TextView(this).apply {
            text = crashText
            setTextIsSelectable(true)
            setPadding(32, 24, 32, 24)
        }

        AlertDialog.Builder(this)
            .setTitle("Last crash report")
            .setView(messageView)
            .setCancelable(true)
            .setPositiveButton("Clear") { _, _ ->
                crashFile.delete()
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun setPreventAmbientMode(enabled: Boolean) {
        if (enabled) {
            if (shutdownActive) return
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onStart() {
        super.onStart()
        if (mediaSession == null) {
            initializeMediaSession()
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()

        // If we have an error and no episodes loaded, retry fetching
        viewModel.uiState.value?.let { state ->
            if (state.error != null && state.allEpisodes.isEmpty() && !state.isLoading) {
                Log.d(TAG, "Retrying episode fetch on resume due to error state")
                viewModel.fetchInitialShowInfo()
            }
        }

        exoPlayer?.play()
        if (exoPlayer?.isPlaying == true) {
            viewModel.startProgressUpdates { exoPlayer?.currentPosition ?: 0L }
        }
    }

    override fun onPause() {
        super.onPause()
        viewModel.stopProgressUpdates()
        updatePlayback()
        exoPlayer?.pause()
        setPreventAmbientMode(false)
    }

    override fun onStop() {
        super.onStop()
        mediaSession?.release()
        mediaSession = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAutoSkipLoop()
        releasePlayer()
        mediaSession?.release()
        mediaSession = null
    }

    private fun startAutoSkipLoop() {
        if (autoSkipJob?.isActive == true) return
        autoSkipJob = lifecycleScope.launch {
            while (true) {
                checkAutoSkip()
                delay(AUTO_SKIP_TICK_MS)
            }
        }
    }

    private fun stopAutoSkipLoop() {
        autoSkipJob?.cancel()
        autoSkipJob = null
    }

    private fun checkAutoSkip() {
        val player = exoPlayer ?: return
        val episode = viewModel.uiState.value?.currentEpisode ?: return
        val position = player.currentPosition

        val introStart = episode.introStartMs
        val introEnd = episode.introEndMs
        if (introStart != null && introEnd != null && introEnd > introStart &&
            skippedIntroForEpisode != episode.id &&
            position in introStart..(introEnd - 1000L)
        ) {
            Log.d(TAG, "Auto-skipping intro on ${episode.id}: $position -> $introEnd")
            skippedIntroForEpisode = episode.id
            player.seekTo(introEnd)
            return
        }

        val outroStart = episode.outroStartMs
        val outroEnd = episode.outroEndMs
        if (outroStart != null && outroEnd != null && outroEnd > outroStart &&
            skippedOutroForEpisode != episode.id &&
            position in outroStart..(outroEnd - 1000L)
        ) {
            Log.d(TAG, "Auto-skipping outro on ${episode.id}: $position -> $outroEnd")
            skippedOutroForEpisode = episode.id
            player.seekTo(outroEnd)
        }
    }

    private fun releasePlayer() {
        nightAudio.release()
        exoPlayer?.let { player ->
            try {
                player.stop()
                player.release()
            } catch (e: Exception) {
                Log.e(TAG, "Error releasing player", e)
            }
        }
        exoPlayer = null
    }
}
