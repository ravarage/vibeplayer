package com.vibeplayer.ui.player

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.OpenableColumns
import android.view.InputDevice
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import com.vibeplayer.MainActivity
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption
import com.vibeplayer.playback.DeviceProfiler
import com.vibeplayer.playback.FormatTableLoader
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.player.ClipInfo
import com.vibeplayer.player.Log
import com.vibeplayer.player.NativeLibs
import com.vibeplayer.player.NetHints
import com.vibeplayer.player.NetOptions
import com.vibeplayer.player.ShaderPreset
import com.vibeplayer.player.quietly
import com.vibeplayer.ui.theme.VibeTheme
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.playback.PlaybackService
import com.vibeplayer.player.PerfLog
import com.vibeplayer.player.HdrOutputPolicy
import com.vibeplayer.player.DirectOutput
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.SubtitleCommands
import com.vibeplayer.player.VolumeBoost
import com.vibeplayer.data.thumbs.ThumbnailPause
import com.vibeplayer.data.prefs.AppSettings
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

import com.vibeplayer.playback.VideoFormatDetector
import com.vibeplayer.player.PlaybackConfig

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioManager
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class PlayerActivity : ComponentActivity() {

    companion object {
        /** P13 intent extras from the network browser. */
        const val EXTRA_TITLE = "title"
        const val EXTRA_NET_HEADERS = "net_headers"
        const val EXTRA_NET_USER_AGENT = "net_user_agent"
        const val EXTRA_NET_REFERRER = "net_referrer"
        const val EXTRA_NET_LIVE = "net_live"

        private const val SCREEN_ON_WHILE_PAUSED_MS = 5 * 60_000L

        /** P7-02: deferred start-up work (thumbnails, permission dialog) resumes at the latest after this. */
        const val STARTUP_DEFER_TIMEOUT_MS = 4000L

        /** P7-03: debug-only. When true the controls are pinned visible (no 3 s auto-hide) so a
         * recomposition measurement can run with the controls on screen. Set from the manifest
         * DebugActionReceiver (adb broadcast), which cannot reach the activity's runtime receiver. */
        val pinControlsFlow = MutableStateFlow(false)
    }

    val viewModel: PlayerViewModel by viewModels()
    val playerEngine: PlayerEngine get() = viewModel.playerEngine
    private val setup by lazy { PlaybackSetup(applicationContext) { playerEngine } }
    private var playbackStarted = false
    private val shown = ShownVideo()

    /** A screen of our own opens on top: the video must not go to the mini player for that. */
    private var ownScreenOpens = false

    private var controlsVisible by mutableStateOf(true)
    private var isLocked by mutableStateOf(false)
    private var panelOpen = false
    private var aspectIndicatorText by mutableStateOf("")
    private var aspectIndicatorTrigger by mutableStateOf(0L)
    /** P7-02: content:// URI whose display name / fd are resolved on IO (see resolveContentOnIo). */
    @Volatile private var pendingContentUri: Uri? = null

    /** P7-02: everything the first open needs from settings, computed on IO while the UI comes up. */
    private class Startup(val config: PlaybackConfig, val preset: ShaderPreset?)
    private var startupDeferred: Deferred<Startup>? = null
    private var contentDeferred: Deferred<Unit>? = null
    private var openJob: Job? = null
    private var currentIdentityKey: String? = null
    private var currentFolderKey: String? = null

    private val _isInPipFlow = MutableStateFlow(false)

    /** Rotate button in the More sheet; Auto follows the video. For this player screen only. */
    private val rotationMode = MutableStateFlow(RotationMode.AUTO)
    private val volume by lazy {
        VolumeControl(
            getSystemService(AudioManager::class.java),
            boost = { playerEngine.boostVolume },
            setBoost = { playerEngine.setBoostVolume(it) },
            boostMax = { viewModel.volumeBoostMax.value }
        )
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                PipHelper.ACTION_REWIND -> {
                    Log.i("VP", "PiP Action: Rewind")
                    playerEngine.seekRelative(-viewModel.skipSeconds.value.toDouble(), exact = true)
                }
                PipHelper.ACTION_PLAY_PAUSE -> {
                    Log.i("VP", "PiP Action: Play/Pause")
                    playerEngine.togglePause()
                }
                PipHelper.ACTION_FORWARD -> {
                    Log.i("VP", "PiP Action: Forward")
                    playerEngine.seekRelative(viewModel.skipSeconds.value.toDouble(), exact = true)
                }
            }
        }
    }

    // P10-04: Volume keys handled here. Back navigation does not rely on KEYCODE_BACK (not delivered on
    // targetSdk 37 predictive back); all back paths use BackHandler / OnBackPressedDispatcher.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                volume.step(1)
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                volume.step(-1)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Before the views see it: Compose would take the arrows and the space bar to walk through the buttons. */
    @SuppressLint("RestrictedApi") // Activity.dispatchKeyEvent is public; only AndroidX's override of it is marked.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val letters = event.device?.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
        val key = if (isLocked || panelOpen || isInPictureInPictureMode || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) null
        else PlayerKey.of(event.keyCode, letters, controlsVisible)
        if (key == null) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && (event.repeatCount == 0 || key.repeats)) onPlayerKey(key)
        return true
    }

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data.add(KeyboardShortcutGroup("Player", PlayerKey.SHORTCUTS.map { (label, key) -> KeyboardShortcutInfo(label, key, 0) }))
    }

    private fun onPlayerKey(key: PlayerKey) {
        val step = viewModel.skipSeconds.value.toDouble()
        when (key) {
            PlayerKey.PLAY_PAUSE -> playerEngine.togglePause()
            PlayerKey.BACK_STEP -> playerEngine.seekRelative(-step, exact = true)
            PlayerKey.FORWARD_STEP -> playerEngine.seekRelative(step, exact = true)
            PlayerKey.NEXT -> viewModel.skipToNeighbour(forward = true)
            PlayerKey.PREVIOUS -> viewModel.skipToNeighbour(forward = false)
            PlayerKey.FRAME_BACK -> playerEngine.frameStep(false)
            PlayerKey.FRAME_FORWARD -> playerEngine.frameStep(true)
            PlayerKey.CHAPTER_BACK -> playerEngine.previousChapter()
            PlayerKey.CHAPTER_FORWARD -> {
                val state = playerEngine.state.value
                // Past the last chapter mpv would end the file.
                if (state.currentChapter < state.chapters.lastIndex) playerEngine.nextChapter()
            }
            PlayerKey.VOLUME_UP -> volume.step(1)
            PlayerKey.VOLUME_DOWN -> volume.step(-1)
            PlayerKey.SLOWER, PlayerKey.FASTER -> {
                val speed = (playerEngine.state.value.speed + if (key == PlayerKey.FASTER) 0.25 else -0.25).coerceIn(0.25, 4.0)
                viewModel.setSpeed(speed)
                viewModel.persistSpeed(speed)
                playerEngine.showOnScreenMessage("Speed ${HoldGesture.label(speed)}")
            }
            PlayerKey.NEXT_SUBTITLE -> {
                val state = playerEngine.state.value
                val next = trackAfter(state.tracks.filter { it.type == "sub" }, state.selectedSubTrackId, off = true)
                viewModel.setSubtitleTrack(next?.id)
                playerEngine.showOnScreenMessage("Subtitle: ${next?.let(::trackLabel) ?: "off"}")
            }
            PlayerKey.NEXT_AUDIO -> {
                val state = playerEngine.state.value
                val next = trackAfter(state.tracks.filter { it.type == "audio" }, state.selectedAudioTrackId, off = false) ?: return
                viewModel.setAudioTrack(next.id)
                playerEngine.showOnScreenMessage("Audio: ${trackLabel(next)}")
            }
            PlayerKey.ASPECT -> cycleAspect()
            PlayerKey.SAVE_FRAME -> saveFrame()
            PlayerKey.CONTROLS -> controlsVisible = !controlsVisible
        }
    }

    private fun cycleAspect() {
        val next = nextAspect(playerEngine.state.value.aspect)
        viewModel.setAspect(next)
        aspectIndicatorText = next
        aspectIndicatorTrigger = System.currentTimeMillis()
    }

    private val requestStorageForFrame = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        ownScreenOpens = false
        if (it) saveFrame()
    }

    private fun saveFrame() {
        // Before Android 10 an app needs a permission to add a picture.
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            ownScreenOpens = true
            requestStorageForFrame.launch(permission)
            return
        }
        lifecycleScope.launch {
            val name = FrameSaver.fileName(shown.title, playerEngine.currentPositionMs())
            val frame = playerEngine.copyFrame()
            val saved = frame != null && withContext(Dispatchers.IO) {
                try {
                    val png = viewModel.appSettingsRepository.appSettingsFlow.first().framesAsPng
                    FrameSaver.save(applicationContext, frame, name, png)
                    true
                } catch (e: Exception) { // IOException, or whatever a ROM's media provider throws
                    Log.w("VP", "Frame not saved: ${e.message}")
                    false
                }
            }
            Log.i("VP", "Save frame: saved=$saved ${frame?.width}x${frame?.height}")
            playerEngine.showOnScreenMessage(if (saved) "Saved to Pictures/Vibe Player" else "The frame could not be saved")
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        Log.i("VP", "PlayerActivity storage permission result: $isGranted")
        tryStartPlayback()
    }

    private val appSettingsRepository by lazy { AppSettingsRepository(applicationContext) }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        Log.i("VP", "PlayerActivity POST_NOTIFICATIONS result: $isGranted")
        ownScreenOpens = false
        if (!isGranted) {
            lifecycleScope.launch(Dispatchers.IO) {
                appSettingsRepository.setNotificationPermissionDenied(true)
            }
        }
    }

    private val openSubtitleLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                Log.w("VP", "takePersistableUriPermission failed for $uri: ${e.message}")
            }
            viewModel.loadSubtitleFile(uri)
        }
    }

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                lifecycleScope.launch {
                    val denied = withContext(Dispatchers.IO) {
                        appSettingsRepository.notificationPermissionDeniedFlow.first()
                    }
                    if (!denied) {
                        ownScreenOpens = true
                        requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        Log.i("VP", "POST_NOTIFICATIONS previously denied; not asking again")
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        shown.save(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!NativeLibs.canRun) {
            Toast.makeText(this, "This build of Vibe Player does not run on this processor", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (savedInstanceState != null) {
            val servicePlays = PlaybackService.currentInstance?.currentPath?.value != null
            ShownVideo.intentAfterRestart(this, savedInstanceState, servicePlays)?.let { intent = it }
        }
        if (!hasTarget(intent) && PlaybackService.currentInstance?.currentPath?.value == null) {
            // An old notification, or the app was closed by Android: there is nothing to come back to.
            Log.i("VP", "PlayerActivity without a video: opening the library")
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        Log.i("VP", "PlayerActivity onCreate")
        // Before the ViewModel exists: it decides whether the service may post a notification.
        PlaybackService.benchmarkRun = intent.getBooleanExtra("benchmark", false)
        PerfLog.mark("intent-received")
        FormatTableLoader.loadAsync(this) // P6-06 table, background thread
        // P7-02: touching the engine creates it and starts its mpv initialisation on its own thread,
        // in parallel with everything below. Thumbnail extraction (browser) waits until the first
        // frame is up so it does not compete with start-up.
        val engine = playerEngine
        ThumbnailPause.setPaused(true)
        lifecycleScope.launch {
            withTimeoutOrNull(STARTUP_DEFER_TIMEOUT_MS) { engine.firstFrameReady.first { it } }
            ThumbnailPause.setPaused(false)
            // The notification-permission dialog and its DataStore read are not needed for the first frame.
            if (!PlaybackService.benchmarkRun) checkNotificationPermission()
        }
        resolveVideoPath()
        startStartupWork(engine)

        volumeControlStream = AudioManager.STREAM_MUSIC
        volume.reconcile()

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch {
            // A pause to look at the picture keeps the screen on, a forgotten player does not.
            playerEngine.state.map { !it.paused && it.error == null }.distinctUntilChanged().collectLatest { playing ->
                if (!playing) delay(SCREEN_ON_WHILE_PAUSED_MS)
                if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        hideSystemBars()

        // Auto-orient based on video aspect ratio (P1-09), unless the Rotate button fixed it.
        lifecycleScope.launch {
            // The frame size and the rotation flag arrive as separate property changes: settle briefly so a
            // clip filmed upright does not turn to landscape and straight back.
            @OptIn(FlowPreview::class)
            kotlinx.coroutines.flow.combine(playerEngine.state, rotationMode) { state, mode ->
                mode.orientationFor(state.videoWidth, state.videoHeight)
            }.distinctUntilChanged().debounce(150L).collect { targetOrientation ->
                if (targetOrientation != null && !isInPictureInPictureMode && !_isInPipFlow.value && requestedOrientation != targetOrientation) {
                    Log.i("VP", "Orienting (${rotationMode.value}): orientation=$targetOrientation")
                    requestedOrientation = targetOrientation
                }
            }
        }

        // Maintain up-to-date PiP params as playback/file state changes
        lifecycleScope.launch {
            playerEngine.state
                .map { PipState(it.videoWidth, it.videoHeight, it.paused, PipHelper.startsByItself(it)) }
                .distinctUntilChanged()
                .collect { state -> updatePipParams(state) }
        }

        // P10-09: window HDR colour mode and headroom follow the engine's HDR decision (SDR in PiP).
        lifecycleScope.launch {
            combine(playerEngine.hdrDecision.map { it.active }, _isInPipFlow) { hdr, pip -> hdr && !pip }
                .distinctUntilChanged()
                .collect { applyHdrWindowMode(it) }
        }

        // Listen for engine on-screen messages (e.g. Vulkan fallback)
        lifecycleScope.launch {
            playerEngine.onScreenMessage.collect { msg ->
                Toast.makeText(this@PlayerActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        // Auto-advance and the skip buttons change the ViewModel path without a new Intent.
        // Keep Activity bookkeeping aligned so a later onNewIntent compares against the file
        // that is actually playing.
        lifecycleScope.launch {
            viewModel.nowPlaying.collect { shown.follow(it) }
        }

        checkPermissionAndProceed()

        setContent {
            val playerState by playerEngine.state.collectAsState()
            val nowPlaying by viewModel.nowPlaying.collectAsState()
            val activePath = nowPlaying?.path
            val neighbours by viewModel.neighbours.collectAsState()
            val gesturesEnabled by viewModel.gesturesEnabled.collectAsState()
            val skipSeconds by viewModel.skipSeconds.collectAsState()
            val matchDisplayRefreshRate by viewModel.matchDisplayRefreshRate.collectAsState()
            val volumeBoostMax by viewModel.volumeBoostMax.collectAsState()
            val nightMode by viewModel.nightMode.collectAsState()
            val sleepTimer by viewModel.sleepTimer.collectAsState()
            val resumedFrom by viewModel.resumedFrom.collectAsState()
            val upNext by viewModel.upNext.collectAsState()
            val bookmarks by viewModel.bookmarks.collectAsState()
            val folderShow by viewModel.folderShow.collectAsState()
            val pictureAdjust by viewModel.pictureAdjust.collectAsState()
            val equalizer by viewModel.equalizer.collectAsState()
            val showRemainingTime by viewModel.showRemainingTime.collectAsState()
            val subtitleStyle by viewModel.subtitleStyle.collectAsState()
            val queue by PlayQueue.shared.items.collectAsState()
            val currentRotation by rotationMode.collectAsState()
            LaunchedEffect(volumeBoostMax) { volume.limitBoost(volumeBoostMax) }
            val zoomState = playerEngine.zoomState

            val isInPip by _isInPipFlow.collectAsState()
            val initialDebugOverlay = com.vibeplayer.BuildConfig.DEBUG && (
                intent.getBooleanExtra("debug_overlay", false) ||
                intent.getStringExtra("debug_overlay")?.toBooleanStrictOrNull() == true
            )
            var showDebugOverlay by remember { mutableStateOf(initialDebugOverlay) }
            val pinControls by pinControlsFlow.collectAsState()
            LaunchedEffect(pinControls) {
                if (pinControls) controlsVisible = true
            }
            // A pause tapped while the controls were already fading out (the 3 s auto-hide) left the player
            // paused with no controls (devcheck p11_frame_step, 2026-10-23): pausing shows them.
            LaunchedEffect(playerState.paused) {
                if (playerState.paused && !isLocked) controlsVisible = true
            }
            var showAspectIndicator by remember { mutableStateOf(false) }

            LaunchedEffect(aspectIndicatorTrigger) {
                if (aspectIndicatorTrigger > 0L) {
                    showAspectIndicator = true
                    kotlinx.coroutines.delay(1200)
                    showAspectIndicator = false
                }
            }

            BackHandler(enabled = isLocked && !isInPip) {
                Log.i("VP", "Back press ignored: screen is locked")
            }

            BackHandler(enabled = showDebugOverlay && !isLocked && !isInPip) {
                Log.i("VP", "Back press: dismiss debug overlay")
                showDebugOverlay = false
            }

            VibeTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color.Black
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        VideoSurface(
                            playerEngine = playerEngine,
                            matchDisplayRefreshRate = matchDisplayRefreshRate,
                            currentPath = activePath,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (playerState.direct) {
                            val subtitles by playerEngine.plainSubtitles.collectAsState()
                            PlainSubtitles(subtitles.first, subtitles.second, subtitleStyle, playerState.videoWidth, playerState.videoHeight, playerState.aspect)
                        }

                        if (!isInPip) {
                            GestureLayer(
                                modifier = Modifier.fillMaxSize(),
                                isLocked = isLocked,
                                gesturesEnabled = gesturesEnabled,
                                skipSeconds = skipSeconds,
                                initialBrightness = initialBrightness(),
                                onBrightnessChanged = { b ->
                                    val lp = window.attributes
                                    lp.screenBrightness = b
                                    window.attributes = lp
                                },
                                volumeFlow = volume.level,
                                maxVolume = VolumeBoost.totalLevels(volume.systemMax, volumeBoostMax),
                                triggerVolumeIndicatorFlow = volume.changed,
                                onVolumeChanged = volume::set,
                                volumePercent = { level -> VolumeBoost.percent(level, volume.systemMax, volumeBoostMax) },
                                getCurrentPositionMs = { playerEngine.currentPositionMs() },
                                durationMs = playerState.durationMs,
                                zoomState = zoomState,
                                onZoom = playerEngine::setZoom,
                                pictureSize = { screen ->
                                    DirectOutput.size(playerState.aspect, playerState.videoWidth, playerState.videoHeight, screen.width, screen.height)
                                },
                                onResetZoom = { playerEngine.resetZoomAndPan() },
                                onSeekRelative = { deltaSec, exact ->
                                    playerEngine.seekRelative(deltaSec, exact)
                                },
                                onSeekTo = { playerEngine.seekTo(it, exact = true) },
                                holdSpeed = { viewModel.holdSpeed.value },
                                onHoldStart = { playerEngine.setSpeedOverride(it) },
                                onHoldEnd = { playerEngine.setSpeedOverride(null) },
                                onSingleTap = {
                                    controlsVisible = !controlsVisible
                                },
                                onDoubleTap = { isLeft ->
                                    controlsVisible = false
                                }
                            )

                            PlayerControls(
                                playerEngine = playerEngine,
                                playerState = playerState,
                                title = shown.title,
                                controlsVisible = controlsVisible,
                                isLocked = isLocked,
                                onToggleLock = {
                                    isLocked = !isLocked
                                    Log.i("VP", "Lock toggled: isLocked=$isLocked")
                                    if (isLocked) {
                                        controlsVisible = false
                                    }
                                },
                                onBack = { finish() },
                                onToggleDebug = { showDebugOverlay = !showDebugOverlay },
                                onHideControls = { if (!pinControls) controlsVisible = false },
                                onEnterPip = { enterPip() },
                                canSkipPrevious = neighbours.previous,
                                canSkipNext = neighbours.next,
                                onSkipPrevious = { viewModel.skipToNeighbour(forward = false) },
                                onSkipNext = { viewModel.skipToNeighbour(forward = true) },
                                onSelectAudioTrack = { viewModel.setAudioTrack(it) },
                                onSelectSubTrack = { viewModel.setSubtitleTrack(it) },
                                onSelectSpeed = { viewModel.setSpeed(it) },
                                onPersistSpeed = { viewModel.persistSpeed(it) },
                                onSetSubDelay = { viewModel.setSubDelay(it) },
                                onSetAudioDelay = { viewModel.setAudioDelay(it) },
                                onToggleMode = { viewModel.togglePlaybackMode() },
                                onSaveFrame = { saveFrame() },
                                onPlayOnTv = { viewModel.playOnTv(it) },
                                onSetDeinterlace = { viewModel.setDeinterlace(it) },
                                onPanelOpen = { panelOpen = it },
                                onSetDecoder = { viewModel.setDecoder(it) },
                                nightMode = nightMode,
                                onToggleNightMode = { viewModel.setNightMode(!nightMode) },
                                sleepTimer = sleepTimer,
                                onSetSleepTimer = { viewModel.setSleepTimer(it) },
                                rotationMode = currentRotation,
                                onCycleRotation = { rotationMode.value = rotationMode.value.next() },
                                pictureAdjust = pictureAdjust,
                                onPreviewPicture = { viewModel.previewPictureAdjust(it) },
                                onSavePicture = { viewModel.savePictureAdjust(it) },
                                equalizer = equalizer,
                                onPreviewEqualizer = { viewModel.previewEqualizer(it) },
                                onSaveEqualizer = { viewModel.saveEqualizer(it) },
                                onSelectShader = { viewModel.selectShaderPreset(it) },
                                showRemainingTime = showRemainingTime,
                                onToggleRemainingTime = { viewModel.toggleRemainingTime() },
                                subtitleStyle = subtitleStyle,
                                onSaveSubtitleStyle = { viewModel.saveSubtitleStyle(it) },
                                onSelectSecondSub = { viewModel.setSecondSubtitle(it) },
                                queue = queue,
                                onPlayQueued = { viewModel.playQueued(it) },
                                bookmarks = bookmarks,
                                onAddBookmark = { viewModel.addBookmark() },
                                onDeleteBookmark = { viewModel.deleteBookmark(it.id) },
                                folderShow = FolderShowControls(
                                    show = folderShow,
                                    currentSpeed = playerState.speed,
                                    onSetSpeed = { viewModel.setFolderSpeed(it) },
                                    onSetAutoSkip = { viewModel.setFolderAutoSkip(it) }
                                ),
                                onCycleAspect = { cycleAspect() },
                                onLoadSubtitle = {
                                    try {
                                        ownScreenOpens = true
                                        openSubtitleLauncher.launch(SubtitleCommands.OPEN_DOCUMENT_MIME_TYPES)
                                    } catch (e: Exception) {
                                        ownScreenOpens = false
                                        Log.e("VP", "Failed to launch OPEN_DOCUMENT: ${e.message}")
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.displayCutout)
                            )

                            if (!isInPip) {
                                PlayerNotice(waiting = playerState.opening || playerState.buffering, error = playerState.error?.let { playErrorText(it, activePath) })
                            }
                            if (!isLocked && !isInPip) {
                                ResumeChip(
                                    info = resumedFrom,
                                    onStartOver = { viewModel.startOver() },
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .windowInsetsPadding(WindowInsets.displayCutout)
                                        .padding(start = 24.dp, bottom = 112.dp)
                                )
                                UpNextCard(
                                    upNext = upNext,
                                    onPlayNow = { viewModel.playUpNext() },
                                    onCancel = { viewModel.cancelUpNext() },
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .windowInsetsPadding(WindowInsets.displayCutout)
                                        .padding(end = 24.dp, bottom = 112.dp)
                                )
                            }

                            if (!isLocked) {
                                ChapterSkipButton(
                                    chapters = playerState.chapters,
                                    currentChapter = playerState.currentChapter,
                                    controlsVisible = controlsVisible,
                                    onSkip = { playerEngine.skipChapter(it) },
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .windowInsetsPadding(WindowInsets.displayCutout)
                                        .padding(end = 24.dp, bottom = 112.dp)
                                )
                            }

                            AspectIndicator(
                                visible = showAspectIndicator,
                                aspect = aspectIndicatorText,
                                modifier = Modifier.align(Alignment.Center)
                            )

                            if (showDebugOverlay) {
                                DebugOverlay(
                                    playerEngine = playerEngine,
                                    onClose = { showDebugOverlay = false },
                                    modifier = Modifier
                                        .windowInsetsPadding(WindowInsets.displayCutout)
                                        .padding(top = 80.dp, start = 16.dp)
                                        .align(Alignment.TopStart)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private val startupHints by lazy { getSharedPreferences("startup_hint", Context.MODE_PRIVATE) }

    /**
     * P7-02, IO: (1) give the engine its config straight away, using the mode/renderer seen last time
     * (no DataStore read needed), so the first mpv handle is built once; (2) read the real settings
     * and resolve the config for the open; (3) resolve a content:// URI. The open waits for these.
     */
    private fun startStartupWork(engine: PlayerEngine) {
        startupDeferred = lifecycleScope.async(Dispatchers.IO) {
            val modeHint = startupHints.getString("mode", null)?.let {
                runCatching { PlaybackModeOption.valueOf(it) }.getOrNull()
            }
            val rendererHint = startupHints.getString("renderer", null)?.let {
                runCatching { RendererOption.valueOf(it) }.getOrNull()
            }
            val videoPath = shown.path
            val targetKey = currentIdentityKey
            val detectedClip = if (videoPath.isNotEmpty()) {
                VideoFormatDetector.detectClip(applicationContext, videoPath, targetKey)
            } else null
            // Normally loaded by onCreate's background thread already; reads the decoders once per ROM build.
            DeviceProfiler.ensure(applicationContext)
            val decoderHint = AppSettings(
                softwareFormats = startupHints.getStringSet("software", null).orEmpty(),
                copiedFormats = startupHints.getStringSet("copied", null).orEmpty(),
                directFormats = startupHints.getStringSet("direct", null).orEmpty()
            )
            val hinted = setup.resolve(intent, modeHint, rendererHint, detectedClip, decoderHint::decoderFor)
            // false: the handle exists already (running session, or init stopped waiting). No
            // reconfigure here: an open applies the configuration from settings in
            // PlaybackService.openVideo, and a re-attach must not touch the playing file (a config
            // resolved without settings uses renderer Auto and would rebuild the handle).
            engine.provideInitialConfig(hinted)
            val settings = viewModel.appSettingsRepository.appSettingsFlow.first()
            if (settings.playbackMode.name != modeHint?.name || settings.renderer.name != rendererHint?.name ||
                settings.softwareFormats != decoderHint.softwareFormats || settings.copiedFormats != decoderHint.copiedFormats ||
                settings.directFormats != decoderHint.directFormats
            ) {
                startupHints.edit()
                    .putString("mode", settings.playbackMode.name)
                    .putString("renderer", settings.renderer.name)
                    .putStringSet("software", settings.softwareFormats)
                    .putStringSet("copied", settings.copiedFormats)
                    .putStringSet("direct", settings.directFormats)
                    .apply()
            }
            computeStartup(settings, detectedClip)
        }
        contentDeferred = lifecycleScope.async(Dispatchers.IO) { resolveContentOnIo() }
    }

    private fun computeStartup(settings: AppSettings, clip: ClipInfo? = null): Startup {
        val preset = shaderPresetNamed(intent.getStringExtra("shader") ?: intent.getStringExtra("shader_preset"))
        return Startup(setup.resolve(intent, settings, clip), preset)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun initialBrightness(): Float = window.attributes.screenBrightness.let {
        if (it < 0f) 0.5f else it
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // singleTop: a benchmark launch can arrive here, and a normal open (notification, browser) after
        // a benchmark must not keep the benchmark flag (no history writes, no notification).
        PlaybackService.benchmarkRun = intent.getBooleanExtra("benchmark", false)
        val oldPath = viewModel.nowPlaying.value?.path ?: shown.path
        // A content:// target is resolved on IO in openResolvedVideo: a network file (P13 provider) connects
        // to its server while opening, which must not happen on the main thread.
        resolveVideoPath()
        val forceHwdec = intent.getStringExtra("force_hwdec") ?: intent.getStringExtra("hwdec")
        if (!forceHwdec.isNullOrEmpty()) {
            playerEngine.setHwdec(forceHwdec)
        }
        if (shown.path != oldPath) {
            // openVideo resolves the per-format configuration and reconfigures at most once.
            // playbackStarted: a cold-start open still waiting for a permission result must not
            // run afterwards and replace this one.
            playbackStarted = true
            openResolvedVideo()
        } else {
            shown.waiting = false
            // Same file (notification tap, re-launch): setup.resolve() without settings and format
            // never equals the engine's per-format config, so reconfigure only on explicit extras.
            if (hasConfigExtras(intent)) {
                val config = setup.resolve(intent)
                if (config != playerEngine.playbackConfig) playerEngine.reconfigure(config)
            }
            if (hasTarget(intent) && playerEngine.state.value.paused) playerEngine.play()
        }
    }

    private fun hasTarget(intent: Intent): Boolean = !intent.getStringExtra("path").isNullOrEmpty() || intent.data != null

    private fun hasConfigExtras(intent: Intent): Boolean = listOf(
        "mode", "playback_mode", "renderer", "decoder",
        "fast_profile", "profile_fast", "profile", "probe_vo", "probe_renderer", "mpv_msg_level"
    ).any { intent.hasExtra(it) }

    /** Main thread: a content URI is only kept in [pendingContentUri]; [resolveContentOnIo] fills in its title and fd path. */
    private fun resolveVideoPath() {
        shown.waiting = hasTarget(intent)
        currentIdentityKey = null
        currentFolderKey = null
        pendingContentUri = null
        val extraPath = intent.getStringExtra("path")
        val dataUri = intent.data
        if (!extraPath.isNullOrEmpty()) {
            shown.path = extraPath
            shown.title = File(extraPath).name
        } else if (dataUri != null) {
            val scheme = dataUri.scheme
            if (scheme == "file") {
                val path = dataUri.path ?: dataUri.toString()
                shown.path = path
                shown.title = File(path).name
            } else if (scheme == "content") {
                shown.title = dataUri.lastPathSegment ?: "Video"
                shown.path = dataUri.toString()
                pendingContentUri = dataUri
                currentIdentityKey = dataUri.toString()
                currentFolderKey = dataUri.toString().substringBeforeLast('/', "")
            } else {
                shown.path = dataUri.toString()
                shown.title = dataUri.lastPathSegment ?: "Video"
                currentIdentityKey = dataUri.toString()
            }
            // P13: the network browser passes the name it showed (a channel, a DLNA title).
            intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let { shown.title = it }
        } else {
            // Launched without a target (notification tap after the player was closed with background
            // audio on): show the file the service is playing.
            PlaybackService.currentInstance?.let { s ->
                s.currentPath.value?.let { shown.path = it }
                shown.title = s.currentVideoTitle.value
            }
        }
        Log.i("VP", "Resolved video path: ${shown.path} (title: ${shown.title})")
    }

    /** IO: display name and file descriptor of a content:// target (see resolveVideoPath). */
    private fun resolveContentOnIo() {
        val uri = pendingContentUri
        if (uri != null) {
            val title = queryDisplayName(uri)
            val path = resolveContentUri(uri)
            // A new intent (onNewIntent -> resolveVideoPath) may have replaced the target meanwhile.
            if (pendingContentUri == uri) {
                shown.title = title
                shown.path = path
                pendingContentUri = null
            } else {
                path.removePrefix("fdclose://").takeIf { path.startsWith("fdclose://") }?.toIntOrNull()
                    ?.let { quietly { ParcelFileDescriptor.adoptFd(it).close() } }
            }
        } else if (!shown.path.startsWith("fdclose://")) {
            val file = File(shown.path)
            Log.i("VP", "File access: path=${shown.path} exists=${file.exists()} canRead=${file.canRead()} size=${file.length()}")
        }
    }

    /** @param useStartup the cold-start open: reuse the work started in onCreate instead of redoing it. */
    private fun openResolvedVideo(useStartup: Boolean = false) {
        // A new intent replaces an open still waiting for its start-up work (that one carries the
        // previous file's format config and would open the new path with it).
        openJob?.cancel()
        openJob = lifecycleScope.launch {
            val startup = startupDeferred.takeIf { useStartup }?.await()
                ?: withContext(Dispatchers.IO) {
                    computeStartup(viewModel.appSettingsRepository.appSettingsFlow.first())
                }
            if (useStartup) contentDeferred?.await()
            else if (pendingContentUri != null) withContext(Dispatchers.IO) { resolveContentOnIo() }
            val debugStartMs = if (intent.hasExtra("start_ms")) {
                intent.getLongExtra("start_ms", -1L).takeIf { it >= 0 }
                    ?: intent.getIntExtra("start_ms", -1).toLong().takeIf { it >= 0 }
                    ?: intent.getStringExtra("start_ms")?.toLongOrNull()?.takeIf { it >= 0 }
            } else null
            shown.waiting = false
            viewModel.openVideo(
                path = shown.path,
                identityKey = currentIdentityKey,
                folderKey = currentFolderKey,
                title = shown.title,
                playbackConfig = startup.config,
                shaderPreset = startup.preset,
                startPositionOverride = debugStartMs,
                netHints = netHintsFrom(intent)
            )
        }
    }

    /** P13: sign-in / IPTV headers and the live flag the network browser put on the intent. */
    private fun netHintsFrom(intent: Intent): NetHints? {
        val headers = intent.getStringArrayListExtra(EXTRA_NET_HEADERS).orEmpty()
        val ua = intent.getStringExtra(EXTRA_NET_USER_AGENT)
        val referrer = intent.getStringExtra(EXTRA_NET_REFERRER)
        val live = intent.getBooleanExtra(EXTRA_NET_LIVE, false)
        if (headers.isEmpty() && ua == null && referrer == null && !live) return null
        return NetHints(headers, ua, referrer, live)
    }

    private fun queryDisplayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx != -1) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrEmpty()) return name
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("VP", "Failed to query displayName: ${e.message}")
        }
        return uri.lastPathSegment ?: "Video"
    }

    private fun resolveContentUri(uri: Uri): String {
        try {
            val pfd = contentResolver.openFileDescriptor(uri, "r")
            if (pfd != null) {
                val fd = pfd.detachFd()
                return "fdclose://$fd"
            }
        } catch (e: Exception) {
            Log.e("VP", "Failed to openFileDescriptor for $uri: ${e.message}", e)
        }
        return uri.toString()
    }

    private fun checkPermissionAndProceed() {
        val dataUri = intent.data
        // content:// carries its own grant; a stream URL (P13) needs no storage permission.
        if (dataUri != null && (dataUri.scheme == "content" || NetOptions.isUrl(dataUri.toString()))) {
            tryStartPlayback()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                tryStartPlayback()
            } else {
                requestPermissionLauncher.launch(Manifest.permission.READ_MEDIA_VIDEO)
            }
        } else {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                tryStartPlayback()
            } else {
                requestPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
    }

    private fun tryStartPlayback() {
        if (playbackStarted) return

        val forceHwdec = intent.getStringExtra("force_hwdec") ?: intent.getStringExtra("hwdec")
        if (!forceHwdec.isNullOrEmpty()) {
            playerEngine.setHwdec(forceHwdec)
        }
        if (com.vibeplayer.BuildConfig.DEBUG) {
            if (intent.getBooleanExtra("debug_stall", false)) {
                playerEngine.debugSimulateStallOnce = true
            }
            if (intent.getBooleanExtra("force_vulkan_failure", false) ||
                intent.getBooleanExtra("debug_force_vulkan_failure", false) ||
                intent.getBooleanExtra("force_vk_fail", false)
            ) {
                playerEngine.debugForceVulkanFailureOnce = true
            }
            if (intent.getBooleanExtra("force_gles_failure", false) ||
                intent.getBooleanExtra("debug_force_gles_failure", false) ||
                intent.getBooleanExtra("force_gl_fail", false)
            ) {
                playerEngine.debugForceGlesFailureOnce = true
            }
        }
        playbackStarted = true
        if (!hasTarget(intent) && PlaybackService.currentInstance?.currentPath?.value == shown.path) {
            Log.i("VP", "PlayerActivity re-attached to the running session of ${shown.path}; not reloading")
            return
        }
        openResolvedVideo(useStartup = true)
    }

    private fun windowBounds(): Rect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) windowManager.currentWindowMetrics.bounds
        else Rect(0, 0, window.decorView.width, window.decorView.height)

    fun enterPip() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        val bounds = windowBounds()
        val state = playerEngine.state.value
        val params = PipHelper.buildPipParams(
            context = this,
            videoWidth = state.videoWidth,
            videoHeight = state.videoHeight,
            windowWidth = bounds.width(),
            windowHeight = bounds.height(),
            isPaused = state.paused,
            startsByItself = PipHelper.startsByItself(state)
        )
        try {
            val success = enterPictureInPictureMode(params)
            Log.i("VP", "enterPictureInPictureMode: success=$success")
        } catch (e: Exception) {
            Log.e("VP", "Failed to enter Picture-in-Picture: ${e.message}", e)
        }
    }

    private val debugReceiver by lazy { if (com.vibeplayer.BuildConfig.DEBUG) PlayerDebugReceiver(viewModel) else null }

    private fun updatePipParams(state: PipState) {
        val bounds = windowBounds()
        val rectHint = PipHelper.calculateSourceRectHint(bounds.width(), bounds.height(), state.videoWidth, state.videoHeight)
        val params = PipHelper.buildPipParams(
            context = this,
            videoWidth = state.videoWidth,
            videoHeight = state.videoHeight,
            windowWidth = bounds.width(),
            windowHeight = bounds.height(),
            isPaused = state.paused,
            startsByItself = state.startsByItself
        )
        try {
            setPictureInPictureParams(params)
            val rectStr = rectHint?.let { "${it.left},${it.top},${it.right},${it.bottom}" } ?: "none"
            val boundsStr = "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
            Log.i("VP", "PiP params set: bounds=$boundsStr sourceRectHint=$rectStr")
        } catch (e: Exception) {
            Log.w("VP", "Failed to setPictureInPictureParams: ${e.message}")
        }
    }

    private data class PipState(
        val videoWidth: Int,
        val videoHeight: Int,
        val paused: Boolean,
        val startsByItself: Boolean
    )

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (ownScreenOpens) return
        if (PipHelper.startsByItself(playerEngine.state.value)) {
            Log.i("VP", "onUserLeaveHint: entering PiP")
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val bounds = windowBounds()
        val boundsStr = "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
        Log.i("VP", "onPictureInPictureModeChanged: isInPictureInPictureMode=$isInPictureInPictureMode bounds=$boundsStr")
        _isInPipFlow.value = isInPictureInPictureMode
        playerEngine.setIsInPip(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) {
            hideSystemBars()
            // P5-05: leaving PiP while stopped = the mini player was closed (X or fling). Expanding
            // arrives while still started; screen-off keeps PiP mode. The activity is not destroyed
            // by the system then and its binding kept the paused service in the foreground with a
            // stale notification: end the session and finish.
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                Log.i("VP", "Mini player closed -> ending the session and finishing")
                PlaybackService.currentInstance?.stopFromUser()
                finish()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Log.i("VP", "PlayerActivity onStart")
        PlaybackService.playersShown++
        // The screen came back on over the mini player: no callback says that it is still one.
        _isInPipFlow.value = isInPictureInPictureMode
        volume.reconcile()
        try {
            val filter = IntentFilter(VolumeControl.CHANGED)
            ContextCompat.registerReceiver(this, volume.receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
            Log.w("VP", "Failed to register volume receiver: ${e.message}")
        }
        try {
            val pipFilter = IntentFilter().apply {
                addAction(PipHelper.ACTION_REWIND)
                addAction(PipHelper.ACTION_PLAY_PAUSE)
                addAction(PipHelper.ACTION_FORWARD)
            }
            ContextCompat.registerReceiver(this, pipReceiver, pipFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
            Log.w("VP", "Failed to register pip receiver: ${e.message}")
        }
        if (debugReceiver != null) {
            try {
                val debugFilter = IntentFilter().apply {
                    addAction("com.vibeplayer.DEBUG_ACTION")
                    addAction("com.vibeplayer.DEBUG_DOUBLE_TAP")
                }
                ContextCompat.registerReceiver(this, debugReceiver, debugFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
            } catch (e: Exception) {
                Log.w("VP", "Failed to register debug receiver: ${e.message}")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Log.i("VP", "PlayerActivity onResume")
        ownScreenOpens = false
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    /** P10-09: HDR colour mode and desired headroom on the window; the default (SDR) values when off. */
    private fun applyHdrWindowMode(hdr: Boolean) {
        try {
            window.colorMode = if (hdr) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
            if (Build.VERSION.SDK_INT >= 35) window.desiredHdrHeadroom = if (hdr) HdrOutputPolicy.DESIRED_HEADROOM else 0f
            Log.i("VP-HDR", "window colorMode=${window.colorMode}")
        } catch (e: Throwable) {
            Log.w("VP-HDR", "window HDR mode not applied: ${e.message}")
        }
    }

    override fun onPause() {
        super.onPause()
        Log.i("VP", "PlayerActivity onPause (isInPip=$isInPictureInPictureMode)")
        viewModel.saveCurrentPosition()
    }

    override fun onStop() {
        super.onStop()
        Log.i("VP", "PlayerActivity onStop (isInPip=$isInPictureInPictureMode, wasInPip=${_isInPipFlow.value})")
        PlaybackService.playersShown--
        val inPip = isInPictureInPictureMode || _isInPipFlow.value
        if (inPip) {
            // P10-10: screen-off also stops the PiP activity (isInPictureInPictureMode still true).
            // Tell it apart from the user closing the mini player by the screen state: with the
            // screen off and background audio on, keep playing (the foreground service keeps the
            // audio alive); a mini player closed by the user pauses as before.
            val screenOff = !getSystemService(PowerManager::class.java).isInteractive
            if (screenOff && viewModel.isBackgroundAudioEnabled()) {
                Log.i("VP", "PiP stopped by screen-off -> background audio is on, continuing playback")
            } else {
                Log.i("VP", "PiP dismissed/closed onStop -> stopping playback")
                playerEngine.pause()
            }
            _isInPipFlow.value = false
        } else {
            if (isChangingConfigurations || PlaybackService.playersShown > 0) {
                Log.i("VP", "PlayerActivity onStop: another player screen takes over, playback goes on")
            } else if (!viewModel.isBackgroundAudioEnabled()) {
                Log.i("VP", "PlayerActivity onStop outside PiP -> pausing playback (background audio off)")
                playerEngine.pause()
            } else {
                Log.i("VP", "PlayerActivity onStop outside PiP -> background audio is on, continuing playback")
            }
        }
        viewModel.saveCurrentPosition()
        try {
            unregisterReceiver(volume.receiver)
        } catch (_: Exception) {}
        try {
            unregisterReceiver(pipReceiver)
        } catch (_: Exception) {}
        if (debugReceiver != null) {
            try {
                unregisterReceiver(debugReceiver)
            } catch (_: Exception) {}
        }
        val lp = window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
        Log.i("VP", "Reset window brightness override on exit")
    }

    override fun onDestroy() {
        super.onDestroy()
        applyHdrWindowMode(false)
        Log.i("VP", "PlayerActivity onDestroy")
        ThumbnailPause.setPaused(false)
    }
}
