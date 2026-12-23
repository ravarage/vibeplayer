package com.vibeplayer.player

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.Surface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeoutException
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine

class PlayerEngine(
    initialConfig: PlaybackConfig = PlaybackConfig(),
    /**
     * P7-02: the service-owned engine starts creating the mpv handle immediately but waits (on its own
     * command thread, at most [INITIAL_CONFIG_WAIT_MS]) for [provideInitialConfig], so the handle is
     * built once with the right mode/renderer instead of being rebuilt by [reconfigure].
     */
    private val waitForInitialConfig: Boolean = false
) {

    private fun newCommandExecutor(): CommandExecutor =
        CommandExecutor("VP-Command") { SystemClock.elapsedRealtime() }

    // Replaced as a set when a stuck handle is abandoned (B-08): the old thread may never return
    // from its blocked mpv call, so it cannot be reused.
    @Volatile private var commandExecutor: CommandExecutor = newCommandExecutor()
    @Volatile private var commandDispatcher = commandExecutor.asCoroutineDispatcher()
    @Volatile private var scope = CoroutineScope(commandDispatcher + SupervisorJob())
    @Volatile private var released = false
    @Volatile private var timePosObserved = true

    private val initialConfigLatch = CountDownLatch(1)
    private var initialConfigOverride: PlaybackConfig? = null
    private var initStarted = false
    private val initialisedSignal = CompletableDeferred<Unit>()
    private val _firstFrameReady = MutableStateFlow(false)
    /** True after the first playback-restart of this engine (first frame is up); never reset. */
    val firstFrameReady: StateFlow<Boolean> = _firstFrameReady.asStateFlow()

    /** Completes when the mpv handle has been created and initialised (also if that failed). */
    suspend fun awaitInitialised() = initialisedSignal.await()

    /**
     * Supplies the config for the first mpv handle. Returns false when the handle was already created
     * (the caller then falls back to [reconfigure]). Only has an effect on engines created with
     * waitForInitialConfig.
     */
    fun provideInitialConfig(config: PlaybackConfig): Boolean = synchronized(initialConfigLatch) {
        if (initStarted) return false
        initialConfigOverride = config
        initialConfigLatch.countDown()
        true
    }

    private fun awaitInitialConfig() {
        if (waitForInitialConfig) {
            try {
                initialConfigLatch.await(INITIAL_CONFIG_WAIT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
            }
        }
        synchronized(initialConfigLatch) {
            initStarted = true
            initialConfigOverride?.let { playbackConfig = it }
        }
    }

    private fun executeCommand(block: () -> Unit) {
        if (released) return
        try {
            commandExecutor.execute { if (!released) block() }
        } catch (_: RejectedExecutionException) {
            // Event callbacks and Compose disposal can race with release().
        }
    }

    @Volatile private var handle: Long = 0L
    /** P3-09 temporary speed (hold to fast-forward). Never part of [PlayerState.speed], never persisted. */
    @Volatile private var speedOverride: Double? = null
    @Volatile var playbackConfig: PlaybackConfig = initialConfig
        private set
    @Volatile private var currentFilePath: String = ""
    /** Identity of [currentFilePath] (see [LoadRequest.identity]). */
    @Volatile private var currentFileIdentity: String = ""
    /**
     * Resolves a fresh `fdclose://N` path for a content:// identity, so a file opened through a
     * descriptor can be loaded again on a new handle. Blocking; called on the IO dispatcher only.
     * Installed by the owner of the engine (PlaybackService, which holds the ContentResolver).
     */
    @Volatile var pathReopener: ((identity: String) -> String?)? = null

    /** Like [pathReopener] for external subtitles (they may need a UTF-8 conversion); IO only. */
    @Volatile var subtitleReopener: ((uri: String) -> String?)? = null
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var attachedSurface: Surface? = null
    @Volatile private var shaderDirectory: String = ""
    @Volatile var currentShaderPreset: ShaderPreset = ShaderPreset.NONE
        private set
    @Volatile private var savedVid: String? = null

    /** The current file was loaded with the file-local option `vid=no`, because there was no surface yet. */
    private var loadedWithoutVideo = false

    /** P4-13 global subtitle appearance; applied to every loadfile and live when changed. */
    @Volatile private var subtitleStyle = SubtitleStyle()

    // ---- B-08 safety net state ----
    private data class LoadRequest(
        val path: String,
        val startPositionMs: Long,
        val audioTrackId: Int?,
        val audioEnabled: Boolean,
        val subTrackId: Int?,
        val subEnabled: Boolean,
        val speed: Double,
        val aspect: String?,
        val subDelayMs: Int = 0,
        val audioDelayMs: Int = 0,
        /** Stable identity of the file (its content:// URI for an fdclose:// path); defaults to the path. */
        val identity: String = path,
        /** Format detection result (frame rate, size) for the MediaCodec operating-rate hint (P6-08 fix). */
        val clip: ClipInfo? = null,
        /** P13: per-file network options (NetOptions.build); kept for reloads on a new handle. */
        val netOptions: List<String> = emptyList()
    )
    @Volatile private var lastLoad: LoadRequest? = null
    private data class PendingSubtitle(
        val fdPath: String,
        val title: String,
        val select: Boolean = true
    )
    /** Taken with getAndSet only: release() (main thread) and the command thread must not both close its fd. */
    private val pendingSubtitle = AtomicReference<PendingSubtitle?>(null)
    /**
     * External subtitles added to the current file with their content URI: a reload on a new handle
     * (reconfigure, thermal step-down, Vulkan/GLES fallback, B-08) loses them, and their fdclose://
     * descriptor is gone, so they are reopened through [pathReopener] at that reload's file-loaded.
     */
    private data class ExternalSubSource(val fileIdentity: String, val uri: String, val title: String, val select: Boolean)
    private val externalSubSources = CopyOnWriteArrayList<ExternalSubSource>()
    /** The reload (load serial) whose file-loaded re-adds the external subtitles, and whether each (by URI) is selected. */
    private class SubRestore(val serial: Int, val selectByUri: Map<String, Boolean>)
    @Volatile private var subRestore: SubRestore? = null
    private val loadSerial = AtomicInteger(0)
    /** Highest load serial whose loadfile command has been issued. */
    @Volatile private var loadIssuedSerial = 0
    /** Serial of the newest [load] call (reloads by reconfigure and B-08 take serials too). */
    @Volatile private var latestOpenSerial = 0
    /** Load serial for which a stuck handle was abandoned by [pendingLoadCheck]. */
    @Volatile private var abandonedForSerial = -1
    /**
     * Latest config and track selection asked for, recorded on the caller's thread: their queued
     * tasks are dropped with the queue when a stuck handle is abandoned, and the new handle needs them.
     */
    @Volatile private var requestedConfig: PlaybackConfig? = null
    /**
     * The newest configuration asked for: [playbackConfig] until a queued [reconfigure] (e.g. a Vulkan ->
     * GLES or GLES -> software fallback) has run. A caller deriving a new configuration from the current
     * one (P10-02 thermal step-down) must start from this, or its reconfigure, queued behind the fallback,
     * would bring the failed renderer or decoder back.
     */
    val latestRequestedConfig: PlaybackConfig get() = requestedConfig ?: playbackConfig
    @Volatile private var requestedTrackSelection: PendingTrackSelection? = null
    @Volatile private var restartSeenSerial = -1
    /** Handle a reconfigure is destroying right now: an abandon must not have it destroyed twice. */
    private var handleBeingDestroyed = 0L

    /** Events from an abandoned handle carry an old token and are dropped. */
    @Volatile private var handleToken = 0
    /**
     * Identity of the file that was reloaded with software decoding after a stall. Survives
     * reconfigures of that file (quality toggle, Vulkan/GLES fallback, a fresh fdclose:// descriptor);
     * hardware decoding returns, and the one-reload budget resets, when another file loads.
     */
    @Volatile private var softwareRecoveryIdentity: String? = null
    /** hwdec=no was set on the current handle for [softwareRecoveryIdentity] (a new handle starts without). */
    @Volatile private var hwdecForcedSoftware = false
    /**
     * The `hwdec` value last set on the current mpv handle (option table at init, [setHwdec], B-08), which
     * mpv decodes the next file with; the P6-08 operating-rate hint is decided from it, not from the
     * requested config ([setHwdec] changes the handle only).
     */
    @Volatile private var handleHwdec: String? = null
    private var handleHwdecCodecs: String? = null // command thread
    /** [leaveCopyBackForLargeVideo] changed this handle's decoder for the current file only. Command thread. */
    private var movedToZeroCopy = false
    /** The deinterlacer needs frames in memory: hwdec went from zero-copy to copy-back for this file. */
    private var copiedForDeinterlace = false
    /** [load]'s choice for the file it opens. Command thread. */
    private var rememberedDeinterlace = false
    private val watchdog: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "VP-Watchdog").apply { isDaemon = true }
    }
    /** Debug builds: simulate one stalled open (intent extra `debug_stall`). */
    @Volatile var debugSimulateStallOnce = false

    private val _surfaceEpoch = MutableStateFlow(0)
    /** Bumped when the UI must create a fresh Surface (the old one stays tied to an abandoned handle). */
    val surfaceEpoch: StateFlow<Int> = _surfaceEpoch.asStateFlow()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()
    val isSurfaceAttached: Boolean get() = attachedSurface != null

    private val _stats = MutableStateFlow(PlayerStats())
    val stats: StateFlow<PlayerStats> = _stats.asStateFlow()

    private val _onScreenMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val onScreenMessage: SharedFlow<String> = _onScreenMessage

    fun showOnScreenMessage(message: String) {
        _onScreenMessage.tryEmit(message)
    }

    private val _thermalStatus = MutableStateFlow("none")
    val thermalStatus: StateFlow<String> = _thermalStatus.asStateFlow()

    fun setThermalStatus(status: String) {
        _thermalStatus.value = status
        _state.update { it.copy(thermalStatus = status) }
        _stats.update { it.copy(thermalStatus = status) }
    }

    @Volatile private var adpfStatus: String? = null

    /** P10-06: ADPF hint session status shown in the stats overlay. */
    fun setAdpfStatus(status: String?) {
        adpfStatus = status
        _stats.update { it.copy(adpfStatus = status) }
    }

    private val _threadChangeSerial = MutableStateFlow(0)
    /**
     * P10-06: bumped whenever mpv's playback threads are likely replaced: every file-loaded event (new
     * file, reload on a new handle after reconfigure, fallback or stall) and every surface attach or
     * detach (the vo thread goes with `vo=null`). Never reset.
     */
    val threadChangeSerial: StateFlow<Int> = _threadChangeSerial.asStateFlow()

    /**
     * Sum of `frame-drop-count` and `decoder-frame-drop-count`, bounded like [currentPositionMs]: null
     * when mpv does not answer within [timeoutMs] (decoder stall), when there is no handle or no value.
     */
    suspend fun readTotalDropCount(timeoutMs: Long = POSITION_READ_TIMEOUT_MS): Long? {
        if (released) return null
        return BoundedCall.onExecutor(commandExecutor, timeoutMs) {
            if (released || handle == 0L) return@onExecutor null
            val vo = MpvNative.getPropertyLong(handle, "frame-drop-count")
            val dec = MpvNative.getPropertyLong(handle, "decoder-frame-drop-count")
            if (vo == null && dec == null) null else (vo ?: 0L) + (dec ?: 0L)
        }
    }

    // P10-09: HDR output. The setting comes from the service; the content transfer from the format
    // detection (before the open) and from mpv's video-params/gamma (authoritative once known).
    @Volatile private var hdrSettingEnabled = false
    @Volatile private var hdrClipTransfer: HdrTransfer? = null
    @Volatile private var hdrMpvGamma: String? = null
    private var hdrHintApplied = false // command thread; reset with every new handle
    private val _hdrDecision = MutableStateFlow(HdrDecision.OFF)
    /** What HDR output is doing now; the activity maps it to the window colour mode and HDR headroom. */
    val hdrDecision: StateFlow<HdrDecision> = _hdrDecision.asStateFlow()

    /** P10-09: the "HDR output (experimental)" setting changed (or was first read). */
    fun setHdrOutputEnabled(enabled: Boolean) {
        if (hdrSettingEnabled == enabled) return
        hdrSettingEnabled = enabled
        executeCommand { evaluateHdr() }
    }

    /**
     * Command thread. Decides HDR output from the setting, the content transfer and the effective config
     * and sets mpv's `target-colorspace-hint` (yes when active, back to its default auto otherwise).
     * Conditions not met: nothing is changed, mpv tone-maps to SDR as before. A failing option set
     * only logs: the Vulkan -> GLES -> software fallback chain is not involved.
     */
    private fun evaluateHdr() {
        assertCommandThread()
        val gamma = hdrMpvGamma
        val transfer = if (!gamma.isNullOrBlank()) HdrOutputPolicy.transferFromMpvGamma(gamma) else hdrClipTransfer
        val d = HdrOutputPolicy.decide(hdrSettingEnabled, transfer, playbackConfig.renderer, playbackConfig.vo)
        if (handle != 0L && d.active != hdrHintApplied) {
            try {
                val res = MpvNative.setPropertyString(handle, "target-colorspace-hint", if (d.active) "yes" else "auto")
                if (res >= 0) hdrHintApplied = d.active
                else Log.w("VP-HDR", "target-colorspace-hint=${if (d.active) "yes" else "auto"} rejected by mpv ($res)")
            } catch (e: Throwable) {
                Log.w("VP-HDR", "target-colorspace-hint not set: ${e.message}")
            }
        }
        if (_hdrDecision.value != d) Log.i("VP-HDR", "HDR output ${d.overlayText} (gamma=$gamma clip=$hdrClipTransfer)")
        _hdrDecision.value = d
        _stats.update { it.copy(hdrStatus = d.overlayText) }
    }

    private val _isInPip = MutableStateFlow(false)

    val isInPip: StateFlow<Boolean> = _isInPip.asStateFlow()

    fun setIsInPip(inPip: Boolean) {
        if (_isInPip.value != inPip) {
            _isInPip.value = inPip
            if (firstFrameReady.value) {
                emitCheckLog(force = true)
            }
        }
    }

    private val checkScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    @Volatile private var lastCheckSnapshot: String = ""
    @Volatile private var lastCheckLogTimeMs: Long = 0L

    fun emitCheckLog(force: Boolean = false) {
        val s = _state.value
        val pos = _position.value
        val dur = s.durationMs
        val stateStr = when {
            s.eof -> "ended"
            s.paused -> "paused"
            dur > 0L || pos > 0L -> "playing"
            else -> "idle"
        }
        val hwdec = s.hwdecCurrent
        // playbackConfig.vo includes the per-format voOverride (P6-07: H.264 runs gpu-next in Efficient mode)
        val vo = _stats.value.vo.ifEmpty { playbackConfig.vo }
        val speed = s.speed
        val aspect = s.aspect ?: "fit"
        val aid = s.selectedAudioTrackId?.toString() ?: "no"
        val sid = s.selectedSubTrackId?.toString() ?: "no"
        val path = currentFilePath
        val pip = _isInPip.value
        val renderer = playbackConfig.renderer.name.lowercase()

        val stateSnapshot = "$stateStr|$dur|$hwdec|$vo|$speed|$aspect|$aid|$sid|$path|$pip|$renderer"
        val now = System.currentTimeMillis()
        val stateChanged = stateSnapshot != lastCheckSnapshot
        val timeDue = (now - lastCheckLogTimeMs) >= CHECK_LOG_PERIOD_MS

        if (force || stateChanged || (stateStr == "playing" && timeDue)) {
            lastCheckSnapshot = stateSnapshot
            lastCheckLogTimeMs = now
            Log.i("VP-Check", "state=$stateStr pos_ms=$pos dur_ms=$dur hwdec=$hwdec vo=$vo speed=$speed aspect=$aspect aid=$aid sid=$sid path=$path pip=$pip renderer=$renderer")
        }
    }

    @Volatile private var pendingPauseOnLoad: Boolean = false
    @Volatile var lastVulkanErrorText: String? = null
    @Volatile var availableGpuApis: List<String> = emptyList()
    @Volatile private var lastPlaybackRestartMs: Long = 0L
    /** Wall clock at which hwdec-current last turned "no"/empty; 0 while a hardware decoder is reported. */
    @Volatile private var hwdecNoSinceMs: Long = 0L
    /** A seek (SEEK event) has not been followed by its PLAYBACK_RESTART yet: the decoder may be reinitialising. */
    @Volatile private var seekPending: Boolean = false
    private var fallbackCheckJob: Job? = null
    @Volatile var currentFormat: VideoFormat = VideoFormat.OTHER
    @Volatile var currentResolvedConfig: ResolvedConfiguration? = null
    /** Told about every Vulkan fallback; [VulkanFailure.scope] says whether the whole driver failed. */
    @Volatile var onVulkanFailureListener: ((format: VideoFormat?, failure: VulkanFailure) -> Unit)? = null
    /** Wall clock of the current handle's creation: the log window for classifying a Vulkan failure. */
    @Volatile private var handleCreatedAtMs = 0L
    /** Debug builds: simulate one forced Vulkan failure. */
    @Volatile var debugForceVulkanFailureOnce = false
    /** Debug builds: simulate one forced OpenGL ES failure. */
    @Volatile var debugForceGlesFailureOnce = false

    companion object {
        private const val DETACH_TIMEOUT_MS = 1500L
        private const val INITIAL_CONFIG_WAIT_MS = 600L
        /** Position reads for skip/save: a stalled core never answers. */
        private const val CHECK_LOG_PERIOD_MS = 2_000L
        const val POSITION_READ_TIMEOUT_MS = 1_000L
        /** hwdec-current must read "no" this long, and playback must have restarted this long ago, to count. */
        const val FALLBACK_GRACE_PERIOD_MS = 1500L
        @Volatile var sessionVulkanFailed: Boolean = false
        @Volatile var cachedGpuApis: List<String> = emptyList()

        /**
         * Whether the "SW FALLBACK" badge shows: a hardware-decodable codec runs in software although
         * hardware decoding was configured. mpv reports hwdec-current "no" transiently while a seek or a
         * decoder reinit is in progress, so a "no" counts only once playback has restarted (no seek
         * pending), at least [minTimeSinceRestartMs] after that restart, and after "no" has been reported
         * continuously for that long ([hwdecNoSinceMs], 0 = unknown). A confirmed fallback stays while
         * hwdec-current keeps reading "no" ([alreadyFallback]), so it does not flicker on seeks.
         */
        fun computeFallback(
            hwdec: String,
            codec: String?,
            durationMs: Long,
            hasFilePath: Boolean = true,
            playbackRestartMs: Long = 0L,
            nowMs: Long = 0L,
            minTimeSinceRestartMs: Long = FALLBACK_GRACE_PERIOD_MS,
            alreadyFallback: Boolean = false,
            /** Software decoding was chosen (format table row such as H.264 10-bit, or decoder=software). */
            softwareByDesign: Boolean = false,
            hwdecNoSinceMs: Long = 0L,
            seekPending: Boolean = false
        ): Boolean {
            if (softwareByDesign) return false
            if (!hasFilePath || durationMs <= 0 || codec.isNullOrEmpty()) {
                return false
            }
            val hwdecCodecs = PlaybackConfig.allowedHwdecCodecs()
            val isHwdecCodec = hwdecCodecs.any { codec.lowercase().contains(it) }
            if (!isHwdecCodec) return false
            val isNo = hwdec == "no" || hwdec.isEmpty()
            if (!isNo) return false
            if (alreadyFallback) return true
            if (playbackRestartMs <= 0L || seekPending) return false
            if (hwdecNoSinceMs > 0L && (nowMs - hwdecNoSinceMs) < minTimeSinceRestartMs) return false
            return (nowMs - playbackRestartMs) >= minTimeSinceRestartMs
        }

        /**
         * Whether a Vulkan VO that did not come up within the check window counts as a Vulkan
         * failure. Not before the file has loaded (a surface attached while a slow open is still
         * pending), not without a surface, and not for an audio-only file. mpv switches the video track off
         * (`vid=no`) when its VO fails, so that counts when the file has one ([hasVideo], cover art excluded).
         */
        fun isVulkanVoFailure(fileLoaded: Boolean, surfaceAttached: Boolean, vid: String?, hasVideo: Boolean, voConfigured: Boolean): Boolean =
            fileLoaded && surfaceAttached && !voConfigured && !vid.isNullOrEmpty() && (vid != "no" || hasVideo)

        /** Closes the descriptor of an `fdclose://N` path that mpv never got to own. */
        fun closeFdPath(path: String) {
            val fd = ReloadPolicy.fdOf(path) ?: return
            try {
                ParcelFileDescriptor.adoptFd(fd).close()
            } catch (e: Exception) {
                Log.w("VP", "closing $path failed: ${e.message}")
            }
        }

        fun getGpuApiChoices(): List<String> {
            if (cachedGpuApis.isNotEmpty()) return cachedGpuApis
            try {
                val h = MpvNative.create(false)
                if (h != 0L) {
                    val raw = MpvNative.getPropertyString(h, "option-info/gpu-api/choices")
                    MpvNative.destroy(h)
                    val parsed = RendererResolver.parseGpuApiChoices(raw)
                    if (parsed.isNotEmpty()) {
                        cachedGpuApis = parsed
                        return parsed
                    }
                }
            } catch (e: Throwable) {
                Log.w("VP", "Could not query mpv gpu-api choices: ${e.message}")
            }
            return listOf("opengl", "vulkan")
        }

        const val REPLY_PAUSE = 1L
        const val REPLY_DURATION = 2L
        const val REPLY_TIME_POS = 3L
        const val REPLY_HWDEC = 4L
        const val REPLY_EOF = 5L
        const val REPLY_BUFFERING = 6L
        const val REPLY_SPEED = 7L
        const val REPLY_DWIDTH = 8L
        const val REPLY_DHEIGHT = 9L
        const val REPLY_VIDEO_CODEC = 10L
        const val REPLY_VIDEO_FORMAT = 11L
        const val REPLY_AID = 12L
        const val REPLY_SID = 13L
        const val REPLY_CONTAINER_FPS = 14L
        const val REPLY_HDR_GAMMA = 15L
        const val REPLY_CHAPTER = 16L
        const val REPLY_CHAPTER_COUNT = 17L
        const val REPLY_ROTATE = 18L
    }

    private val eventCallback = object : MpvNative.EventCallback {
        override fun onPropertyChange(name: String, value: Any?) {
            if (BuildConfig.DEBUG && name != "time-pos") {
                Log.i("VP", "onPropertyChange: $name = $value")
            }
            when (name) {
                "pause" -> {
                    val paused = when (value) {
                        is Boolean -> value
                        is Number -> value.toLong() != 0L
                        is String -> value == "yes"
                        else -> false
                    }
                    _state.update { it.copy(paused = paused) }
                }
                "duration" -> {
                    val durationMs = when (value) {
                        is Number -> (value.toDouble() * 1000).toLong()
                        is String -> (value.toDoubleOrNull() ?: 0.0).times(1000).toLong()
                        else -> 0L
                    }
                    _state.update { current ->
                        val fallback = computeFallback(
                            hwdec = current.hwdecCurrent,
                            codec = current.videoCodec,
                            durationMs = durationMs
                        )
                        current.copy(durationMs = durationMs, fallback = fallback)
                    }
                    if (_state.value.hwdecCurrent == "no" || _state.value.hwdecCurrent.isEmpty()) {
                        scheduleFallbackCheck()
                    }
                }
                "time-pos" -> {
                    val posMs = when (value) {
                        is Number -> (value.toDouble() * 1000).toLong()
                        is String -> (value.toDoubleOrNull() ?: 0.0).times(1000).toLong()
                        else -> 0L
                    }
                    _position.value = posMs
                }
                "hwdec-current" -> {
                    val hwdec = (value as? String) ?: "no"
                    if (hwdec == "no" || hwdec.isEmpty()) {
                        if (hwdecNoSinceMs == 0L) hwdecNoSinceMs = System.currentTimeMillis()
                    } else {
                        hwdecNoSinceMs = 0L
                    }
                    _state.update { current ->
                        val fallback = computeFallback(
                            hwdec = hwdec,
                            codec = current.videoCodec,
                            durationMs = current.durationMs
                        )
                        current.copy(hwdecCurrent = hwdec, fallback = fallback)
                    }
                    if (hwdec == "no" || hwdec.isEmpty()) {
                        scheduleFallbackCheck()
                    } else {
                        fallbackCheckJob?.cancel()
                    }
                }
                "video-codec", "video-format" -> {
                    val codec = value as? String
                    _state.update { current ->
                        val fallback = computeFallback(
                            hwdec = current.hwdecCurrent,
                            codec = codec,
                            durationMs = current.durationMs
                        )
                        current.copy(videoCodec = codec, fallback = fallback)
                    }
                    if (_state.value.hwdecCurrent == "no" || _state.value.hwdecCurrent.isEmpty()) {
                        scheduleFallbackCheck()
                    }
                }
                "eof-reached" -> {
                    val eof = when (value) {
                        is Boolean -> value
                        is String -> value == "yes"
                        else -> false
                    }
                    _state.update { it.copy(eof = eof) }
                }
                "paused-for-cache" -> {
                    val buffering = when (value) {
                        is Boolean -> value
                        is String -> value == "yes"
                        else -> false
                    }
                    _state.update { it.copy(buffering = buffering) }
                }
                "speed" -> {
                    // P3-09: while a hold override is active mpv reports the override; state.speed stays the file's own.
                    if (speedOverride != null) return
                    val spd = (value as? Number)?.toDouble() ?: 1.0
                    _state.update { it.copy(speed = spd) }
                }
                "dwidth" -> {
                    rawVideoWidth = (value as? Number)?.toInt() ?: 0
                    publishVideoSize()
                }
                "dheight" -> {
                    rawVideoHeight = (value as? Number)?.toInt() ?: 0
                    publishVideoSize()
                }
                "video-out-params/rotate" -> {
                    videoRotate = (value as? Number)?.toInt() ?: 0
                    publishVideoSize()
                }
                "aid" -> {
                    val aid = when (value) {
                        is Number -> value.toInt()
                        is String -> value.toIntOrNull()
                        else -> null
                    }
                    _state.update { it.copy(selectedAudioTrackId = aid) }
                    updateTracks()
                }
                "sid" -> {
                    val sid = when (value) {
                        is Number -> value.toInt()
                        is String -> value.toIntOrNull()
                        else -> null
                    }
                    _state.update { it.copy(selectedSubTrackId = sid) }
                    updateTracks()
                }
                "video-params/gamma" -> {
                    hdrMpvGamma = value as? String
                    executeCommand { evaluateHdr() }
                }
                "chapter" -> {
                    val chapter = (value as? Number)?.toInt() ?: -1
                    _state.update { it.copy(currentChapter = chapter) }
                    executeCommand { maybeAutoSkipChapter() }
                }
                "chapter-list/count" -> updateChapters()
                "container-fps" -> {
                    val f = (value as? Number)?.toDouble() ?: (value as? String)?.toDoubleOrNull()
                    if (SurfaceFrameRateHelper.isValidFps(f)) {
                        _state.update { it.copy(containerFps = f) }
                    }
                }
            }
        }

        override fun onEvent(id: Int) {
            when (id) {
                MpvEvent.SEEK -> {
                    // The decoder may reinit and report hwdec-current "no" until the matching restart.
                    seekPending = true
                }
                MpvEvent.PLAYBACK_RESTART -> {
                    if (ignoreRestartSerial == loadSerial.get()) return
                    restartSeenSerial = loadSerial.get()
                    seekPending = false
                    lastPlaybackRestartMs = System.currentTimeMillis()
                    PerfLog.mark("playback-restart")
                    _firstFrameReady.value = true
                    scheduleFallbackCheck()
                }
                MpvEvent.END_FILE -> {
                    logStats()
                    Log.i("VP", "mpv event end-file")
                }
                MpvEvent.FILE_LOADED -> {
                    fileLoaded = true
                    _threadChangeSerial.update { it + 1 }
                    PerfLog.mark("file-loaded")
                    Log.i("VP", "mpv event file-loaded")
                    if (!pendingPauseOnLoad) {
                        _state.update { it.copy(paused = false) }
                    }
                    pendingPauseOnLoad = false
                    armStallWatchdog()
                    if (BuildConfig.DEBUG && debugSimulateStallOnce) {
                        debugSimulateStallOnce = false
                        simulateStall()
                    }
                    if (_state.value.containerFps == null) {
                        executeCommand {
                            assertCommandThread()
                            if (handle != 0L) {
                                val mpvFps = MpvNative.getPropertyDouble(handle, "container-fps")
                                if (SurfaceFrameRateHelper.isValidFps(mpvFps)) {
                                    _state.update { it.copy(containerFps = mpvFps) }
                                }
                            }
                        }
                    }
                    executeCommand { restoreVideoAfterLoad() }
                    updateTracks(allowPendingSelection = true)
                    updateChapters()
                    // After the remembered-track selection (queued just above): a pending external subtitle
                    // added with "select" then wins over a stale remembered sid, and one added without
                    // selection leaves that choice alone.
                    executeCommand {
                        assertCommandThread()
                        val pending = pendingSubtitle.getAndSet(null)
                        if (pending != null) {
                            if (handle != 0L) {
                                val cmd = SubtitleCommands.buildSubAddArgs(pending.fdPath, pending.title, pending.select)
                                val res = MpvNative.command(handle, cmd)
                                Log.i("VP", "Applied pending subtitle on FILE_LOADED: path=${pending.fdPath}, title=${pending.title}, select=${pending.select}, res=$res")
                            } else {
                                closeFdPath(pending.fdPath)
                            }
                        }
                    }
                    subRestore?.takeIf { it.serial == loadSerial.get() }?.let {
                        subRestore = null
                        restoreExternalSubtitles(it)
                    }
                    checkVulkanVoInitialization()
                    checkGlesInitialization()
                }

                MpvEvent.TRACKS_CHANGED -> {
                    Log.i("VP", "mpv event tracks-changed")
                    updateTracks()
                }
                MpvEvent.TRACK_SWITCHED -> {
                    Log.i("VP", "mpv event track-switched")
                    updateTracks()
                }
                else -> {
                    Log.d("VP", "onEvent: $id")
                }
            }
        }
    }

    private inner class GatedCallback(private val token: Int) : MpvNative.EventCallback {
        override fun onPropertyChange(name: String, value: Any?) {
            if (!released && token == handleToken) eventCallback.onPropertyChange(name, value)
        }

        override fun onEvent(id: Int) {
            if (!released && token == handleToken) eventCallback.onEvent(id)
        }
    }

    @Volatile private var ignoreRestartSerial = -1

    private fun armStallWatchdog() {
        val serial = loadSerial.get()
        val armedAt = SystemClock.elapsedRealtime()
        scheduleStallCheck(serial, armedAt, StallPolicy.FIRST_CHECK_MS)
    }

    private fun scheduleStallCheck(serial: Int, armedAt: Long, delayMs: Long) {
        try {
            watchdog.schedule({ stallCheck(serial, armedAt) }, delayMs, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            // released
        }
    }

    /** Runs on the watchdog thread; never on main and never on the command thread. */
    private fun stallCheck(serial: Int, armedAt: Long) {
        val facts = StallPolicy.Facts(
            released = released,
            sameLoad = serial == loadSerial.get(),
            playbackRestartSeen = restartSeenSerial == serial,
            surfaceAttached = attachedSurface != null,
            alreadyRecovered = StallPolicy.softwareAfterStall(softwareRecoveryIdentity, lastLoad?.identity),
            elapsedSinceFileLoadedMs = SystemClock.elapsedRealtime() - armedAt,
            vid = if (savedVid != null || attachedSurface == null) "no" else null
        )
        if (StallPolicy.onTimer(facts) != StallPolicy.Action.PROBE) return
        // Liveness probe: a stuck core never answers a synchronous property read, and the command
        // thread is normally already blocked in one (updateTracks), so this task does not even start.
        val probed = commandExecutor
        val answered = try {
            val probe = probed.submit {
                if (handle != 0L) MpvNative.getPropertyString(handle, "hwdec-current")
            }
            probe.get(StallPolicy.PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            true
        } catch (_: TimeoutException) {
            false
        } catch (_: Exception) {
            return
        }
        if (released || serial != loadSerial.get() || restartSeenSerial == serial) return
        val busyMs = probed.busyForMs()
        if (!StallPolicy.shouldRecover(answered, busyMs)) {
            if (!answered) Log.i("VP", "B-08 probe: queued behind a task busy for only $busyMs ms (e.g. a Vulkan fallback reconfigure); looking again")
            scheduleStallCheck(serial, armedAt, StallPolicy.RECHECK_MS)
            return
        }
        val request = lastLoad ?: return
        Log.e("VP", "B-08 watchdog: no playback-restart ${facts.elapsedSinceFileLoadedMs} ms after file-loaded and the mpv core does not answer (hwdec-current=${_state.value.hwdecCurrent}, command thread busy $busyMs ms); abandoning the handle and reloading ${request.path} with software decoding at ${request.startPositionMs} ms")
        abandonAndReloadInSoftware(request, probed)
    }

    private fun abandonAndReloadInSoftware(request: LoadRequest, stuck: CommandExecutor) {
        abandonStuckHandle(stuck, "B-08 recovery") {
            softwareRecoveryIdentity = request.identity
            Log.w("VP", "B-08 recovery: ${request.identity} is decoded in software from now on")
            // An fdclose:// file gets a fresh descriptor: the stuck handle keeps the old one (and a
            // simulated stall closes it when its handle is destroyed).
            reloadOnNewHandle(request, loadSerial.incrementAndGet(), paused = false, why = "B-08 recovery", reuseOpenFd = true)
        }
    }

    /**
     * Leaves the handle whose command thread [stuck] is blocked inside mpv and builds a new handle
     * on a new command thread, then runs [reload] there. Returns false when [stuck] is no longer the
     * current command thread (the other path already abandoned it).
     */
    private fun abandonStuckHandle(stuck: CommandExecutor, why: String, reload: () -> Unit): Boolean {
        synchronized(this) {
            if (released || commandExecutor !== stuck) return false
            val oldScope = scope
            // Its command thread is blocked inside mpv and destroying the handle here would block as well.
            // Some cores come back later and would play on under the new one, so that thread destroys the
            // handle when it returns; a core that never returns is leaked until the process ends.
            handleToken++
            val leaked = handle
            if (leaked != 0L && leaked != handleBeingDestroyed) stuck.onTerminated = { destroyAbandoned(leaked) }
            // Nothing may use the stuck handle from here on (a task queued on the new thread, release()).
            handle = 0L
            val executor = newCommandExecutor()
            // Queued before the executor is published: a task another thread queues meanwhile
            // (detachSurface, a position read, a load) must not run before the new handle exists.
            executor.execute {
                if (released) return@execute
                attachedSurface = null
                requestedConfig?.let { playbackConfig = it }
                // Like reconfigure: a hold ends with the handle, an audio-focus duck carries over.
                speedOverride = null
                if (!initHandle()) return@execute
                if (isDucked && handle != 0L) {
                    MpvNative.setPropertyDouble(handle, "volume", (preDuckVolume ?: boostVolume) * 0.3)
                }
                Log.w("VP", "$why: new mpv handle (${if (handle != 0L) "ok" else "failed"}) with ${playbackConfig.mode}/${playbackConfig.renderer}; asking the UI for a fresh surface")
                // The old Surface still belongs to the abandoned handle's video output.
                _surfaceEpoch.update { it + 1 }
                reload()
            }
            val dispatcher = executor.asCoroutineDispatcher()
            commandExecutor = executor
            commandDispatcher = dispatcher
            scope = CoroutineScope(dispatcher + SupervisorJob())
            oldScope.coroutineContext[Job]?.cancel()
            // Drops everything queued behind the stuck task; the caller's latest wishes are in
            // requestedConfig / requestedTrackSelection and the load requests.
            stuck.shutdownNowClosingFds(::closeFdPath)
            statsJob = null
        }
        return true
    }

    private fun destroyAbandoned(stuck: Long) {
        MpvNative.setEventCallback(stuck, null)
        MpvNative.destroy(stuck)
        Log.w("VP", "B-08: the abandoned mpv handle came back and was destroyed")
    }

    private fun schedulePendingLoadCheck(serial: Int, queuedAt: Long, delayMs: Long) {
        try {
            watchdog.schedule({ pendingLoadCheck(serial, queuedAt) }, delayMs, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            // released
        }
    }

    /** Watchdog thread: a load still queued behind a stuck command thread abandons that handle. */
    private fun pendingLoadCheck(serial: Int, queuedAt: Long) {
        val stuck = commandExecutor
        val busyMs = stuck.busyForMs()
        val action = StallPolicy.onPendingLoad(StallPolicy.PendingLoad(
            released = released,
            sameLoad = serial == loadSerial.get(),
            issued = loadIssuedSerial >= serial,
            alreadyAbandoned = abandonedForSerial == serial,
            commandBusyMs = busyMs,
            waitedMs = SystemClock.elapsedRealtime() - queuedAt
        ))
        when (action) {
            StallPolicy.PendingLoadAction.NONE -> return
            StallPolicy.PendingLoadAction.RECHECK -> {
                schedulePendingLoadCheck(serial, queuedAt, StallPolicy.LOAD_RECHECK_MS)
                return
            }
            StallPolicy.PendingLoadAction.ABANDON -> Unit
        }
        val request = lastLoad ?: return
        abandonedForSerial = serial
        Log.e("VP", "B-08 watchdog: new open of ${request.path} is queued behind a command thread blocked for $busyMs ms; abandoning the stuck handle and opening it on a new one")
        abandonStuckHandle(stuck, "B-08 new open") {
            // The newest open wins (a later one may have been dropped with the old queue). Its
            // fdclose:// descriptor was never given to mpv, so it is loaded as it is.
            val latestSerial = loadSerial.get()
            val latest = lastLoad ?: request
            pendingTrackSelection = requestedTrackSelection
            lastLoad = latest
            loadRequest(latest, paused = false)
            markIssued(latestSerial)
        }
    }

    private fun markIssued(serial: Int) = synchronized(this) {
        if (serial > loadIssuedSerial) loadIssuedSerial = serial
    }

    /**
     * True on the thread of an abandoned command executor: a task that was only slow (a reconfigure
     * past [StallPolicy.STUCK_COMMAND_MS]) returns there after the new handle took over and must not
     * touch the handle or the shared state any more.
     */
    private fun isStaleCommandThread(): Boolean = CommandExecutor.ofCurrentThread() !== commandExecutor

    /** Debug only: behave like B-08 for the current load (command thread blocked, no playback-restart). */
    private fun simulateStall() {
        val serial = loadSerial.get()
        ignoreRestartSerial = serial
        Log.w("VP", "B-08 debug: simulating a stalled open")
        executeCommand {
            if (handle != 0L) MpvNative.setPropertyBoolean(handle, "pause", true)
            try {
                Thread.sleep(Long.MAX_VALUE)
            } catch (_: InterruptedException) {
                // Abandoned by the watchdog: like a core that comes back, the handle is destroyed next.
            }
        }
    }

    internal fun computeFallback(hwdec: String, codec: String?, durationMs: Long): Boolean {
        return Companion.computeFallback(
            hwdec = hwdec,
            codec = codec,
            durationMs = durationMs,
            hasFilePath = currentFilePath.isNotEmpty(),
            playbackRestartMs = lastPlaybackRestartMs,
            nowMs = System.currentTimeMillis(),
            alreadyFallback = _state.value.fallback,
            // Configured hwdec=no (format row, decoder=software, debug setHwdec, and also the software step
            // after a GLES failure, which announces itself with an on-screen message instead) shows no badge;
            // a B-08 stall recovery (hwdecForcedSoftware) is a real fallback and keeps the badge.
            softwareByDesign = playbackConfig.hwdecOverride == "no" || (handleHwdec == "no" && !hwdecForcedSoftware),
            hwdecNoSinceMs = hwdecNoSinceMs,
            seekPending = seekPending
        )
    }

    private fun scheduleFallbackCheck() {
        val current = _state.value
        val codec = current.videoCodec
        if (codec == null || !PlaybackConfig.allowedHwdecCodecs().any { codec.lowercase().contains(it) }) {
            return
        }
        fallbackCheckJob?.cancel()
        fallbackCheckJob = scope.launch {
            delay(FALLBACK_GRACE_PERIOD_MS + 50L)
            executeCommand {
                assertCommandThread()
                val st = _state.value
                val fallback = computeFallback(
                    hwdec = st.hwdecCurrent,
                    codec = st.videoCodec,
                    durationMs = st.durationMs
                )
                if (st.fallback != fallback) {
                    _state.update { it.copy(fallback = fallback) }
                }
            }
        }
    }

    @Volatile private var statsJob: Job? = null

    fun setStatsEnabled(enabled: Boolean) {
        executeCommand {
            assertCommandThread()
            if (enabled) {
                if (statsJob == null || statsJob?.isActive == false) {
                    statsJob = scope.launch {
                        while (isActive) {
                            logStats()
                            delay(500)
                        }
                    }
                }
            } else {
                statsJob?.cancel()
                statsJob = null
            }
        }
    }

    fun logStats() {
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                val vo = MpvNative.getPropertyString(handle, "current-vo") ?: ""
                val hwdec = MpvNative.getPropertyString(handle, "hwdec-current") ?: ""
                val drops = MpvNative.getPropertyLong(handle, "frame-drop-count") ?: 0L
                val decDrops = MpvNative.getPropertyLong(handle, "decoder-frame-drop-count") ?: 0L
                val fps = MpvNative.getPropertyDouble(handle, "estimated-vf-fps") ?: 0.0
                val gpuApi = MpvNative.getPropertyString(handle, "gpu-api")
                    ?: (playbackConfig.getOptionTable()["gpu-api"] ?: if (playbackConfig.mode == PlaybackMode.QUALITY) "opengl" else "none")
                val gpuContext = MpvNative.getPropertyString(handle, "gpu-context")
                    ?: (playbackConfig.getOptionTable()["gpu-context"] ?: "none")
                val modeStr = "${playbackConfig.mode} (${if (playbackConfig.mode == PlaybackMode.EFFICIENT) playbackConfig.efficientPath else playbackConfig.renderer})"
                val rendererInUse = playbackConfig.renderer.name
                // P12-09: what is decoded and how it is shown, for the overlay.
                val pixfmt = MpvNative.getPropertyString(handle, "video-params/hw-pixelformat")
                    ?: MpvNative.getPropertyString(handle, "video-params/pixelformat")
                val sw = MpvNative.getPropertyString(handle, "video-params/pixelformat")
                val primaries = MpvNative.getPropertyString(handle, "video-params/primaries")
                val gamma = MpvNative.getPropertyString(handle, "video-params/gamma")
                val avsync = MpvNative.getPropertyDouble(handle, "avsync")
                val cache = MpvNative.getPropertyDouble(handle, "demuxer-cache-duration")
                val shaderFiles = if (shaderCompare) 0 else currentShaderPreset.getShaderFiles(playbackConfig.mode, playbackConfig.renderer).size
                _stats.value = PlayerStats(
                    vo = vo,
                    hwdecCurrent = hwdec,
                    mode = modeStr,
                    gpuApi = gpuApi,
                    gpuContext = gpuContext,
                    rendererInUse = rendererInUse,
                    lastVulkanError = lastVulkanErrorText,
                    videoW = _state.value.videoWidth,
                    videoH = _state.value.videoHeight,
                    fps = fps,
                    frameDropCount = drops,
                    decoderFrameDropCount = decDrops,
                    formatProfileRow = currentResolvedConfig?.chosenRowDescription ?: _state.value.formatProfileRow,
                    formatProfileReason = currentResolvedConfig?.reason ?: _state.value.formatProfileReason,
                    detectedFormat = currentFormat,
                    containerFps = _state.value.containerFps,
                    thermalStatus = _thermalStatus.value,
                    adpfStatus = adpfStatus,
                    hdrStatus = _hdrDecision.value.overlayText,
                    videoCodec = _state.value.videoCodec,
                    pixelFormat = listOfNotNull(pixfmt, sw?.takeIf { it != pixfmt }).joinToString(" / ").ifEmpty { null },
                    colors = listOfNotNull(primaries, gamma).joinToString(" / ").ifEmpty { null },
                    shaders = StatsText.shaders(currentShaderPreset, shaderFiles, shaderCompare),
                    avsyncSec = avsync,
                    cacheSec = cache
                )

                Log.i("VP-Perf", "Stats: vo=$vo hwdec=$hwdec mode=$modeStr gpuApi=$gpuApi gpuContext=$gpuContext drops=$drops decDrops=$decDrops fps=$fps")
            }
        }
    }

    init {
        scope.launch {
            awaitInitialConfig()
            try {
                initHandle()
            } finally {
                initialisedSignal.complete(Unit)
            }
            PerfLog.mark("engine-initialised")
        }
        checkScope.launch {
            firstFrameReady.first { it }
            emitCheckLog(force = true)
            // On every change, and every two seconds while playing; a paused player wakes nothing up.
            combine(_state, _isInPip) { state, _ -> state }.collectLatest { state ->
                emitCheckLog()
                while (!state.paused && !state.eof) {
                    delay(CHECK_LOG_PERIOD_MS)
                    emitCheckLog()
                }
            }
        }
    }

    fun assertCommandThread() {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "mpv call must never run on main thread!"
        }
        check(Thread.currentThread().name.startsWith("VP-Command")) {
            "mpv call must run on VP-Command thread, but was ${Thread.currentThread().name}"
        }
    }

    /** Returns false when this command thread was abandoned meanwhile (nothing was changed then). */
    private fun initHandle(): Boolean {
        assertCommandThread()
        val created = MpvNative.create(BuildConfig.DEBUG)
        val published = synchronized(this) {
            if (released || isStaleCommandThread()) {
                false
            } else {
                handle = created
                true
            }
        }
        if (!published) {
            Log.w("VP", "initHandle: command thread abandoned or engine released meanwhile; dropping the new handle")
            if (created != 0L) MpvNative.destroy(created)
            return false
        }
        handleCreatedAtMs = System.currentTimeMillis()
        hwdecForcedSoftware = false
        hdrHintApplied = false
        if (handle == 0L) {
            Log.e("VP", "Failed to create mpv handle")
            return true
        }

        MpvNative.setEventCallback(handle, GatedCallback(handleToken))
        timePosObserved = true
        MpvNative.setVo(handle, playbackConfig.vo)

        // Options from PlaybackConfig option table
        val optionTable = playbackConfig.getOptionTable()
        for ((key, value) in optionTable) {
            MpvNative.setOptionString(handle, key, value)
        }
        handleHwdec = optionTable["hwdec"]
        handleHwdecCodecs = optionTable["hwdec-codecs"]
        movedToZeroCopy = false
        copiedForDeinterlace = false
        if (playbackConfig.debugMpvOptions.isNotEmpty()) {
            Log.i("VP", "Debug mpv_opts applied at init: ${playbackConfig.debugMpvOptions}")
        }

        val res = MpvNative.initialize(handle)
        Log.i("VP", "MpvNative.initialize returned $res (vo=${playbackConfig.vo}, path=${playbackConfig.efficientPath}, renderer=${playbackConfig.renderer})")

        val choicesRaw = MpvNative.getPropertyString(handle, "option-info/gpu-api/choices")
        val parsedChoices = RendererResolver.parseGpuApiChoices(choicesRaw)
        if (parsedChoices.isNotEmpty()) {
            availableGpuApis = parsedChoices
            cachedGpuApis = parsedChoices
        }
        val profile = playbackConfig.formatProfile
        if (profile != null) {
            currentFormat = profile.format
            currentResolvedConfig = profile
        }
        _state.update {
            it.copy(
                rendererInUse = playbackConfig.renderer.name,
                lastVulkanError = lastVulkanErrorText,
                formatProfileRow = currentResolvedConfig?.chosenRowDescription ?: it.formatProfileRow,
                formatProfileReason = currentResolvedConfig?.reason ?: it.formatProfileReason,
                detectedFormat = currentFormat
            )
        }

        MpvNative.observeProperty(handle, REPLY_PAUSE, "pause", MpvFormat.FLAG)
        MpvNative.observeProperty(handle, REPLY_DURATION, "duration", MpvFormat.DOUBLE)
        MpvNative.observeProperty(handle, REPLY_TIME_POS, "time-pos", MpvFormat.DOUBLE)
        MpvNative.observeProperty(handle, REPLY_HWDEC, "hwdec-current", MpvFormat.STRING)
        MpvNative.observeProperty(handle, REPLY_EOF, "eof-reached", MpvFormat.FLAG)
        MpvNative.observeProperty(handle, REPLY_BUFFERING, "paused-for-cache", MpvFormat.FLAG)
        MpvNative.observeProperty(handle, REPLY_SPEED, "speed", MpvFormat.DOUBLE)
        MpvNative.observeProperty(handle, REPLY_DWIDTH, "dwidth", MpvFormat.INT64)
        MpvNative.observeProperty(handle, REPLY_DHEIGHT, "dheight", MpvFormat.INT64)
        // video-out-params, like dwidth/dheight: the rotation the VO still applies (0 when a filter already did).
        MpvNative.observeProperty(handle, REPLY_ROTATE, "video-out-params/rotate", MpvFormat.INT64)
        MpvNative.observeProperty(handle, REPLY_VIDEO_CODEC, "video-codec", MpvFormat.STRING)
        MpvNative.observeProperty(handle, REPLY_VIDEO_FORMAT, "video-format", MpvFormat.STRING)
        MpvNative.observeProperty(handle, REPLY_AID, "aid", MpvFormat.STRING)
        MpvNative.observeProperty(handle, REPLY_SID, "sid", MpvFormat.STRING)
        MpvNative.observeProperty(handle, REPLY_CONTAINER_FPS, "container-fps", MpvFormat.DOUBLE)
        MpvNative.observeProperty(handle, REPLY_HDR_GAMMA, "video-params/gamma", MpvFormat.STRING)
        MpvNative.observeProperty(handle, REPLY_CHAPTER, "chapter", MpvFormat.INT64)
        MpvNative.observeProperty(handle, REPLY_CHAPTER_COUNT, "chapter-list/count", MpvFormat.INT64)

        // Volume boost: mpv may go above 100 %; a new handle starts at the current boost.
        MpvNative.setPropertyLong(handle, "volume-max", VolumeBoost.MPV_VOLUME_MAX.toLong())
        MpvNative.setPropertyDouble(handle, "volume", boostVolume)
        if (nightMode || equalizer.isActive) MpvNative.setPropertyString(handle, "af", AudioFilters.chain(nightMode, equalizer))
        if (audioSessionId > 0) MpvNative.setPropertyString(handle, "audiotrack-session-id", audioSessionId.toString())
        if (!pictureAdjust.isDefault) pictureAdjust.mpvProperties().forEach { (k, v) -> MpvNative.setPropertyString(handle, k, v) }
        if (deband) MpvNative.setPropertyString(handle, "deband", "yes")

        MpvNative.setPropertyString(handle, "keepaspect", "yes")

        MpvNative.setPropertyString(handle, "video-aspect-override", "no")
        MpvNative.setPropertyDouble(handle, "panscan", 0.0)
        applyShaderPresetInternal()
        return true
    }

    fun setControlsVisible(visible: Boolean) {
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                if (visible && !timePosObserved) {
                    MpvNative.observeProperty(handle, REPLY_TIME_POS, "time-pos", MpvFormat.DOUBLE)
                    timePosObserved = true
                } else if (!visible && timePosObserved) {
                    MpvNative.unobserveProperty(handle, REPLY_TIME_POS)
                    timePosObserved = false
                }
            }
        }
    }

    fun attachSurface(surface: Surface) {
        executeCommand {
            assertCommandThread()
            attachedSurface = surface
            if (handle != 0L) {
                MpvNative.attachSurface(handle, surface)
                val restoreVid = savedVid ?: "auto"
                MpvNative.setPropertyString(handle, "vid", restoreVid)
                Log.i("VP", "Surface attached to mpv handle; restored vid=$restoreVid")
                PerfLog.mark("surface-attached")
                _threadChangeSerial.update { it + 1 }
                savedVid = null
                checkVulkanVoInitialization()
                checkGlesInitialization()
            }
        }
    }

    /**
     * A surface attached between `loadfile` and the file's start sets `vid` too early: the file-local
     * `vid=no` of that load still wins, and the file would play without a picture (B-08 recovery).
     */
    private fun restoreVideoAfterLoad() {
        assertCommandThread()
        if (handle == 0L || !loadedWithoutVideo || attachedSurface == null) return
        loadedWithoutVideo = false
        if (MpvNative.getPropertyString(handle, "vid") != "no") return
        MpvNative.setPropertyString(handle, "vid", "auto")
        Log.i("VP", "Surface came before the file started; video switched on")
        _threadChangeSerial.update { it + 1 }
    }

    /**
     * @param surface the Surface being destroyed. When given and it is not the attached one (a
     * surface replaced after a stall recovery), nothing is detached.
     */
    fun detachSurface(surface: Surface? = null) {
        if (released) return
        try {
            val future = commandExecutor.submit {
                assertCommandThread()
                if (surface != null && attachedSurface !== surface) {
                    Log.i("VP", "detachSurface ignored: not the attached surface")
                    return@submit
                }
                attachedSurface = null
                if (handle != 0L) {
                    val currentVid = MpvNative.getPropertyString(handle, "vid")
                    if (!currentVid.isNullOrEmpty() && currentVid != "no") {
                        savedVid = currentVid
                    }
                    MpvNative.detachSurface(handle)
                    MpvNative.setPropertyString(handle, "vid", "no")
                    Log.i("VP", "Surface detached from mpv handle; vid set to no (savedVid=$savedVid)")
                    _threadChangeSerial.update { it + 1 }
                }
            }
            // Called from surfaceDestroyed on the main thread. Bounded: if the command thread is
            // stuck behind a blocked mpv core, an unbounded wait is an ANR. On timeout the task
            // stays queued, so the surface reference is dropped only when the detach really runs.
            future.get(DETACH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            Log.e("VP", "detachSurface timed out after $DETACH_TIMEOUT_MS ms (command thread busy); detach stays queued")
        } catch (e: Exception) {
            Log.e("VP", "detachSurface failed: ${e.message}", e)
        }
    }

    fun setSurfaceSize(width: Int, height: Int) {
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.setSurfaceSize(handle, width, height)
                Log.i("VP", "Surface size updated to ${width}x$height")
            }
        }
    }

    fun load(
        path: String,
        startPositionMs: Long = 0L,
        audioTrackId: Int? = null,
        audioEnabled: Boolean = true,
        subTrackId: Int? = null,
        subEnabled: Boolean = true,
        speed: Double = 1.0,
        aspect: String? = null,
        subDelayMs: Int = 0,
        audioDelayMs: Int = 0,
        identity: String? = null,
        /** What the format detection learned about the video track; null when unknown. */
        clip: ClipInfo? = null,
        /** P13: network options for this file (cache, reconnect, sign-in headers). */
        netOptions: List<String> = emptyList(),
        /** The remembered choice for this file. */
        deinterlace: Boolean = false
    ) {
        val fileIdentity = identity ?: path
        val hadOverride = speedOverride != null
        speedOverride = null // P3-09: a new file never inherits a hold
        _position.value = 0L
        _state.update { it.copy(durationMs = 0L, tracks = emptyList(), selectedAudioTrackId = null, selectedSubTrackId = null, chapters = emptyList(), currentChapter = -1, subDelayMs = SyncDelay.clamp(subDelayMs), audioDelayMs = SyncDelay.clamp(audioDelayMs)) }
        val request = LoadRequest(path, startPositionMs, audioTrackId, audioEnabled, subTrackId, subEnabled, speed, aspect, subDelayMs, audioDelayMs, fileIdentity, clip, netOptions)
        lastLoad = request
        val serial = loadSerial.incrementAndGet()
        latestOpenSerial = serial
        // B-08: if the command thread is stuck in a stalled decoder, this load never runs; the
        // watchdog then abandons the stuck handle (next/previous during a stall).
        schedulePendingLoadCheck(serial, SystemClock.elapsedRealtime(), StallPolicy.LOAD_START_CHECK_MS)
        scope.launch {
            if (hadOverride && handle != 0L) MpvNative.setPropertyDouble(handle, "speed", 1.0)
            // A reconfigure queued before this open reloads the previous file when it runs and sets
            // lastLoad to it; the newest open takes it back so a stall recovery or a save uses this file.
            if (latestOpenSerial == serial && !isStaleCommandThread()) lastLoad = request
            rememberedDeinterlace = deinterlace
            loadInternal(
                path = path,
                startPositionMs = startPositionMs,
                audioTrackId = audioTrackId,
                audioEnabled = audioEnabled,
                subTrackId = subTrackId,
                subEnabled = subEnabled,
                speed = speed,
                aspect = aspect,
                subDelayMs = subDelayMs,
                audioDelayMs = audioDelayMs,
                paused = false,
                identity = fileIdentity,
                clip = clip,
                netOptions = netOptions
            )
            if (!isStaleCommandThread()) markIssued(serial)
        }
    }

    private fun loadInternal(
        path: String,
        startPositionMs: Long = 0L,
        audioTrackId: Int? = null,
        audioEnabled: Boolean = true,
        subTrackId: Int? = null,
        subEnabled: Boolean = true,
        speed: Double = 1.0,
        aspect: String? = null,
        subDelayMs: Int = 0,
        audioDelayMs: Int = 0,
        paused: Boolean = false,
        identity: String = path,
        clip: ClipInfo? = null,
        netOptions: List<String> = emptyList()
    ) {
        assertCommandThread()
        if (isStaleCommandThread()) {
            Log.w("VP", "loadInternal: command thread was abandoned; $path is not loaded here")
            return
        }
        loadInternalCount++
        currentFilePath = path
        if (identity != currentFileIdentity) {
            autoSkippedChapters.clear()
            if (shaderCompare) {
                // A new file starts with its shaders on (the compare is for the file it was turned on in).
                shaderCompare = false
                _shaderUi.value = ShaderUi(currentShaderPreset, false)
            }
            _state.update { it.copy(abLoopAMs = null, abLoopBMs = null, loopFile = false, deinterlace = rememberedDeinterlace) }
        }
        currentFileIdentity = identity
        externalSubSources.removeAll { it.fileIdentity != identity }
        // B-08: one place every load passes through (open, reconfigure, fallbacks, stall reload).
        val wasRecovering = softwareRecoveryIdentity
        softwareRecoveryIdentity = StallPolicy.recoveryAfterLoad(softwareRecoveryIdentity, identity)
        if (wasRecovering != null && softwareRecoveryIdentity == null) {
            Log.i("VP", "B-08 recovery over: $identity is another file, hardware decoding allowed again")
        }
        fileLoaded = false
        pendingSubtitle.getAndSet(null)?.let { closeFdPath(it.fdPath) }
        lastPlaybackRestartMs = 0L
        seekPending = false
        hwdecNoSinceMs = 0L
        fallbackCheckJob?.cancel()
        fallbackCheckJob = null
        _zoomState.value = 0.0
        currentPanX = 0.0
        currentPanY = 0.0
        val clipFps = clip?.fps?.takeIf { SurfaceFrameRateHelper.isValidFps(it) }
        _state.update {
            it.copy(
                videoCodec = null,
                fallback = false,
                aspect = aspect,
                rendererInUse = if (playbackConfig.mode == PlaybackMode.QUALITY) playbackConfig.renderer.name else "GLES",
                lastVulkanError = lastVulkanErrorText,
                containerFps = clipFps
            )
        }

        if (handle != 0L) {
            val options = mutableListOf<String>()
            // P5-03: no surface (background audio) means no video decoding; vid is restored on attach.
            if (attachedSurface == null) {
                savedVid = "auto"
                loadedWithoutVideo = true
                options.add("vid=no")
            } else {
                savedVid = null
                loadedWithoutVideo = false
            }
            if (startPositionMs > 0L) {
                val sec = String.format(Locale.US, "%.3f", startPositionMs / 1000.0)
                options.add("start=$sec")
            }
            if (!audioEnabled) {
                options.add("aid=no")
            } else if (audioTrackId != null) {
                options.add("aid=$audioTrackId")
            }

            if (!subEnabled) {
                options.add("sid=no")
            } else if (subTrackId != null) {
                options.add("sid=$subTrackId")
            }

            // Always written: setSpeed() changes mpv's global speed, so a file without its own
            // speed (1.0) would otherwise inherit the previous file's.
            options.add("speed=" + String.format(Locale.US, "%.2f", speed))

            // A-B repeat and loop are global mpv options: written on every load so a new file starts
            // without them and a reload of the same file (reconfigure, fallback) keeps them.
            val st = _state.value
            val (loopA, loopB) = AbLoop.mpvValues(st.abLoopAMs, st.abLoopBMs)
            options.add("ab-loop-a=$loopA")
            options.add("ab-loop-b=$loopB")
            options.add("loop-file=" + if (st.loopFile) "inf" else "no")

            // P4-13: the delays are per file; a new file must not inherit the previous file's values,
            // so the defaults are written explicitly. The subtitle style is global.
            options.add("sub-delay=${SyncDelay.toSeconds(subDelayMs)}")
            options.add("audio-delay=${SyncDelay.toSeconds(audioDelayMs)}")
            subtitleStyle.mpvOptions().forEach { (k, v) -> options.add("$k=$v") }
            // Chosen again by language once the new file's tracks are known (applySecondSubtitle).
            options.add("secondary-sid=no")
            secondSubtitleChosen = false

            if (paused) {
                options.add("pause=yes")
                pendingPauseOnLoad = true
            } else {
                pendingPauseOnLoad = false
                // pause is global in mpv and survives loadfile: a session paused by the user (or by
                // keep-open at the end) would open the next file paused while FILE_LOADED reports playing.
                MpvNative.setPropertyBoolean(handle, "pause", false)
            }

            val normAspect = aspect ?: "fit"
            when (normAspect.lowercase()) {
                "16:9" -> {
                    MpvNative.setPropertyString(handle, "keepaspect", "yes")
                    MpvNative.setPropertyString(handle, "video-aspect-override", "16:9")
                    MpvNative.setPropertyDouble(handle, "panscan", 0.0)
                    options.add("keepaspect=yes")
                    options.add("video-aspect-override=16:9")
                    options.add("panscan=0.0")
                }
                "4:3" -> {
                    MpvNative.setPropertyString(handle, "keepaspect", "yes")
                    MpvNative.setPropertyString(handle, "video-aspect-override", "4:3")
                    MpvNative.setPropertyDouble(handle, "panscan", 0.0)
                    options.add("keepaspect=yes")
                    options.add("video-aspect-override=4:3")
                    options.add("panscan=0.0")
                }
                "crop" -> {
                    MpvNative.setPropertyString(handle, "keepaspect", "yes")
                    MpvNative.setPropertyString(handle, "video-aspect-override", "no")
                    MpvNative.setPropertyDouble(handle, "panscan", 1.0)
                    options.add("keepaspect=yes")
                    options.add("video-aspect-override=no")
                    options.add("panscan=1.0")
                }
                "stretch" -> {
                    MpvNative.setPropertyString(handle, "keepaspect", "no")
                    MpvNative.setPropertyString(handle, "video-aspect-override", "no")
                    MpvNative.setPropertyDouble(handle, "panscan", 0.0)
                    options.add("keepaspect=no")
                    options.add("video-aspect-override=no")
                    options.add("panscan=0.0")
                }
                else -> {
                    MpvNative.setPropertyString(handle, "keepaspect", "yes")
                    MpvNative.setPropertyString(handle, "video-aspect-override", "no")
                    MpvNative.setPropertyDouble(handle, "panscan", 0.0)
                    options.add("keepaspect=yes")
                    options.add("video-aspect-override=no")
                    options.add("panscan=0.0")
                }
            }

            applyShaderPresetInternal()

            if (movedToZeroCopy || copiedForDeinterlace) {
                movedToZeroCopy = false
                copiedForDeinterlace = false
                playbackConfig.getOptionTable()["hwdec"]?.let {
                    MpvNative.setPropertyString(handle, "hwdec", it)
                    handleHwdec = it
                }
            }
            val software = StallPolicy.softwareAfterStall(softwareRecoveryIdentity, identity)
            if (software && !hwdecForcedSoftware) {
                MpvNative.setPropertyString(handle, "hwdec", "no")
                hwdecForcedSoftware = true
                handleHwdec = "no"
                Log.w("VP", "B-08: $identity stalled with hardware decoding earlier; loading it with hwdec=no")
            } else if (!software && hwdecForcedSoftware) {
                playbackConfig.getOptionTable()["hwdec"]?.let {
                    MpvNative.setPropertyString(handle, "hwdec", it)
                    handleHwdec = it
                }
                hwdecForcedSoftware = false
            }
            applyDeinterlace()
            if (currentResolvedConfig?.let { it.profile.light && it.decodeMode == DecodeMode.SOFTWARE } == true) {
                options.add("vd-lavc-skiploopfilter=nonref")
            }

            // P6-08 fix: MediaCodec clock hint, per file (after the B-08 decision: never for software), only
            // when mpv will open a MediaCodec decoder with the handle's hwdec / hwdec-codecs / gpu-api: every
            // other decoder rejects the AVOption ("AVOption 'operating_rate' not found").
            val hwdecForFile = if (hwdecForcedSoftware) "no" else handleHwdec
            val handleOptions = playbackConfig.getOptionTable()
            // A handle built before this phone's decoders were known (first start) still has the default list.
            handleOptions["hwdec-codecs"]?.takeIf { it != handleHwdecCodecs }?.let {
                MpvNative.setPropertyString(handle, "hwdec-codecs", it)
                handleHwdecCodecs = it
            }
            val clipFormat = clip?.format
            val ratePolicy = when {
                clipFormat == null -> OperatingRatePolicy.OFF
                else -> (currentResolvedConfig?.profile?.takeIf { it.format == clipFormat } ?: FormatProfileTable.getProfile(clipFormat)).operatingRate
            }
            val rate = OperatingRate.hint(ratePolicy, hwdecForFile, clip, handleOptions["hwdec-codecs"], handleOptions["gpu-api"])
            val rateOption = OperatingRate.loadOption(rate, playbackConfig.debugMpvOptions)
            if (rateOption != null) {
                options.add(rateOption)
            } else if (rate != null) {
                Log.i("VP", "Operating-rate hint $rate not set: debug mpv_opts set vd-lavc-o")
            }
            if (clip != null) {
                Log.i("VP", "Operating rate for ${clip.format.formatKey} fps=${clip.fps} ${clip.width}x${clip.height} tenBit=${clip.tenBit} hwdec=$hwdecForFile hwdec-codecs=${handleOptions["hwdec-codecs"]} gpu-api=${handleOptions["gpu-api"]} policy=${ratePolicy.token} -> ${rate ?: "none"}")
            }

            // P10-09: HDR output for this file (the previous file's mpv gamma no longer applies).
            hdrClipTransfer = clip?.hdrTransfer
            hdrMpvGamma = null
            evaluateHdr()

            // P13: network files (cache, reconnect, sign-in and IPTV headers); per-file, so the next file starts clean.
            options.addAll(netOptions)

            val cmd = if (options.isNotEmpty()) {
                val optStr = options.joinToString(",")
                // Sign-in headers stay out of the log (P13).
                val shown = options.joinToString(",") { if (it.startsWith("http-header-fields=")) "http-header-fields=<hidden>" else it }
                Log.i("VP", "Loading ${NetOptions.redact(path)} with options: $shown")
                arrayOf("loadfile", path, "replace", "-1", optStr)
            } else {
                Log.i("VP", "Loading $path from start without options")
                arrayOf("loadfile", path, "replace")
            }
            PerfLog.mark("loadfile-issued")
            val res = MpvNative.command(handle, cmd)
            Log.i("VP", "loadfile res=$res for $path")
            if (paused) {
                MpvNative.setPropertyBoolean(handle, "pause", true)
            }
        }
    }

    /**
     * Loads issued on the command thread. A reload waiting for a fresh descriptor is dropped when this
     * changed: its serial is taken when its task runs, so an open queued before it has a lower serial
     * and the serial check alone would load the old file over the newer one.
     */
    @Volatile private var loadInternalCount = 0

    private fun loadRequest(request: LoadRequest, paused: Boolean) {
        loadInternal(
            path = request.path,
            startPositionMs = request.startPositionMs,
            audioTrackId = request.audioTrackId,
            audioEnabled = request.audioEnabled,
            subTrackId = request.subTrackId,
            subEnabled = request.subEnabled,
            speed = request.speed,
            aspect = request.aspect,
            subDelayMs = request.subDelayMs,
            audioDelayMs = request.audioDelayMs,
            paused = paused,
            identity = request.identity,
            clip = request.clip,
            netOptions = request.netOptions
        )
    }

    /**
     * Loads [request] again on the current handle as load number [serial] (already counted in
     * [loadSerial]). An fdclose:// path gets a fresh descriptor from [pathReopener] on the IO
     * dispatcher first; the descriptor is closed again on every path that does not reach loadfile
     * (a newer load came in, the engine was released, the handle could not be created).
     * Runs on the command thread.
     */
    private fun reloadOnNewHandle(
        request: LoadRequest,
        serial: Int,
        paused: Boolean,
        why: String,
        /** B-08: the old handle is leaked, not destroyed, so its descriptor is still open and usable. */
        reuseOpenFd: Boolean = false
    ) {
        assertCommandThread()
        // Tracks of the old handle are still in the state here (only load() clears them).
        val tracks = _state.value.tracks
        val selectedSubTitle = tracks.firstOrNull { it.type == "sub" && it.id == _state.value.selectedSubTrackId }?.title
        subRestore = SubRestore(serial, externalSubSources.filter { it.fileIdentity == request.identity }.associate { src ->
            src.uri to SubtitleCommands.selectOnRestore(
                src.title, src.select, tracks.any { it.type == "sub" && it.external && it.title == src.title }, selectedSubTitle
            )
        })
        val plan = ReloadPolicy.plan(request.path, request.identity, pathReopener != null)
        when {
            plan == ReloadPolicy.Plan.Same || (plan == ReloadPolicy.Plan.Impossible && reuseOpenFd) -> {
                lastLoad = request
                loadRequest(request, paused)
            }
            plan == ReloadPolicy.Plan.Impossible -> {
                Log.w("VP", "$why: ${request.path} cannot be reopened on the new handle; reopen the file to continue")
            }
            plan is ReloadPolicy.Plan.Reopen -> {
                val reopener = pathReopener ?: return
                Log.i("VP", "$why: resolving a fresh descriptor for ${plan.identity}")
                // Now, not when the descriptor arrives: until then lastKnownPositionMs() (a save) and the
                // watchdogs must see this load (its start position), not the previous one.
                lastLoad = request
                val loadsBefore = loadInternalCount
                ioScope.launch {
                    val fresh = try {
                        reopener(plan.identity)
                    } catch (t: Throwable) {
                        Log.w("VP", "$why: reopening ${plan.identity} failed: ${t.message}")
                        null
                    }
                    if (fresh == null) {
                        Log.w("VP", "$why: ${plan.identity} could not be reopened; reopen the file to continue")
                        return@launch
                    }
                    // Dropped unrun when this thread is abandoned meanwhile: the descriptor is closed then.
                    val task = FdOwningTask(fresh) {
                        if (released || serial != loadSerial.get() || loadInternalCount != loadsBefore || handle == 0L) {
                            Log.i("VP", "$why: reopened descriptor not used (newer load or no handle); closing it")
                            closeFdPath(fresh)
                            return@FdOwningTask
                        }
                        val reopened = request.copy(path = fresh)
                        lastLoad = reopened
                        loadRequest(reopened, paused)
                    }
                    try {
                        if (released) closeFdPath(fresh) else commandExecutor.execute(task)
                    } catch (_: RejectedExecutionException) {
                        closeFdPath(fresh)
                    }
                }
            }
        }
    }

    fun setShaderDirectory(dir: String) {
        shaderDirectory = dir
    }

    /** P12-08: the preset in use and whether the shaders are bypassed to compare with the original. */
    private val _shaderUi = MutableStateFlow(ShaderUi())
    val shaderUi: StateFlow<ShaderUi> = _shaderUi.asStateFlow()
    @Volatile private var shaderCompare = false

    /** Shows the picture without the shaders (true) or with them again; reset by a new file or preset. */
    fun setShaderCompare(original: Boolean) {
        shaderCompare = original
        _shaderUi.value = ShaderUi(currentShaderPreset, original)
        executeCommand {
            assertCommandThread()
            applyShaderPresetInternal()
            Log.i("VP", "Shader compare: original=$original")
        }
    }

    fun setShaderPreset(preset: ShaderPreset, dir: String? = null) {
        if (dir != null) {
            shaderDirectory = dir
        }
        currentShaderPreset = preset
        shaderCompare = false
        _shaderUi.value = ShaderUi(preset, false)
        executeCommand {
            assertCommandThread()
            applyShaderPresetInternal()
        }
    }

    // dwidth/dheight (video-out-params) are the frame size before the VO's rotation; a phone clip filmed upright
    // is usually stored landscape with rotate=90, which the VO applies. The state carries the size as shown,
    // so orientation and PiP follow it.
    @Volatile private var rawVideoWidth = 0
    @Volatile private var rawVideoHeight = 0
    @Volatile private var videoRotate = 0

    private fun publishVideoSize() {
        val (w, h) = VideoRotation.displaySize(rawVideoWidth, rawVideoHeight, videoRotate)
        _state.update { if (it.videoWidth == w && it.videoHeight == h) it else it.copy(videoWidth = w, videoHeight = h) }
        if (FormatProfileTable.isAboveCopyBackLimit(ClipInfo(VideoFormat.OTHER, width = w, height = h))) leaveCopyBackForLargeVideo()
    }

    /**
     * A network file's size is only known once it plays. Copy-back cannot carry 4K (FormatProfileTable rule 7),
     * so such a file moves to zero-copy then; local files got the right decoder before opening.
     */
    private fun leaveCopyBackForLargeVideo() {
        executeCommand {
            assertCommandThread()
            if (handle == 0L || currentFormat != VideoFormat.OTHER || playbackConfig.renderer != Renderer.GLES) return@executeCommand
            if (handleHwdec != DecodeMode.MEDIACODEC_COPY.hwdec || hwdecForcedSoftware) return@executeCommand
            Log.i("VP", "Large video of unknown format: copy-back -> zero-copy")
            MpvNative.setPropertyString(handle, "hwdec", DecodeMode.MEDIACODEC_ZERO_COPY.hwdec)
            handleHwdec = DecodeMode.MEDIACODEC_ZERO_COPY.hwdec
            movedToZeroCopy = true
        }
    }

    /** Last file/renderer/preset the "Anime4K needs Vulkan" notice was shown for. */
    private var shaderNoticeKey: String? = null

    private fun applyShaderPresetInternal() {
        assertCommandThread()
        if (handle == 0L) return
        // The renderer of the current handle: a Vulkan -> GLES fallback creates a new handle and applies
        // the preset again, so the GLES chain (without Clamp_Highlights, P8-02) is picked up there.
        val renderer = playbackConfig.renderer
        val glslShadersValue = if (shaderCompare) "" else currentShaderPreset.toGlslShadersProperty(playbackConfig.mode, shaderDirectory, renderer)
        // Anime4K, FSRCNNX and RAVU are Vulkan-only: say so once per file and renderer instead of silently showing nothing.
        if (currentShaderPreset.unavailableOn(playbackConfig.mode, renderer)) {
            val key = "$currentFileIdentity|$renderer|$currentShaderPreset"
            if (key != shaderNoticeKey) {
                shaderNoticeKey = key
                _onScreenMessage.tryEmit("${if (currentShaderPreset.isAnime4K) "Anime4K" else currentShaderPreset.displayName} needs the Vulkan renderer")
            }
        }
        MpvNative.setPropertyString(handle, "glsl-shaders", glslShadersValue)
        Log.i("VP", "Applied shader preset $currentShaderPreset (mode=${playbackConfig.mode}, renderer=$renderer): $glslShadersValue")
    }

    fun setHwdec(hwdec: String) {
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.setPropertyString(handle, "hwdec", hwdec)
                handleHwdec = hwdec
                Log.i("VP", "hwdec set to $hwdec")
            }
        }
    }

    /**
     * @param reloadCurrentFile false when the caller loads another file right after (openVideo): the
     * old file is then not reloaded on the new handle (a wasted loadfile whose pause state would
     * carry over to the next file).
     */
    fun reconfigure(newConfig: PlaybackConfig, reloadCurrentFile: Boolean = true) {
        requestedConfig = newConfig
        executeCommand {
            assertCommandThread()
            if (playbackConfig == newConfig) return@executeCommand
            Log.i("VP", "Reconfiguring engine: ${playbackConfig.mode}/${playbackConfig.renderer} -> ${newConfig.mode}/${newConfig.renderer}")
            val curPath = currentFilePath
            // Before file-loaded (e.g. a Vulkan failure at VO init) time-pos is unset and the position
            // flow still reads 0: keep the pending load's start position (resume point) instead.
            val pendingStart = lastLoad?.takeIf { !fileLoaded && it.path == curPath }?.startPositionMs
            val curPos = pendingStart ?: if (handle != 0L) {
                MpvNative.getPropertyDouble(handle, "time-pos")?.let { (it * 1000.0).toLong() } ?: _position.value
            } else {
                _position.value
            }
            val curIdentity = currentFileIdentity.ifEmpty { curPath }
            val wasPaused = _state.value.paused
            val curAid = _state.value.selectedAudioTrackId
            val curAudioEnabled = curAid != null || _state.value.tracks.none { it.type == "audio" }
            val curSid = _state.value.selectedSubTrackId
            val curSubEnabled = curSid != null
            val curSpeed = _state.value.speed
            val curAspect = _state.value.aspect
            val curSubDelay = _state.value.subDelayMs
            val curAudioDelay = _state.value.audioDelayMs
            val surface = attachedSurface

            // The time-pos read above blocks on a stuck core; if it returned only after an abandon,
            // handle is the new thread's and must not be destroyed from here.
            val old = synchronized(this) {
                if (isStaleCommandThread()) return@executeCommand
                handle.also { handleBeingDestroyed = it }
            }
            if (old != 0L) {
                MpvNative.detachSurface(old)
                MpvNative.destroy(old)
            }
            // A destroy (or create) that took longer than STUCK_COMMAND_MS may have been abandoned by the
            // B-08 watchdog: the new command thread owns handle and config from then on.
            synchronized(this) {
                if (handleBeingDestroyed == old) handleBeingDestroyed = 0L
                if (isStaleCommandThread()) {
                    Log.w("VP", "reconfigure: command thread was abandoned while destroying the old handle; leaving it to the new one")
                    return@executeCommand
                }
                handle = 0L
            }
            fileLoaded = false

            playbackConfig = newConfig
            // P3-09: the new mpv handle starts at speed 1.0; a hold in progress ends with the reconfigure
            // (curSpeed above is the file's own speed, never the hold override).
            speedOverride = null
            if (!initHandle()) return@executeCommand

            if (surface != null && handle != 0L) {
                MpvNative.attachSurface(handle, surface)
                savedVid = null
            }
            // P5-03: the new handle starts at full volume; keep an audio-focus duck in progress.
            if (isDucked && handle != 0L) {
                MpvNative.setPropertyDouble(handle, "volume", (preDuckVolume ?: boostVolume) * 0.3)
            }

            if (curPath.isNotEmpty() && reloadCurrentFile) {
                // A new load for the B-08 watchdog: the previous serial already saw its playback-restart.
                // fdclose://N: mpv closed N with the old handle; reopening it would read a dead or
                // reused fd, so a fresh one is resolved from the file's content:// identity.
                val serial = loadSerial.incrementAndGet()
                val curLoad = lastLoad?.takeIf { it.identity == curIdentity }
                val request = LoadRequest(curPath, curPos, curAid, curAudioEnabled, curSid, curSubEnabled, curSpeed, curAspect, curSubDelay, curAudioDelay, curIdentity, curLoad?.clip, curLoad?.netOptions ?: emptyList())
                reloadOnNewHandle(request, serial, wasPaused, "reconfigure")
            }
        }
    }

    private var vulkanCheckJob: Job? = null
    /** file-loaded seen for the current loadfile (reset by every loadfile). */
    @Volatile private var fileLoaded = false

    private fun checkVulkanVoInitialization() {
        if (playbackConfig.renderer != Renderer.VULKAN) {
            return
        }
        vulkanCheckJob?.cancel()
        vulkanCheckJob = scope.launch {
            // The failure belongs to this handle and this file: a reconfigure (another handle) or an
            // open of the next file (openVideo switches currentFormat before its load) during the
            // window must not be blamed, since the verdict is remembered per format or driver build.
            val checkedHandle = handle
            val checkedFormat = currentFormat
            if (BuildConfig.DEBUG && debugForceVulkanFailureOnce) {
                debugForceVulkanFailureOnce = false
                handleVulkanFailure("Debug forced Vulkan failure", forcedScope = VulkanFailureScope.FORMAT, format = checkedFormat)
                return@launch
            }
            val startTime = System.currentTimeMillis()
            var voConfigured = false
            while (isActive && System.currentTimeMillis() - startTime < 3200L) {
                delay(200L)
                if (handle == 0L || handle != checkedHandle) break
                val currentVo = MpvNative.getPropertyString(handle, "current-vo")
                val voParams = MpvNative.getPropertyString(handle, "video-out-params")
                if (!currentVo.isNullOrEmpty() && currentVo != "null" && currentVo != "none") {
                    voConfigured = true
                    break
                }
                if (!voParams.isNullOrEmpty() && voParams != "null") {
                    voConfigured = true
                    break
                }
            }
            val vid = if (!voConfigured && isActive && handle != 0L) MpvNative.getPropertyString(handle, "vid") else null
            if (isActive && handle != 0L && handle == checkedHandle && playbackConfig.renderer == Renderer.VULKAN &&
                isVulkanVoFailure(fileLoaded, attachedSurface != null, vid, hasVideoTrack(), voConfigured)
            ) {
                handleVulkanFailure("Vulkan VO failed to initialise (no current-vo/video-out-params within 3s)", format = checkedFormat)
            }
        }
    }

    /** A video track that is not cover art, whether it is selected or not. */
    private fun hasVideoTrack(): Boolean {
        assertCommandThread()
        val count = MpvNative.getPropertyLong(handle, "track-list/count") ?: 0L
        return (0 until count).any {
            MpvNative.getPropertyString(handle, "track-list/$it/type") == "video" &&
                MpvNative.getPropertyBoolean(handle, "track-list/$it/albumart") != true
        }
    }

    private var glesCheckJob: Job? = null

    private fun checkGlesInitialization() {
        if (playbackConfig.renderer != Renderer.GLES) {
            return
        }
        glesCheckJob?.cancel()
        glesCheckJob = scope.launch {
            if (BuildConfig.DEBUG && debugForceGlesFailureOnce) {
                debugForceGlesFailureOnce = false
                handleGlesFailure("Debug forced OpenGL ES failure")
                return@launch
            }
        }
    }

    fun handleVulkanFailure(reason: String, forcedScope: VulkanFailureScope? = null, format: VideoFormat? = currentFormat) {
        sessionVulkanFailed = true
        val mpvLines = dumpMpvLogSince(handleCreatedAtMs)
        val classified = VulkanFailureClassifier.classify(mpvLines, reason)
        val failure = if (forcedScope != null) classified.copy(scope = forcedScope) else classified
        val errorLines = mpvLines.filter(::isErrorLine).takeLast(10)
        Log.e("VP", "VULKAN-FAIL: $reason (scope=${failure.scope}${failure.evidence?.let { ", evidence: $it" } ?: ""})")
        for (err in errorLines) {
            Log.e("VP", "VULKAN-FAIL: $err")
        }
        val errSummary = if (errorLines.isNotEmpty()) errorLines.joinToString("\n") else reason
        lastVulkanErrorText = errSummary
        _state.update { it.copy(lastVulkanError = errSummary) }
        _onScreenMessage.tryEmit("Vulkan failed, using OpenGL ES")
        Log.w("VP", "Vulkan failed, falling back to OpenGL ES")
        try {
            onVulkanFailureListener?.invoke(format, failure)
        } catch (t: Throwable) {
            Log.w("VP", "Error notifying onVulkanFailureListener: ${t.message}")
        }
        reconfigure(glesFallbackConfig(playbackConfig))
    }

    /**
     * The OpenGL ES configuration after a Vulkan failure. A configuration picked from the format table is
     * resolved again without Vulkan, so a Vulkan row lands on its measured GLES values (e.g. H.264:
     * copy-back with vo=gpu, never gpu-next carried over); anything else (probes, overrides) only
     * switches the renderer.
     */
    private fun glesFallbackConfig(current: PlaybackConfig): PlaybackConfig {
        val fromTable = current.formatProfile?.takeIf { it.vo == current.voOverride && it.renderer == current.renderer }
            ?: return current.copy(renderer = Renderer.GLES)
        val resolved = FormatProfileTable.resolve(
            fromTable.format, current.mode, RendererSetting.AUTO, isVulkanAvailableForFormat = false, clip = lastLoad?.clip,
            software = fromTable.softwareChosen
        )
        setCurrentFormatProfile(resolved)
        return current.copy(
            renderer = Renderer.GLES,
            voOverride = resolved.vo,
            hwdecOverride = if (current.hwdecOverride == "no") "no" else resolved.decodeMode.hwdec,
            formatProfile = resolved
        )
    }

    fun handleGlesFailure(reason: String) {
        Log.e("VP", "GLES-FAIL: $reason")
        _onScreenMessage.tryEmit("OpenGL ES failed, using software decoding")
        Log.w("VP", "OpenGL ES failed, falling back to software decoding")
        reconfigure(playbackConfig.copy(hwdecOverride = "no"))
    }

    fun setCurrentFormatProfile(config: ResolvedConfiguration) {
        currentFormat = config.format
        currentResolvedConfig = config
        _state.update {
            it.copy(
                formatProfileRow = config.chosenRowDescription,
                formatProfileReason = config.reason,
                detectedFormat = config.format
            )
        }
        _stats.update {
            it.copy(
                formatProfileRow = config.chosenRowDescription,
                formatProfileReason = config.reason,
                detectedFormat = config.format
            )
        }
    }

    private fun isErrorLine(l: String): Boolean =
        l.contains("E/") || l.contains("W/") || l.contains("vulkan", ignoreCase = true) ||
            l.contains("Error", ignoreCase = true) || l.contains("Failed", ignoreCase = true)

    /**
     * mpv log lines (tag "mpv") of this process since [sinceWallMs]. Bounded to this process and to
     * the current handle, so a line of an earlier handle, file or process cannot decide the scope.
     */
    private fun dumpMpvLogSince(sinceWallMs: Long): List<String> {
        val lines = mutableListOf<String>()
        try {
            val since = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                .format(Date(if (sinceWallMs > 0L) sinceWallMs else System.currentTimeMillis()))
            val process = Runtime.getRuntime().exec(arrayOf(
                "logcat", "-d", "-v", "brief", "--pid=${android.os.Process.myPid()}", "-t", since, "-s", "mpv"
            ))
            process.inputStream.bufferedReader().useLines { logLines -> logLines.forEach { lines.add(it) } }
        } catch (e: Exception) {
            Log.w("VP", "Failed to dump logcat: ${e.message}")
        }
        return lines
    }

    /**
     * @param isVulkanAvailableForFormat the caller's driver-cache answer for [currentFormat]
     * (remembered per-format failures); null falls back to libmpv support and this session.
     */
    fun togglePlaybackMode(
        userRendererSetting: RendererSetting = RendererSetting.AUTO,
        isVulkanAvailableForFormat: Boolean? = null
    ) = resolveAgain(userRendererSetting, isVulkanAvailableForFormat) { mode, software ->
        (if (mode == PlaybackMode.QUALITY) PlaybackMode.EFFICIENT else PlaybackMode.QUALITY) to software
    }

    /** Hardware or software decoding for the current file; the next file follows the settings again. */
    fun setSoftwareDecoding(
        software: Boolean,
        userRendererSetting: RendererSetting = RendererSetting.AUTO,
        isVulkanAvailableForFormat: Boolean? = null
    ) = resolveAgain(userRendererSetting, isVulkanAvailableForFormat) { mode, _ ->
        PlaybackConfig.softwareForUnknown = emptySet()
        mode to software
    }

    /** Resolves the current file's configuration again with another mode or decoder and rebuilds the handle. */
    private fun resolveAgain(
        userRendererSetting: RendererSetting,
        isVulkanAvailableForFormat: Boolean?,
        change: (mode: PlaybackMode, software: Boolean) -> Pair<PlaybackMode, Boolean>
    ) {
        executeCommand {
            assertCommandThread()
            val current = playbackConfig
            val (newMode, software) = change(current.mode, currentResolvedConfig?.softwareChosen == true)
            val isVulkanAvailable = (isVulkanAvailableForFormat
                ?: availableGpuApis.any { it.equals("vulkan", ignoreCase = true) }) && !sessionVulkanFailed
            val resolved = FormatProfileTable.resolve(
                format = currentFormat,
                mode = newMode,
                rendererSetting = userRendererSetting,
                isVulkanAvailableForFormat = isVulkanAvailable,
                clip = lastLoad?.clip,
                software = software
            )
            setCurrentFormatProfile(resolved)
            val newConfig = current.copy(
                mode = newMode,
                renderer = resolved.renderer,
                voOverride = resolved.vo,
                hwdecOverride = resolved.decodeMode.hwdec,
                formatProfile = resolved
            )
            reconfigure(newConfig)
        }
    }

    fun play() {
        scope.launch {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.setPropertyBoolean(handle, "pause", false)
                Log.i("VP", "play")
            }
        }
    }

    fun pause() {
        scope.launch {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.setPropertyBoolean(handle, "pause", true)
                Log.i("VP", "pause")
            }
        }
    }

    /** A-B repeat: the first call sets A at the current position, the second sets B, the third clears both. */
    fun cycleAbLoop() {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val posMs = MpvNative.getPropertyDouble(handle, "time-pos")?.takeIf { !it.isNaN() }?.let { (it * 1000.0).toLong() }
                ?: return@executeCommand
            val st = _state.value
            val (a, b) = AbLoop.next(st.abLoopAMs, st.abLoopBMs, posMs)
            val (loopA, loopB) = AbLoop.mpvValues(a, b)
            MpvNative.setPropertyString(handle, "ab-loop-a", loopA)
            MpvNative.setPropertyString(handle, "ab-loop-b", loopB)
            _state.update { it.copy(abLoopAMs = a, abLoopBMs = b) }
            Log.i("VP", "A-B repeat: a=$a b=$b")
        }
    }

    /** Clears both A-B repeat points. */
    fun clearAbLoop() {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            MpvNative.setPropertyString(handle, "ab-loop-a", "no")
            MpvNative.setPropertyString(handle, "ab-loop-b", "no")
            _state.update { it.copy(abLoopAMs = null, abLoopBMs = null) }
        }
    }

    /** Deinterlacing for this file, for what the automatic does not see: hardware decoding, or a file that does not say it. */
    fun setDeinterlace(on: Boolean) {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            _state.update { it.copy(deinterlace = on) }
            applyDeinterlace(whenOff = "no")
            Log.i("VP", "Deinterlace: $on (hwdec=$handleHwdec)")
        }
    }

    /**
     * [whenOff]: "auto" for a new file. Not for one that plays: mpv 0.42 keeps a deinterlacer that is there when it goes
     * from "yes" to "auto", and that one doubles the frames of every video. "no" removes it.
     */
    private fun applyDeinterlace(whenOff: String = "auto") {
        val on = _state.value.deinterlace
        val zeroCopy = DecodeMode.MEDIACODEC_ZERO_COPY.hwdec
        val hwdec = when {
            on && handleHwdec == zeroCopy -> DecodeMode.MEDIACODEC_COPY.hwdec
            !on && copiedForDeinterlace -> zeroCopy
            else -> null
        }
        if (hwdec != null) {
            MpvNative.setPropertyString(handle, "hwdec", hwdec)
            handleHwdec = hwdec
            copiedForDeinterlace = on
        }
        MpvNative.setPropertyString(handle, "deinterlace", if (on) "yes" else whenOff)
    }

    /**
     * The picture as it is on the screen, subtitles and shaders included, without black bars. Null when there is
     * nothing to copy (no surface, no frame yet).
     */
    suspend fun copyFrame(): Bitmap? {
        val surface = attachedSurface?.takeIf { it.isValid } ?: return null
        val area = BoundedCall.onExecutor(commandExecutor, POSITION_READ_TIMEOUT_MS) {
            if (released || handle == 0L) return@onExecutor null
            fun size(name: String) = MpvNative.getPropertyLong(handle, "osd-dimensions/$name")?.toInt() ?: 0
            FrameArea.of(size("w"), size("h"), size("ml"), size("mt"), size("mr"), size("mb"))
        } ?: return null
        val bitmap = Bitmap.createBitmap(area.width, area.height, Bitmap.Config.ARGB_8888)
        val rect = Rect(area.left, area.top, area.left + area.width, area.top + area.height)
        val result = suspendCancellableCoroutine { done ->
            try {
                PixelCopy.request(surface, rect, bitmap, { done.resume(it) }, Handler(Looper.getMainLooper()))
            } catch (e: IllegalArgumentException) { // the surface went away meanwhile
                Log.w("VP", "copyFrame: ${e.message}")
                done.resume(PixelCopy.ERROR_SOURCE_INVALID)
            }
        }
        if (result != PixelCopy.SUCCESS) Log.w("VP", "copyFrame failed: $result")
        return bitmap.takeIf { result == PixelCopy.SUCCESS }
    }

    fun setLoopFile(on: Boolean) {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            MpvNative.setPropertyString(handle, "loop-file", if (on) "inf" else "no")
            _state.update { it.copy(loopFile = on) }
            Log.i("VP", "loop-file $on")
        }
    }

    /** One frame forward or back while paused (mpv frame-step / frame-back-step). */
    fun frameStep(forward: Boolean) {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val res = MpvNative.command(handle, arrayOf(if (forward) "frame-step" else "frame-back-step"))
            Log.i("VP", "frame step forward=$forward res=$res")
        }
    }

    /** Jumps to the start of the previous or next subtitle line (mpv sub-seek; text subtitles mpv has read). */
    fun subSeek(next: Boolean) {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val res = MpvNative.command(handle, arrayOf("sub-seek", if (next) "1" else "-1"))
            Log.i("VP", "sub-seek next=$next res=$res")
        }
    }

    fun togglePause() {
        scope.launch {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.command(handle, arrayOf("cycle", "pause"))
                Log.i("VP", "togglePause")
            }
        }
    }

    data class PendingTrackSelection(
        val fileChoice: FileTrackChoice?,
        val folderChoice: FolderTrackChoice?,
        val preferences: LanguagePreferences
    )

    private var pendingTrackSelection: PendingTrackSelection? = null

    fun setPendingTrackSelection(
        fileChoice: FileTrackChoice?,
        folderChoice: FolderTrackChoice?,
        preferences: LanguagePreferences
    ) {
        val selection = PendingTrackSelection(fileChoice, folderChoice, preferences)
        requestedTrackSelection = selection
        executeCommand {
            assertCommandThread()
            pendingTrackSelection = selection
            Log.i("VP", "Pending track selection set: file=$fileChoice, folder=$folderChoice, prefs=$preferences")
        }
    }

    fun updateTracks(allowPendingSelection: Boolean = false) {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val count = MpvNative.getPropertyLong(handle, "track-list/count") ?: 0L
            val trackList = mutableListOf<Track>()
            for (i in 0 until count) {
                val id = MpvNative.getPropertyLong(handle, "track-list/$i/id")?.toInt() ?: continue
                val type = MpvNative.getPropertyString(handle, "track-list/$i/type") ?: continue
                val title = MpvNative.getPropertyString(handle, "track-list/$i/title")
                val lang = MpvNative.getPropertyString(handle, "track-list/$i/lang")
                val codec = MpvNative.getPropertyString(handle, "track-list/$i/codec")
                val channels = MpvNative.getPropertyLong(handle, "track-list/$i/audio-channels")?.toInt()
                val selected = MpvNative.getPropertyBoolean(handle, "track-list/$i/selected") ?: false
                val external = MpvNative.getPropertyBoolean(handle, "track-list/$i/external") ?: false
                val forced = MpvNative.getPropertyBoolean(handle, "track-list/$i/forced") ?: false
                trackList.add(
                    Track(
                        id = id,
                        type = type,
                        title = title,
                        lang = lang,
                        codec = codec,
                        channels = channels,
                        external = external,
                        selected = selected,
                        forced = forced
                    )
                )
            }
            val currentAid = MpvNative.getPropertyString(handle, "aid")?.toIntOrNull()
            val currentSid = MpvNative.getPropertyString(handle, "sid")?.toIntOrNull()
            val secondSid = MpvNative.getPropertyString(handle, "secondary-sid")?.toIntOrNull()
            if (isStaleCommandThread()) return@executeCommand
            _state.update {
                it.copy(
                    tracks = trackList,
                    selectedAudioTrackId = currentAid,
                    selectedSubTrackId = currentSid,
                    secondSubTrackId = secondSid
                )
            }
            Log.i("VP", "Updated tracks (${trackList.size}): aid=$currentAid, sid=$currentSid")
            for (t in trackList) {
                Log.i("VP-Track", "id=${t.id} type=${t.type} lang=${t.lang} title=${t.title} forced=${t.forced} kind=${TrackSelector.getSubtitleKind(t)}")
            }

            val pending = if (allowPendingSelection) pendingTrackSelection else null
            if (pending != null && trackList.isNotEmpty()) {
                pendingTrackSelection = null
                val result = TrackSelector.selectTracks(
                    tracks = trackList,
                    fileChoice = pending.fileChoice,
                    folderChoice = pending.folderChoice,
                    preferences = pending.preferences
                )
                Log.i("VP", "TrackSelector resolved: aid=${result.selectedAudioTrackId} (audioEnabled=${result.audioEnabled}), sid=${result.selectedSubTrackId} (subEnabled=${result.subEnabled})")

                var changed = false
                if (!result.audioEnabled) {
                    if (currentAid != null) {
                        MpvNative.setPropertyString(handle, "aid", "no")
                        changed = true
                    }
                } else if (result.selectedAudioTrackId != null && result.selectedAudioTrackId != currentAid) {
                    MpvNative.setPropertyString(handle, "aid", result.selectedAudioTrackId.toString())
                    changed = true
                }

                if (!result.subEnabled) {
                    if (currentSid != null) {
                        MpvNative.setPropertyString(handle, "sid", "no")
                        changed = true
                    }
                } else if (result.selectedSubTrackId != null && result.selectedSubTrackId != currentSid) {
                    MpvNative.setPropertyString(handle, "sid", result.selectedSubTrackId.toString())
                    changed = true
                }

                if (changed) {
                    val newAid = MpvNative.getPropertyString(handle, "aid")?.toIntOrNull()
                    val newSid = MpvNative.getPropertyString(handle, "sid")?.toIntOrNull()
                    _state.update {
                        it.copy(
                            selectedAudioTrackId = newAid,
                            selectedSubTrackId = newSid
                        )
                    }
                }
            }
            if (allowPendingSelection) applySecondSubtitle()
        }
    }

    /** P14: languages for the second subtitle, best first; empty shows none. Applies to this file and the next ones. */
    fun setSecondSubtitleLanguages(languages: List<String>) {
        if (secondSubtitleLanguages == languages) return
        secondSubtitleLanguages = languages
        executeCommand { applySecondSubtitle() }
    }

    @Volatile private var secondSubtitleLanguages: List<String> = emptyList()

    /** The second subtitle of this file was picked by hand, so its language does not decide (command thread). */
    private var secondSubtitleChosen = false

    /** Command thread: shows the second subtitle the languages ask for, or none. */
    private fun applySecondSubtitle() {
        assertCommandThread()
        if (handle == 0L || !fileLoaded) return
        val st = _state.value
        val wanted = if (secondSubtitleChosen) {
            st.secondSubTrackId.takeIf { st.selectedSubTrackId != null && it != st.selectedSubTrackId }
        } else {
            TrackSelector.secondSubtitle(st.tracks, st.selectedSubTrackId, secondSubtitleLanguages)
        }
        if (wanted != st.secondSubTrackId) setSecondSubtitleInternal(wanted)
    }

    /** P14: shows [trackId] at the top of the picture along with the first subtitle; null for none. */
    fun setSecondSubtitle(trackId: Int?) {
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                secondSubtitleChosen = true
                setSecondSubtitleInternal(trackId)
            }
        }
    }

    private fun setSecondSubtitleInternal(trackId: Int?) {
        MpvNative.setPropertyString(handle, "secondary-sid", trackId?.toString() ?: "no")
        val now = MpvNative.getPropertyString(handle, "secondary-sid")?.toIntOrNull()
        Log.i("VP", "Second subtitle: secondary-sid=${now ?: "no"}")
        _state.update { it.copy(secondSubTrackId = now) }
    }

    /** P4-15: reads mpv's chapter-list into [PlayerState.chapters] (command thread, like [updateTracks]). */
    fun updateChapters() {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val count = MpvNative.getPropertyLong(handle, "chapter-list/count") ?: 0L
            val chapters = Chapters.build(
                count,
                titleAt = { MpvNative.getPropertyString(handle, "chapter-list/$it/title") },
                timeSecondsAt = { MpvNative.getPropertyDouble(handle, "chapter-list/$it/time") }
            )
            val current = MpvNative.getPropertyLong(handle, "chapter")?.toInt() ?: -1
            if (isStaleCommandThread()) return@executeCommand
            _state.update { it.copy(chapters = chapters, currentChapter = current) }
            Log.i("VP", "Updated chapters (${chapters.size}): current=$current")
            maybeAutoSkipChapter()
        }
    }

    /** Skip openings and endings by chapter title as soon as one starts (setting, default off). */
    @Volatile var autoSkipChapters: Boolean = false

    /** Chapters auto-skipped in the current file: each at most once, so seeking back into one plays it. */
    private val autoSkippedChapters = HashSet<Int>()

    private fun maybeAutoSkipChapter() {
        assertCommandThread()
        if (!autoSkipChapters || handle == 0L) return
        val st = _state.value
        val chapter = ChapterSkip.skippableCurrent(st.chapters, st.currentChapter) ?: return
        if (!autoSkippedChapters.add(chapter.index)) return
        val kind = ChapterSkip.kindOf(chapter.title)
        Log.i("VP", "Auto-skip chapter ${chapter.index} (${chapter.title}, $kind)")
        skipChapterInternal(st.chapters, chapter)
        _onScreenMessage.tryEmit(if (kind == ChapterKind.ENDING) "Skipped ending" else "Skipped opening")
    }

    /** Skip button: jumps past chapter [index] (the start of the next one, or the end of the file). */
    fun skipChapter(index: Int) {
        lastPlaybackRestartMs = System.currentTimeMillis()
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val chapters = _state.value.chapters
            val chapter = chapters.firstOrNull { it.index == index } ?: return@executeCommand
            skipChapterInternal(chapters, chapter)
        }
    }

    private fun skipChapterInternal(chapters: List<Chapter>, chapter: Chapter) {
        val target = ChapterSkip.skipTargetMs(chapters, chapter)
        val res = if (target != null) {
            MpvNative.command(handle, arrayOf("seek", AbLoop.seconds(target), "absolute+exact"))
        } else {
            // The last chapter: to the end, so auto-play next (or keep-open) takes over.
            MpvNative.command(handle, arrayOf("seek", "100", "absolute-percent+exact"))
        }
        Log.i("VP", "skipChapter ${chapter.index} -> ${target ?: "end"} res=$res")
    }

    /** P4-15: jumps to the start of chapter [index] (mpv index). */
    fun seekToChapter(index: Int) {
        lastPlaybackRestartMs = System.currentTimeMillis()
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                val res = MpvNative.setPropertyLong(handle, "chapter", index.toLong())
                Log.i("VP", "seekToChapter $index res=$res")
            }
        }
    }

    /** P4-15: next chapter (`add chapter 1`). */
    fun nextChapter() = addChapter(1)

    /** P4-15: previous chapter; mpv first goes to the start of the current one when past it. */
    fun previousChapter() = addChapter(-1)

    private fun addChapter(delta: Int) {
        lastPlaybackRestartMs = System.currentTimeMillis()
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                val res = MpvNative.command(handle, arrayOf("add", "chapter", delta.toString()))
                Log.i("VP", "add chapter $delta res=$res")
            }
        }
    }

    fun setAudioTrack(trackId: Int?) {
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                val value = trackId?.toString() ?: "no"
                MpvNative.setPropertyString(handle, "aid", value)
                Log.i("VP", "setAudioTrack: aid=$value")
                updateTracks()
            }
        }
    }

    fun setSubtitleTrack(trackId: Int?) {
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                val value = trackId?.toString() ?: "no"
                // mpv refuses a track that is already shown as the second subtitle.
                if (trackId != null && trackId == _state.value.secondSubTrackId) setSecondSubtitleInternal(null)
                MpvNative.setPropertyString(handle, "sid", value)
                Log.i("VP", "setSubtitleTrack: sid=$value")
                _state.update { it.copy(selectedSubTrackId = trackId) }
                // Never the same track twice, and none without a first one.
                applySecondSubtitle()
                updateTracks()
            }
        }
    }

    /**
     * P4-14: Adds an external subtitle file to the player via mpv `sub-add`.
     * If the video file is already loaded, executes immediately on the command thread.
     * Otherwise, queues as [pendingSubtitle] to be applied once FILE_LOADED fires.
     * Uses [FdOwningTask] so descriptor in [fdPath] is closed if the executor drops it.
     */
    fun addSubtitleTrack(fdPath: String, title: String, select: Boolean = true, sourceUri: String? = null) {
        if (released) {
            closeFdPath(fdPath)
            return
        }
        val task = FdOwningTask(fdPath) {
            assertCommandThread()
            if (released || handle == 0L) {
                closeFdPath(fdPath)
                return@FdOwningTask
            }
            if (sourceUri != null) {
                externalSubSources.removeAll { it.uri == sourceUri }
                externalSubSources.add(ExternalSubSource(currentFileIdentity, sourceUri, title, select))
            }
            if (fileLoaded) {
                val cmd = SubtitleCommands.buildSubAddArgs(fdPath, title, select)
                val res = MpvNative.command(handle, cmd)
                Log.i("VP", "sub-add: path=$fdPath, title=$title, select=$select, res=$res")
                updateTracks()
                if (secondSubtitleLanguages.isNotEmpty()) executeCommand { applySecondSubtitle() }
            } else {
                pendingSubtitle.getAndSet(PendingSubtitle(fdPath, title, select))?.let { closeFdPath(it.fdPath) }
                // release() may have taken (an empty) pendingSubtitle meanwhile: nobody else closes this one.
                if (released) pendingSubtitle.getAndSet(null)?.let { closeFdPath(it.fdPath) }
                Log.i("VP", "Queued pending subtitle: path=$fdPath, title=$title, select=$select")
            }
        }
        try {
            if (released) closeFdPath(fdPath) else commandExecutor.execute(task)
        } catch (_: RejectedExecutionException) {
            closeFdPath(fdPath)
        }
    }

    /** Re-adds the external subtitles of the current file after a reload on a new handle ([subRestore]). */
    private fun restoreExternalSubtitles(restore: SubRestore) {
        val reopener = subtitleReopener ?: pathReopener ?: return
        val identity = currentFileIdentity
        for (src in externalSubSources.filter { it.fileIdentity == identity }) {
            val select = restore.selectByUri[src.uri] ?: continue
            ioScope.launch {
                val fresh = try { reopener(src.uri) } catch (t: Throwable) { null } ?: run {
                    Log.w("VP", "Re-adding external subtitle ${src.uri} after reload failed: no descriptor")
                    return@launch
                }
                if (released || loadSerial.get() != restore.serial) {
                    closeFdPath(fresh)
                    return@launch
                }
                Log.i("VP", "Re-adding external subtitle ${src.title} after reload on a new handle (select=$select)")
                addSubtitleTrack(fresh, src.title, select, src.uri)
            }
        }
    }

    fun setSpeed(speed: Double) {
        executeCommand {
            assertCommandThread()
            if (handle != 0L) {
                val clamped = speed.coerceIn(0.25, 4.0)
                // During a hold the new user speed is remembered and applied when the hold ends.
                if (speedOverride == null) MpvNative.setPropertyDouble(handle, "speed", clamped)
                Log.i("VP", "setSpeed: speed=$clamped")
                _state.update { it.copy(speed = clamped) }
            }
        }
    }

    /**
     * P3-09: temporarily plays at [factor] (null restores the file's own speed in [PlayerState.speed]).
     * Runs on the command thread; pitch correction (audio-pitch-correction) is left untouched.
     */
    fun setSpeedOverride(factor: Double?) {
        val target = factor?.coerceIn(0.25, 4.0)
        speedOverride = target
        executeCommand {
            assertCommandThread()
            if (handle != 0L && speedOverride == target) {
                MpvNative.setPropertyDouble(handle, "speed", target ?: _state.value.speed)
                Log.i("VP", "setSpeedOverride: ${target ?: "cleared"}")
            }
        }
    }

    /** P4-13: live subtitle delay in ms (clamped); returns the applied value through [PlayerState.subDelayMs]. */
    fun setSubDelay(ms: Int) {
        val v = SyncDelay.clamp(ms)
        executeCommand {
            assertCommandThread()
            if (handle != 0L) MpvNative.setPropertyString(handle, "sub-delay", SyncDelay.toSeconds(v))
            _state.update { it.copy(subDelayMs = v) }
        }
    }

    fun setAudioDelay(ms: Int) {
        val v = SyncDelay.clamp(ms)
        executeCommand {
            assertCommandThread()
            if (handle != 0L) MpvNative.setPropertyString(handle, "audio-delay", SyncDelay.toSeconds(v))
            _state.update { it.copy(audioDelayMs = v) }
        }
    }

    /** P4-13: global subtitle style; applies to the current file now and to every later load. */
    fun setSubtitleStyle(style: SubtitleStyle) {
        val s = style.normalized()
        if (s == subtitleStyle) return // P7-02: no extra mpv work when loadfile already applied it
        subtitleStyle = s
        executeCommand {
            assertCommandThread()
            if (handle != 0L) s.mpvOptions().forEach { (k, v) -> MpvNative.setPropertyString(handle, k, v) }
        }
    }

    fun setAspect(aspect: String?) {
        executeCommand {
            assertCommandThread()
            _state.update { it.copy(aspect = aspect) }
            if (handle != 0L) {
                when (aspect?.lowercase()) {
                    "16:9" -> {
                        MpvNative.setPropertyString(handle, "keepaspect", "yes")
                        MpvNative.setPropertyString(handle, "video-aspect-override", "16:9")
                        MpvNative.setPropertyDouble(handle, "panscan", 0.0)
                    }
                    "4:3" -> {
                        MpvNative.setPropertyString(handle, "keepaspect", "yes")
                        MpvNative.setPropertyString(handle, "video-aspect-override", "4:3")
                        MpvNative.setPropertyDouble(handle, "panscan", 0.0)
                    }
                    "crop" -> {
                        MpvNative.setPropertyString(handle, "keepaspect", "yes")
                        MpvNative.setPropertyString(handle, "video-aspect-override", "no")
                        MpvNative.setPropertyDouble(handle, "panscan", 1.0)
                    }
                    "stretch" -> {
                        MpvNative.setPropertyString(handle, "keepaspect", "no")
                        MpvNative.setPropertyString(handle, "video-aspect-override", "no")
                        MpvNative.setPropertyDouble(handle, "panscan", 0.0)
                    }
                    else -> { // "fit" or null
                        MpvNative.setPropertyString(handle, "keepaspect", "yes")
                        MpvNative.setPropertyString(handle, "video-aspect-override", "no")
                        MpvNative.setPropertyDouble(handle, "panscan", 0.0)
                    }
                }
                Log.i("VP", "setAspect: $aspect")
            }
        }
    }

    @Volatile private var isDucked = false
    @Volatile private var preDuckVolume: Double? = null

    /**
     * The audio session mpv's AudioTrack uses (`audiotrack-session-id`), announced to effect apps by
     * the service; 0 lets Android pick a new one for every AudioTrack, which no effect app can find.
     */
    @Volatile var audioSessionId: Int = 0
        private set

    fun setAudioSessionId(id: Int) {
        if (id == audioSessionId) return
        audioSessionId = id
        executeCommand {
            assertCommandThread()
            if (handle == 0L || id <= 0) return@executeCommand
            MpvNative.setPropertyString(handle, "audiotrack-session-id", id.toString())
            // A file already playing keeps its AudioTrack until the audio output is rebuilt.
            if (fileLoaded) MpvNative.command(handle, arrayOf("ao-reload"))
            Log.i("VP", "audiotrack-session-id $id")
        }
    }

    /** Picture adjustments (video equalizer), kept for every file and new handle. */
    @Volatile var pictureAdjust: PictureAdjust = PictureAdjust()
        private set

    fun setPictureAdjust(adjust: PictureAdjust) {
        val a = adjust.normalized()
        if (a == pictureAdjust) return
        pictureAdjust = a
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            a.mpvProperties().forEach { (k, v) -> MpvNative.setPropertyString(handle, k, v) }
            Log.i("VP", "setPictureAdjust $a")
        }
    }

    /** Night mode (dynaudnorm), kept for every file and new handle. */
    @Volatile var nightMode: Boolean = false
        private set

    /** Debanding in the GPU renderer (Quality mode; the Efficient path has no renderer to apply it). */
    @Volatile private var deband = false

    fun setDeband(on: Boolean) {
        if (on == deband) return
        deband = on
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val res = MpvNative.setPropertyString(handle, "deband", if (on) "yes" else "no")
            Log.i("VP", "setDeband $on res=$res")
        }
    }

    fun setNightMode(on: Boolean) {
        if (on == nightMode) return
        nightMode = on
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val res = MpvNative.setPropertyString(handle, "af", AudioFilters.chain(on, equalizer))
            Log.i("VP", "setNightMode $on res=$res")
        }
    }

    /** The 10-band equalizer, kept for every file and new handle (in the same af chain as night mode). */
    @Volatile var equalizer: Equalizer = Equalizer()
        private set

    fun setEqualizer(eq: Equalizer) {
        val e = eq.normalized()
        if (e == equalizer) return
        equalizer = e
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            val res = MpvNative.setPropertyString(handle, "af", AudioFilters.chain(nightMode, e))
            Log.i("VP", "setEqualizer enabled=${e.enabled} gains=${e.gains} res=$res")
        }
    }

    /** mpv volume in percent: 100, or more while the volume is boosted above the media maximum. */
    @Volatile var boostVolume: Double = VolumeBoost.NONE.toDouble()
        private set

    /** Sets mpv's own volume (100..[VolumeBoost.MPV_VOLUME_MAX]); an audio-focus duck in progress stays ducked. */
    fun setBoostVolume(percent: Double) {
        val v = percent.coerceIn(VolumeBoost.NONE.toDouble(), VolumeBoost.MPV_VOLUME_MAX.toDouble())
        if (v == boostVolume) return
        boostVolume = v
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            if (isDucked) {
                preDuckVolume = v
                MpvNative.setPropertyDouble(handle, "volume", v * 0.3)
            } else {
                MpvNative.setPropertyDouble(handle, "volume", v)
            }
            Log.i("VP", "setBoostVolume $v (ducked=$isDucked)")
        }
    }

    /**
     * Lowers mpv volume to 30% of its current value on transient audio focus loss (CAN_DUCK),
     * and restores it when focus is regained.
     */
    fun setDuck(duck: Boolean) {
        executeCommand {
            assertCommandThread()
            if (handle == 0L) return@executeCommand
            if (duck) {
                if (isDucked) return@executeCommand
                val cur = MpvNative.getPropertyDouble(handle, "volume") ?: boostVolume
                preDuckVolume = cur
                isDucked = true
                val ducked = cur * 0.3
                MpvNative.setPropertyDouble(handle, "volume", ducked)
                Log.i("VP", "PlayerEngine ducking audio: volume $cur -> $ducked")
            } else {
                if (!isDucked) return@executeCommand
                val restore = preDuckVolume ?: boostVolume
                MpvNative.setPropertyDouble(handle, "volume", restore)
                Log.i("VP", "PlayerEngine unducking audio: volume restored to $restore")
                preDuckVolume = null
                isDucked = false
            }
        }
    }

    @Volatile
    private var lastKeyframeSeekTime: Long = 0L

    private val _zoomState = MutableStateFlow(0.0)
    val zoomState: StateFlow<Double> = _zoomState.asStateFlow()

    @Volatile private var currentPanX = 0.0
    @Volatile private var currentPanY = 0.0

    @Volatile
    private var lastZoomUpdateTime = 0L

    fun setVideoZoom(zoom: Double, commit: Boolean = false) {
        val clampedZoom = zoom.coerceIn(0.0, 3.0)
        _zoomState.value = clampedZoom
        val now = SystemClock.uptimeMillis()
        if (!commit && now - lastZoomUpdateTime < 25L) {
            return
        }
        lastZoomUpdateTime = now
        scope.launch {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.setPropertyDouble(handle, "video-zoom", clampedZoom)
                Log.i("VP", "video-zoom set to $clampedZoom (commit=$commit)")
            }
        }
    }

    @Volatile
    private var lastPanUpdateTime = 0L

    fun setVideoPan(panX: Double, panY: Double, commit: Boolean = false) {
        currentPanX = panX.coerceIn(-1.5, 1.5)
        currentPanY = panY.coerceIn(-1.5, 1.5)
        val now = SystemClock.uptimeMillis()
        if (!commit && now - lastPanUpdateTime < 25L) {
            return
        }
        lastPanUpdateTime = now
        scope.launch {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.setPropertyDouble(handle, "video-pan-x", currentPanX)
                MpvNative.setPropertyDouble(handle, "video-pan-y", currentPanY)
                Log.i("VP", "video-pan set to $currentPanX, $currentPanY (commit=$commit)")
            }
        }
    }

    fun resetZoomAndPan() {
        _zoomState.value = 0.0
        currentPanX = 0.0
        currentPanY = 0.0
        scope.launch {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.setPropertyDouble(handle, "video-zoom", 0.0)
                MpvNative.setPropertyDouble(handle, "video-pan-x", 0.0)
                MpvNative.setPropertyDouble(handle, "video-pan-y", 0.0)
                Log.i("VP", "resetZoomAndPan executed")
            }
        }
    }

    fun seekTo(positionMs: Long, exact: Boolean = false) {
        lastPlaybackRestartMs = System.currentTimeMillis()
        if (!exact) {
            val now = SystemClock.uptimeMillis()
            if (now - lastKeyframeSeekTime < 50) {
                return
            }
            lastKeyframeSeekTime = now
        }
        scope.launch {
            assertCommandThread()
            if (handle != 0L) {
                val sec = (positionMs.toDouble() / 1000.0).toString()
                val flag = if (exact) "exact" else "keyframes"
                MpvNative.command(handle, arrayOf("seek", sec, "absolute+$flag"))
                Log.i("VP", "seekTo $positionMs ms ($flag)")
            }
        }
    }

    /**
     * Current position from mpv, bounded: during a decoder stall (B-08) the command thread is blocked
     * and never answers, so after [timeoutMs] the last known position is returned instead
     * ([StallPolicy.fallbackPositionMs]: the start position of a load that never started playing).
     * Callable from any thread; never blocks one.
     */
    suspend fun currentPositionMs(timeoutMs: Long = POSITION_READ_TIMEOUT_MS): Long {
        if (!released) {
            val read = BoundedCall.onExecutor(commandExecutor, timeoutMs) {
                if (released || handle == 0L) return@onExecutor null
                val posSec = MpvNative.getPropertyDouble(handle, "time-pos")
                if (posSec != null && !posSec.isNaN()) (posSec * 1000.0).toLong() else null
            }
            if (read != null) {
                _position.value = read
                return read
            }
        }
        return lastKnownPositionMs().also { Log.w("VP", "currentPositionMs: mpv did not answer within $timeoutMs ms, using $it ms") }
    }

    /**
     * Non-blocking position for saving: the last reported one, or the start position of a load
     * that has not started playing yet (a stalled or still opening file; [_position] is 0 then).
     */
    fun lastKnownPositionMs(): Long = StallPolicy.fallbackPositionMs(
        playbackStarted = restartSeenSerial == loadSerial.get(),
        knownMs = _position.value,
        loadStartMs = lastLoad?.startPositionMs
    )

    fun seekRelative(deltaSeconds: Double, exact: Boolean = false) {
        lastPlaybackRestartMs = System.currentTimeMillis()
        scope.launch {
            assertCommandThread()
            if (handle != 0L) {
                val sec = String.format(Locale.US, "%.3f", deltaSeconds)
                val flag = if (exact) "relative+exact" else "relative"
                MpvNative.command(handle, arrayOf("seek", sec, flag))
                Log.i("VP", "seekRelative $sec s ($flag)")
            }
        }
    }

    fun release(sync: Boolean = false) {
        // Under the abandon lock: an abandon either finished (its executor is the one shut down here)
        // or sees released and does nothing; it can no longer swap in a thread nobody shuts down.
        val executor = synchronized(this) {
            if (released) return
            released = true
            commandExecutor
        }
        speedOverride = null
        savedVid = null
        isDucked = false
        preDuckVolume = null
        pendingSubtitle.getAndSet(null)?.let { closeFdPath(it.fdPath) }
        watchdog.shutdownNow()
        vulkanCheckJob?.cancel()
        vulkanCheckJob = null
        glesCheckJob?.cancel()
        glesCheckJob = null
        fallbackCheckJob?.cancel()
        fallbackCheckJob = null
        statsJob?.cancel()
        statsJob = null
        checkScope.cancel()
        ioScope.cancel()
        scope.cancel()
        val task = Runnable {
            assertCommandThread()
            if (handle != 0L) {
                MpvNative.setEventCallback(handle, null)
                MpvNative.destroy(handle)
                handle = 0L
                Log.i("VP", "PlayerEngine handle destroyed")
            }
        }
        try {
            if (sync && Looper.myLooper() != Looper.getMainLooper()) {
                val future = executor.submit(task)
                future.get(5, TimeUnit.SECONDS)
                executor.shutdown()
            } else {
                executor.submit(task)
                executor.shutdown()
            }
        } catch (e: RejectedExecutionException) {
            Log.w("VP", "Command executor already stopped during release: ${e.message}")
        } catch (e: TimeoutException) {
            // sync release behind a blocked command thread: do not throw at the caller; the destroy stays queued.
            Log.w("VP", "release: handle destroy did not finish within 5 s")
            executor.shutdown()
        }
    }
}
