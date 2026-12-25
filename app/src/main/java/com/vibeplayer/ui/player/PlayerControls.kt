package com.vibeplayer.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import com.vibeplayer.data.db.Bookmark
import com.vibeplayer.net.Dlna
import com.vibeplayer.net.TvCast
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.playback.SleepTimer
import com.vibeplayer.player.Chapters
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.Equalizer
import com.vibeplayer.player.FormatProfileTable
import com.vibeplayer.player.PictureAdjust
import com.vibeplayer.player.PlaybackMode
import com.vibeplayer.player.PlaybackTuning
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.PlayerState
import com.vibeplayer.player.Renderer
import com.vibeplayer.player.ShaderPreset
import com.vibeplayer.player.SubtitleStyle
import com.vibeplayer.player.Track
import com.vibeplayer.ui.common.shownFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

@Composable
fun PlayerControls(
    playerEngine: PlayerEngine,
    playerState: PlayerState,
    title: String,
    controlsVisible: Boolean,
    onBack: () -> Unit,
    onToggleDebug: () -> Unit = {},
    onHideControls: () -> Unit = {},
    isLocked: Boolean = false,
    onToggleLock: () -> Unit = {},
    onEnterPip: () -> Unit = {},
    canSkipPrevious: Boolean = false,
    canSkipNext: Boolean = false,
    onSkipPrevious: () -> Unit = {},
    onSkipNext: () -> Unit = {},
    onSelectAudioTrack: ((Int?) -> Unit)? = null,
    onSelectSubTrack: ((Int?) -> Unit)? = null,
    onSelectSpeed: ((Double) -> Unit)? = null,
    onPersistSpeed: ((Double) -> Unit)? = null,
    onSetSubDelay: ((Int) -> Unit)? = null,
    onSetAudioDelay: ((Int) -> Unit)? = null,
    onCycleAspect: (() -> Unit)? = null,
    onToggleMode: (() -> Unit)? = null,
    onSaveFrame: (() -> Unit)? = null,
    onPlayOnTv: ((Dlna.Server) -> Unit)? = null,
    onSetDeinterlace: (Boolean) -> Unit = {},
    onPanelOpen: (Boolean) -> Unit = {},
    onSetDecoder: ((DecoderChoice) -> Unit)? = null,
    onLoadSubtitle: (() -> Unit)? = null,
    nightMode: Boolean = false,
    onToggleNightMode: (() -> Unit)? = null,
    sleepTimer: SleepTimer? = null,
    onSetSleepTimer: (SleepTimer?) -> Unit = {},
    rotationMode: RotationMode = RotationMode.AUTO,
    onCycleRotation: () -> Unit = {},
    pictureAdjust: PictureAdjust = PictureAdjust(),
    onPreviewPicture: (PictureAdjust) -> Unit = {},
    onSavePicture: (PictureAdjust) -> Unit = {},
    equalizer: Equalizer = Equalizer(),
    onPreviewEqualizer: (Equalizer) -> Unit = {},
    onSaveEqualizer: (Equalizer) -> Unit = {},
    bookmarks: List<Bookmark> = emptyList(),
    onAddBookmark: (() -> Unit)? = null,
    onDeleteBookmark: (Bookmark) -> Unit = {},
    folderShow: FolderShowControls? = null,
    onSelectShader: ((ShaderPreset) -> Unit)? = null,
    showRemainingTime: Boolean = false,
    onToggleRemainingTime: () -> Unit = {},
    subtitleStyle: SubtitleStyle = SubtitleStyle(),
    onSaveSubtitleStyle: ((SubtitleStyle) -> Unit)? = null,
    onSelectSecondSub: ((Track?) -> Unit)? = null,
    queue: List<PlayQueue.Item> = emptyList(),
    onPlayQueued: (PlayQueue.Item) -> Unit = {},
    modifier: Modifier = Modifier.windowInsetsPadding(WindowInsets.displayCutout)
) {
    TrackRecomposition("PlayerControls")
    val interactionEvents = remember { MutableStateFlow(System.currentTimeMillis()) }

    DisposableEffect(playerEngine) {
        onDispose { playerEngine.setControlsVisible(false) }
    }

    // Sync visibility with PlayerEngine so time-pos is unobserved when hidden
    LaunchedEffect(controlsVisible) {
        playerEngine.setControlsVisible(controlsVisible)
        if (controlsVisible) {
            interactionEvents.value = System.currentTimeMillis()
        }
    }

    var panel by remember { mutableStateOf<Panel?>(null) }
    val tv by TvCast.shared.status.collectAsState()
    val shaderUi by playerEngine.shaderUi.collectAsState()

    val anySheetOpen = panel != null
    val touched = { interactionEvents.value = System.currentTimeMillis() }
    val closePanel = {
        panel = null
        touched()
    }
    BackHandler(enabled = anySheetOpen, onBack = closePanel)
    LaunchedEffect(anySheetOpen) { onPanelOpen(anySheetOpen) }

    val hideAfterMs = shownFor(3000L)
    // Auto-hide controls after 3 seconds of inactivity (paused while sheet is open)
    LaunchedEffect(controlsVisible, playerState.paused, anySheetOpen, hideAfterMs) {
        if (controlsVisible && !playerState.paused && !anySheetOpen) {
            interactionEvents.collectLatest { timestamp ->
                if (timestamp != Long.MAX_VALUE) {
                    delay(hideAfterMs)
                    onHideControls()
                }
            }
        }
    }

    val durationMs = playerState.durationMs
    // Portrait (narrow): mode, speed, chapters, aspect and mini player move to the More panel so the
    // bar keeps back, title, audio, subtitles, More and lock.
    val compactBar = LocalConfiguration.current.screenWidthDp < 600
    val chapters = playerState.chapters
    val currentChapterTitle = remember(chapters, playerState.currentChapter) {
        chapters.firstOrNull { it.index == playerState.currentChapter }?.let { Chapters.displayTitle(it) }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (isLocked) {
            LockedScreen(onToggleLock)
        } else {
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x44000000))
                ) {
                    PlayerTopBar(
                        title = title,
                        chapter = currentChapterTitle,
                        compact = compactBar,
                        state = playerState,
                        quality = playerEngine.playbackConfig.mode == PlaybackMode.QUALITY,
                        sleeping = sleepTimer != null,
                        onBack = onBack,
                        onToggleDebug = {
                            touched()
                            onToggleDebug()
                        },
                        onToggleMode = {
                            touched()
                            onToggleMode?.invoke()
                        },
                        onCycleAspect = {
                            touched()
                            onCycleAspect?.invoke()
                        },
                        onEnterPip = {
                            touched()
                            onEnterPip()
                        },
                        onToggleLock = {
                            touched()
                            onToggleLock()
                        },
                        onOpen = {
                            touched()
                            panel = it
                        },
                        modifier = Modifier.align(Alignment.TopStart)
                    )
                    CenterControls(
                        paused = playerState.paused,
                        canSkipPrevious = canSkipPrevious,
                        canSkipNext = canSkipNext,
                        onSkipPrevious = {
                            touched()
                            onSkipPrevious()
                        },
                        onTogglePause = {
                            touched()
                            playerEngine.togglePause()
                        },
                        onSkipNext = {
                            touched()
                            onSkipNext()
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                    SeekControls(
                        positionFlow = playerEngine.position,
                        durationMs = durationMs,
                        showRemaining = showRemainingTime,
                        onToggleRemaining = {
                            touched()
                            onToggleRemainingTime()
                        },
                        chapters = chapters,
                        paused = playerState.paused,
                        onFrameStep = { forward ->
                            touched()
                            playerEngine.frameStep(forward)
                        },
                        onSeekProgress = { playerEngine.seekTo(it, exact = false) },
                        onSeekFinished = { playerEngine.seekTo(it, exact = true) },
                        onScrubbingChanged = { scrubbing ->
                            interactionEvents.value = if (scrubbing) Long.MAX_VALUE else System.currentTimeMillis()
                        },
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }

            when (panel) {
                null -> Unit
                Panel.AUDIO -> AudioTrackSheet(
                    tracks = playerState.tracks,
                    selectedTrackId = playerState.selectedAudioTrackId,
                    onSelectTrack = { id -> onSelectAudioTrack?.invoke(id) ?: playerEngine.setAudioTrack(id) },
                    onDismiss = closePanel,
                    nightMode = nightMode,
                    onToggleNightMode = onToggleNightMode,
                    equalizerOn = equalizer.isActive,
                    onOpenEqualizer = { panel = Panel.EQUALIZER }
                )
                Panel.SUBTITLES -> SubtitleTrackSheet(
                    tracks = playerState.tracks,
                    selectedTrackId = playerState.selectedSubTrackId,
                    onSelectTrack = { id -> onSelectSubTrack?.invoke(id) ?: playerEngine.setSubtitleTrack(id) },
                    onDismiss = closePanel,
                    onOpenSync = { panel = Panel.SYNC },
                    onSubSeek = { next -> playerEngine.subSeek(next) },
                    onLoadSubtitle = onLoadSubtitle,
                    onOpenStyle = if (onSaveSubtitleStyle != null) ({ panel = Panel.SUBTITLE_STYLE }) else null,
                    secondTrackId = playerState.secondSubTrackId,
                    onSelectSecond = onSelectSecondSub
                )
                Panel.SUBTITLE_STYLE -> SubtitleStyleSheet(
                    value = subtitleStyle,
                    onPreview = { playerEngine.setSubtitleStyle(it) },
                    onSave = { onSaveSubtitleStyle?.invoke(it) },
                    onDismiss = closePanel
                )
                Panel.SYNC -> SyncSheet(
                    subDelayMs = playerState.subDelayMs,
                    audioDelayMs = playerState.audioDelayMs,
                    onSubDelay = { ms -> onSetSubDelay?.invoke(ms) ?: playerEngine.setSubDelay(ms) },
                    onAudioDelay = { ms -> onSetAudioDelay?.invoke(ms) ?: playerEngine.setAudioDelay(ms) },
                    onDismiss = closePanel
                )
                Panel.BOOKMARKS -> BookmarkSheet(
                    bookmarks = bookmarks,
                    onAdd = { onAddBookmark?.invoke() },
                    onJump = { playerEngine.seekTo(it.positionMs, exact = true) },
                    onDelete = onDeleteBookmark,
                    onDismiss = closePanel
                )
                Panel.CHAPTERS -> ChapterSheet(
                    chapters = chapters,
                    currentChapter = playerState.currentChapter,
                    onSelectChapter = { playerEngine.seekToChapter(it) },
                    onDismiss = closePanel
                )
                Panel.EQUALIZER -> EqualizerSheet(
                    value = equalizer,
                    onPreview = onPreviewEqualizer,
                    onSave = onSaveEqualizer,
                    onDismiss = closePanel
                )
                Panel.QUEUE -> QueueSheet(items = queue, onPlay = onPlayQueued, onDismiss = closePanel)
                Panel.TV -> TvSheet(tv, onPlay = { onPlayOnTv?.invoke(it) }, onDismiss = closePanel)
                Panel.SPEED -> SpeedSheet(
                    currentSpeed = playerState.speed,
                    onSpeedChanged = { speed -> onSelectSpeed?.invoke(speed) ?: playerEngine.setSpeed(speed) },
                    onSpeedChangeFinished = { speed -> onPersistSpeed?.invoke(speed) },
                    onDismiss = closePanel
                )
                Panel.MORE -> {
                    val quality = playerEngine.playbackConfig.mode == PlaybackMode.QUALITY
                    MoreSheet(
                        sleepTimer = sleepTimer,
                        onSetSleepTimer = onSetSleepTimer,
                        abLoopAMs = playerState.abLoopAMs,
                        abLoopBMs = playerState.abLoopBMs,
                        onCycleAbLoop = { playerEngine.cycleAbLoop() },
                        loopFile = playerState.loopFile,
                        onToggleLoopFile = { playerEngine.setLoopFile(!playerState.loopFile) },
                        rotationMode = rotationMode,
                        onCycleRotation = onCycleRotation,
                        onDismiss = closePanel,
                        pictureAdjust = pictureAdjust,
                        onPreviewPicture = onPreviewPicture,
                        onSavePicture = onSavePicture,
                        bookmarkCount = bookmarks.size,
                        onOpenBookmarks = if (onAddBookmark != null) ({ panel = Panel.BOOKMARKS }) else null,
                        queueSize = queue.size,
                        onOpenQueue = { panel = Panel.QUEUE },
                        folderShow = folderShow,
                        decoder = onSetDecoder?.let { set ->
                            DecoderControls.of(
                                hwdec = playerState.hwdecCurrent,
                                config = playerEngine.currentResolvedConfig,
                                format = playerEngine.currentFormat,
                                tooLargeToCopy = playerState.videoWidth.toLong() * playerState.videoHeight > FormatProfileTable.COPY_LIMIT_PIXELS,
                                device = PlaybackTuning.device,
                                onSet = set
                            )
                        },
                        deinterlace = playerState.deinterlace,
                        // Interlaced video ends at 1080i; larger frames cannot take the way through memory.
                        onSetDeinterlace = if (maxOf(playerState.videoWidth, playerState.videoHeight) > 1920) null else onSetDeinterlace,
                        onSaveFrame = onSaveFrame,
                        tvName = tv?.tv?.name,
                        onOpenTv = if (onPlayOnTv != null) ({ panel = Panel.TV }) else null,
                        shaders = onSelectShader?.let { select ->
                            ShaderControls(
                                ui = shaderUi,
                                qualityMode = quality,
                                vulkan = playerEngine.playbackConfig.renderer == Renderer.VULKAN,
                                onSelect = select,
                                onCompare = { playerEngine.setShaderCompare(it) },
                                onSwitchToQuality = onToggleMode
                            )
                        },
                        quickActions = if (!compactBar) emptyList() else buildList {
                            add(QuickAction("Speed ${HoldGesture.label(playerState.speed)}", "speed", selected = playerState.speed != 1.0) {
                                panel = Panel.SPEED
                            })
                            if (chapters.size >= 2) add(QuickAction("Chapters", "chapters") { panel = Panel.CHAPTERS })
                            add(QuickAction("Aspect: ${playerState.aspect ?: "fit"}", "aspect") { onCycleAspect?.invoke() })
                            add(QuickAction("Mini player", "pip") {
                                panel = null
                                onEnterPip()
                            })
                            add(QuickAction(if (quality) "Quality" else "Efficient", "quality_mode", selected = quality) { onToggleMode?.invoke() })
                        }
                    )
                }
            }
        }
    }
}

/** The panels over the video; one at a time. */
internal enum class Panel { AUDIO, SUBTITLES, SUBTITLE_STYLE, SYNC, BOOKMARKS, CHAPTERS, EQUALIZER, QUEUE, SPEED, MORE, TV }
