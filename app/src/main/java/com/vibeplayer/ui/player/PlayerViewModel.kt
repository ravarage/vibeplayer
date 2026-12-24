package com.vibeplayer.ui.player

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.db.Bookmark
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.data.prefs.RendererOption
import com.vibeplayer.data.prefs.ShaderPresetOption
import com.vibeplayer.net.Dlna
import com.vibeplayer.playback.FolderShow
import com.vibeplayer.playback.ForegroundStartPolicy
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.playback.PlaybackService
import com.vibeplayer.playback.ResumeInfo
import com.vibeplayer.playback.SleepTimer
import com.vibeplayer.playback.TvService
import com.vibeplayer.playback.UpNext
import com.vibeplayer.playback.VulkanDriverCache
import com.vibeplayer.player.Equalizer
import com.vibeplayer.player.NetHints
import com.vibeplayer.player.PerfLog
import com.vibeplayer.player.PictureAdjust
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.PlaybackConfig
import com.vibeplayer.player.RendererSetting
import com.vibeplayer.player.ShaderPreset
import com.vibeplayer.player.SubtitleStyle
import com.vibeplayer.player.Track
import com.vibeplayer.player.VolumeBoost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import java.io.File

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    data class Neighbours(val previous: Boolean = false, val next: Boolean = false)

    val appSettingsRepository = AppSettingsRepository(application)
    /** P3-09: hold speed from settings, collected on IO; read when a hold starts. */
    val holdSpeed: StateFlow<Double> = appSettingsRepository.appSettingsFlow
        .map { it.holdSpeed }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, HoldGesture.DEFAULT_SPEED)

    val gesturesEnabled: StateFlow<Boolean> = appSettingsRepository.appSettingsFlow
        .map { it.gesturesEnabled }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, true)

    val skipSeconds: StateFlow<Int> = appSettingsRepository.appSettingsFlow
        .map { it.skipSeconds }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, 10)

    val volumeBoostMax: StateFlow<Int> = appSettingsRepository.appSettingsFlow
        .map { it.volumeBoostMax }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, VolumeBoost.NONE)

    val nightMode: StateFlow<Boolean> = appSettingsRepository.appSettingsFlow
        .map { it.nightMode }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, false)

    val pictureAdjust: StateFlow<PictureAdjust> = appSettingsRepository.appSettingsFlow
        .map { it.pictureAdjust() }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, PictureAdjust())

    /** Live while a slider moves (engine only); [savePictureAdjust] persists it when the slider is let go. */
    fun previewPictureAdjust(a: PictureAdjust) = playerEngine.setPictureAdjust(a)

    fun savePictureAdjust(a: PictureAdjust) {
        playerEngine.setPictureAdjust(a)
        viewModelScope.launch(Dispatchers.IO) { appSettingsRepository.setPictureAdjust(a) }
    }

    val equalizer: StateFlow<Equalizer> = appSettingsRepository.appSettingsFlow
        .map { it.equalizer() }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, Equalizer())

    fun previewEqualizer(eq: Equalizer) = playerEngine.setEqualizer(eq)

    /** P12-08: saves the shader preset; the service applies it to the playing file and the next ones. */
    fun selectShaderPreset(preset: ShaderPreset) {
        val option = ShaderPresetOption.valueOf(preset.name)
        viewModelScope.launch(Dispatchers.IO) { appSettingsRepository.setShaderPreset(option) }
    }

    fun saveEqualizer(eq: Equalizer) {
        playerEngine.setEqualizer(eq)
        viewModelScope.launch(Dispatchers.IO) { appSettingsRepository.setEqualizer(eq) }
    }

    val showRemainingTime: StateFlow<Boolean> = appSettingsRepository.appSettingsFlow
        .map { it.showRemainingTime }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, false)

    fun toggleRemainingTime() {
        viewModelScope.launch(Dispatchers.IO) { appSettingsRepository.update { it.copy(showRemainingTime = !it.showRemainingTime) } }
    }

    val subtitleStyle: StateFlow<SubtitleStyle> = appSettingsRepository.appSettingsFlow
        .map { it.subtitleStyle() }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, SubtitleStyle())

    fun saveSubtitleStyle(style: SubtitleStyle) {
        viewModelScope.launch(Dispatchers.IO) { appSettingsRepository.update { it.withSubtitleStyle(style) } }
    }

    /** Shows [track] as the second subtitle and asks for its language in the next videos too; null turns it off. */
    fun setSecondSubtitle(track: Track?) {
        playerEngine.setSecondSubtitle(track?.id)
        viewModelScope.launch(Dispatchers.IO) { appSettingsRepository.update { it.copy(secondSubtitleLanguage = track?.lang.orEmpty()) } }
    }

    fun playQueued(item: PlayQueue.Item) {
        (service ?: PlaybackService.currentInstance)?.playQueued(item)
    }

    fun setNightMode(on: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { appSettingsRepository.setNightMode(on) }
    }

    val matchDisplayRefreshRate: StateFlow<Boolean> = appSettingsRepository.appSettingsFlow
        .map { it.matchDisplayRefreshRate }.distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, true)

    /**
     * Debug benchmark run: the service skips history writes and does not post a notification.
     * Process-wide, set by PlayerActivity before this ViewModel is created.
     */
    var isBenchmarkRun: Boolean
        get() = PlaybackService.benchmarkRun
        set(value) { PlaybackService.benchmarkRun = value }
    @Volatile private var backgroundAudioEnabled = false

    @Volatile private var service: PlaybackService? = null
    @Volatile private var isBound = false

    private data class PendingOpen(
        val path: String,
        val sizeBytes: Long,
        val identityKey: String?,
        val folderKey: String?,
        val startFromBeginning: Boolean,
        val playAfterLoad: Boolean,
        val title: String? = null,
        val playbackConfig: PlaybackConfig? = null,
        val shaderPreset: ShaderPreset? = null,
        val startPositionOverride: Long? = null,
        val netHints: NetHints? = null
    )
    @Volatile private var pendingOpen: PendingOpen? = null

    data class NowPlaying(val path: String, val title: String)

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val _sleepTimer = MutableStateFlow<SleepTimer?>(null)
    val sleepTimer: StateFlow<SleepTimer?> = _sleepTimer.asStateFlow()

    fun setSleepTimer(timer: SleepTimer?) {
        (service ?: PlaybackService.currentInstance)?.setSleepTimer(timer)
    }

    private val _resumedFrom = MutableStateFlow<ResumeInfo?>(null)
    val resumedFrom: StateFlow<ResumeInfo?> = _resumedFrom.asStateFlow()
    private val _upNext = MutableStateFlow<UpNext?>(null)
    val upNext: StateFlow<UpNext?> = _upNext.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()
    private val _folderShow = MutableStateFlow(FolderShow())
    val folderShow: StateFlow<FolderShow> = _folderShow.asStateFlow()

    fun addBookmark() { (service ?: PlaybackService.currentInstance)?.addBookmark() }
    fun deleteBookmark(id: Long) { (service ?: PlaybackService.currentInstance)?.deleteBookmark(id) }
    fun setFolderSpeed(speed: Float?) { (service ?: PlaybackService.currentInstance)?.setFolderSpeed(speed) }
    fun setFolderAutoSkip(on: Boolean?) { (service ?: PlaybackService.currentInstance)?.setFolderAutoSkip(on) }

    fun playOnTv(tv: Dlna.Server) {
        val active = service ?: PlaybackService.currentInstance ?: return
        val video = active.videoForTv() ?: return
        active.playerEngine.pause()
        TvService.play(active, tv, video)
    }
    fun startOver() { (service ?: PlaybackService.currentInstance)?.startOver() }
    fun playUpNext() { (service ?: PlaybackService.currentInstance)?.playUpNext() }
    fun cancelUpNext() { (service ?: PlaybackService.currentInstance)?.cancelUpNext() }

    private val _neighbours = MutableStateFlow(Neighbours())
    val neighbours: StateFlow<Neighbours> = _neighbours.asStateFlow()

    val playerEngine: PlayerEngine
        get() = service?.playerEngine ?: PlaybackService.getOrCreateEngine()

    private var serviceObservationJob: Job? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = (binder as? PlaybackService.LocalBinder)?.service ?: return
            service = s
            Log.i("VP", "PlayerViewModel onServiceConnected")
            PerfLog.mark("service-connected")
            serviceObservationJob?.cancel()
            serviceObservationJob = viewModelScope.launch {
                launch {
                    combine(s.currentPath, s.currentVideoTitle) { path, title -> path?.let { NowPlaying(it, title) } }
                        .collect { _nowPlaying.value = it }
                }
                launch {
                    s.neighbours.collect { _neighbours.value = Neighbours(it.previous, it.next) }
                }
                launch {
                    s.sleepTimer.collect { _sleepTimer.value = it }
                }
                launch {
                    s.resumedFrom.collect { _resumedFrom.value = it }
                }
                launch {
                    s.upNext.collect { _upNext.value = it }
                }
                launch {
                    s.bookmarks.collect { _bookmarks.value = it }
                }
                launch {
                    s.folderShow.collect { _folderShow.value = it }
                }
            }
            pendingOpen?.let { req ->
                pendingOpen = null
                s.openVideo(
                    req.path, req.sizeBytes, req.identityKey, req.folderKey,
                    req.startFromBeginning, req.playAfterLoad, req.title,
                    req.playbackConfig, req.shaderPreset, req.startPositionOverride, netHints = req.netHints
                )
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.i("VP", "PlayerViewModel onServiceDisconnected")
            serviceObservationJob?.cancel()
            serviceObservationJob = null
            service = null
        }
    }

    init {
        // P7-02: open the Room database now (IO) so the first per-file/folder query in the service
        // does not pay for it after the service has connected.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                AppDatabase.getInstance(application).openHelper.writableDatabase
            } catch (e: Exception) {
                Log.w("VP", "Room warm-up failed: ${e.message}")
            }
        }
        viewModelScope.launch {
            appSettingsRepository.appSettingsFlow
                .map { it.backgroundAudio }
                .distinctUntilChanged()
                .collect { backgroundAudioEnabled = it }
        }

        val intent = Intent(application, PlaybackService::class.java)
        // A benchmark run only binds: startForegroundService would force a notification. The service
        // answers every startForegroundService with startForeground whatever the flag says later.
        if (ForegroundStartPolicy.shouldStartForegroundService(PlaybackService.benchmarkRun)) {
            try {
                ContextCompat.startForegroundService(application, intent)
            } catch (e: Exception) {
                Log.w("VP", "Failed to startForegroundService: ${e.message}")
            }
        }
        try {
            isBound = application.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            Log.i("VP", "bindService result: $isBound")
        } catch (e: Exception) {
            Log.e("VP", "Failed to bindService: ${e.message}", e)
        }
    }

    fun isBackgroundAudioEnabled(): Boolean =
        service?.isBackgroundAudioEnabled() ?: backgroundAudioEnabled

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
        netHints: NetHints? = null
    ) {
        _nowPlaying.value = NowPlaying(path, title ?: File(path).name)
        val active = service ?: PlaybackService.currentInstance
        if (active != null) {
            active.openVideo(path, sizeBytes, identityKey, folderKey, startFromBeginning, playAfterLoad, title, playbackConfig, shaderPreset, startPositionOverride, netHints = netHints)
        } else {
            pendingOpen = PendingOpen(path, sizeBytes, identityKey, folderKey, startFromBeginning, playAfterLoad, title, playbackConfig, shaderPreset, startPositionOverride, netHints)
        }
    }

    /** Quality/efficient switch (and renderer re-resolve) on the service-owned engine. */
    fun togglePlaybackMode() = resolveAgain { engine, renderer, vulkan -> engine.togglePlaybackMode(renderer, vulkan) }

    /** The current file only; Settings > Playback decides for the next ones. */
    fun setDecoder(decoder: DecoderChoice) =
        resolveAgain { engine, renderer, vulkan -> engine.setDecoder(decoder, renderer, vulkan) }

    private fun resolveAgain(apply: (PlayerEngine, RendererSetting, Boolean) -> Unit) {
        val engine = playerEngine
        // IO: settings, gpu-api list and the Vulkan driver cache. The user's renderer setting
        // (e.g. OpenGL ES) and remembered per-format Vulkan failures must hold for the toggle too.
        viewModelScope.launch(Dispatchers.IO) {
            val setting = when (appSettingsRepository.appSettingsFlow.first().renderer) {
                RendererOption.AUTO -> RendererSetting.AUTO
                RendererOption.VULKAN -> RendererSetting.VULKAN
                RendererOption.OPENGL -> RendererSetting.GLES
            }
            val libMpvHasVulkan = engine.availableGpuApis.ifEmpty { PlayerEngine.getGpuApiChoices() }
                .any { it.equals("vulkan", ignoreCase = true) }
            val vulkanAvailable = VulkanDriverCache.isVulkanAvailable(
                getApplication(), engine.currentFormat, libMpvHasVulkan
            )
            apply(engine, setting, vulkanAvailable)
        }
    }

    fun skipToNeighbour(forward: Boolean) {
        (service ?: PlaybackService.currentInstance)?.skipToNeighbour(forward)
    }

    fun setAudioTrack(trackId: Int?) {
        (service ?: PlaybackService.currentInstance)?.setAudioTrack(trackId)
    }

    fun setSubtitleTrack(trackId: Int?) {
        (service ?: PlaybackService.currentInstance)?.setSubtitleTrack(trackId)
    }

    fun loadSubtitleFile(uri: Uri) {
        (service ?: PlaybackService.currentInstance)?.loadSubtitleFile(uri)
    }

    fun setSpeed(speed: Double) {
        (service ?: PlaybackService.currentInstance)?.setSpeed(speed)
    }

    fun persistSpeed(speed: Double) {
        (service ?: PlaybackService.currentInstance)?.persistSpeed(speed)
    }

    fun setSubDelay(ms: Int) {
        (service ?: PlaybackService.currentInstance)?.setSubDelay(ms)
    }

    fun setAudioDelay(ms: Int) {
        (service ?: PlaybackService.currentInstance)?.setAudioDelay(ms)
    }

    fun setDeinterlace(on: Boolean) {
        (service ?: PlaybackService.currentInstance)?.setDeinterlace(on)
    }

    fun setAspect(aspect: String?) {
        (service ?: PlaybackService.currentInstance)?.setAspect(aspect)
    }

    fun saveCurrentPosition() {
        (service ?: PlaybackService.currentInstance)?.saveCurrentPosition()
    }

    override fun onCleared() {
        Log.i("VP", "PlayerViewModel onCleared")
        serviceObservationJob?.cancel()
        serviceObservationJob = null
        if (isBound) {
            try {
                getApplication<Application>().unbindService(serviceConnection)
            } catch (e: Exception) {
                Log.w("VP", "Failed to unbindService: ${e.message}")
            }
            isBound = false
        }
        service = null
        super.onCleared()
    }
}
