package com.vibeplayer.ui.player

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.R
import com.vibeplayer.data.db.Bookmark
import com.vibeplayer.net.Dlna
import com.vibeplayer.net.TvCast
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.playback.SleepTimer
import com.vibeplayer.player.Chapter
import com.vibeplayer.player.Chapters
import com.vibeplayer.player.Equalizer
import com.vibeplayer.player.PictureAdjust
import com.vibeplayer.player.PlaybackMode
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.FormatProfileTable
import com.vibeplayer.player.PlaybackTuning
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.PlayerState
import com.vibeplayer.player.Renderer
import com.vibeplayer.player.ShaderPreset
import com.vibeplayer.player.SubtitleStyle
import com.vibeplayer.player.Track
import com.vibeplayer.ui.common.VibeIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import java.io.File

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag

@Composable
fun PlayerControls(
    playerEngine: PlayerEngine,
    playerState: PlayerState,
    videoPath: String,
    controlsVisible: Boolean,
    onBack: () -> Unit,
    onToggleDebug: () -> Unit = {},
    onResetInactivity: () -> Unit = {},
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

    // Auto-hide controls after 3 seconds of inactivity (paused while sheet is open)
    LaunchedEffect(controlsVisible, playerState.paused, anySheetOpen) {
        if (controlsVisible && !playerState.paused && !anySheetOpen) {
            interactionEvents.collectLatest { timestamp ->
                if (timestamp != Long.MAX_VALUE) {
                    delay(3000)
                    onHideControls()
                }
            }
        }
    }

    val title = remember(videoPath) {
        if (videoPath.isNotEmpty()) {
            File(videoPath).name
        } else {
            "Video Player"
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
            Box(
                modifier = Modifier.fillMaxSize()
            ) {
                // Background touch interceptor: consumes all gestures
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                                while (true) {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                    if (event.changes.none { it.pressed }) break
                                }
                            }
                        }
                )

                // Unlock button
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 28.dp, start = 28.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xCC1E1E1E))
                        .clickable { onToggleLock() }
                        .semantics {
                            contentDescription = "unlock"
                            testTag = "unlock"
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VibeIcon(R.drawable.ic_lock, size = 22.dp, tint = Color.White)
                        Text(
                            text = "Unlock",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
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
                    // Top Bar: Back button + Title
                    TrackRecomposition("TopBar")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopStart)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0xCC000000), Color.Transparent)
                                )
                            )
                            .padding(horizontal = 16.dp, vertical = 24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BarIcon(R.drawable.ic_arrow_back, "back", onBack, size = 26.dp)

                        Spacer(modifier = Modifier.width(8.dp))

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onLongPress = {
                                            interactionEvents.value = System.currentTimeMillis()
                                            onToggleDebug()
                                        }
                                    )
                                }
                        ) {
                            Text(
                                text = title,
                                color = Color.White,
                                // Portrait has little width: two smaller lines still show the episode number.
                                fontSize = if (compactBar) 14.sp else 18.sp,
                                lineHeight = if (compactBar) 18.sp else 24.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = if (compactBar) 2 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            // P4-15: current chapter, small, under the file name.
                            if (currentChapterTitle != null) {
                                Text(
                                    text = currentChapterTitle,
                                    color = Color(0xFFCCCCCC),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.semantics {
                                        contentDescription = "current_chapter"
                                        testTag = "current_chapter"
                                    }
                                )
                            }
                        }

                        if (playerState.fallback) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "SW FALLBACK",
                                color = Color(0xFFFF5252),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .background(Color(0x33FF0000), shape = CircleShape)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

                        val accent = MaterialTheme.colorScheme.primary
                        val quality = playerEngine.playbackConfig.mode == PlaybackMode.QUALITY
                        if (!compactBar) {
                            Spacer(modifier = Modifier.width(8.dp))
                            BarChip(if (quality) "QUALITY" else "EFFICIENT", "quality_mode", selected = quality) {
                                touched()
                                onToggleMode?.invoke()
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            BarChip(HoldGesture.label(playerState.speed), "speed", selected = playerState.speed != 1.0) {
                                touched()
                                panel = Panel.SPEED
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            if (chapters.size >= 2) BarIcon(R.drawable.ic_toc, "chapters", { panel = Panel.CHAPTERS })
                        }
                        BarIcon(R.drawable.ic_audiotrack, "audio", { panel = Panel.AUDIO })
                        BarIcon(
                            R.drawable.ic_subtitles, "sub", { panel = Panel.SUBTITLES },
                            tint = if (playerState.selectedSubTrackId != null) accent else Color.White
                        )
                        if (!compactBar) {
                            BarIcon(R.drawable.ic_aspect_ratio, "aspect", {
                                touched()
                                onCycleAspect?.invoke()
                            })
                            BarIcon(R.drawable.ic_pip, "pip", {
                                touched()
                                onEnterPip()
                            })
                        }
                        BarIcon(
                            R.drawable.ic_more_vert, "more", { panel = Panel.MORE },
                            tint = if (sleepTimer != null || playerState.abLoopAMs != null || playerState.loopFile) accent else Color.White
                        )
                        BarIcon(R.drawable.ic_lock, "lock", {
                            touched()
                            onToggleLock()
                        }, size = 22.dp)
                    }

                // Previous / play-pause / next, grouped in the center like a video-player remote.
                TrackRecomposition("CenterControls")
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    IconButton(
                        onClick = {
                            interactionEvents.value = System.currentTimeMillis()
                            onSkipPrevious()
                        },
                        enabled = canSkipPrevious,
                        modifier = Modifier
                            .size(56.dp)
                            .background(Color(0x88000000), shape = CircleShape)
                            .semantics {
                                contentDescription = "prev"
                                testTag = "prev"
                            }
                    ) {
                        VibeIcon(R.drawable.ic_previous, size = 34.dp, tint = Color.White.copy(alpha = if (canSkipPrevious) 1f else 0.35f))
                    }

                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .background(Color(0x88000000), shape = CircleShape)
                            .clickable {
                                interactionEvents.value = System.currentTimeMillis()
                                playerEngine.togglePause()
                            }
                            .semantics {
                                contentDescription = "play_pause"
                                testTag = "play_pause"
                                stateDescription = if (playerState.paused) "Paused" else "Playing"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        VibeIcon(
                            if (playerState.paused) R.drawable.ic_play_arrow else R.drawable.ic_pause,
                            size = 46.dp,
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = {
                            interactionEvents.value = System.currentTimeMillis()
                            onSkipNext()
                        },
                        enabled = canSkipNext,
                        modifier = Modifier
                            .size(56.dp)
                            .background(Color(0x88000000), shape = CircleShape)
                            .semantics {
                                contentDescription = "next"
                                testTag = "next"
                            }
                    ) {
                        VibeIcon(R.drawable.ic_next, size = 34.dp, tint = Color.White.copy(alpha = if (canSkipNext) 1f else 0.35f))
                    }
                }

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
                        interactionEvents.value = System.currentTimeMillis()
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
private enum class Panel { AUDIO, SUBTITLES, SUBTITLE_STYLE, SYNC, BOOKMARKS, CHAPTERS, EQUALIZER, QUEUE, SPEED, MORE, TV }

/** A button of the player's top bar. */
@Composable
private fun BarIcon(
    @DrawableRes icon: Int,
    tag: String,
    onClick: () -> Unit,
    size: Dp = 24.dp,
    tint: Color = Color.White
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).semantics {
            contentDescription = tag
            testTag = tag
        }
    ) { VibeIcon(icon, size = size, tint = tint) }
}

