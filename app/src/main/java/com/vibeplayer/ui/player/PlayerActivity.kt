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
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption
import com.vibeplayer.playback.DeviceProfiler
import com.vibeplayer.playback.FormatTableLoader
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.player.ClipInfo
import com.vibeplayer.player.DebugMpvOptions
import com.vibeplayer.player.MemoryBudget
import com.vibeplayer.player.NativeLibs
import com.vibeplayer.player.NetHints
import com.vibeplayer.player.NetOptions
import com.vibeplayer.player.Renderer
import com.vibeplayer.player.ShaderPreset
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
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.playback.PlaybackService
import com.vibeplayer.player.PerfLog
import com.vibeplayer.player.HdrOutputPolicy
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
import com.vibeplayer.playback.VulkanDriverCache
import com.vibeplayer.player.EfficientPath
import com.vibeplayer.player.FormatProfileTable
import com.vibeplayer.player.PlaybackConfig
import com.vibeplayer.player.RendererSetting
import com.vibeplayer.player.VideoFormat
import com.vibeplayer.player.PlaybackMode

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioManager
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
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

        /** P7-02: deferred start-up work (thumbnails, permission dialog) resumes at the latest after this. */
        const val STARTUP_DEFER_TIMEOUT_MS = 4000L

        /** P7-03: debug-only. When true the controls are pinned visible (no 3 s auto-hide) so a
         * recomposition measurement can run with the controls on screen. Set from the manifest
         * DebugActionReceiver (adb broadcast), which cannot reach the activity's runtime receiver. */
        val pinControlsFlow = MutableStateFlow(false)
    }

    val viewModel: PlayerViewModel by viewModels()
    val playerEngine: PlayerEngine get() = viewModel.playerEngine
    private var playbackStarted = false
    @Volatile private var currentVideoPath: String = "/sdcard/Movies/vibeplayer-test/ichiban.mp4"
    // State: a content:// title is resolved off the main thread after the first composition.
    private var currentVideoTitle: String by mutableStateOf("ichiban.mp4")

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

    private lateinit var audioManager: AudioManager
    private val _volumeFlow = MutableStateFlow(0)
    /** Rotate button in the More sheet; Auto follows the video. For this player screen only. */
    private val rotationMode = MutableStateFlow(RotationMode.AUTO)
    private val _triggerVolumeIndicatorFlow = MutableStateFlow(0L)
    private val volumeFlow = _volumeFlow.asStateFlow()
    private val triggerVolumeIndicatorFlow = _triggerVolumeIndicatorFlow.asStateFlow()
    private val maxMusicVolume by lazy { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                PipHelper.ACTION_REWIND -> {
                    Log.i("VP", "PiP Action: Rewind 10s")
                    playerEngine.seekRelative(-10.0, exact = true)
                }
                PipHelper.ACTION_PLAY_PAUSE -> {
                    Log.i("VP", "PiP Action: Play/Pause")
                    playerEngine.togglePause()
                }
                PipHelper.ACTION_FORWARD -> {
                    Log.i("VP", "PiP Action: Forward 10s")
                    playerEngine.seekRelative(10.0, exact = true)
                }
            }
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                val streamType = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                if (streamType == AudioManager.STREAM_MUSIC) {
                    val vol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    // Turned down elsewhere (shade, another app): the boost ends with it.
                    if (vol < maxMusicVolume) playerEngine.setBoostVolume(VolumeBoost.NONE.toDouble())
                    _volumeFlow.value = currentVolumeLevel()
                    _triggerVolumeIndicatorFlow.value = System.currentTimeMillis()
                }
            }
        }
    }

    // P10-04: Volume keys handled here. Back navigation does not rely on KEYCODE_BACK (not delivered on
    // targetSdk 37 predictive back); all back paths use BackHandler / OnBackPressedDispatcher.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                applyVolumeLevel(currentVolumeLevel() + 1)
                _triggerVolumeIndicatorFlow.value = System.currentTimeMillis()
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                applyVolumeLevel(currentVolumeLevel() - 1)
                _triggerVolumeIndicatorFlow.value = System.currentTimeMillis()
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

    private fun onPlayerKey(key: PlayerKey) {
        fun volume(steps: Int) {
            applyVolumeLevel(currentVolumeLevel() + steps)
            _triggerVolumeIndicatorFlow.value = System.currentTimeMillis()
        }
        val step = viewModel.skipSeconds.value.toDouble()
        when (key) {
            PlayerKey.PLAY_PAUSE -> playerEngine.togglePause()
            PlayerKey.BACK_STEP -> playerEngine.seekRelative(-step, exact = true)
            PlayerKey.FORWARD_STEP -> playerEngine.seekRelative(step, exact = true)
            PlayerKey.NEXT -> viewModel.skipToNeighbour(forward = true)
            PlayerKey.PREVIOUS -> viewModel.skipToNeighbour(forward = false)
            PlayerKey.FRAME_BACK -> playerEngine.frameStep(false)
            PlayerKey.FRAME_FORWARD -> playerEngine.frameStep(true)
            PlayerKey.VOLUME_UP -> volume(1)
            PlayerKey.VOLUME_DOWN -> volume(-1)
            PlayerKey.SLOWER, PlayerKey.FASTER -> {
                val speed = (playerEngine.state.value.speed + if (key == PlayerKey.FASTER) 0.25 else -0.25).coerceIn(0.25, 4.0)
                viewModel.setSpeed(speed)
                viewModel.persistSpeed(speed)
                playerEngine.showOnScreenMessage("Speed ${HoldGesture.label(speed)}")
            }
            PlayerKey.ASPECT -> cycleAspect()
            PlayerKey.SAVE_FRAME -> saveFrame()
            PlayerKey.CONTROLS -> controlsVisible = !controlsVisible
        }
    }

    private fun cycleAspect() {
        val modes = listOf("fit", "crop", "stretch", "16:9", "4:3")
        val next = modes[(modes.indexOf(playerEngine.state.value.aspect ?: "fit").coerceAtLeast(0) + 1) % modes.size]
        viewModel.setAspect(next)
        aspectIndicatorText = next
        aspectIndicatorTrigger = System.currentTimeMillis()
    }

    private val requestStorageForFrame = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) saveFrame() }

    private fun saveFrame() {
        // Before Android 10 an app needs a permission to add a picture.
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestStorageForFrame.launch(permission)
            return
        }
        lifecycleScope.launch {
            val name = FrameSaver.fileName(currentVideoTitle, playerEngine.currentPositionMs())
            val frame = playerEngine.copyFrame()
            val saved = frame != null && withContext(Dispatchers.IO) {
                try {
                    FrameSaver.save(applicationContext, frame, name)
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

    /** Media volume plus the mpv boost as one level (0..[VolumeBoost.totalLevels]). */
    private fun currentVolumeLevel(): Int = VolumeBoost.level(
        audioManager.getStreamVolume(AudioManager.STREAM_MUSIC), playerEngine.boostVolume,
        maxMusicVolume, viewModel.volumeBoostMax.value
    )

    /** Sets one level of the combined scale: the media volume, then mpv's volume above 100 %. */
    private fun applyVolumeLevel(level: Int) {
        val boostMax = viewModel.volumeBoostMax.value
        val l = level.coerceIn(0, VolumeBoost.totalLevels(maxMusicVolume, boostMax))
        val split = VolumeBoost.split(l, maxMusicVolume, boostMax)
        if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) != split.systemVolume) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, split.systemVolume, 0)
        }
        // Android may hold the media volume below its maximum (safe headphone volume): no boost then.
        val actual = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val mpvVolume = if (actual < maxMusicVolume) VolumeBoost.NONE.toDouble() else split.mpvVolume
        playerEngine.setBoostVolume(mpvVolume)
        _volumeFlow.value = if (actual == split.systemVolume) l else VolumeBoost.level(actual, mpvVolume, maxMusicVolume, boostMax)
    }

    /**
     * The boost lives in the engine across files and player screens, while the media volume may have
     * been lowered meanwhile without this screen seeing it (its receiver runs only while started).
     */
    private fun reconcileVolumeBoost() {
        if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) < maxMusicVolume) {
            playerEngine.setBoostVolume(VolumeBoost.NONE.toDouble())
        }
        _volumeFlow.value = currentVolumeLevel()
    }

    private fun resolveConfig(
        appSettings: AppSettings,
        clip: ClipInfo? = null
    ): PlaybackConfig =
        resolveConfig(appSettings.playbackMode, appSettings.renderer, clip, appSettings.softwareFormats)

    /** Null mode/renderer (no settings yet): keep what the service-owned engine runs. */
    private fun resolveConfig(
        modeSetting: PlaybackModeOption? = null,
        rendererSetting: RendererOption? = null,
        clip: ClipInfo? = null,
        softwareFormats: Set<String> = emptySet()
    ): PlaybackConfig {
        val format = clip?.format
        val modeArg = intent.getStringExtra("mode") ?: intent.getStringExtra("playback_mode")
        val mode = when (modeArg?.lowercase()) {
            "quality" -> PlaybackMode.QUALITY
            "efficient" -> PlaybackMode.EFFICIENT
            // Without settings (onCreate/onNewIntent) keep what the service-owned engine already
            // runs, so reopening from the notification never flips a playing file's mode.
            else -> when {
                modeSetting == null -> playerEngine.playbackConfig.mode
                modeSetting == PlaybackModeOption.QUALITY -> PlaybackMode.QUALITY
                else -> PlaybackMode.EFFICIENT
            }
        }

        val rendererArg = intent.getStringExtra("renderer")
        val targetRendererSetting = when (rendererArg?.lowercase()) {
            "vulkan" -> RendererSetting.VULKAN
            "gles", "opengl" -> RendererSetting.GLES
            "auto" -> RendererSetting.AUTO
            else -> when (rendererSetting) {
                RendererOption.VULKAN -> RendererSetting.VULKAN
                RendererOption.OPENGL -> RendererSetting.GLES
                RendererOption.AUTO -> RendererSetting.AUTO
                null -> RendererSetting.AUTO
            }
        }

        val libMpvChoices = playerEngine.availableGpuApis.ifEmpty {
            PlayerEngine.cachedGpuApis.ifEmpty {
                PlayerEngine.getGpuApiChoices()
            }
        }
        val libMpvHasVulkan = libMpvChoices.any { it.equals("vulkan", ignoreCase = true) }
        val effectiveFormat = format ?: VideoFormat.OTHER
        val isVulkanAvailable = VulkanDriverCache.isVulkanAvailable(
            context = applicationContext,
            format = effectiveFormat,
            libMpvHasVulkan = libMpvHasVulkan
        ) && !PlayerEngine.sessionVulkanFailed

        val resolvedProfile = if (format != null) {
            FormatProfileTable.resolve(
                format = format,
                mode = mode,
                rendererSetting = targetRendererSetting,
                isVulkanAvailableForFormat = isVulkanAvailable,
                clip = clip,
                software = format.formatKey in softwareFormats
            )
        } else null

        val pathArg = intent.getStringExtra("efficient_path") ?: intent.getStringExtra("path_mode")
        val path = when (pathArg?.lowercase()) {
            "path_a", "a" -> EfficientPath.PATH_A
            else -> EfficientPath.PATH_B
        }
        MemoryBudget.useLegacyCache =
            com.vibeplayer.BuildConfig.DEBUG && intent.getBooleanExtra("legacy_cache", false) // P7-07 A/B
        // Debug-only test hooks (B-08 comparison): renderer probe and mpv log detail.
        val debugMsgLevel = if (com.vibeplayer.BuildConfig.DEBUG) {
            intent.getStringExtra("mpv_msg_level")?.takeIf { it.isNotBlank() }
        } else null
        val shaderCache = File(cacheDir, "gpu-shader-cache").apply { mkdirs() }.absolutePath
        PlaybackConfig.defaultShaderCacheDir = shaderCache

        val fastProfile = intent.getBooleanExtra("fast_profile", false) ||
            intent.getBooleanExtra("profile_fast", false) ||
            intent.getStringExtra("profile")?.lowercase() == "fast"
        // Debug-only A/B hook (HEVC 10-bit 4K drop investigation, docs/BENCHMARK.md): extra mpv options.
        val debugMpvOptions = if (com.vibeplayer.BuildConfig.DEBUG) {
            DebugMpvOptions.parse(intent.getStringExtra("mpv_opts")).also {
                if (it.options.isNotEmpty()) Log.i("VP", "Debug mpv_opts: ${it.options}")
                if (it.rejected.isNotEmpty()) Log.w("VP", "Debug mpv_opts rejected (not in the allowlist): ${it.rejected}")
            }.options
        } else emptyMap()
        val decoderExtra = intent.getStringExtra("decoder")?.lowercase()
        val hwdecOverride = when (decoderExtra) {
            "software", "sw", "no" -> "no"
            "auto" -> null
            else -> intent.getStringExtra("force_hwdec") ?: intent.getStringExtra("hwdec")
                ?: resolvedProfile?.decodeMode?.hwdec
        }

        if (com.vibeplayer.BuildConfig.DEBUG) {
            val probeVo = intent.getStringExtra("probe_vo")
            val probeRenderer = intent.getStringExtra("probe_renderer")
            if (probeVo in setOf("gpu", "gpu-next") && probeRenderer in setOf("vulkan", "opengl")) {
                return PlaybackConfig(
                    mode = PlaybackMode.QUALITY,
                    renderer = if (probeRenderer == "vulkan") Renderer.VULKAN
                    else Renderer.GLES,
                    voOverride = probeVo,
                    debugMsgLevel = debugMsgLevel,
                    shaderCacheDir = shaderCache,
                    fastProfile = fastProfile,
                    hwdecOverride = hwdecOverride,
                    formatProfile = resolvedProfile,
                    debugMpvOptions = debugMpvOptions
                )
            }
        }

        val effectiveRenderer = resolvedProfile?.renderer ?: when (targetRendererSetting) {
            RendererSetting.VULKAN -> if (isVulkanAvailable) Renderer.VULKAN else Renderer.GLES
            RendererSetting.GLES -> Renderer.GLES
            RendererSetting.AUTO -> if (mode == PlaybackMode.QUALITY && isVulkanAvailable) Renderer.VULKAN else Renderer.GLES
        }

        return PlaybackConfig(
            mode = mode,
            efficientPath = path,
            renderer = effectiveRenderer,
            voOverride = resolvedProfile?.vo,
            debugMsgLevel = debugMsgLevel,
            shaderCacheDir = shaderCache,
            fastProfile = fastProfile,
            hwdecOverride = hwdecOverride,
            formatProfile = resolvedProfile,
            debugMpvOptions = debugMpvOptions
        )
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
                        requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        Log.i("VP", "POST_NOTIFICATIONS previously denied; not asking again")
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!NativeLibs.canRun) {
            Toast.makeText(this, "This build of Vibe Player does not run on this processor", Toast.LENGTH_LONG).show()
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
        resolveVideoPath(deferContent = true)
        startStartupWork(engine)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        volumeControlStream = AudioManager.STREAM_MUSIC
        reconcileVolumeBoost()

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
                .map { PipState(it.videoWidth, it.videoHeight, it.paused, it.durationMs > 0L) }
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
        // that is actually playing, and retain provider display names for content URIs.
        lifecycleScope.launch {
            viewModel.currentPath.collect { path ->
                if (path != null) {
                    currentVideoPath = path
                    if (path.startsWith("/")) currentVideoTitle = File(path).name
                }
            }
        }

        checkPermissionAndProceed()

        // Test hooks: debug builds only (the activity is exported).
        if (com.vibeplayer.BuildConfig.DEBUG && intent.getStringExtra("test") == "p1_02") {
            runP102Test()
        }
        if (com.vibeplayer.BuildConfig.DEBUG && intent.getStringExtra("test") == "p3_06") {
            runP306Test()
        }

        setContent {
            val playerState by playerEngine.state.collectAsState()
            val autoPath by viewModel.currentPath.collectAsState()
            val activePath = autoPath
            val shownTitle = when {
                activePath == null -> currentVideoTitle
                activePath.startsWith("/") -> File(activePath).name
                else -> currentVideoTitle
            }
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
            // A lower boost setting takes effect at once (the level may now be past the new top).
            // Only mpv's volume is lowered: the media volume is never raised here (the first value can be
            // the StateFlow's initial 100 before the settings load, with the media volume turned down).
            LaunchedEffect(volumeBoostMax) {
                if (playerEngine.boostVolume > volumeBoostMax) playerEngine.setBoostVolume(volumeBoostMax.toDouble())
                _volumeFlow.value = currentVolumeLevel()
            }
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
                                volumeFlow = volumeFlow,
                                maxVolume = VolumeBoost.totalLevels(maxMusicVolume, volumeBoostMax),
                                triggerVolumeIndicatorFlow = triggerVolumeIndicatorFlow,
                                onVolumeChanged = { level -> applyVolumeLevel(level) },
                                volumePercent = { level -> VolumeBoost.percent(level, maxMusicVolume, volumeBoostMax) },
                                getCurrentPositionMs = { playerEngine.currentPositionMs() },
                                durationMs = playerState.durationMs,
                                zoomState = zoomState,
                                onZoomChange = { z -> playerEngine.setVideoZoom(z, commit = false) },
                                onPanChange = { px, py -> playerEngine.setVideoPan(px, py, commit = false) },
                                onZoomCommit = { z -> playerEngine.setVideoZoom(z, commit = true) },
                                onPanCommit = { px, py -> playerEngine.setVideoPan(px, py, commit = true) },
                                onResetZoom = { playerEngine.resetZoomAndPan() },
                                onSeekRelative = { deltaSec, exact ->
                                    playerEngine.seekRelative(deltaSec, exact)
                                },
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
                                videoPath = shownTitle,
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
                                onPanelOpen = { panelOpen = it },
                                onSetSoftwareDecoding = { viewModel.setSoftwareDecoding(it) },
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
                                        openSubtitleLauncher.launch(SubtitleCommands.OPEN_DOCUMENT_MIME_TYPES)
                                    } catch (e: Exception) {
                                        Log.e("VP", "Failed to launch OPEN_DOCUMENT: ${e.message}")
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.displayCutout)
                            )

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
            val videoPath = currentVideoPath
            val targetKey = currentIdentityKey
            val detectedClip = if (videoPath.isNotEmpty()) {
                VideoFormatDetector.detectClip(applicationContext, videoPath, targetKey)
            } else null
            // Normally loaded by onCreate's background thread already; reads the decoders once per ROM build.
            DeviceProfiler.ensure(applicationContext)
            val softwareHint = startupHints.getStringSet("software", null).orEmpty()
            val hinted = resolveConfig(modeHint, rendererHint, detectedClip, softwareHint)
            // false: the handle exists already (running session, or init stopped waiting). No
            // reconfigure here: an open applies the configuration from settings in
            // PlaybackService.openVideo, and a re-attach must not touch the playing file (a config
            // resolved without settings uses renderer Auto and would rebuild the handle).
            engine.provideInitialConfig(hinted)
            val settings = viewModel.appSettingsRepository.appSettingsFlow.first()
            if (settings.playbackMode.name != modeHint?.name || settings.renderer.name != rendererHint?.name ||
                settings.softwareFormats != softwareHint
            ) {
                startupHints.edit()
                    .putString("mode", settings.playbackMode.name)
                    .putString("renderer", settings.renderer.name)
                    .putStringSet("software", settings.softwareFormats)
                    .apply()
            }
            computeStartup(settings, detectedClip)
        }
        contentDeferred = lifecycleScope.async(Dispatchers.IO) { resolveContentOnIo() }
    }

    private fun computeStartup(settings: AppSettings, clip: ClipInfo? = null): Startup {
        val shaderArg = intent.getStringExtra("shader") ?: intent.getStringExtra("shader_preset")
        val preset = when (shaderArg?.lowercase()) {
            "anime4k_a", "a" -> ShaderPreset.ANIME4K_A
            "anime4k_b", "b" -> ShaderPreset.ANIME4K_B
            "anime4k_c", "c" -> ShaderPreset.ANIME4K_C
            "snapdragon_gsr", "gsr" -> ShaderPreset.SNAPDRAGON_GSR
            "fsrcnnx" -> ShaderPreset.FSRCNNX
            "ravu" -> ShaderPreset.RAVU
            "none" -> ShaderPreset.NONE
            else -> null
        }
        return Startup(resolveConfig(settings, clip), preset)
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
        val oldPath = viewModel.currentPath.value ?: currentVideoPath
        // A content:// target is resolved on IO in openResolvedVideo: a network file (P13 provider) connects
        // to its server while opening, which must not happen on the main thread.
        resolveVideoPath(deferContent = true)
        val forceHwdec = intent.getStringExtra("force_hwdec") ?: intent.getStringExtra("hwdec")
        if (!forceHwdec.isNullOrEmpty()) {
            playerEngine.setHwdec(forceHwdec)
        }
        val hasExplicitTarget = !intent.getStringExtra("path").isNullOrEmpty() || intent.data != null
        if (currentVideoPath != oldPath) {
            // openVideo resolves the per-format configuration and reconfigures at most once.
            // playbackStarted: a cold-start open still waiting for a permission result must not
            // run afterwards and replace this one.
            playbackStarted = true
            openResolvedVideo()
        } else {
            // Same file (notification tap, re-launch): resolveConfig() without settings and format
            // never equals the engine's per-format config, so reconfigure only on explicit extras.
            if (hasConfigExtras(intent)) {
                val config = resolveConfig()
                if (config != playerEngine.playbackConfig) playerEngine.reconfigure(config)
            }
            if (hasExplicitTarget && playerEngine.state.value.paused) playerEngine.play()
        }
    }

    private fun hasConfigExtras(intent: Intent): Boolean = listOf(
        "mode", "playback_mode", "renderer", "efficient_path", "path_mode", "decoder",
        "fast_profile", "profile_fast", "profile", "probe_vo", "probe_renderer", "mpv_msg_level"
    ).any { intent.hasExtra(it) }

    /**
     * @param deferContent onCreate: do not query the content resolver here (main thread); keep the URI
     * in [pendingContentUri] and let [resolveContentOnIo] fill in title and fd path.
     */
    private fun resolveVideoPath(deferContent: Boolean = false) {
        currentIdentityKey = null
        currentFolderKey = null
        pendingContentUri = null
        val extraPath = intent.getStringExtra("path")
        val dataUri = intent.data
        if (!extraPath.isNullOrEmpty()) {
            currentVideoPath = extraPath
            currentVideoTitle = File(extraPath).name
        } else if (dataUri != null) {
            val scheme = dataUri.scheme
            if (scheme == "file") {
                val path = dataUri.path ?: dataUri.toString()
                currentVideoPath = path
                currentVideoTitle = File(path).name
            } else if (scheme == "content") {
                if (deferContent) {
                    currentVideoTitle = dataUri.lastPathSegment ?: "Video"
                    currentVideoPath = dataUri.toString()
                    pendingContentUri = dataUri
                } else {
                    currentVideoTitle = queryDisplayName(dataUri)
                    currentVideoPath = resolveContentUri(dataUri)
                }
                currentIdentityKey = dataUri.toString()
                currentFolderKey = dataUri.toString().substringBeforeLast('/', "")
            } else {
                currentVideoPath = dataUri.toString()
                currentVideoTitle = dataUri.lastPathSegment ?: "Video"
                currentIdentityKey = dataUri.toString()
            }
            // P13: the network browser passes the name it showed (a channel, a DLNA title).
            intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let { currentVideoTitle = it }
        } else {
            // Launched without a target (notification tap after the player was closed with background
            // audio on): show the file the service is playing, not the built-in default.
            PlaybackService.currentInstance?.let { s ->
                s.currentPath.value?.let { currentVideoPath = it }
                currentVideoTitle = s.currentVideoTitle.value
            }
        }
        Log.i("VP", "Resolved video path: $currentVideoPath (title: $currentVideoTitle)")
    }

    /** IO: display name and file descriptor of a content:// target (see resolveVideoPath). */
    private fun resolveContentOnIo() {
        val uri = pendingContentUri
        if (uri != null) {
            val title = queryDisplayName(uri)
            val path = resolveContentUri(uri)
            // A new intent (onNewIntent -> resolveVideoPath) may have replaced the target meanwhile.
            if (pendingContentUri == uri) {
                currentVideoTitle = title
                currentVideoPath = path
                pendingContentUri = null
            } else {
                path.removePrefix("fdclose://").takeIf { path.startsWith("fdclose://") }?.toIntOrNull()
                    ?.let { runCatching { ParcelFileDescriptor.adoptFd(it).close() } }
            }
        } else if (!currentVideoPath.startsWith("fdclose://")) {
            val file = File(currentVideoPath)
            Log.i("VP", "File access: path=$currentVideoPath exists=${file.exists()} canRead=${file.canRead()} size=${file.length()}")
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
            viewModel.openVideo(
                path = currentVideoPath,
                identityKey = currentIdentityKey,
                folderKey = currentFolderKey,
                title = currentVideoTitle,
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
        val noExplicitTarget = intent.getStringExtra("path").isNullOrEmpty() && intent.data == null
        if (noExplicitTarget && PlaybackService.currentInstance?.currentPath?.value == currentVideoPath) {
            Log.i("VP", "PlayerActivity re-attached to the running session of $currentVideoPath; not reloading")
            return
        }
        openResolvedVideo(useStartup = true)
    }

    private fun runP102Test() {
        lifecycleScope.launch(Dispatchers.Default) {
            Log.i("VP", "=== Starting P1-02 verification test in PlayerActivity ===")
            var threadAssertPassed = false
            try {
                withContext(Dispatchers.Main) {
                    playerEngine.assertCommandThread()
                }
            } catch (e: IllegalStateException) {
                Log.i("VP", "Main thread assertion check PASSED: caught expected exception: ${e.message}")
                threadAssertPassed = true
            }

            if (!threadAssertPassed) {
                Log.e("VP", "FAILED: Calling assertCommandThread on main thread did not throw!")
                return@launch
            }

            val testClip = currentVideoPath
            val runtime = Runtime.getRuntime()
            System.gc()
            val startMem = runtime.totalMemory() - runtime.freeMemory()

            var allSuccess = true
            for (i in 1..100) {
                try {
                    val testEngine = PlayerEngine()
                    testEngine.load(testClip)
                    testEngine.seekTo(5000, exact = false)
                    testEngine.seekTo(15000, exact = true)
                    testEngine.release(sync = true)
                    if (i % 20 == 0 || i == 100) {
                        val currentMem = runtime.totalMemory() - runtime.freeMemory()
                        Log.i("VP", "P1-02 loop progress: $i/100 completed. Used memory: ${currentMem / 1024} KB")
                    }
                } catch (e: Throwable) {
                    Log.e("VP", "P1-02 loop iteration $i failed: ${e.message}", e)
                    allSuccess = false
                    break
                }
            }

            System.gc()
            val endMem = runtime.totalMemory() - runtime.freeMemory()
            Log.i("VP", "=== P1-02 test completed. success=$allSuccess, memDelta=${(endMem - startMem) / 1024} KB ===")
        }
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
            hasDuration = state.durationMs > 0L
        )
        try {
            val success = enterPictureInPictureMode(params)
            Log.i("VP", "enterPictureInPictureMode: success=$success")
        } catch (e: Exception) {
            Log.e("VP", "Failed to enter Picture-in-Picture: ${e.message}", e)
        }
    }

    private val debugReceiver = if (com.vibeplayer.BuildConfig.DEBUG) {
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent == null) return
                val action = intent.getStringExtra("action")
                    ?: intent.action?.removePrefix("com.vibeplayer.")?.removePrefix("DEBUG_")?.lowercase()
                    ?: return
                Log.i("VP", "PlayerActivity debugReceiver: action=$action")
                when {
                    action == "pause" -> playerEngine.pause()
                    action == "play" -> playerEngine.play()
                    action == "toggle_pause" -> playerEngine.togglePause()
                    action == "next" -> viewModel.skipToNeighbour(true)
                    action == "prev" -> viewModel.skipToNeighbour(false)
                    action.startsWith("seek:") -> {
                        action.substringAfter("seek:").toLongOrNull()?.let { playerEngine.seekTo(it, exact = true) }
                    }
                    action == "seek" -> {
                        val ms = intent.getLongExtra("ms", -1L).takeIf { it >= 0 }
                            ?: intent.getLongExtra("position_ms", -1L).takeIf { it >= 0 }
                            ?: intent.getStringExtra("ms")?.toLongOrNull()
                        if (ms != null) {
                            playerEngine.seekTo(ms, exact = true)
                        } else {
                            val deltaSec = intent.getDoubleExtra("delta_s", 0.0)
                            if (deltaSec != 0.0) playerEngine.seekRelative(deltaSec, exact = true)
                        }
                    }
                    action.startsWith("aspect:") -> {
                        viewModel.setAspect(action.substringAfter("aspect:"))
                    }
                    action == "aspect" -> {
                        val mode = intent.getStringExtra("mode") ?: intent.getStringExtra("aspect")
                        if (mode != null) {
                            viewModel.setAspect(mode)
                        } else {
                            val modes = listOf("fit", "crop", "stretch", "16:9", "4:3")
                            val cur = playerEngine.state.value.aspect ?: "fit"
                            val nextMode = modes[(modes.indexOf(cur) + 1) % modes.size]
                            viewModel.setAspect(nextMode)
                        }
                    }
                    action.startsWith("speed:") -> {
                        action.substringAfter("speed:").toDoubleOrNull()?.let {
                            viewModel.setSpeed(it)
                            viewModel.persistSpeed(it)
                        }
                    }
                    action == "speed" -> {
                        val sp = intent.getDoubleExtra("speed", -1.0).takeIf { it > 0 }
                            ?: intent.getStringExtra("speed")?.toDoubleOrNull()
                        if (sp != null) {
                            viewModel.setSpeed(sp)
                            viewModel.persistSpeed(sp)
                        }
                    }
                    action == "double_tap" || intent.action == "com.vibeplayer.DEBUG_DOUBLE_TAP" -> {
                        val side = intent.getStringExtra("side")?.lowercase() ?: "right"
                        playerEngine.seekRelative(if (side == "left") -10.0 else 10.0, exact = true)
                    }
                    // Debug-only runtime shader toggle (P8-01 controlled same-frame check): applies the
                    // preset to the running engine without reloading the file, so a paused frame stays
                    // identical and only the shader differs. Does not touch the persisted setting.
                    action.startsWith("shader:") -> {
                        val name = action.substringAfter("shader:").lowercase()
                        val preset = when (name) {
                            "none" -> ShaderPreset.NONE
                            "anime4k_a", "a" -> ShaderPreset.ANIME4K_A
                            "anime4k_b", "b" -> ShaderPreset.ANIME4K_B
                            "anime4k_c", "c" -> ShaderPreset.ANIME4K_C
                            "snapdragon_gsr", "gsr" -> ShaderPreset.SNAPDRAGON_GSR
                            "fsrcnnx" -> ShaderPreset.FSRCNNX
                            "ravu" -> ShaderPreset.RAVU
                            else -> null
                        }
                        if (preset != null) {
                            Log.i("VP", "debugReceiver: runtime shader preset -> $preset")
                            playerEngine.setShaderPreset(preset)
                        }
                    }
                }

            }
        }
    } else null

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
            hasDuration = state.hasDuration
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
        val hasDuration: Boolean
    )

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!playerEngine.state.value.paused && playerEngine.state.value.durationMs > 0L) {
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
        reconcileVolumeBoost()
        try {
            val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            ContextCompat.registerReceiver(this, volumeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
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
            if (!viewModel.isBackgroundAudioEnabled()) {
                Log.i("VP", "PlayerActivity onStop outside PiP -> pausing playback (background audio off)")
                playerEngine.pause()
            } else {
                Log.i("VP", "PlayerActivity onStop outside PiP -> background audio is on, continuing playback")
            }
        }
        viewModel.saveCurrentPosition()
        try {
            unregisterReceiver(volumeReceiver)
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

    private fun runP306Test() {
        lifecycleScope.launch(Dispatchers.Main) {
            delay(1500)
            Log.i("VP", "=== Starting P3-06 Multi-touch Pinch Zoom & Pan Test ===")

            val downTime = SystemClock.uptimeMillis()
            val pp0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
            val pp1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
            val properties = arrayOf(pp0, pp1)

            val pc0 = MotionEvent.PointerCoords().apply { x = 1000f; y = 500f }
            val pc1 = MotionEvent.PointerCoords().apply { x = 1400f; y = 500f }
            val coords = arrayOf(pc0, pc1)

            // Pointer 0 DOWN
            var eventTime = SystemClock.uptimeMillis()
            var event = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_DOWN, 1, arrayOf(pp0), arrayOf(pc0), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            window.decorView.dispatchTouchEvent(event)
            event.recycle()

            delay(30)
            // Pointer 1 POINTER_DOWN (pointer index 1)
            eventTime = SystemClock.uptimeMillis()
            val actionPointerDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            event = MotionEvent.obtain(downTime, eventTime, actionPointerDown, 2, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            window.decorView.dispatchTouchEvent(event)
            event.recycle()

            // Move apart: pinch zoom in
            for (step in 1..10) {
                delay(30)
                eventTime = SystemClock.uptimeMillis()
                pc0.x = 1000f - step * 30f
                pc1.x = 1400f + step * 30f
                event = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_MOVE, 2, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                window.decorView.dispatchTouchEvent(event)
                event.recycle()
            }

            // Two-finger pan
            for (step in 1..5) {
                delay(30)
                eventTime = SystemClock.uptimeMillis()
                pc0.x += 20f
                pc0.y += 15f
                pc1.x += 20f
                pc1.y += 15f
                event = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_MOVE, 2, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                window.decorView.dispatchTouchEvent(event)
                event.recycle()
            }

            // Pointer 1 POINTER_UP (pointer index 1)
            delay(30)
            eventTime = SystemClock.uptimeMillis()
            val actionPointerUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            event = MotionEvent.obtain(downTime, eventTime, actionPointerUp, 2, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            window.decorView.dispatchTouchEvent(event)
            event.recycle()

            // Pointer 0 UP
            delay(30)
            eventTime = SystemClock.uptimeMillis()
            event = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_UP, 1, arrayOf(pp0), arrayOf(pc0), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            window.decorView.dispatchTouchEvent(event)
            event.recycle()

            Log.i("VP", "=== P3-06 Multi-touch Pinch Zoom Dispatched; ZoomState=${playerEngine.zoomState.value} ===")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        applyHdrWindowMode(false)
        Log.i("VP", "PlayerActivity onDestroy")
        ThumbnailPause.setPaused(false)
    }
}
