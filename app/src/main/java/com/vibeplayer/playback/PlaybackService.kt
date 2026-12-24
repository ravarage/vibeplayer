package com.vibeplayer.playback

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.media3.common.util.UnstableApi
import com.vibeplayer.ui.normalizeMediaPath
import com.vibeplayer.data.media.VideoFileActions
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.FolderSettings
import com.vibeplayer.data.db.WatchProgress
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption
import com.vibeplayer.data.prefs.ShaderPresetOption
import com.vibeplayer.data.prefs.SubtitlePreferenceMode
import com.vibeplayer.data.subs.SubtitleFiles
import com.vibeplayer.net.NetPlaylist
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.TvCast
import com.vibeplayer.net.SignIns
import com.vibeplayer.player.Chapters
import com.vibeplayer.player.ClipInfo
import com.vibeplayer.player.FileTrackChoice
import com.vibeplayer.player.FolderTrackChoice
import com.vibeplayer.player.LanguagePreferences
import com.vibeplayer.player.Log
import com.vibeplayer.player.NetHints
import com.vibeplayer.player.NetOptions
import com.vibeplayer.player.PlaybackConfig
import com.vibeplayer.player.PlaybackMode
import com.vibeplayer.player.PerfLog
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.ShaderPreset
import com.vibeplayer.player.PlayerState
import com.vibeplayer.player.SubtitleMode
import com.vibeplayer.player.SyncDelay
import com.vibeplayer.player.TrackSelector
import com.vibeplayer.player.VulkanFailureScope
import com.vibeplayer.ui.player.FolderPlaylist
import com.vibeplayer.player.FormatProfileTable
import com.vibeplayer.player.RendererSetting
import com.vibeplayer.player.VideoFormat
import com.vibeplayer.ui.player.PlayerActivity
import com.vibeplayer.ui.player.PlayerViewModel.Neighbours
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : Service() {

    companion object {
        /** How long the "Resumed at ... Start over" chip stays (P12-01). */
        const val RESUME_CHIP_MS = 8_000L
        private const val TV_NEXT_WAIT_MS = 30_000L
        private const val TV_SUBTITLE_WAIT_MS = 1_500L
        /** P7-02: deferred start-up work (MediaSession, shader extraction) runs at the latest after this. */
        private const val DEFERRED_WORK_TIMEOUT_MS = 3000L
        const val ACTION_PLAY_PAUSE = "com.vibeplayer.playback.ACTION_PLAY_PAUSE"
        const val ACTION_REWIND = "com.vibeplayer.playback.ACTION_REWIND"
        const val ACTION_FORWARD = "com.vibeplayer.playback.ACTION_FORWARD"
        const val ACTION_PREVIOUS = "com.vibeplayer.playback.ACTION_PREVIOUS"
        const val ACTION_NEXT = "com.vibeplayer.playback.ACTION_NEXT"
        const val ACTION_STOP = "com.vibeplayer.playback.ACTION_STOP"
        const val ACTION_DISMISS = "com.vibeplayer.playback.ACTION_DISMISS"

        @Volatile
        private var activeService: PlaybackService? = null
        val currentInstance: PlaybackService? get() = activeService

        @Volatile
        private var activeEngine: PlayerEngine? = null

        /**
         * Debug benchmark run (set by PlayerActivity from its "benchmark" extra): no notification, no
         * foreground start, no history writes, and the service stops when the activity unbinds.
         */
        @Volatile
        var benchmarkRun: Boolean = false

        /** Player screens between onStart and onStop: two while one from another app replaces ours. Main thread. */
        var playersShown = 0

        fun getOrCreateEngine(): PlayerEngine {
            return activeEngine ?: synchronized(PlaybackService::class.java) {
                activeEngine ?: PlayerEngine(waitForInitialConfig = true).also { activeEngine = it }
            }
        }
    }

    inner class LocalBinder : Binder() {
        val service: PlaybackService get() = this@PlaybackService
    }

    private val binder = LocalBinder()
    // Captured once: a getter that called getOrCreateEngine() after onDestroy would create (and leak)
    // a second engine.
    val playerEngine: PlayerEngine = getOrCreateEngine()

    private var playerAdapter: VibePlayerAdapter? = null
    private var mediaSession: androidx.media3.session.MediaSession? = null

    private lateinit var audioEffectSession: AudioEffectSession
    private val notification by lazy { PlaybackNotification(this) }
    private val audioFocus by lazy {
        AudioFocus(this, object : FocusedPlayer {
            override val isPlaying get() = !playerEngine.state.value.paused
            override fun pause() = playerEngine.pause()
            override fun resume() {
                ensureForegroundForResume("focus gain")
                playerEngine.play()
            }
            override fun duck(on: Boolean) = playerEngine.setDuck(on)
        })
    }
    private val thermalManager by lazy { ThermalManager(this, playerEngine) }
    private val subtitleFiles by lazy { SubtitleFiles(this) }
    val subtitleEncoding: String get() = subtitleFiles.encoding

    /** P10-10, debug receiver only: a focus change without a second player or a real call. */
    fun debugSimulateFocusChange(focusChange: Int) = audioFocus.onChange(focusChange)

    private lateinit var db: AppDatabase
    private val dao by lazy { db.fileSettingsDao() }
    private val folderDao by lazy { db.folderSettingsDao() }
    private val bookmarkDao by lazy { db.bookmarkDao() }

    /** History key of the file in the engine (path + size), for the bookmarks of the current file. */
    private val _currentKeyFlow = MutableStateFlow<String?>(null)

    /** P12-03: bookmarks of the current file, by position. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val bookmarks: StateFlow<List<com.vibeplayer.data.db.Bookmark>> by lazy {
        _currentKeyFlow.flatMapLatest { k ->
            if (k == null) kotlinx.coroutines.flow.flowOf(emptyList()) else bookmarkDao.observe(k)
        }.stateIn(serviceScope, SharingStarted.Eagerly, emptyList())
    }

    /** Saves the current position as a bookmark, labelled with the chapter when there is one. */
    fun addBookmark() {
        val key = currentKey ?: return
        serviceScope.launch {
            val pos = playerEngine.currentPositionMs()
            val state = playerEngine.state.value
            val chapter = Chapters.chapterAt(state.chapters, pos)
            val label = chapter?.let { Chapters.displayTitle(it) }
            val id = withContext(Dispatchers.IO) {
                bookmarkDao.insert(com.vibeplayer.data.db.Bookmark(fileKey = key, positionMs = pos, label = label))
            }
            Log.i("VP", "Bookmark $id added at $pos ms for key=$key")
            playerEngine.showOnScreenMessage("Bookmark added at ${com.vibeplayer.ui.player.formatTime(pos)}")
        }
    }

    fun deleteBookmark(id: Long) {
        serviceScope.launch(Dispatchers.IO) {
            bookmarkDao.delete(id)
            Log.i("VP", "Bookmark $id deleted")
        }
    }

    /** P12-04: speed and auto-skip of the current file's folder (a show). */
    private val _folderShow = MutableStateFlow(FolderShow())
    val folderShow: StateFlow<FolderShow> = _folderShow.asStateFlow()
    @Volatile private var globalAutoSkip = false

    private fun applyAutoSkip() {
        playerEngine.autoSkipChapters = _folderShow.value.autoSkipChapters ?: globalAutoSkip
    }

    /** Uses [speed] for the folder's files that have no speed of their own; null back to 1x. */
    fun setFolderSpeed(speed: Float?) = updateFolderShow { it.copy(speed = speed) }

    /** Auto-skip openings and endings in this folder: true, false, or null to follow the app setting. */
    fun setFolderAutoSkip(on: Boolean?) = updateFolderShow { it.copy(autoSkipChapters = on) }

    private fun updateFolderShow(change: (FolderSettings) -> FolderSettings) {
        val folder = currentFolderPath?.takeIf { it.startsWith("/") }?.let { com.vibeplayer.ui.normalizeMediaPath(it) } ?: return
        serviceScope.launch {
            val saved = withContext(Dispatchers.IO) { folderDao.edit(folder, change) }
            if (currentFolderPath?.let { com.vibeplayer.ui.normalizeMediaPath(it) } != folder) return@launch
            _folderShow.value = FolderShow(folder, saved.speed, saved.autoSkipChapters)
            applyAutoSkip()
            Log.i("VP", "Folder settings for $folder: speed=${saved.speed} autoSkip=${saved.autoSkipChapters}")
        }
    }
    private lateinit var appSettingsRepository: AppSettingsRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var boundClients = 0
    @Volatile private var backgroundAudioEnabled = false

    @Volatile private var currentKey: String? = null
    /** Identity of the file being opened or played (content:// URI, stream URL or path), for P13 playlists. */
    @Volatile private var currentIdentity: String? = null
    private var currentHints: NetHints? = null
    /** History keys of live streams (IPTV) opened this session: no resume position, no Up next (P13). */
    private val liveKeys = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var currentVideoPath: String? = null
    @Volatile private var currentFolderPath: String? = null
    private var periodicSaveJob: Job? = null
    private var loadJob: Job? = null
    @Volatile private var loadGeneration = 0L
    @Volatile private var lastPathHandedToEngine: String? = null

    private val _currentPath = MutableStateFlow<String?>(null)
    val currentPath: StateFlow<String?> = _currentPath.asStateFlow()

    private val _currentVideoTitle = MutableStateFlow("Vibe Player")
    val currentVideoTitle: StateFlow<String> = _currentVideoTitle.asStateFlow()

    private val _neighbours = MutableStateFlow(Neighbours())
    /** Neighbours in the folder or network list; a queued video (P14) also counts as a next one. */
    val neighbours: StateFlow<Neighbours> by lazy {
        combine(_neighbours, PlayQueue.shared.items) { n, queue ->
            if (queue.isEmpty()) n else n.copy(next = true)
        }.stateIn(serviceScope, SharingStarted.Eagerly, _neighbours.value)
    }

    /** Runs [apply] with a setting now and whenever it changes. Main thread. */
    private fun <T> onSetting(read: (AppSettings) -> T, apply: suspend (T) -> Unit) {
        serviceScope.launch { appSettingsRepository.appSettingsFlow.map(read).distinctUntilChanged().collect(apply) }
    }

    override fun onCreate() {
        super.onCreate()
        Log.i("VP", "PlaybackService onCreate")
        activeService = this
        db = AppDatabase.getInstance(this)
        appSettingsRepository = AppSettingsRepository(this)
        // One audio session for the service's lifetime, so effect apps (ViPER4Android, equalizers) can
        // attach to mpv's AudioTrack; announced when playback starts.
        audioEffectSession = AudioEffectSession(this, getSystemService(AudioManager::class.java).generateAudioSessionId())
        playerEngine.setAudioSessionId(audioEffectSession.sessionId)

        notification.createChannel()
        FormatTableLoader.loadAsync(this) // P6-06: per-format table for this Vulkan driver (background)

        // Ensure engine is instantiated
        getOrCreateEngine()

        // The engine classifies the failure from the failing handle's mpv log: no Vulkan instance or
        // device is remembered for the whole driver build, a VO/swapchain problem only for the format.
        playerEngine.onVulkanFailureListener = { format, failure ->
            VulkanDriverCache.recordVulkanFailure(
                applicationContext, format,
                isGlobalDriverFailure = failure.scope == VulkanFailureScope.DRIVER
            )
        }
        // A content:// file plays from a descriptor (fdclose://N) that mpv closes with its handle; a
        // reconfigure (quality toggle, Vulkan/GLES fallback) or a B-08 reload asks for a fresh one
        // from the file's identity, the original content URI. The engine calls this on IO.
        playerEngine.pathReopener = { identity -> reopenContentUri(identity) }
        playerEngine.subtitleReopener = { uri -> openSubtitle(uri) }
        serviceScope.launch(Dispatchers.IO) {
            appSettingsRepository.migrateRendererDefaultIfNeeded()
        }

        // P10-06: ADPF hint session while a file plays (setting, default off). Runs on IO; the session
        // closes when the service scope is cancelled in onDestroy.
        if (Build.VERSION.SDK_INT >= 34) {
            PerformanceHintController(
                this, playerEngine,
                appSettingsRepository.appSettingsFlow.map { it.performanceHints }
            ).start(serviceScope)
        }

        PlaybackTuner(applicationContext, playerEngine).start(serviceScope)

        // P10-09: HDR output for HDR content on Vulkan gpu-next (setting, default off).
        onSetting({ it.hdrOutput }) { playerEngine.setHdrOutputEnabled(it) }

        // Shader presets (P7): the service owns the engine, so it owns the directory and the setting.
        playerEngine.setShaderDirectory(File(filesDir, "shaders").absolutePath)
        // P7-02: extraction is only needed before a load that uses a shader preset (awaited there);
        // otherwise it starts after the first frame.
        serviceScope.launch {
            withTimeoutOrNull(DEFERRED_WORK_TIMEOUT_MS) { playerEngine.firstFrameReady.first { it } }
            shaderExtraction.start()
        }
        onSetting({ it.shaderPreset }) {
            val preset = mapShaderPreset(it)
            // A preset picked in the player (P12-08) may come before the files are unpacked.
            if (preset != ShaderPreset.NONE) shaderExtraction.await()
            playerEngine.setShaderPreset(preset)
        }

        // P7-02: the Media3 adapter and MediaSession are built after the first frame (see
        // createMediaSession); until then the notification simply has no media style.
        // P4-13: the live subtitle-style collector also starts after the first frame; every
        // loadfile already applies the style (openVideo), and setSubtitleStyle ignores an equal value.
        serviceScope.launch {
            withTimeoutOrNull(DEFERRED_WORK_TIMEOUT_MS) { playerEngine.firstFrameReady.first { it } }
            appSettingsRepository.appSettingsFlow
                .map { it.subtitleStyle() }
                .distinctUntilChanged()
                .collect { playerEngine.setSubtitleStyle(it) }
        }

        // Initial foreground notification (type mediaPlayback)
        startForegroundCompat()
        serviceScope.launch {
            withTimeoutOrNull(DEFERRED_WORK_TIMEOUT_MS) { playerEngine.firstFrameReady.first { it } }
            createMediaSession()
        }
        PerfLog.mark("service-created")

        onSetting({ it.autoSkipChapters }) {
            globalAutoSkip = it
            applyAutoSkip()
        }
        onSetting({ it.subtitleEncoding }) { subtitleFiles.encoding = it }
        onSetting({ it.equalizer() }) { playerEngine.setEqualizer(it) }
        onSetting({ it.pictureAdjust() }) { playerEngine.setPictureAdjust(it) }
        onSetting({ it.nightMode }) { playerEngine.setNightMode(it) }
        onSetting({ it.deband }) { playerEngine.setDeband(it) }
        onSetting({ it.secondSubtitleLanguage }) { lang -> playerEngine.setSecondSubtitleLanguages(listOf(lang).filter { it.isNotBlank() }) }

        onSetting({ it.skipSeconds to it.headsetSkips }) { (seconds, onHeadset) ->
            skipSeconds = seconds
            headsetSkips = onHeadset
            playerAdapter?.notifyStateChanged()
        }

        // Listen for background audio setting changes
        onSetting({ it.backgroundAudio }) { backgroundAudioEnabled = it }

        // Periodic save only while actively playing; pause transitions save below.
        periodicSaveJob = serviceScope.launch(Dispatchers.IO) {
            playerEngine.state.map { it.paused }.distinctUntilChanged().collectLatest { paused ->
                if (!paused) {
                    while (isActive) {
                        delay(10_000L)
                        saveCurrentPosition()
                    }
                }
            }
        }

        // Save when playback pauses, update notification, manage audio focus & noisy receiver, and check if service should stop
        serviceScope.launch {
            val turns = PlayPauseTurns()
            playerEngine.state.collect { state ->
                playerAdapter?.notifyStateChanged()
                val turned = turns.turned(state.paused)
                if (turned && state.paused) {
                    saveCurrentPosition()
                    audioFocus.watchHeadphones(false)
                    thermalManager.onPlaybackStopped()
                    if (!audioFocus.resumesOnGain) audioFocus.abandon()
                } else if (turned) {
                    audioFocus.onPlaying()
                    // P10-10: the foreground service must be up before the focus request (Android 17 returns
                    // AUDIOFOCUS_REQUEST_FAILED from a background app without one).
                    val fgOk = ensureForegroundForResume("resume")
                    val granted = fgOk && audioFocus.request()
                    if (!granted) {
                        Log.w("VP", "Audio focus denied (foreground=$fgOk; AudioHardening?) -> pausing playback")
                        playerEngine.pause()
                    } else {
                        audioFocus.watchHeadphones(true)
                        thermalManager.onPlaybackStarted()
                    }
                }

                if (turned) {
                    if (!state.paused) {
                        pausedTimeoutJob?.cancel()
                        pausedTimeoutJob = null
                        startForegroundCompat()
                    }
                    updateNotification()
                    // Not immediate: at the end of a file keep-open pauses and eof-reached arrives in
                    // the same burst, and auto-advance (onPlaybackEnded) must get its chance first.
                    if (state.paused) scheduleStopCheck()
                }
            }
        }

        // A video that failed ends the service when nobody has the player open; the wait gives a retry its chance.
        serviceScope.launch {
            playerEngine.state.map { it.error != null }.distinctUntilChanged().collect { failed -> if (failed) scheduleStopCheck() }
        }

        serviceScope.launch {
            // Title, file and folder neighbours feed the MediaSession playlist.
            combine(currentPath, currentVideoTitle, neighbours) { _, _, _ -> }.collect {
                playerAdapter?.notifyStateChanged()
                updateNotification()
            }
        }

        serviceScope.launch {
            playerEngine.position.collect {
                playerAdapter?.notifyPosition(it)
            }
        }

        // Effect apps (ViPER4Android): announce the session once a file is actually playing. Not tied to the
        // paused -> playing edge above: mpv reports pause=false right at initialisation, so when that happens
        // before this service collects, no edge is ever seen (device run 2026-10-20).
        serviceScope.launch {
            playerEngine.state.map { !it.paused && it.tracks.isNotEmpty() }.distinctUntilChanged().collect { playing ->
                if (playing) audioEffectSession.open()
            }
        }

        // Auto-play the next file in the folder when the current one reaches its end
        serviceScope.launch {
            var wasEof = false
            playerEngine.state.collect { state ->
                if (state.eof && !wasEof && state.durationMs > 0L) {
                    onPlaybackEnded()
                } else if (!state.eof && wasEof && upNext.value != null) {
                    // Seeked back from the end during the countdown: keep watching this file.
                    cancelUpNext(stopIfIdle = false)
                }
                wasEof = state.eof
            }
        }
    }

    private var pausedTimeoutJob: Job? = null

    /** P12-01: set after a file opened at its saved position, for the "Resumed at ... Start over" chip. */
    private val _resumedFrom = MutableStateFlow<ResumeInfo?>(null)
    val resumedFrom: StateFlow<ResumeInfo?> = _resumedFrom

    private var resumeChipJob: Job? = null

    /** Plays the current file from the start (the resume chip's Start over). */
    fun startOver() {
        _resumedFrom.value = null
        Log.i("VP", "Resume: start over")
        playerEngine.seekTo(0L, exact = true)
    }

    private val clocks = NextAndSleep(serviceScope, ::playNext, ::fallAsleep)
    val upNext: StateFlow<UpNext?> get() = clocks.upNext
    val sleepTimer: StateFlow<SleepTimer?> get() = clocks.sleepTimer

    fun playUpNext() = clocks.playNow()

    private fun playNext(u: UpNext) = playNext(u, onTv = false)

    private fun playNext(u: UpNext, onTv: Boolean) {
        if (currentVideoPath != u.endedPath) return // file changed meanwhile
        if (u.queueId != null) {
            PlayQueue.shared.remove(u.queueId)
            Log.i("VP", "Queue: playing ${u.path}")
            // Not from the beginning: a queued video can be one that was left half watched.
            openVideo(u.path, playAfterLoad = !onTv, paused = onTv, leavingPositionSaved = onTv)
            return
        }
        Log.i("VP", "Auto-play: ${u.endedPath} ended -> ${u.path}")
        val netItem = NetPlaylist.neighbour(currentIdentity, forward = true)?.takeIf { it.identity == u.path }
        if (netItem != null) openNetItem(netItem, startFromBeginning = true, leavingPositionSaved = onTv, paused = onTv)
        else openVideo(u.path, startFromBeginning = true, playAfterLoad = !onTv, paused = onTv, leavingPositionSaved = onTv)
    }

    /** Stops the countdown; the ended file stays on its last frame. */
    fun cancelUpNext(stopIfIdle: Boolean = true) {
        if (!clocks.cancelNext()) return
        Log.i("VP", "Up next cancelled")
        if (stopIfIdle) checkShouldStop()
    }

    /** The open video as a TV needs it, or null when none is open. */
    fun videoForTv(): TvCast.Video? = currentIdentity?.let { id ->
        val hints = currentHints
        val headers = hints?.headers.orEmpty() + listOfNotNull(hints?.userAgent?.let { "User-Agent: $it" }, hints?.referrer?.let { "Referer: $it" })
        val state = playerEngine.state.value
        TvCast.Video(id, currentVideoTitle.value, if (hints?.live == true) 0L else playerEngine.lastKnownPositionMs(), state.durationMs, headers, playerEngine.chosenSubtitleFile())
    }

    /** The TV stopped at [positionMs] of [identity]: go on from there here, and remember it. */
    fun continueFromTv(identity: String, positionMs: Long) {
        val key = currentKey
        if (identity == currentIdentity && key != null) {
            playerEngine.seekTo(positionMs, exact = true)
            val state = playerEngine.state.value
            saveScope.launch { savePositionSnapshot(key, positionMs, state) }
        }
        checkShouldStop()
    }

    fun setSleepTimer(timer: SleepTimer?) {
        clocks.setSleepTimer(timer)
        if (timer?.atEndOfFile == true) {
            // A loop would keep the file from ever ending, so the timer could never fire.
            playerEngine.setLoopFile(false)
            playerEngine.clearAbLoop()
        }
    }

    /** The sleep timer ran out. */
    private fun fallAsleep() {
        val alreadyPaused = playerEngine.state.value.paused
        audioFocus.forgetInterruption()
        playerEngine.pause()
        if (alreadyPaused) {
            // Between two episodes or during a call: nothing may start by itself any more, so let go of what waited for it.
            audioFocus.abandon()
            scheduleStopCheck()
        }
        TvCast.shared.setPlaying(false)
        playerEngine.showOnScreenMessage("Sleep timer: paused")
    }

    @Volatile private var isForegroundService = false

    private fun mapShaderPreset(option: ShaderPresetOption): ShaderPreset = when (option) {
        ShaderPresetOption.NONE -> ShaderPreset.NONE
        ShaderPresetOption.ANIME4K_A -> ShaderPreset.ANIME4K_A
        ShaderPresetOption.ANIME4K_B -> ShaderPreset.ANIME4K_B
        ShaderPresetOption.ANIME4K_C -> ShaderPreset.ANIME4K_C
        ShaderPresetOption.SNAPDRAGON_GSR -> ShaderPreset.SNAPDRAGON_GSR
        ShaderPresetOption.FSRCNNX -> ShaderPreset.FSRCNNX
        ShaderPresetOption.RAVU -> ShaderPreset.RAVU
    }

    /** The length of a double tap, also for the skips of the media session. */
    var skipSeconds = 10
        private set
    private var headsetSkips = false

    fun skip(direction: Int) = playerEngine.seekRelative(direction * skipSeconds.toDouble(), exact = true)

    private fun createMediaSession() {
        if (activeService !== this || mediaSession != null) return
        val adapter = VibePlayerAdapter(mainLooper, playerEngine, this)
        playerAdapter = adapter
        mediaSession = androidx.media3.session.MediaSession.Builder(this, adapter)
            .setId("vibeplayer_session")
            .setSessionActivity(notification.openPlayer)
            .setCallback(HeadsetButtons({ headsetSkips }, ::skip))
            .build()
        adapter.notifyStateChanged()
        updateNotification() // now with the media style
    }

    /** Extracted from assets on first need; started early by the first load that uses a preset. */
    private val shaderExtraction = serviceScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        ensureShadersExtracted(this@PlaybackService)
    }

    private fun ensureShadersExtracted(context: Context): File {
        val targetDir = File(context.filesDir, "shaders")
        val versionFile = File(targetDir, ".version")
        val targetVersion = com.vibeplayer.BuildConfig.VERSION_CODE.toString()

        if (targetDir.exists() && versionFile.exists()) {
            val currentVersion = try { versionFile.readText().trim() } catch (_: Exception) { "" }
            if (currentVersion == targetVersion) {
                return targetDir
            }
        }

        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }

        try {
            val assetManager = context.assets
            val assetFiles = assetManager.list("shaders") ?: emptyArray()
            for (fileName in assetFiles) {
                val outFile = File(targetDir, fileName)
                assetManager.open("shaders/$fileName").use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            versionFile.writeText(targetVersion)
            Log.i("VP", "Extracted ${assetFiles.size} shaders to ${targetDir.absolutePath} (v$targetVersion)")
        } catch (e: Exception) {
            Log.e("VP", "Failed to extract shaders from assets", e)
        }

        return targetDir
    }

    /**
     * [notice] NONE does nothing; SILENT (benchmark run) posts a minimal notification on a silent channel;
     * MEDIA the normal one. See [ForegroundStartPolicy] for which applies where.
     */
    private fun startForegroundCompat(notice: ForegroundNotice = ForegroundStartPolicy.opportunistic(benchmarkRun)): Boolean {
        if (notice == ForegroundNotice.NONE) return true
        val notif = if (notice == ForegroundNotice.SILENT) {
            Log.i("VP", "PlaybackService: foreground start during a benchmark run -> silent notification")
            notification.buildSilent()
        } else {
            mediaNotification()
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(PlaybackNotification.ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(PlaybackNotification.ID, notif)
            }
            isForegroundService = true
            return true
        } catch (e: Exception) {
            Log.e("VP", "Failed to startForeground: ${e.message}", e)
            return false
        }
    }

    /**
     * P10-10 (Android 17 background-audio hardening): before audio resumes with no activity bound
     * (media key, lock-screen control, focus gain), make sure the mediaPlayback foreground service is
     * running. Returns false when it could not be started (then the caller must not start audio).
     * A benchmark run never gets a foreground notice (NONE) and counts as fine.
     */
    private fun ensureForegroundForResume(why: String): Boolean {
        if (!PlaybackLifecyclePolicy.needsForegroundBeforeResume(boundClients, isForegroundService)) return true
        val ok = startForegroundCompat()
        Log.i("VP", "ensureForegroundForResume($why): foreground=$ok")
        return ok
    }

    /** Called by the MediaSession adapter before engine.play() (headset, lock screen, system media controls). */
    fun prepareAudioResume() {
        pausedTimeoutJob?.cancel()
        pausedTimeoutJob = null
        ensureForegroundForResume("media session play")
    }

    private fun detachFromForeground() {
        if (isForegroundService) {
            try {
                stopForeground(STOP_FOREGROUND_DETACH)
                isForegroundService = false
                Log.i("VP", "PlaybackService detached from foreground (media notification retained)")
            } catch (e: Exception) {
                Log.e("VP", "Failed to stopForeground(STOP_FOREGROUND_DETACH): ${e.message}", e)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i("VP", "PlaybackService onStartCommand (action=${intent?.action})")
        // Every startForegroundService() must be followed by startForeground() or the app is killed, also
        // during a benchmark run (silent notification) and whatever the benchmark flag says by now;
        // a service that already left the foreground (task removed while still bound) is reused.
        // Already foreground since onCreate: the notification is kept current by updateNotification().
        startForegroundCompat(ForegroundStartPolicy.onStartCommand(intent?.action, benchmarkRun, isForegroundService))
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> {
                audioFocus.forgetInterruption()
                pausedTimeoutJob?.cancel()
                pausedTimeoutJob = null
                playerEngine.togglePause()
            }
            ACTION_REWIND -> skip(-1)
            ACTION_FORWARD -> skip(1)
            ACTION_PREVIOUS -> skipToNeighbour(forward = false)
            ACTION_NEXT -> skipToNeighbour(forward = true)
            ACTION_DISMISS -> {
                Log.i("VP", "PlaybackService dismissed via notification deleteIntent -> stopping")
                audioFocus.forgetInterruption()
                pausedTimeoutJob?.cancel()
                pausedTimeoutJob = null
                saveCurrentPosition()
                stopForeground(STOP_FOREGROUND_REMOVE)
                isForegroundService = false
                stopSelf()
            }
            ACTION_STOP -> stopFromUser()
        }
        return START_NOT_STICKY
    }

    /** The user ended playback (notification stop, mini player closed): pause, save, remove the notification. */
    fun stopFromUser() {
        audioFocus.forgetInterruption()
        pausedTimeoutJob?.cancel()
        pausedTimeoutJob = null
        playerEngine.pause()
        saveCurrentPosition()
        stopForeground(STOP_FOREGROUND_REMOVE)
        isForegroundService = false
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder {
        boundClients++
        pausedTimeoutJob?.cancel()
        pausedTimeoutJob = null
        Log.i("VP", "PlaybackService onBind, boundClients=$boundClients")
        return binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        boundClients--
        Log.i("VP", "PlaybackService onUnbind, boundClients=$boundClients")
        if (benchmarkRun && boundClients <= 0) {
            playerEngine.pause()
            stopSelf()
            return true
        }
        checkShouldStop()
        return true // allow rebind
    }

    override fun onRebind(intent: Intent?) {
        super.onRebind(intent)
        boundClients++
        pausedTimeoutJob?.cancel()
        pausedTimeoutJob = null
        Log.i("VP", "PlaybackService onRebind, boundClients=$boundClients")
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.i("VP", "PlaybackService onTaskRemoved")
        val state = playerEngine.state.value
        val keepPlaying = PlaybackLifecyclePolicy.shouldKeepPlayingOnTaskRemoved(
            backgroundAudioEnabled = backgroundAudioEnabled,
            isPaused = state.paused,
            isEof = state.eof,
            failed = state.error != null
        )
        if (!keepPlaying) {
            Log.i("VP", "onTaskRemoved: stopping service and releasing engine")
            pausedTimeoutJob?.cancel()
            pausedTimeoutJob = null
            saveCurrentPosition()
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundService = false
            stopSelf()
        }
    }

    fun isBackgroundAudioEnabled(): Boolean = backgroundAudioEnabled

    private var stopCheckJob: Job? = null

    private fun scheduleStopCheck() {
        stopCheckJob?.cancel()
        stopCheckJob = serviceScope.launch {
            delay(1_000L)
            if (loadJob?.isActive != true) checkShouldStop()
        }
    }

    fun checkShouldStop(isPausedTimeout: Boolean = false) {
        val state = playerEngine.state.value
        val shouldStop = PlaybackLifecyclePolicy.shouldStopService(
            boundClients = boundClients,
            backgroundAudioEnabled = backgroundAudioEnabled,
            isPaused = state.paused,
            isEof = state.eof,
            pausedTimeoutExpired = isPausedTimeout,
            failed = state.error != null,
            nextComes = upNext.value != null
        )
        // A TV plays our video: the position it reaches still has to be saved (continueFromTv).
        if (shouldStop && TvCast.shared.status.value == null && !movingOnTv) {
            Log.i("VP", "PlaybackService stopping itself: boundClients=$boundClients, bgAudio=$backgroundAudioEnabled, paused=${state.paused}, eof=${state.eof}, timeout=$isPausedTimeout")
            pausedTimeoutJob?.cancel()
            pausedTimeoutJob = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundService = false
            stopSelf()
        } else {
            val shouldBeInFg = PlaybackLifecyclePolicy.shouldBeInForeground(boundClients, state.paused, audioFocus.resumesOnGain || upNext.value != null)
            if (!shouldBeInFg) {
                detachFromForeground()
                updateNotification()
                schedulePausedTimeout()
            } else {
                pausedTimeoutJob?.cancel()
                pausedTimeoutJob = null
            }
        }
    }

    private fun schedulePausedTimeout() {
        if (pausedTimeoutJob?.isActive == true) return
        pausedTimeoutJob = serviceScope.launch {
            Log.i("VP", "Scheduling 10-minute paused timeout")
            delay(PlaybackLifecyclePolicy.PAUSED_STOP_TIMEOUT_MS)
            if (playerEngine.state.value.paused && boundClients == 0) {
                Log.i("VP", "10-minute paused timeout reached -> stopping service")
                checkShouldStop(isPausedTimeout = true)
            }
        }
    }

    private suspend fun onPlaybackEnded() {
        val endedPath = currentVideoPath ?: return
        if (currentKey?.let { it in liveKeys } == true) { // the set throws for null, and a file has no key until it is loaded
            // A live stream ended (or dropped for good): nothing to count down to.
            checkShouldStop()
            return
        }
        // keep-open already holds the last frame paused; nothing more is played.
        if (clocks.videoEnded()) {
            checkShouldStop()
            return
        }
        val next = nextAfter(endedPath)
        if (next == null) {
            checkShouldStop()
            return
        }
        if (currentVideoPath != endedPath) return // file changed meanwhile
        clocks.countDown(next)
    }

    /** What plays by itself after [endedPath], and when; null when nothing does. */
    private suspend fun nextAfter(endedPath: String): UpNext? {
        val appSettings = appSettingsRepository.appSettingsFlow.first()
        val queued = withContext(Dispatchers.IO) { PlayQueue.shared.peekExisting { File(it).exists() } }
        // Queued videos were asked for one by one: they play with auto-play off too.
        if (queued == null && !appSettings.autoPlayNext) return null
        val netNext = if (queued != null) null else NetPlaylist.neighbour(currentIdentity, forward = true)
        val next = queued?.path ?: netNext?.identity ?: withContext(Dispatchers.IO) { FolderPlaylist.next(endedPath) }
        if (next == null) {
            Log.i("VP", "Auto-play: no next file after $endedPath")
            return null
        }
        val countdown = appSettings.nextCountdownSeconds
        if (countdown > 0) Log.i("VP", "Up next: $next in $countdown s")
        return UpNext(
            endedPath = endedPath,
            path = next,
            title = queued?.title ?: netNext?.title ?: File(next).name,
            endsAtElapsedMs = SystemClock.elapsedRealtime() + countdown * 1000L,
            queueId = queued?.id
        )
    }

    /** The TV played [ended] to its end: opens the next video here, paused, for the TV to go on with. Null when nothing follows. */
    suspend fun nextForTv(ended: TvCast.Status): TvCast.Video? {
        val path = currentVideoPath ?: return null
        val key = currentKey ?: return null
        if (ended.video.identity != currentIdentity || key in liveKeys || clocks.videoEnded()) return null
        val next = nextAfter(path) ?: return null
        movingOnTv = true
        try {
            savePositionSnapshot(key, ended.positionMs, playerEngine.state.value)
            if (currentVideoPath != path) return null // something else was opened here
            playNext(next, onTv = true)
            return withTimeoutOrNull(TV_NEXT_WAIT_MS) {
                _currentKeyFlow.first { it != null && it != key }
                playerEngine.state.first { it.durationMs > 0L && it.tracks.isNotEmpty() }
                delay(TV_SUBTITLE_WAIT_MS) // subtitle files beside the video are added after it
                videoForTv()
            }
        } finally {
            movingOnTv = false
        }
    }

    /** Between two videos on the TV: this service has work although nothing plays anywhere. */
    private var movingOnTv = false

    /** P14: plays an entry of the queue now, ahead of the ones before it. */
    fun playQueued(item: PlayQueue.Item) {
        PlayQueue.shared.remove(item.id)
        Log.i("VP", "Queue: playing ${item.path}")
        openVideo(item.path, playAfterLoad = true)
    }

    /** The video that plays here got a new name: its position is saved under that one from now on. On the main thread. */
    fun renamed(oldPath: String, newName: String, sizeBytes: Long) {
        val playing = currentVideoPath?.takeIf { it.startsWith("/") && currentKey != null } ?: return
        if (normalizeMediaPath(playing) != normalizeMediaPath(oldPath)) return
        val path = File(File(playing).parentFile, newName).path
        val key = VideoFileActions.historyKeys(path, sizeBytes).first()
        currentVideoPath = path
        currentKey = key
        _currentKeyFlow.value = key
        _currentVideoTitle.value = newName
        _currentPath.value = path
        Log.i("VP", "The playing video was renamed: $key")
    }

    fun skipToNeighbour(forward: Boolean) {
        val from = currentVideoPath ?: return
        // P10-10: next/previous from a headset or lock screen starts playback; foreground first.
        ensureForegroundForResume("skip")
        serviceScope.launch {
            val leavingKey = currentKey ?: return@launch
            val leavingState = playerEngine.state.value
            val leavingPosition = withContext(Dispatchers.IO) { playerEngine.currentPositionMs() }
            savePositionSnapshot(leavingKey, leavingPosition, leavingState)

            if (currentVideoPath != from) return@launch
            if (forward) {
                val queued = withContext(Dispatchers.IO) { PlayQueue.shared.peekExisting { File(it).exists() } }
                if (currentVideoPath != from) return@launch
                if (queued != null) {
                    PlayQueue.shared.remove(queued.id)
                    Log.i("VP", "Queue: skipping to ${queued.path}")
                    openVideo(queued.path, playAfterLoad = true, leavingPositionSaved = true)
                    return@launch
                }
            }
            NetPlaylist.neighbour(currentIdentity, forward)?.let { item ->
                openNetItem(item, leavingPositionSaved = true)
                return@launch
            }
            val target = withContext(Dispatchers.IO) {
                if (forward) FolderPlaylist.next(from) else FolderPlaylist.previous(from)
            } ?: return@launch
            if (currentVideoPath != from) return@launch
            openVideo(target, playAfterLoad = true, leavingPositionSaved = true)
        }
    }

    /**
     * P13: opens an item of the network list the current file came from (next / previous / Up next): a
     * provider file gets a fresh descriptor (network, IO), a stream URL is handed to mpv with its headers.
     */
    fun openNetItem(
        item: NetPlaylist.Item,
        startFromBeginning: Boolean = false,
        leavingPositionSaved: Boolean = false,
        paused: Boolean = false
    ) {
        val asked = loadGeneration
        serviceScope.launch {
            val path = if (item.identity.startsWith("content://")) {
                val fresh = withContext(Dispatchers.IO) { reopenContentUri(item.identity) }
                // A slow server: something else was opened while it answered.
                if (LateOpen.dropped(asked, loadGeneration, fresh, PlayerEngine::closeFdPath)) return@launch
                fresh
            } else item.entry.playUrl
            if (path == null) {
                playerEngine.showOnScreenMessage("Cannot open ${item.title}")
                scheduleStopCheck()
                return@launch
            }
            val e = item.entry
            openVideo(
                path, identityKey = item.identity, folderKey = item.identity.substringBeforeLast('/', ""),
                startFromBeginning = startFromBeginning, playAfterLoad = !paused, title = item.title,
                leavingPositionSaved = leavingPositionSaved, paused = paused,
                netHints = NetHints(e.headers, e.userAgent, e.referrer, e.live)
            )
        }
    }

    /** IO only. A fresh `fdclose://N` for a content:// [identity], or null (grant gone, file deleted). */
    private fun reopenContentUri(identity: String): String? {
        if (!identity.startsWith("content://")) return null
        return try {
            contentResolver.openFileDescriptor(Uri.parse(identity), "r")?.let { pfd ->
                "fdclose://${pfd.detachFd()}"
            }
        } catch (e: Exception) {
            // SecurityException when the URI grant ended with the activity, FileNotFoundException.
            Log.w("VP", "Reopening $identity failed: ${e.message}")
            null
        }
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
            Log.w("VP", "Failed to query displayName in PlaybackService: ${e.message}")
        }
        return uri.lastPathSegment ?: "Video"
    }

    fun computeKey(path: String, sizeBytes: Long = 0L): String {
        val normalized = SignIns.without(com.vibeplayer.ui.normalizeMediaPath(path))
        val size = if (sizeBytes > 0L) {
            sizeBytes
        } else {
            val f = File(normalized)
            if (f.exists()) f.length() else {
                val fOrig = File(path)
                if (fOrig.exists()) fOrig.length() else 0L
            }
        }
        return if (size > 0L) "$normalized:$size" else normalized
    }

    fun openVideo(
        path: String,
        sizeBytes: Long = 0L,
        identityKey: String? = null,
        folderKey: String? = null,
        startFromBeginning: Boolean = false,
        playAfterLoad: Boolean = false,
        title: String? = null,
        playbackConfig: PlaybackConfig? = null,
        shaderPreset: ShaderPreset? = null,
        startPositionOverride: Long? = null,
        /** skipToNeighbour already saved the leaving file with a fresh (bounded) read. */
        leavingPositionSaved: Boolean = false,
        /** P13: sign-in / IPTV headers and live flag of a network file. */
        netHints: NetHints? = null,
        /** Open it without playing: a TV plays it. */
        paused: Boolean = false
    ) {
        val leavingKey = currentKey
        val leavingPath = currentVideoPath
        val leavingPos = playerEngine.lastKnownPositionMs()
        val leavingState = playerEngine.state.value
        if (!benchmarkRun && !leavingPositionSaved && leavingKey != null && leavingPath != null && leavingPath != path) {
            saveScope.launch {
                savePositionSnapshot(leavingKey, leavingPos, leavingState)
            }
        }

        val generation = ++loadGeneration
        loadJob?.cancel()
        // Any other open replaces a pending "Up next" and an old resume chip.
        clocks.cancelNext()
        _resumedFrom.value = null
        resumeChipJob?.cancel()
        // Bookmarks belong to the file in the engine: none while the next one loads.
        currentKey = null
        _currentKeyFlow.value = null
        currentVideoPath = path
        currentFolderPath = folderKey?.let(SignIns::without) ?: File(SignIns.without(path)).parent
        _currentPath.value = path
        val resolvedTitle = title ?: when {
            path.startsWith("/") -> File(path).name
            identityKey?.startsWith("content://") == true -> queryDisplayName(Uri.parse(identityKey))
            path.startsWith("content://") -> queryDisplayName(Uri.parse(path))
            else -> identityKey ?: "Video"
        }
        _currentVideoTitle.value = resolvedTitle
        _neighbours.value = Neighbours()
        // The title/path/neighbours collector in onCreate refreshes the notification.

        val openIdentity = identityKey ?: path
        currentIdentity = openIdentity
        currentHints = netHints
        serviceScope.launch(Dispatchers.IO) {
            val updated = if (NetPlaylist.contains(openIdentity)) {
                // P13: a network file plays within the folder or channel list it was opened from.
                Neighbours(
                    previous = NetPlaylist.neighbour(openIdentity, forward = false) != null,
                    next = NetPlaylist.neighbour(openIdentity, forward = true) != null
                )
            } else {
                val files = if (path.startsWith("/")) FolderPlaylist.list(path) else emptyList()
                val index = files.indexOf(File(path).absolutePath)
                Neighbours(previous = index > 0, next = index >= 0 && index < files.lastIndex)
            }
            withContext(Dispatchers.Main.immediate) {
                if (currentVideoPath == path) _neighbours.value = updated
            }
        }
        // An fdclose://N path is owned by this open until it is handed to the engine; a superseded or
        // cancelled open closes it (unless a newer open uses the same path string).
        var handedToEngine = false
        val isUrlOpen = NetOptions.isUrl(path)
        val isProxiedOpen = identityKey?.startsWith("content://${com.vibeplayer.net.NetFileProvider.authority(packageName)}/") == true
        val isNetworkOpen = isUrlOpen || isProxiedOpen
        if (isUrlOpen) serviceScope.launch(Dispatchers.IO) { SignIns.keep(applicationContext, path) }
        loadJob = serviceScope.launch {
            val resolvedFolderKey = folderKey?.let(SignIns::without) ?: (File(SignIns.without(path)).parent ?: "")
            // The same folder may be opened as /sdcard/... or /storage/emulated/0/...: one key for the show settings.
            val showFolderKey = com.vibeplayer.ui.normalizeMediaPath(resolvedFolderKey)
            // P7-02: key (File.exists/length), per-file row, folder row, app settings, and format detection in parallel,
            // none of it on the main thread; loadfile follows with everything at once.
            val keyDeferred = async(Dispatchers.IO) { computeKey(identityKey ?: path, sizeBytes) }
            val caDeferred = if (NetOptions.needsCertificateCheck(path, netHints)) async(Dispatchers.IO) { CertificateList.file(this@PlaybackService) } else null
            val fileDeferred = async(Dispatchers.IO) {
                val k = keyDeferred.await()
                dao.getByKey(k)
                    ?: dao.getByKey(path)
                    ?: (if (k.contains("/storage/emulated/0/")) dao.getByKey(k.replace("/storage/emulated/0/", "/sdcard/")) else null)
                    ?: (if (path.contains("/storage/emulated/0/")) dao.getByKey(path.replace("/storage/emulated/0/", "/sdcard/")) else null)
            }
            val folderDeferred = async(Dispatchers.IO) {
                if (resolvedFolderKey.isNotEmpty()) folderDao.getByPath(resolvedFolderKey) else null
            }
            val showFolderDeferred = async(Dispatchers.IO) {
                if (showFolderKey == resolvedFolderKey) null else if (showFolderKey.isNotEmpty()) folderDao.getByPath(showFolderKey) else null
            }
            val settingsDeferred = async(Dispatchers.IO) { appSettingsRepository.appSettingsFlow.first() }
            val clipDeferred = async(Dispatchers.IO) {
                // P13: no probing over the network (MediaExtractor would download the start of the file once
                // more); mpv finds the format itself and the default row applies.
                if (isNetworkOpen) ClipInfo(VideoFormat.OTHER)
                else VideoFormatDetector.detectClip(applicationContext, path, identityKey)
            }
            val formatDeferred = async { clipDeferred.await().format }
            // IO: the gpu-api query can create a temporary mpv handle, and the driver cache reads
            // SharedPreferences and stats the Vulkan driver file.
            val deviceDeferred = async(Dispatchers.IO) { DeviceProfiler.ensure(applicationContext) }
            val vulkanDeferred = async(Dispatchers.IO) {
                val libMpvChoices = playerEngine.availableGpuApis.ifEmpty { PlayerEngine.getGpuApiChoices() }
                val libMpvHasVulkan = libMpvChoices.any { it.equals("vulkan", ignoreCase = true) }
                VulkanDriverCache.isVulkanAvailable(
                    context = applicationContext,
                    format = formatDeferred.await(),
                    libMpvHasVulkan = libMpvHasVulkan
                ) && !PlayerEngine.sessionVulkanFailed
            }

            val key = keyDeferred.await()
            val fileSettings = fileDeferred.await()
            val folderSettings = folderDeferred.await()
            val appSettings = settingsDeferred.await()
            val detectedClip = clipDeferred.await()
            val detectedFormat = detectedClip.format
            val isVulkanAvailable = vulkanDeferred.await()
            deviceDeferred.await()
            if (generation != loadGeneration || currentVideoPath != path) return@launch

            var resumedAt = 0L
            // P23: it may have been watched further on another device.
            val serverWatch = NetPlaylist.item(identityKey ?: path)?.entry?.watch
            val startPositionMs = if (netHints?.live == true) {
                0L // a live stream has no position to resume
            } else if (startPositionOverride != null) {
                Log.i("VP", "Resume: override starting from $startPositionOverride ms")
                startPositionOverride
            } else if (startFromBeginning) {
                0L
            } else if (fileSettings != null || serverWatch != null) {
                val newer = serverWatch?.takeIf { it.at > (fileSettings?.lastPlayedAt ?: 0L) }
                val dur = newer?.durationMs ?: fileSettings?.durationMs ?: 0L
                val pos = newer?.positionMs ?: fileSettings?.positionMs ?: 0L
                if (WatchProgress.isWatched(pos, dur)) {
                    Log.i("VP", "Resume: pos $pos ms is in last 5% of duration $dur ms -> restarting from 0")
                    0L
                } else if (pos > 0L) {
                    Log.i("VP", "Resume: resuming from $pos ms for key $key")
                    resumedAt = pos
                    pos
                } else {
                    0L
                }
            } else {
                0L
            }

            val fileChoice = fileSettings?.let {
                FileTrackChoice(
                    audioTrackId = it.audioTrackId,
                    audioTrackTitle = it.audioTrackTitle,
                    audioTrackLang = it.audioTrackLang,
                    audioEnabled = it.audioEnabled,
                    subTrackId = it.subTrackId,
                    subTrackTitle = it.subTrackTitle,
                    subTrackLang = it.subTrackLang,
                    subEnabled = it.subEnabled
                )
            }

            val folderChoice = folderSettings?.let {
                FolderTrackChoice(
                    audioLang = it.audioLang,
                    audioTitle = it.audioTitle,
                    subLang = it.subLang,
                    subTitle = it.subTitle,
                    subKind = it.subKind,
                    subEnabled = it.subEnabled
                )
            }

            val subMode = when (appSettings.subtitleMode) {
                SubtitlePreferenceMode.FORCED_ONLY -> SubtitleMode.FORCED_ONLY
                SubtitlePreferenceMode.FULL -> SubtitleMode.FULL
                SubtitlePreferenceMode.OFF -> SubtitleMode.OFF
            }

            val preferences = LanguagePreferences(
                preferredAudioLanguages = appSettings.preferredAudioLanguages,
                preferredSubtitleLanguages = appSettings.preferredSubtitleLanguages,
                subtitleMode = subMode
            )

            playerEngine.setPendingTrackSelection(
                fileChoice = fileChoice,
                folderChoice = folderChoice,
                preferences = preferences
            )

            val audioTrackId = fileChoice?.audioTrackId
            val audioEnabled = fileChoice?.audioEnabled ?: true
            val subTrackId = fileChoice?.subTrackId
            val subEnabled = fileChoice?.subEnabled ?: true
            // A file's own speed wins; a file left at 1x takes the folder's (show's) speed (P12-04).
            val fileSpeed = fileSettings?.speed?.toDouble()?.takeIf { it != 1.0 }
            val showSettings = showFolderDeferred.await() ?: folderSettings
            val folderSpeed = showSettings?.speed?.toDouble()
            val speed = fileSpeed ?: folderSpeed ?: 1.0
            if (fileSpeed == null && folderSpeed != null) Log.i("VP", "Speed $folderSpeed from folder $resolvedFolderKey")
            // Only a real folder (not a content:// open from another app) gets the Whole folder settings.
            _folderShow.value = FolderShow(showFolderKey.takeIf { it.startsWith("/") }, showSettings?.speed, showSettings?.autoSkipChapters)
            applyAutoSkip()
            val aspect = fileSettings?.aspect
            val subDelayMs = fileSettings?.subDelayMs ?: 0
            val audioDelayMs = fileSettings?.audioDelayMs ?: 0

            // Quality/efficient mode and renderer come from settings (or the launch intent) and are
            // applied here, the code path that opens every file: opens from the activity, auto-advance,
            // skip buttons and the MediaSession all end up in this function.
            val targetMode = if (appSettings.playbackMode == PlaybackModeOption.QUALITY) {
                PlaybackMode.QUALITY
            } else {
                PlaybackMode.EFFICIENT
            }

            val rendererSetting = when (appSettings.renderer) {
                RendererOption.AUTO -> RendererSetting.AUTO
                RendererOption.VULKAN -> RendererSetting.VULKAN
                RendererOption.OPENGL -> RendererSetting.GLES
            }

            val caFile = caDeferred?.await()
            val resolvedConfig = FormatProfileTable.resolve(
                format = detectedFormat,
                mode = targetMode,
                rendererSetting = rendererSetting,
                isVulkanAvailableForFormat = isVulkanAvailable,
                clip = detectedClip,
                decoder = appSettings.decoderFor(detectedFormat)
            )
            PlaybackConfig.softwareForUnknown =
                if (detectedFormat != VideoFormat.OTHER) emptySet()
                else VideoFormat.entries.filter { it.formatKey in appSettings.softwareFormats }.toSet()
            playerEngine.setCurrentFormatProfile(resolvedConfig)

            Log.i("VP", "Picked configuration for ${detectedFormat.label}: ${resolvedConfig.chosenRowDescription} (table: ${resolvedConfig.tableSource}, reason: ${resolvedConfig.reason})")

            val outdated = playbackConfig?.isOutdatedBy(resolvedConfig) == true
            if (outdated) Log.i("VP", "The first look at the file said ${playbackConfig.formatProfile?.format?.label}: using what was found now")
            val targetConfig = if (playbackConfig?.voOverride != null && !outdated) {
                playbackConfig
            } else {
                (playbackConfig ?: playerEngine.playbackConfig).copy(
                    mode = targetMode,
                    renderer = resolvedConfig.renderer,
                    voOverride = resolvedConfig.vo,
                    hwdecOverride = playbackConfig?.hwdecOverride?.takeUnless { outdated } ?: resolvedConfig.decodeMode.hwdec,
                    formatProfile = resolvedConfig
                )
            }
            playerEngine.provideInitialConfig(targetConfig)
            playerEngine.awaitInitialised()
            if (generation != loadGeneration || currentVideoPath != path) return@launch

            // The new file is loaded below: the leaving one is not loaded again.
            playerEngine.prepareFor(targetConfig)

            val effectivePreset = shaderPreset ?: mapShaderPreset(appSettings.shaderPreset)
            if (effectivePreset != ShaderPreset.NONE) shaderExtraction.await()
            playerEngine.setShaderPreset(effectivePreset)
            playerEngine.setSubtitleStyle(appSettings.subtitleStyle())

            // P4-14: re-open the remembered external subtitle off the main thread (this coroutine runs on Main).
            val externalSubUri = fileSettings?.externalSubUri
            val externalSub: Pair<String, String>? = if (externalSubUri.isNullOrEmpty()) null else withContext(Dispatchers.IO) {
                try {
                    val subUri = Uri.parse(externalSubUri)
                    val title = queryDisplayName(subUri)
                    val subPath = subtitleFiles.openForMpv(subUri, title)
                    if (subPath != null) {
                        subPath to title
                    } else {
                        Log.w("VP", "Reopening external subtitle: cannot open $externalSubUri")
                        null
                    }
                } catch (e: Exception) {
                    Log.w("VP", "Reopening external subtitle $externalSubUri failed: ${e.message}")
                    null
                }
            }
            if (generation != loadGeneration || currentVideoPath != path) {
                externalSub?.let { PlayerEngine.closeFdPath(it.first) }
                return@launch
            }

            thermalManager.onFileChanged(path)
            playerEngine.load(
                path = path,
                startPositionMs = startPositionMs,
                paused = paused || PlaybackLifecyclePolicy.opensPaused(playersShown, appSettings.backgroundAudio),
                audioTrackId = if (audioEnabled) audioTrackId else null,
                audioEnabled = audioEnabled,
                subTrackId = if (subEnabled) subTrackId else null,
                subEnabled = subEnabled,
                speed = speed,
                aspect = aspect,
                subDelayMs = subDelayMs,
                audioDelayMs = audioDelayMs,
                identity = identityKey ?: path,
                clip = detectedClip,
                netOptions = NetOptions.build(isUrlOpen, isProxiedOpen, netHints, caFile),
                deinterlace = fileSettings?.deinterlace == true
            )
            if (externalSub != null) {
                val (subFdPath, subTitle) = externalSub
                // Select it only when it was the last chosen subtitle; the user may have switched to an
                // embedded track (or turned subtitles off) since loading the file.
                val selectExternal = (fileSettings?.subEnabled ?: true) && fileSettings?.subTrackTitle == subTitle
                playerEngine.addSubtitleTrack(fdPath = subFdPath, title = subTitle, select = selectExternal, sourceUri = externalSubUri)
                Log.i("VP", "Reopening video: re-added external subtitle $externalSubUri ($subTitle, select=$selectExternal)")
            }
            val rememberedTitle = if (fileSettings?.subEnabled != false) fileSettings?.subTrackTitle else null
            NetPlaylist.item(identityKey ?: path)?.takeIf { it.subtitles.isNotEmpty() }?.let {
                addNetSubtitles(it, path, generation, rememberedTitle)
            }
            if (appSettings.subtitleFolders.isNotEmpty() && path.startsWith("/")) {
                autoLoadSubtitles(path, generation, appSettings.subtitleFolders, externalSubUri, rememberedTitle)
            }
            handedToEngine = true
            lastPathHandedToEngine = path
            currentKey = key
            _currentKeyFlow.value = key
            if (netHints?.live == true) liveKeys += key
            if (resumedAt > 0L) {
                _resumedFrom.value = ResumeInfo(path = path, positionMs = resumedAt, generation = generation)
                // Gone for good after its time, so a recreated activity (rotation) does not show it again.
                resumeChipJob = serviceScope.launch {
                    delay(RESUME_CHIP_MS)
                    _resumedFrom.value = null
                }
            }
            if (playAfterLoad) playerEngine.play()
        }
        loadJob?.invokeOnCompletion {
            // Never a path mpv may own: one an earlier or a parallel open of the same string handed over.
            if (!handedToEngine && currentVideoPath != path && lastPathHandedToEngine != path) {
                PlayerEngine.closeFdPath(path)
            }
        }
    }

    fun setAudioTrack(trackId: Int?) {
        playerEngine.setAudioTrack(trackId)
        if (benchmarkRun) return
        val key = currentKey ?: return
        val folderPathForKey = currentFolderPath
        serviceScope.launch(Dispatchers.IO) {
            val track = if (trackId != null) {
                playerEngine.state.value.tracks.firstOrNull { it.id == trackId && it.type == "audio" }
            } else null
            val isEnabled = (trackId != null)
            dao.edit(key) {
                it.copy(
                    audioTrackId = trackId,
                    audioTrackTitle = track?.title,
                    audioTrackLang = track?.lang,
                    audioEnabled = isEnabled,
                    lastPlayedAt = System.currentTimeMillis()
                )
            }
            Log.i("VP", "Persisted file audioTrackId=$trackId, audioEnabled=$isEnabled (${track?.lang}, ${track?.title}) for key=$key")

            val folderPath = folderPathForKey
            if (!folderPath.isNullOrEmpty()) {
                folderDao.edit(folderPath) { it.copy(audioLang = track?.lang, audioTitle = track?.title) }
                Log.i("VP", "Persisted folder audio: lang=${track?.lang}, title=${track?.title} for folder=$folderPath")
            }
        }
    }

    fun setSubtitleTrack(trackId: Int?) {
        playerEngine.setSubtitleTrack(trackId)
        if (benchmarkRun) return
        val key = currentKey ?: return
        val folderPathForKey = currentFolderPath
        serviceScope.launch(Dispatchers.IO) {
            val track = if (trackId != null) {
                playerEngine.state.value.tracks.firstOrNull { it.id == trackId && it.type == "sub" }
            } else null
            val isEnabled = (trackId != null)
            dao.edit(key) {
                it.copy(
                    subTrackId = trackId,
                    subTrackTitle = track?.title,
                    subTrackLang = track?.lang,
                    subEnabled = isEnabled,
                    lastPlayedAt = System.currentTimeMillis()
                )
            }
            Log.i("VP", "Persisted file subTrackId=$trackId, subEnabled=$isEnabled (${track?.lang}, ${track?.title}) for key=$key")

            val folderPath = folderPathForKey
            if (!folderPath.isNullOrEmpty()) {
                val subKind = if (track != null) TrackSelector.getSubtitleKind(track).name else null
                folderDao.edit(folderPath) { it.copy(subLang = track?.lang, subTitle = track?.title, subKind = subKind, subEnabled = isEnabled) }
                Log.i("VP", "Persisted folder sub: lang=${track?.lang}, title=${track?.title}, kind=$subKind, enabled=$isEnabled for folder=$folderPath")
            }
        }
    }

    /**
     * P4-14: Opens external subtitle [uri] on IO, hands it to mpv with `sub-add` (see
     * [com.vibeplayer.data.subs.SubtitleFiles.openForMpv]), and remembers it per file in Room.
     */
    fun loadSubtitleFile(uri: Uri) {
        serviceScope.launch(Dispatchers.IO) {
            val key = currentKey ?: return@launch
            val displayName = queryDisplayName(uri)
            // A UTF-8 file goes to mpv as fdclose://<fd>; any other encoding as a converted UTF-8 copy.
            val fdPath = subtitleFiles.openForMpv(uri, displayName) ?: return@launch
            if (key != currentKey) return@launch PlayerEngine.closeFdPath(fdPath) // another video by now

            playerEngine.addSubtitleTrack(fdPath, displayName, select = true, sourceUri = uri.toString())

            dao.edit(key) {
                it.copy(
                    externalSubUri = uri.toString(),
                    subEnabled = true,
                    subTrackId = null, // those of the track chosen before
                    subTrackLang = null,
                    subTrackTitle = displayName,
                    lastPlayedAt = System.currentTimeMillis()
                )
            }
            Log.i("VP", "Loaded external subtitle $uri (title=$displayName) for key=$key")
        }
    }

    /** Provider files are read (and converted to UTF-8); a URL is handed to mpv, which reads it with the video's headers. IO only. */
    private fun openSubtitle(uri: String, name: String? = null): String? =
        if (uri.startsWith("content://")) subtitleFiles.openForMpv(Uri.parse(uri), name) else uri

    /** Adds [files] (address to name) to the video of [generation]; the one that was chosen last time is chosen again. */
    private suspend fun addSubtitles(files: List<Pair<String, String>>, path: String, generation: Long, rememberedTitle: String?) {
        // No time limit: a slow server takes as long as it takes. Opening another video ends the wait.
        val present = playerEngine.state.first { it.tracks.isNotEmpty() || generation != loadGeneration }.tracks.mapNotNull { it.file }
        for ((uri, name) in files) {
            if (generation != loadGeneration) return
            if (name != rememberedTitle && SubtitleFiles.mpvHas(name, path, present)) continue
            val file = openSubtitle(uri, name) ?: continue
            // After the opening, which can take long: another video may have come.
            if (generation != loadGeneration || currentVideoPath != path) return PlayerEngine.closeFdPath(file)
            playerEngine.addSubtitleTrack(file, name, select = name == rememberedTitle, sourceUri = uri)
            Log.i("VP", "Auto-loaded subtitle $name for $path")
        }
    }

    /** P13: subtitle files next to a network video (same name), offered in the Subtitles panel. */
    private fun addNetSubtitles(item: NetPlaylist.Item, path: String, generation: Long, rememberedTitle: String?) {
        serviceScope.launch(Dispatchers.IO) { addSubtitles(item.subtitles, path, generation, rememberedTitle) }
    }

    /**
     * Subtitle files next to [path] in the granted folders, added once the file has loaded (sub-add
     * then runs at once, one per file). A file whose title was the last chosen subtitle is selected.
     */
    private fun autoLoadSubtitles(path: String, generation: Long, folders: List<String>, skipUri: String?, rememberedTitle: String?) {
        serviceScope.launch(Dispatchers.IO) {
            // The remembered file may be the same document under another URI form (picker document URI
            // vs. tree URI): compare document ids so it is not added twice.
            val skipId = skipUri?.let { SubtitleFiles.documentIdOrNull(Uri.parse(it)) }
            val found = subtitleFiles.findNextTo(path, folders).filter {
                it.uri.toString() != skipUri &&
                    (skipId == null || SubtitleFiles.documentIdOrNull(it.uri) != skipId)
            }
            if (found.isNotEmpty()) addSubtitles(found.map { it.uri.toString() to it.name }, path, generation, rememberedTitle)
        }
    }

    fun setSpeed(speed: Double) {
        playerEngine.setSpeed(speed)
    }

    fun persistSpeed(speed: Double) = persist("speed=$speed") { it.copy(speed = speed.toFloat()) }

    fun setSubDelay(ms: Int) {
        val v = SyncDelay.clamp(ms)
        playerEngine.setSubDelay(v)
        persist { it.copy(subDelayMs = v) }
    }

    fun setAudioDelay(ms: Int) {
        val v = SyncDelay.clamp(ms)
        playerEngine.setAudioDelay(v)
        persist { it.copy(audioDelayMs = v) }
    }

    fun setDeinterlace(on: Boolean) {
        playerEngine.setDeinterlace(on)
        persist { it.copy(deinterlace = on) }
    }

    /** [log] is what tools/devcheck waits for. */
    private fun persist(log: String? = null, change: (FileSettings) -> FileSettings) {
        if (benchmarkRun) return
        val key = currentKey ?: return
        serviceScope.launch(Dispatchers.IO) {
            dao.edit(key) { change(it).copy(lastPlayedAt = System.currentTimeMillis()) }
            if (log != null) Log.i("VP", "Persisted $log for key=$key")
        }
    }

    fun setAspect(aspect: String?) {
        playerEngine.setAspect(aspect)
        persist("aspect=$aspect") { it.copy(aspect = aspect) }
    }

    /**
     * @param releaseWhenDone engine to release once the final position read has finished (onDestroy):
     * releasing it first would make the read fail and overwrite the saved position with 0.
     */
    fun saveCurrentPosition(releaseWhenDone: PlayerEngine? = null) {
        val engine = releaseWhenDone ?: playerEngine
        if (benchmarkRun) { releaseWhenDone?.release(); return }
        val generation = loadGeneration
        val key = currentKey ?: run { releaseWhenDone?.release(); return }
        if (key in liveKeys) { releaseWhenDone?.release(); return }
        val knownPos = engine.lastKnownPositionMs()
        val state = engine.state.value
        if (generation != loadGeneration || key != currentKey) { releaseWhenDone?.release(); return }
        saveScope.launch {
            // Bounded inside the engine (falls back to the last known position during a stall).
            val fresh = try {
                engine.currentPositionMs()
            } catch (_: Exception) {
                null
            }
            releaseWhenDone?.release()
            val pos = if (generation == loadGeneration && key == currentKey) {
                fresh ?: knownPos
            } else {
                knownPos
            }
            val dur = state.durationMs

            if (pos > 0L || dur > 0L) {
                withContext(Dispatchers.IO) {
                    val saved = dao.editOrCreate(key) {
                        SavedPosition.merge(it, key, pos, state, System.currentTimeMillis())
                    }
                    Log.i("VP", "Saved position $pos ms (dur=${saved.durationMs} ms) for key $key")
                    NetRepository(applicationContext).reportWatched(key, pos, paused = state.paused, stopped = releaseWhenDone != null)
                }
            }
        }
    }

    private suspend fun savePositionSnapshot(key: String, positionMs: Long, state: PlayerState) {
        if (benchmarkRun || key in liveKeys) return
        withContext(Dispatchers.IO) {
            val duration = if (state.durationMs > 0L) state.durationMs else (dao.getByKey(key)?.durationMs ?: 0L)
            if (positionMs <= 0L && duration <= 0L) return@withContext
            dao.edit(key) {
                it.copy(positionMs = positionMs, durationMs = duration, lastPlayedAt = System.currentTimeMillis())
            }
            Log.i("VP", "Saved leaving-file position $positionMs ms (dur=$duration ms) for key $key")
        }
        // Not waited for: the next video must not start later because of a slow server.
        saveScope.launch { NetRepository(applicationContext).reportWatched(key, positionMs, paused = true, stopped = true) }
    }

    private fun mediaNotification(): Notification =
        notification.build(currentVideoTitle.value, !playerEngine.state.value.paused, mediaSession)

    fun updateNotification() {
        if (!benchmarkRun) notification.show(mediaNotification())
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.i("VP", "PlaybackService onDestroy")
        audioEffectSession.close()
        periodicSaveJob?.cancel()
        stopCheckJob?.cancel()
        pausedTimeoutJob?.cancel()
        serviceScope.cancel()
        // Detach from the statics first so a service created right after cannot pick up this engine.
        val engine = activeEngine
        activeEngine = null
        activeService = null

        thermalManager.onPlaybackStopped()
        audioFocus.watchHeadphones(false)
        audioFocus.abandon()
        notification.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)

        mediaSession?.release()
        mediaSession = null
        playerAdapter?.release()
        playerAdapter = null

        // Final save reads the position from the engine, then releases it.
        if (engine != null) saveCurrentPosition(releaseWhenDone = engine)
    }
}