/** A text button of the player's top bar, in the accent colour when it is not at its default. */
@Composable
private fun BarChip(text: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Color(0x22FFFFFF))
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = tag
                testTag = tag
            }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) accent else Color.White)
    }
}

/** The label at the right of the seek bar: the length, or the time left at [positionSeconds]. */
internal fun endTimeLabel(positionSeconds: Long, durationMs: Long, remaining: Boolean): String =
    if (!remaining || durationMs <= 0L) formatTime(durationMs)
    else "-" + formatTime((durationMs / 1000 - positionSeconds).coerceAtLeast(0L) * 1000)

fun formatTime(millis: Long): String {
    return formatTimeSeconds((millis / 1000).coerceAtLeast(0))
}

private fun formatTimeSeconds(totalSeconds: Long): String {
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    }
}

@Composable
private fun SeekControls(
    positionFlow: StateFlow<Long>,
    durationMs: Long,
    showRemaining: Boolean,
    onToggleRemaining: () -> Unit,
    chapters: List<Chapter>,
    paused: Boolean,
    onFrameStep: (forward: Boolean) -> Unit,
    onSeekProgress: (Long) -> Unit,
    onSeekFinished: (Long) -> Unit,
    onScrubbingChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    TrackRecomposition("SeekControls")
    // Read only inside derivedStateOf: SeekControls recomposes once per second, not per position update.
    val positionState = positionFlow.collectAsState()
    val positionSeconds by remember(positionState) { derivedStateOf { positionState.value / 1000 } }
    var userSeeking by remember { mutableStateOf(false) }
    var seekProgress by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(colors = listOf(Color.Transparent, Color(0xCC000000))))
            .padding(horizontal = 16.dp, vertical = 20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shownSeconds = if (userSeeking) (seekProgress * durationMs / 1000).toLong() else positionSeconds
            Text(
                text = formatTimeSeconds(shownSeconds),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            // Frame by frame while paused (mpv frame-back-step / frame-step).
            if (paused) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FrameStepButton(R.drawable.ic_navigate_before, "frame_back") { onFrameStep(false) }
                    FrameStepButton(R.drawable.ic_navigate_next, "frame_forward") { onFrameStep(true) }
                }
            }
            Text(
                text = endTimeLabel(shownSeconds, durationMs, showRemaining),
                color = Color(0xFFCCCCCC),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onToggleRemaining)
                    .semantics {
                        contentDescription = "duration"
                        testTag = "duration"
                    }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        VideoSeekBar(
            positionFlow = positionFlow,
            durationMs = durationMs,
            chapters = chapters,
            onSeekProgress = { targetMs ->
                userSeeking = true
                if (durationMs > 0L) seekProgress = (targetMs.toFloat() / durationMs).coerceIn(0f, 1f)
                onScrubbingChanged(true)
                onSeekProgress(targetMs)
            },
            onSeekFinished = { targetMs ->
                onSeekFinished(targetMs)
                userSeeking = false
                onScrubbingChanged(false)
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = "seek_bar"
                    testTag = "seek_bar"
                }
        )
    }
}


@Composable
private fun FrameStepButton(@DrawableRes icon: Int, tag: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0x33FFFFFF))
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = tag
                testTag = tag
            }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        VibeIcon(icon, size = 20.dp, tint = Color.White)
    }
}
