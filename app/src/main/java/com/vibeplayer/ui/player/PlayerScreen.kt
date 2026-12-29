package com.vibeplayer.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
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
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.player.DirectOutput
import com.vibeplayer.player.Log
import com.vibeplayer.player.VolumeBoost
import com.vibeplayer.ui.theme.VibeTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** What the player screen shows of itself; the activity (keys, mini player, screen rotation) reads and changes it too. */
internal class PlayerScreenState {
    var controlsVisible by mutableStateOf(true)
    var isLocked by mutableStateOf(false)
    var statsVisible by mutableStateOf(false)

    /** A panel takes the keys. */
    var panelOpen by mutableStateOf(false)
    val inPip = MutableStateFlow(false)

    /** Rotate button in the More sheet; Auto follows the video. For this player screen only. */
    val rotation = MutableStateFlow(RotationMode.AUTO)

    var aspect by mutableStateOf("")
        private set
    var aspectShownAt by mutableStateOf(0L)
        private set

    fun showAspect(name: String) {
        aspect = name
        aspectShownAt = System.currentTimeMillis()
    }
}

/** The video with its gestures, controls and cards; what needs the activity itself is asked of it. */
@Composable
internal fun PlayerScreen(
    viewModel: PlayerViewModel,
    ui: PlayerScreenState,
    volume: VolumeControl,
    title: String,
    brightness: () -> Float,
    onBrightness: (Float) -> Unit,
    onClose: () -> Unit,
    onEnterPip: () -> Unit,
    onSaveFrame: () -> Unit,
    onCycleAspect: () -> Unit,
    onLoadSubtitle: () -> Unit
) {
    val playerEngine = viewModel.playerEngine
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
    val rotation by ui.rotation.collectAsState()
    LaunchedEffect(volumeBoostMax) { volume.limitBoost(volumeBoostMax) }

    val isInPip by ui.inPip.collectAsState()
    val pinControls by PlayerActivity.pinControlsFlow.collectAsState()
    LaunchedEffect(pinControls) {
        if (pinControls) ui.controlsVisible = true
    }
    // A pause tapped while the controls were already fading out (the 3 s auto-hide) left the player
    // paused with no controls (devcheck p11_frame_step, 2026-10-23): pausing shows them.
    LaunchedEffect(playerState.paused) {
        if (playerState.paused && !ui.isLocked) ui.controlsVisible = true
    }
    var showAspectIndicator by remember { mutableStateOf(false) }
    LaunchedEffect(ui.aspectShownAt) {
        if (ui.aspectShownAt > 0L) {
            showAspectIndicator = true
            delay(1200)
            showAspectIndicator = false
        }
    }

    BackHandler(enabled = ui.statsVisible && !ui.isLocked && !isInPip) {
        Log.i("VP", "Back press: dismiss debug overlay")
        ui.statsVisible = false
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
                        isLocked = ui.isLocked,
                        gesturesEnabled = gesturesEnabled,
                        skipSeconds = skipSeconds,
                        currentBrightness = brightness,
                        onBrightnessChanged = onBrightness,
                        volumeFlow = volume.level,
                        maxVolume = VolumeBoost.totalLevels(volume.systemMax, volumeBoostMax),
                        triggerVolumeIndicatorFlow = volume.changed,
                        onVolumeChanged = volume::set,
                        volumePercent = { level -> VolumeBoost.percent(level, volume.systemMax, volumeBoostMax) },
                        getCurrentPositionMs = { playerEngine.currentPositionMs() },
                        durationMs = playerState.durationMs,
                        video = activePath,
                        zoomState = playerEngine.zoomState,
                        onZoom = playerEngine::setZoom,
                        pictureSize = { screen ->
                            DirectOutput.size(playerState.aspect, playerState.videoWidth, playerState.videoHeight, screen.width, screen.height)
                        },
                        onResetZoom = { playerEngine.resetZoomAndPan() },
                        onSeekRelative = { deltaSec, exact -> playerEngine.seekRelative(deltaSec, exact) },
                        onSeekTo = { playerEngine.seekTo(it, exact = true) },
                        holdSpeed = { viewModel.holdSpeed.value },
                        onHoldStart = { playerEngine.setSpeedOverride(it) },
                        onHoldEnd = { playerEngine.setSpeedOverride(null) },
                        onSingleTap = { ui.controlsVisible = !ui.controlsVisible },
                        onDoubleTap = { ui.controlsVisible = false }
                    )

                    PlayerControls(
                        playerEngine = playerEngine,
                        playerState = playerState,
                        title = title,
                        controlsVisible = ui.controlsVisible,
                        isLocked = ui.isLocked,
                        onToggleLock = {
                            ui.isLocked = !ui.isLocked
                            Log.i("VP", "Lock toggled: isLocked=${ui.isLocked}")
                            if (ui.isLocked) ui.controlsVisible = false
                        },
                        onBack = onClose,
                        onToggleDebug = { ui.statsVisible = !ui.statsVisible },
                        onHideControls = { if (!pinControls) ui.controlsVisible = false },
                        onEnterPip = onEnterPip,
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
                        onSaveFrame = onSaveFrame,
                        onPlayOnTv = { viewModel.playOnTv(it) },
                        onSetDeinterlace = { viewModel.setDeinterlace(it) },
                        onPanelOpen = { ui.panelOpen = it },
                        onSetDecoder = { viewModel.setDecoder(it) },
                        nightMode = nightMode,
                        onToggleNightMode = { viewModel.setNightMode(!nightMode) },
                        sleepTimer = sleepTimer,
                        onSetSleepTimer = { viewModel.setSleepTimer(it) },
                        rotationMode = rotation,
                        onCycleRotation = { ui.rotation.value = rotation.next() },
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
                        onCycleAspect = onCycleAspect,
                        onLoadSubtitle = onLoadSubtitle,
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.displayCutout)
                    )

                    PlayerNotice(waiting = playerState.opening || playerState.buffering, error = playerState.error?.let { playErrorText(it, activePath) })
                    if (!ui.isLocked) {
                        ResumeChip(
                            info = resumedFrom,
                            covered = ui.panelOpen,
                            onStartOver = { viewModel.startOver() },
                            modifier = Modifier.align(Alignment.BottomStart).aboveTheControls()
                        )
                        UpNextCard(
                            upNext = upNext,
                            onPlayNow = { viewModel.playUpNext() },
                            onCancel = { viewModel.cancelUpNext() },
                            modifier = Modifier.align(Alignment.BottomEnd).aboveTheControls()
                        )
                        ChapterSkipButton(
                            chapters = playerState.chapters,
                            currentChapter = playerState.currentChapter,
                            controlsVisible = ui.controlsVisible,
                            covered = ui.panelOpen,
                            onSkip = { playerEngine.skipChapter(it) },
                            modifier = Modifier.align(Alignment.BottomEnd).aboveTheControls()
                        )
                    }

                    AspectIndicator(
                        visible = showAspectIndicator,
                        aspect = ui.aspect,
                        modifier = Modifier.align(Alignment.Center)
                    )

                    if (ui.statsVisible) {
                        DebugOverlay(
                            playerEngine = playerEngine,
                            onClose = { ui.statsVisible = false },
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

/** Clear of the seek bar and its buttons. */
@Composable
private fun Modifier.aboveTheControls(): Modifier = windowInsetsPadding(WindowInsets.displayCutout).padding(start = 24.dp, end = 24.dp, bottom = 112.dp)
