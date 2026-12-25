package com.vibeplayer.ui.player

import android.Manifest
import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.vibeplayer.MainActivity
import com.vibeplayer.data.media.ContentFile
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.data.thumbs.ThumbnailPause
import com.vibeplayer.playback.DeviceProfiler
import com.vibeplayer.playback.FormatTableLoader
import com.vibeplayer.playback.OpenRequest
import com.vibeplayer.playback.PlaybackService
import com.vibeplayer.playback.VideoFormatDetector
import com.vibeplayer.player.ClipInfo
import com.vibeplayer.player.HdrOutputPolicy
import com.vibeplayer.player.Log
import com.vibeplayer.player.NativeLibs
import com.vibeplayer.player.NetHints
import com.vibeplayer.player.NetOptions
import com.vibeplayer.player.PerfLog
import com.vibeplayer.player.PlaybackConfig
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.ShaderPreset
import com.vibeplayer.player.SubtitleCommands
import java.io.File
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

    private val ui = PlayerScreenState()

    /** P7-02: everything the first open needs from settings, computed on IO while the UI comes up. */
    private class Startup(val config: PlaybackConfig, val preset: ShaderPreset?)
    private var startupDeferred: Deferred<Startup>? = null
    private var contentDeferred: Deferred<Unit>? = null
    private var openJob: Job? = null
    private var currentIdentityKey: String? = null
    private var currentFolderKey: String? = null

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
        val key = if (ui.isLocked || ui.panelOpen || isInPictureInPictureMode || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) null
        else PlayerKey.of(event.keyCode, letters, ui.controlsVisible)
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
            PlayerKey.CONTROLS -> ui.controlsVisible = !ui.controlsVisible
        }
    }

    private fun cycleAspect() {
        val next = nextAspect(playerEngine.state.value.aspect)
        viewModel.setAspect(next)
        ui.showAspect(next)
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
            combine(playerEngine.state, ui.rotation) { state, mode ->
                mode.orientationFor(state.videoWidth, state.videoHeight)
            }.distinctUntilChanged().debounce(150L).collect { targetOrientation ->
                if (targetOrientation != null && !isInPictureInPictureMode && !ui.inPip.value && requestedOrientation != targetOrientation) {
                    Log.i("VP", "Orienting (${ui.rotation.value}): orientation=$targetOrientation")
                    requestedOrientation = targetOrientation
                }
            }
        }

        // Maintain up-to-date PiP params as playback/file state changes
        lifecycleScope.launch {
            playerEngine.state
                .map { PipHelper.Content(it) }
                .distinctUntilChanged()
                .collect { state -> updatePipParams(state) }
        }

        // P10-09: window HDR colour mode and headroom follow the engine's HDR decision (SDR in PiP).
        lifecycleScope.launch {
            combine(playerEngine.hdrDecision.map { it.active }, ui.inPip) { hdr, pip -> hdr && !pip }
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

        // Deleted in the library, with this as the mini player beside it.
        lifecycleScope.launch {
            PlaybackService.videoGone.collect { finish() }
        }

        checkPermissionAndProceed()

        ui.statsVisible = com.vibeplayer.BuildConfig.DEBUG &&
            (intent.getBooleanExtra("debug_overlay", false) || intent.getStringExtra("debug_overlay")?.toBooleanStrictOrNull() == true)
        setContent {
            PlayerScreen(
                viewModel = viewModel, ui = ui, volume = volume, title = shown.title,
                brightness = { ScreenBrightness.current(this) },
                onBrightness = ::setBrightness,
                onClose = ::finish,
                onEnterPip = ::enterPip,
                onSaveFrame = ::saveFrame,
                onCycleAspect = ::cycleAspect,
                onLoadSubtitle = ::pickSubtitle
            )
        }
    }

    private fun setBrightness(value: Float) {
        val lp = window.attributes
        lp.screenBrightness = value
        window.attributes = lp
    }

    private fun pickSubtitle() {
        try {
            ownScreenOpens = true
            openSubtitleLauncher.launch(SubtitleCommands.OPEN_DOCUMENT_MIME_TYPES)
        } catch (e: Exception) {
            ownScreenOpens = false
            Log.e("VP", "Failed to launch OPEN_DOCUMENT: ${e.message}")
        }
    }

    private val startupHints by lazy { StartupHints(applicationContext) }

    /**
     * P7-02, IO: (1) give the engine its config straight away, using the mode/renderer seen last time
     * (no DataStore read needed), so the first mpv handle is built once; (2) read the real settings
     * and resolve the config for the open; (3) resolve a content:// URI. The open waits for these.
     */
    private fun startStartupWork(engine: PlayerEngine) {
        startupDeferred = lifecycleScope.async(Dispatchers.IO) {
            val videoPath = shown.path
            val targetKey = currentIdentityKey
            // Without a target the screen comes back to what the service plays: nothing is opened.
            val detectedClip = if (videoPath.isNotEmpty() && hasTarget(intent)) {
                VideoFormatDetector.detectClip(applicationContext, videoPath, targetKey)
            } else null
            // Normally loaded by onCreate's background thread already; reads the decoders once per ROM build.
            DeviceProfiler.ensure(applicationContext)
            val hinted = setup.resolve(intent, startupHints.mode, startupHints.renderer, detectedClip, startupHints.decoders::decoderFor)
            // false: the handle exists already (running session, or init stopped waiting). No
            // reconfigure here: an open applies the configuration from settings in
            // PlaybackService.openVideo, and a re-attach must not touch the playing file (a config
            // resolved without settings uses renderer Auto and would rebuild the handle).
            engine.provideInitialConfig(hinted)
            val settings = viewModel.appSettingsRepository.appSettingsFlow.first()
            startupHints.keep(settings)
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
            shown.handedOver()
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

    /** Main thread: a content URI is only noted ([ShownVideo.opening]); [resolveContentOnIo] fills in its title and fd path. */
    private fun resolveVideoPath() {
        currentIdentityKey = null
        currentFolderKey = null
        val extraPath = intent.getStringExtra("path")
        val dataUri = intent.data
        if (!extraPath.isNullOrEmpty()) {
            shown.ask(extraPath, File(extraPath).name)
        } else if (dataUri != null) {
            // P13: the network browser passes the name it showed (a channel, a DLNA title).
            val given = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            if (dataUri.scheme == "file") {
                val path = dataUri.path ?: dataUri.toString()
                shown.ask(path, given ?: File(path).name)
            } else {
                val content = dataUri.takeIf { it.scheme == "content" }
                shown.ask(dataUri.toString(), given ?: dataUri.lastPathSegment ?: "Video", content)
                currentIdentityKey = dataUri.toString()
                if (content != null) currentFolderKey = dataUri.toString().substringBeforeLast('/', "")
            }
        } else {
            shown.drop()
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
        val uri = shown.opening
        if (uri != null) {
            // A new intent may replace the target meanwhile, or the screen go.
            shown.opened(uri, ContentFile.name(contentResolver, uri), ContentFile.openForMpv(contentResolver, uri) ?: uri.toString())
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
            else if (shown.opening != null) withContext(Dispatchers.IO) { resolveContentOnIo() }
            val debugStartMs = if (intent.hasExtra("start_ms")) {
                intent.getLongExtra("start_ms", -1L).takeIf { it >= 0 }
                    ?: intent.getIntExtra("start_ms", -1).toLong().takeIf { it >= 0 }
                    ?: intent.getStringExtra("start_ms")?.toLongOrNull()?.takeIf { it >= 0 }
            } else null
            val path = shown.path
            shown.handedOver()
            viewModel.openVideo(OpenRequest(
                path = path,
                identityKey = currentIdentityKey,
                folderKey = currentFolderKey,
                title = shown.title,
                playbackConfig = startup.config,
                shaderPreset = startup.preset,
                startPositionMs = debugStartMs,
                netHints = netHintsFrom(intent)
            ))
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
        try {
            val success = enterPictureInPictureMode(pipParams(PipHelper.Content(playerEngine.state.value), windowBounds()).first)
            Log.i("VP", "enterPictureInPictureMode: success=$success")
        } catch (e: Exception) {
            Log.e("VP", "Failed to enter Picture-in-Picture: ${e.message}", e)
        }
    }

    /** While the screen is shown, with the actions each one listens to. */
    private val receivers: List<Pair<BroadcastReceiver, List<String>>> by lazy {
        buildList {
            add(volume.receiver to listOf(VolumeControl.CHANGED))
            add(pipReceiver to listOf(PipHelper.ACTION_REWIND, PipHelper.ACTION_PLAY_PAUSE, PipHelper.ACTION_FORWARD))
            if (com.vibeplayer.BuildConfig.DEBUG) {
                add(PlayerDebugReceiver(viewModel) to listOf("com.vibeplayer.DEBUG_ACTION", "com.vibeplayer.DEBUG_DOUBLE_TAP"))
            }
        }
    }

    /** The mini player's window, and where the picture is on the screen now. */
    private fun pipParams(content: PipHelper.Content, bounds: Rect): Pair<PictureInPictureParams, Rect?> {
        val picture = PipHelper.calculateSourceRectHint(bounds.width(), bounds.height(), content.videoWidth, content.videoHeight)
        return PipHelper.buildPipParams(this, content, picture) to picture
    }

    private fun updatePipParams(content: PipHelper.Content) {
        val bounds = windowBounds()
        val (params, picture) = pipParams(content, bounds)
        try {
            setPictureInPictureParams(params)
            val rectStr = picture?.let { "${it.left},${it.top},${it.right},${it.bottom}" } ?: "none"
            val boundsStr = "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
            Log.i("VP", "PiP params set: bounds=$boundsStr sourceRectHint=$rectStr")
        } catch (e: Exception) {
            Log.w("VP", "Failed to setPictureInPictureParams: ${e.message}")
        }
    }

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
        ui.inPip.value = isInPictureInPictureMode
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
        ui.inPip.value = isInPictureInPictureMode
        volume.reconcile()
        receivers.forEach { (receiver, actions) ->
            val filter = IntentFilter().apply { actions.forEach(::addAction) }
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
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
        Log.i("VP", "PlayerActivity onStop (isInPip=$isInPictureInPictureMode, wasInPip=${ui.inPip.value})")
        PlaybackService.playersShown--
        val inPip = isInPictureInPictureMode || ui.inPip.value
        if (inPip) {
            // P10-10: screen-off also stops the PiP activity (isInPictureInPictureMode still true).
            // Tell it apart from the user closing the mini player by the screen state: with the
            // screen off and background audio on, keep playing (the foreground service keeps the
            // audio alive); a mini player closed by the user pauses as before.
            val screenOff = !getSystemService(PowerManager::class.java).isInteractive
            if (MainActivity.coversMiniPlayer) {
                Log.i("VP", "PiP covered by the library for a moment -> continuing playback")
            } else if (screenOff && viewModel.playsUnseen()) {
                Log.i("VP", "PiP stopped by screen-off -> background audio is on, continuing playback")
            } else {
                Log.i("VP", "PiP dismissed/closed onStop -> stopping playback")
                playerEngine.pause()
            }
            ui.inPip.value = false
        } else {
            if (isChangingConfigurations || PlaybackService.playersShown > 0) {
                Log.i("VP", "PlayerActivity onStop: another player screen takes over, playback goes on")
            } else if (!viewModel.playsUnseen()) {
                Log.i("VP", "PlayerActivity onStop outside PiP -> pausing playback (background audio off, or nothing to hear)")
                playerEngine.pause()
            } else {
                Log.i("VP", "PlayerActivity onStop outside PiP -> background audio is on, continuing playback")
            }
        }
        viewModel.saveCurrentPosition()
        receivers.forEach { (receiver, _) -> unregisterReceiver(receiver) }
        setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        Log.i("VP", "Reset window brightness override on exit")
    }

    override fun onDestroy() {
        super.onDestroy()
        shown.drop()
        applyHdrWindowMode(false)
        Log.i("VP", "PlayerActivity onDestroy")
        ThumbnailPause.setPaused(false)
    }
}
