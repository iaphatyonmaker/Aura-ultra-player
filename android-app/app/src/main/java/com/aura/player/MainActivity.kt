package com.aura.ultraplayer

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BgDark = Color(0xFF0A0B0E)
private val DrawerGlassBg = Color(0xFF141720).copy(alpha = 0.88f)
private val PillGlassStart = Color(0xFF232734).copy(alpha = 0.92f)
private val PillGlassEnd = Color(0xFF171922).copy(alpha = 0.95f)
private val CardGlassStart = Color(0xFFFFFFFF).copy(alpha = 0.08f)
private val CardGlassEnd = Color(0xFFFFFFFF).copy(alpha = 0.025f)
private val SubtleBorder = Color(0xFFFFFFFF).copy(alpha = 0.12f)
private val TextPrimary = Color(0xFFF5F7FA)
private val TextSecondary = Color(0xFF9AA1AE)
private val SoftAccent = Color(0xFFD6E4F5)

private val EqBandLabels = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

private enum class LibrarySection(val title: String) {
    ACTUAL("Actual"),
    ALL_SONGS("Todas las canciones"),
    ALBUMS("Álbumes"),
    ARTISTS("Artistas"),
    GENRE("Género"),
    YEARS("Años"),
    PLAYLISTS("Listas de reproducción"),
    FOLDERS("Carpetas")
}

private data class TrackMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val artwork: ImageBitmap?
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val coreReady = AudioBridge.nativeInit()
        val precisionBits = if (coreReady) AudioBridge.nativeGetPrecisionBits() else 0

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AuraSwayInspiredApp(
                    coreReady = coreReady,
                    precisionBits = precisionBits
                )
            }
        }
    }
}

@Composable
fun AuraSwayInspiredApp(coreReady: Boolean, precisionBits: Int) {
    val context = LocalContext.current

    var isPlaying by remember { mutableStateOf(false) }
    var isShuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    var elapsedSeconds by remember { mutableDoubleStateOf(0.0) }
    var durationSeconds by remember { mutableDoubleStateOf(0.0) }
    var sampleRateHz by remember { mutableIntStateOf(0) }
    var trackFormat by remember { mutableStateOf("LOSSLESS") }
    var dspGain by remember { mutableFloatStateOf(1.0f) }
    val eqGainsDb = remember { mutableStateListOf(0f, 0f, 0f, 0f, 0f) }
    var showEqPanel by remember { mutableStateOf(false) }
    var isUserScrubbing by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf(listOf<Uri>()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var currentMetadata by remember {
        mutableStateOf(
            TrackMetadata(
                title = "Sin pista activa",
                artist = "",
                album = "",
                artwork = null
            )
        )
    }
    var isNowPlayingExpanded by remember { mutableStateOf(true) }
    var isDrawerOpen by remember { mutableStateOf(false) }
    var activeSection by remember { mutableStateOf(LibrarySection.ALL_SONGS) }

    fun updateDspGain(newGain: Float) {
        val clamped = newGain.coerceIn(0f, 1.5f)
        dspGain = clamped
        AudioBridge.nativeSetGain(clamped.toDouble())
    }

    fun updateEqBand(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in eqGainsDb.indices) return
        val clamped = gainDb.coerceIn(-12f, 12f)
        eqGainsDb[bandIndex] = clamped
        AudioBridge.nativeSetEqBand(bandIndex, clamped.toDouble())
    }

    fun resetEqBands() {
        for (i in eqGainsDb.indices) {
            eqGainsDb[i] = 0f
        }
        AudioBridge.nativeResetEq()
    }

    fun setPlaybackPlaying(play: Boolean) {
        if (play) {
            AudioBridge.nativePlay()
            isPlaying = true
        } else {
            AudioBridge.nativePause()
            isPlaying = false
        }
    }

    fun playIndex(idx: Int) {
        if (playlist.isEmpty() || idx !in playlist.indices) return
        val selectedUri = playlist[idx]
        currentIndex = idx
        currentMetadata = extractTrackMetadata(context, selectedUri)
        progress = 0f
        elapsedSeconds = 0.0
        val loaded = loadTrackInRust(context, selectedUri)
        if (loaded) {
            AudioBridge.nativeSetGain(dspGain.toDouble())
            for (i in eqGainsDb.indices) {
                AudioBridge.nativeSetEqBand(i, eqGainsDb[i].toDouble())
            }
            durationSeconds = AudioBridge.nativeGetDurationSeconds()
            sampleRateHz = AudioBridge.nativeGetSampleRate()
            trackFormat = detectAudioFormat(context, selectedUri)
            setPlaybackPlaying(true)
        } else {
            durationSeconds = 0.0
            sampleRateHz = 0
            trackFormat = "LOSSLESS"
            setPlaybackPlaying(false)
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            playlist = uris
            playIndex(0)
        }
    }

    LaunchedEffect(isPlaying, playlist.size, repeatMode, isUserScrubbing) {
        while (isPlaying) {
            delay(150L)
            if (isUserScrubbing) continue

            val realPos = AudioBridge.nativeGetPositionSeconds()
            val realDur = AudioBridge.nativeGetDurationSeconds()
            if (realDur > 0.0) {
                durationSeconds = realDur
            }

            elapsedSeconds = realPos
            if (durationSeconds > 0.0) {
                progress = (realPos / durationSeconds).toFloat().coerceIn(0f, 1f)
                if (realPos >= durationSeconds - 0.15 && playlist.isNotEmpty()) {
                    when (repeatMode) {
                        2 -> {
                            AudioBridge.nativeSeekToSeconds(0.0)
                            elapsedSeconds = 0.0
                            progress = 0f
                        }
                        1 -> playIndex((currentIndex + 1) % playlist.size)
                        else -> {
                            if (currentIndex < playlist.lastIndex) {
                                playIndex(currentIndex + 1)
                            } else {
                                setPlaybackPlaying(false)
                            }
                        }
                    }
                }
            } else {
                progress = ((realPos % 240.0) / 240.0).toFloat().coerceIn(0f, 1f)
            }
        }
    }

    fun skipNext() {
        if (playlist.isEmpty()) return
        val nextIndex = if (isShuffle && playlist.size > 1) {
            var next = playlist.indices.random()
            if (next == currentIndex) next = (currentIndex + 1) % playlist.size
            next
        } else {
            (currentIndex + 1) % playlist.size
        }
        playIndex(nextIndex)
    }

    fun skipPrevious() {
        if (playlist.isEmpty()) return
        if (elapsedSeconds > 3.0) {
            AudioBridge.nativeSeekToSeconds(0.0)
            progress = 0f
            elapsedSeconds = 0.0
        } else {
            val prevIndex = if (currentIndex > 0) currentIndex - 1 else playlist.lastIndex
            playIndex(prevIndex)
        }
    }

    val currentTrackName = remember(playlist, currentIndex, currentMetadata) {
        if (playlist.isEmpty()) {
            "Sin pista activa"
        } else {
            currentMetadata.title.ifBlank {
                playlist.getOrNull(currentIndex)
                    ?.lastPathSegment
                    ?.substringAfterLast('/')
                    ?: "Pista ${currentIndex + 1}"
            }
        }
    }

    val sampleRateKhzText = remember(sampleRateHz) {
        if (sampleRateHz > 0) {
            String.format(Locale.US, "%.1f kHz", sampleRateHz / 1000.0)
        } else {
            "--.- kHz"
        }
    }

    val audioSpecBadge = remember(playlist, trackFormat, sampleRateKhzText) {
        if (playlist.isEmpty()) "LOSSLESS" else "$trackFormat • $sampleRateKhzText"
    }

    val currentSubtitle = remember(
        playlist,
        currentIndex,
        currentMetadata,
        coreReady,
        precisionBits,
        trackFormat,
        sampleRateKhzText
    ) {
        if (playlist.isEmpty()) {
            if (coreReady) "Motor ${precisionBits}-Bit Float • Lossless" else "Toca la carpeta para cargar música"
        } else {
            val artistOrAlbum = listOf(currentMetadata.artist, currentMetadata.album)
                .filter { it.isNotBlank() }
                .joinToString(" — ")
            if (artistOrAlbum.isNotBlank()) {
                "$artistOrAlbum • $trackFormat • $sampleRateKhzText"
            } else {
                "Pista ${currentIndex + 1} de ${playlist.size} • $trackFormat • $sampleRateKhzText"
            }
        }
    }

    val ambientTransition = rememberInfiniteTransition(label = "bgBlur")
    val drift by ambientTransition.animateFloat(
        initialValue = -0.05f,
        targetValue = 0.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 10000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "drift"
    )

    val blurAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 0.28f else 0.14f,
        animationSpec = tween(durationMillis = 800),
        label = "blurAlpha"
    )

    val contentBlurRadius by animateDpAsState(
        targetValue = if (isDrawerOpen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 18.dp else 0.dp,
        animationSpec = tween(durationMillis = 240),
        label = "contentBlur"
    )

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BgDark)
                .blur(contentBlurRadius)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF283A5A).copy(alpha = blurAlpha), Color.Transparent),
                        center = Offset(size.width * (0.35f + drift), size.height * 0.25f),
                        radius = size.width * 0.95f
                    ),
                    radius = size.width * 0.95f,
                    center = Offset(size.width * (0.35f + drift), size.height * 0.25f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF3A3248).copy(alpha = blurAlpha * 0.7f), Color.Transparent),
                        center = Offset(size.width * (0.65f - drift), size.height * 0.78f),
                        radius = size.width * 0.90f
                    ),
                    radius = size.width * 0.90f,
                    center = Offset(size.width * (0.65f - drift), size.height * 0.78f)
                )
            }

            AnimatedContent(
                targetState = isNowPlayingExpanded,
                transitionSpec = {
                    if (targetState) {
                        (slideInVertically { it / 3 } + fadeIn(tween(260)))
                            .togetherWith(fadeOut(tween(180)))
                    } else {
                        fadeIn(tween(220))
                            .togetherWith(slideOutVertically { it / 3 } + fadeOut(tween(220)))
                    }
                },
                label = "playerSheetTransition"
            ) { expanded ->
                if (expanded) {
                    ExpandedNowPlayingScreen(
                        coreReady = coreReady,
                        precisionBits = precisionBits,
                        trackName = currentTrackName,
                        subtitle = currentSubtitle,
                        albumName = currentMetadata.album,
                        artwork = currentMetadata.artwork,
                        audioSpecBadge = audioSpecBadge,
                        isPlaying = isPlaying,
                        isShuffle = isShuffle,
                        repeatMode = repeatMode,
                        progress = progress,
                        elapsedSeconds = elapsedSeconds,
                        durationSeconds = durationSeconds,
                        dspGain = dspGain,
                        eqGainsDb = eqGainsDb,
                        showEqPanel = showEqPanel,
                        onToggleEqPanel = { showEqPanel = !showEqPanel },
                        onEqBandChange = { band, db -> updateEqBand(band, db) },
                        onResetEq = { resetEqBands() },
                        onDspGainChange = { updateDspGain(it) },
                        onScrubbingChange = { scrubbing -> isUserScrubbing = scrubbing },
                        onProgressChange = { newProg ->
                            progress = newProg
                            val effectiveDuration = if (durationSeconds > 0.0) durationSeconds else 240.0
                            elapsedSeconds = newProg * effectiveDuration
                        },
                        onSeekCommit = { finalProg ->
                            val effectiveDuration = if (durationSeconds > 0.0) durationSeconds else 240.0
                            val targetSec = finalProg * effectiveDuration
                            elapsedSeconds = targetSec
                            AudioBridge.nativeSeekToSeconds(targetSec)
                        },
                        onTogglePlay = { setPlaybackPlaying(!isPlaying) },
                        onSkipNext = { skipNext() },
                        onSkipPrevious = { skipPrevious() },
                        onToggleShuffle = { isShuffle = !isShuffle },
                        onCycleRepeat = { repeatMode = (repeatMode + 1) % 3 },
                        onOpenFiles = { filePicker.launch(arrayOf("audio/*")) },
                        onCollapse = { isNowPlayingExpanded = false }
                    )
                } else {
                    CollapsedHomeWithPillPlayer(
                        activeSection = activeSection,
                        playlist = playlist,
                        currentIndex = currentIndex,
                        currentTrackName = currentTrackName,
                        currentSubtitle = currentSubtitle,
                        artwork = currentMetadata.artwork,
                        isPlaying = isPlaying,
                        onOpenDrawer = { isDrawerOpen = true },
                        onSelectTrack = { idx -> playIndex(idx) },
                        onOpenFiles = { filePicker.launch(arrayOf("audio/*")) },
                        onTogglePlay = { setPlaybackPlaying(!isPlaying) },
                        onSkipNext = { skipNext() },
                        onExpand = { isNowPlayingExpanded = true }
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = isDrawerOpen,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(200))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.58f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { isDrawerOpen = false }
            )
        }

        AnimatedVisibility(
            visible = isDrawerOpen,
            enter = slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it } + fadeOut(tween(180))
        ) {
            BlurLibraryDrawer(
                selectedSection = activeSection,
                onSelectSection = { section ->
                    activeSection = section
                    isDrawerOpen = false
                    if (section == LibrarySection.ACTUAL) {
                        isNowPlayingExpanded = true
                    } else {
                        isNowPlayingExpanded = false
                    }
                    if (section == LibrarySection.FOLDERS) {
                        filePicker.launch(arrayOf("audio/*"))
                    }
                }
            )
        }
    }
}

@Composable
private fun BlurLibraryDrawer(
    selectedSection: LibrarySection,
    onSelectSection: (LibrarySection) -> Unit
) {
    val items = listOf(
        Triple(LibrarySection.ACTUAL, Icons.Outlined.PlayArrow, "Actual"),
        Triple(LibrarySection.ALL_SONGS, Icons.Outlined.MusicNote, "Todas las canciones"),
        Triple(LibrarySection.ALBUMS, Icons.Outlined.Album, "Álbumes"),
        Triple(LibrarySection.ARTISTS, Icons.Outlined.Mic, "Artistas"),
        Triple(LibrarySection.GENRE, Icons.Outlined.Audiotrack, "Género"),
        Triple(LibrarySection.YEARS, Icons.Outlined.CalendarToday, "Años"),
        Triple(LibrarySection.PLAYLISTS, Icons.Outlined.QueueMusic, "Listas de reproducción"),
        Triple(LibrarySection.FOLDERS, Icons.Outlined.FolderOpen, "Carpetas")
    )

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(292.dp)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        DrawerGlassBg,
                        Color(0xFF0E1017).copy(alpha = 0.94f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(SubtleBorder, Color.Transparent)),
                shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items.forEach { (section, icon, label) ->
            val isSelected = selectedSection == section
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isSelected) Color.White.copy(alpha = 0.12f) else Color.Transparent
                    )
                    .clickable { onSelectSection(section) }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (isSelected) TextPrimary else TextSecondary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(
                    text = label,
                    color = if (isSelected) TextPrimary else TextPrimary.copy(alpha = 0.85f),
                    fontSize = 15.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ThreeDotsMenuButton(onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var isHopping by remember { mutableStateOf(false) }

    val hop1 = remember { Animatable(0f) }
    val hop2 = remember { Animatable(0f) }
    val hop3 = remember { Animatable(0f) }
    val hops = listOf(hop1, hop2, hop3)

    Box(
        modifier = Modifier
            .size(44.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (isHopping) return@clickable
                isHopping = true
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch {
                    hops.forEachIndexed { idx, anim ->
                        launch {
                            delay(idx * 65L)
                            anim.animateTo(
                                targetValue = -6f,
                                animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)
                            )
                            anim.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                            )
                        }
                    }
                    delay(320L)
                    isHopping = false
                    onClick()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(3.5.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            hops.forEach { anim ->
                Box(
                    modifier = Modifier
                        .offset(y = anim.value.dp)
                        .size(4.2.dp)
                        .clip(CircleShape)
                        .background(TextPrimary)
                )
            }
        }
    }
}

@Composable
private fun ExpandedNowPlayingScreen(
    coreReady: Boolean,
    precisionBits: Int,
    trackName: String,
    subtitle: String,
    albumName: String,
    artwork: ImageBitmap?,
    audioSpecBadge: String,
    isPlaying: Boolean,
    isShuffle: Boolean,
    repeatMode: Int,
    progress: Float,
    elapsedSeconds: Double,
    durationSeconds: Double,
    dspGain: Float,
    eqGainsDb: List<Float>,
    showEqPanel: Boolean,
    onToggleEqPanel: () -> Unit,
    onEqBandChange: (Int, Float) -> Unit,
    onResetEq: () -> Unit,
    onDspGainChange: (Float) -> Unit,
    onScrubbingChange: (Boolean) -> Unit,
    onProgressChange: (Float) -> Unit,
    onSeekCommit: (Float) -> Unit,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenFiles: () -> Unit,
    onCollapse: () -> Unit
) {
    var dragY by remember { mutableFloatStateOf(0f) }
    val hasActiveEq = eqGainsDb.any { abs(it) > 0.05f }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragY += dragAmount
                        if (dragY > 85f) onCollapse()
                    }
                )
            }
            .padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CleanTouchBox(size = 44.dp, onClick = onCollapse) {
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = "Minimizar",
                    tint = TextPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (coreReady) "${precisionBits}-BIT DIRECT" else "HI-RES",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.4.sp
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (showEqPanel || hasActiveEq) SoftAccent.copy(alpha = 0.20f)
                            else Color.White.copy(alpha = 0.07f)
                        )
                        .border(
                            1.dp,
                            if (showEqPanel || hasActiveEq) SoftAccent.copy(alpha = 0.55f) else SubtleBorder,
                            CircleShape
                        )
                        .clickable { onToggleEqPanel() }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "EQ 5B",
                        color = if (showEqPanel || hasActiveEq) SoftAccent else TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp
                    )
                }
            }

            CleanTouchBox(size = 44.dp, onClick = onOpenFiles) {
                Icon(
                    imageVector = Icons.Outlined.FolderOpen,
                    contentDescription = "Carpetas",
                    tint = TextPrimary,
                    modifier = Modifier.size(23.dp)
                )
            }
        }

        if (showEqPanel) {
            Equalizer5BandCard(
                gainsDb = eqGainsDb,
                onBandChange = onEqBandChange,
                onReset = onResetEq
            )
        } else {
            SmokedArtworkCard(
                isPlaying = isPlaying,
                artwork = artwork,
                albumName = albumName
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = trackName,
                color = TextPrimary,
                fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                color = TextSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            ThinPrecisionScrubber(
                progress = progress,
                onScrubbingChange = onScrubbingChange,
                onProgressChange = onProgressChange,
                onSeekCommit = onSeekCommit
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val totalSecs = elapsedSeconds.toInt().coerceAtLeast(0)
                val durSecs = if (durationSeconds > 0.0) durationSeconds.toInt() else 0
                Text(
                    text = "%02d:%02d".format(totalSecs / 60, totalSecs % 60),
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                Text(
                    text = audioSpecBadge,
                    color = TextSecondary.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = if (durSecs > 0) "%02d:%02d".format(durSecs / 60, durSecs % 60) else "--:--",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }
        }

        DspGainControlBar(
            gain = dspGain,
            onGainChange = onDspGainChange
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CleanTouchBox(size = 44.dp, onClick = onToggleShuffle) {
                Icon(
                    imageVector = Icons.Outlined.Shuffle,
                    contentDescription = "Aleatorio",
                    tint = if (isShuffle) TextPrimary else TextSecondary.copy(alpha = 0.65f),
                    modifier = Modifier.size(22.dp)
                )
            }

            CleanTouchBox(size = 54.dp, onClick = onSkipPrevious) {
                SwaySkipPreviousIcon(
                    tint = TextPrimary,
                    modifier = Modifier.size(30.dp)
                )
            }

            CleanTouchBox(size = 64.dp, onClick = onTogglePlay) {
                if (isPlaying) {
                    SwayPauseIcon(
                        tint = TextPrimary,
                        modifier = Modifier.size(36.dp)
                    )
                } else {
                    SwayPlayIcon(
                        tint = TextPrimary,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }

            CleanTouchBox(size = 54.dp, onClick = onSkipNext) {
                SwaySkipNextIcon(
                    tint = TextPrimary,
                    modifier = Modifier.size(30.dp)
                )
            }

            CleanTouchBox(size = 44.dp, onClick = onCycleRepeat) {
                Icon(
                    imageVector = if (repeatMode == 2) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat,
                    contentDescription = "Repetir",
                    tint = if (repeatMode > 0) TextPrimary else TextSecondary.copy(alpha = 0.65f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun Equalizer5BandCard(
    gainsDb: List<Float>,
    onBandChange: (Int, Float) -> Unit,
    onReset: () -> Unit
) {
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(254.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(CardGlassStart, CardGlassEnd)
                )
            )
            .border(1.dp, SubtleBorder, RoundedCornerShape(24.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ECUALIZADOR BIQUAD • 64-BIT",
                color = TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.1.sp
            )
            Text(
                text = "RESET 0 dB",
                color = SoftAccent,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onReset()
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            gainsDb.forEachIndexed { idx, dbVal ->
                val snappedDb = if (abs(dbVal) < 0.35f) 0f else dbVal
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = EqBandLabels[idx],
                        color = TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.width(48.dp)
                    )
                    Slider(
                        value = snappedDb,
                        onValueChange = { raw ->
                            val clean = if (abs(raw) < 0.35f) 0f else raw
                            onBandChange(idx, clean)
                        },
                        valueRange = -12f..12f,
                        modifier = Modifier
                            .weight(1f)
                            .height(22.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = TextPrimary,
                            activeTrackColor = SoftAccent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                        )
                    )
                    Text(
                        text = String.format(Locale.US, "%+.1f", snappedDb),
                        color = if (abs(snappedDb) > 0.05f) SoftAccent else TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .width(38.dp)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onBandChange(idx, 0f)
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun DspGainControlBar(
    gain: Float,
    onGainChange: (Float) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val dbText = remember(gain) {
        if (gain <= 0.001f) {
            "-∞ dB"
        } else {
            val db = 20.0 * (ln(gain.toDouble()) / ln(10.0))
            String.format(Locale.US, "%+.1f dB", db)
        }
    }
    val pctText = "${(gain * 100f).toInt()}%"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (gain <= 0.01f) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
            contentDescription = "Ganancia DSP",
            tint = TextSecondary,
            modifier = Modifier
                .size(18.dp)
                .clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onGainChange(if (gain > 0.01f) 0f else 1.0f)
                }
        )

        Slider(
            value = gain,
            onValueChange = { raw ->
                val snapped = if (raw in 0.97f..1.03f) 1.0f else raw
                onGainChange(snapped)
            },
            valueRange = 0f..1.5f,
            modifier = Modifier
                .weight(1f)
                .height(24.dp),
            colors = SliderDefaults.colors(
                thumbColor = TextPrimary,
                activeTrackColor = SoftAccent,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f)
            )
        )

        Text(
            text = "$pctText ($dbText)",
            color = if (gain > 1.01f) SoftAccent else TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onGainChange(1.0f)
            }
        )
    }
}

@Composable
private fun CollapsedHomeWithPillPlayer(
    activeSection: LibrarySection,
    playlist: List<Uri>,
    currentIndex: Int,
    currentTrackName: String,
    currentSubtitle: String,
    artwork: ImageBitmap?,
    isPlaying: Boolean,
    onOpenDrawer: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onOpenFiles: () -> Unit,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onExpand: () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ThreeDotsMenuButton(onClick = onOpenDrawer)

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable { onOpenFiles() }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Buscar o abrir pistas",
                    color = TextSecondary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            CleanTouchBox(size = 40.dp, onClick = onOpenFiles) {
                Icon(
                    imageVector = Icons.Outlined.FolderOpen,
                    contentDescription = "Carpetas",
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 18.dp)
        ) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = activeSection.title,
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(12.dp))

            if (playlist.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { onOpenFiles() },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Toca aquí o en Carpetas para elegir música",
                            color = TextSecondary,
                            fontSize = 14.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    itemsIndexed(playlist) { index, uri ->
                        val isCurrent = index == currentIndex
                        val meta = remember(uri) { extractTrackMetadata(context, uri) }
                        val fallbackName = uri.lastPathSegment?.substringAfterLast('/') ?: "Pista ${index + 1}"
                        val displayTitle = meta.title.ifBlank { fallbackName }
                        val itemFormat = remember(uri) { detectAudioFormat(context, uri) }
                        val detailText = remember(meta, itemFormat) {
                            val artistAlbum = listOf(meta.artist, meta.album)
                                .filter { it.isNotBlank() }
                                .joinToString(" • ")
                            if (artistAlbum.isNotBlank()) {
                                "$artistAlbum • $itemFormat"
                            } else {
                                "$itemFormat • 64-Bit Float"
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectTrack(index) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isCurrent) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (meta.artwork != null) {
                                    Image(
                                        bitmap = meta.artwork,
                                        contentDescription = displayTitle,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Album,
                                        contentDescription = null,
                                        tint = if (isCurrent) SoftAccent else TextSecondary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = displayTitle,
                                    color = if (isCurrent) SoftAccent else TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = detailText,
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Outlined.MoreHoriz,
                                contentDescription = "Opciones",
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        SwayFloatingPillMiniPlayer(
            trackName = currentTrackName,
            subtitle = currentSubtitle,
            artwork = artwork,
            isPlaying = isPlaying,
            onTogglePlay = onTogglePlay,
            onSkipNext = onSkipNext,
            onExpand = onExpand
        )
    }
}

@Composable
private fun SwayFloatingPillMiniPlayer(
    trackName: String,
    subtitle: String,
    artwork: ImageBitmap?,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onExpand: () -> Unit
) {
    var dragUp by remember { mutableFloatStateOf(0f) }
    var discRotation by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            delay(16L)
            discRotation = (discRotation + 0.45f) % 360f
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 14.dp)
            .shadow(
                elevation = 18.dp,
                shape = CircleShape,
                ambientColor = Color.Black,
                spotColor = Color.Black
            )
            .clip(CircleShape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(PillGlassStart, PillGlassEnd)
                )
            )
            .border(1.dp, SubtleBorder, CircleShape)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragUp = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragUp += dragAmount
                        if (dragUp < -45f) onExpand()
                    }
                )
            }
            .clickable { onExpand() }
            .padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF3B4358), Color(0xFF171A24))
                    )
                )
                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                .rotate(discRotation),
            contentAlignment = Alignment.Center
        ) {
            if (artwork != null) {
                Image(
                    bitmap = artwork,
                    contentDescription = trackName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            }
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(BgDark)
                    .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = trackName,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = subtitle,
                color = TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        CleanTouchBox(size = 38.dp, onClick = onTogglePlay) {
            if (isPlaying) {
                SwayPauseIcon(
                    tint = TextPrimary,
                    modifier = Modifier.size(21.dp)
                )
            } else {
                SwayPlayIcon(
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        CleanTouchBox(size = 38.dp, onClick = onSkipNext) {
            SwaySkipNextIcon(
                tint = TextPrimary,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@Composable
private fun SwayPauseIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val barWidth = size.width * 0.22f
        val barHeight = size.height * 0.72f
        val top = (size.height - barHeight) / 2f
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)

        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.22f, top),
            size = Size(barWidth, barHeight),
            cornerRadius = radius
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.56f, top),
            size = Size(barWidth, barHeight),
            cornerRadius = radius
        )
    }
}

@Composable
private fun SwayPlayIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.width * 0.085f
        val path = Path().apply {
            moveTo(size.width * 0.26f, size.height * 0.18f)
            lineTo(size.width * 0.82f, size.height * 0.50f)
            lineTo(size.width * 0.26f, size.height * 0.82f)
            close()
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(
                width = strokeWidth,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@Composable
private fun SwaySkipNextIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.width * 0.08f
        val triangle = Path().apply {
            moveTo(size.width * 0.20f, size.height * 0.20f)
            lineTo(size.width * 0.66f, size.height * 0.50f)
            lineTo(size.width * 0.20f, size.height * 0.80f)
            close()
        }
        drawPath(
            path = triangle,
            color = tint,
            style = Stroke(
                width = strokeWidth,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.80f, size.height * 0.20f),
            end = Offset(size.width * 0.80f, size.height * 0.80f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun SwaySkipPreviousIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.width * 0.08f
        drawLine(
            color = tint,
            start = Offset(size.width * 0.20f, size.height * 0.20f),
            end = Offset(size.width * 0.20f, size.height * 0.80f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        val triangle = Path().apply {
            moveTo(size.width * 0.80f, size.height * 0.20f)
            lineTo(size.width * 0.34f, size.height * 0.50f)
            lineTo(size.width * 0.80f, size.height * 0.80f)
            close()
        }
        drawPath(
            path = triangle,
            color = tint,
            style = Stroke(
                width = strokeWidth,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@Composable
private fun CleanTouchBox(
    size: Dp,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = tween(durationMillis = 100, easing = FastOutSlowInEasing),
        label = "cleanTouchScale"
    )

    Box(
        modifier = Modifier
            .size(size)
            .scale(scale)
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
private fun ThinPrecisionScrubber(
    progress: Float,
    onScrubbingChange: (Boolean) -> Unit,
    onProgressChange: (Float) -> Unit,
    onSeekCommit: (Float) -> Unit
) {
    var isDragging by remember { mutableStateOf(false) }
    var latestProgress by remember { mutableFloatStateOf(progress) }
    latestProgress = progress

    val trackHeight by animateDpAsState(
        targetValue = if (isDragging) 5.dp else 3.dp,
        animationSpec = tween(durationMillis = 140),
        label = "scrubberHeight"
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (isDragging) 6.5.dp else 4.dp,
        animationSpec = tween(durationMillis = 140),
        label = "scrubberThumb"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val newProgress = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onProgressChange(newProgress)
                    onSeekCommit(newProgress)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        onScrubbingChange(true)
                    },
                    onDragEnd = {
                        isDragging = false
                        onScrubbingChange(false)
                        onSeekCommit(latestProgress)
                    },
                    onDragCancel = {
                        isDragging = false
                        onScrubbingChange(false)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val newProgress = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        latestProgress = newProgress
                        onProgressChange(newProgress)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val h = trackHeight.toPx()
            val yCenter = size.height / 2f
            val activeWidth = size.width * progress.coerceIn(0f, 1f)

            drawRoundRect(
                color = Color.White.copy(alpha = 0.14f),
                topLeft = Offset(0f, yCenter - h / 2f),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f)
            )
            if (activeWidth > 0f) {
                drawRoundRect(
                    color = TextPrimary,
                    topLeft = Offset(0f, yCenter - h / 2f),
                    size = Size(activeWidth, h),
                    cornerRadius = CornerRadius(h / 2f, h / 2f)
                )
            }
            drawCircle(
                color = TextPrimary,
                radius = thumbRadius.toPx(),
                center = Offset(activeWidth, yCenter)
            )
        }
    }
}

@Composable
private fun SmokedArtworkCard(
    isPlaying: Boolean,
    artwork: ImageBitmap?,
    albumName: String
) {
    val cardScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.015f else 0.985f,
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "artworkScale"
    )

    Box(
        modifier = Modifier
            .size(254.dp)
            .scale(cardScale)
            .shadow(
                elevation = if (isPlaying) 24.dp else 12.dp,
                shape = RoundedCornerShape(26.dp),
                ambientColor = Color.Black,
                spotColor = Color.Black
            )
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        CardGlassStart,
                        CardGlassEnd
                    )
                )
            )
            .border(1.dp, SubtleBorder, RoundedCornerShape(26.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (artwork != null) {
            Image(
                bitmap = artwork,
                contentDescription = albumName.ifBlank { "Carátula del álbum" },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.Album,
                contentDescription = null,
                tint = TextPrimary.copy(alpha = if (isPlaying) 0.85f else 0.42f),
                modifier = Modifier.size(88.dp)
            )
        }
    }
}

private fun extractTrackMetadata(context: Context, uri: Uri): TrackMetadata {
    val fallbackTitle = uri.lastPathSegment
        ?.substringAfterLast('/')
        ?.substringBeforeLast('.')
        ?: "Pista de audio"

    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: fallbackTitle
        val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?.trim()
            ?: ""
        val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            ?.trim()
            ?: ""
        val pictureBytes = retriever.embeddedPicture
        val bitmap = pictureBytes?.let { bytes ->
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
        TrackMetadata(
            title = title,
            artist = artist,
            album = album,
            artwork = bitmap
        )
    } catch (_: Exception) {
        TrackMetadata(
            title = fallbackTitle,
            artist = "",
            album = "",
            artwork = null
        )
    } finally {
        try {
            retriever.release()
        } catch (_: Exception) {
        }
    }
}

private fun detectAudioFormat(context: Context, uri: Uri): String {
    val fromName = uri.lastPathSegment
        ?.substringAfterLast('/')
        ?.substringAfterLast('.', missingDelimiterValue = "")
        ?.uppercase(Locale.US)
        ?.takeIf { it.isNotBlank() && it.length in 2..5 }

    if (fromName != null) {
        return when (fromName) {
            "M4A" -> "ALAC / AAC"
            else -> fromName
        }
    }

    val mimeSubtype = context.contentResolver.getType(uri)
        ?.substringAfter('/')
        ?.uppercase(Locale.US)
        ?.takeIf { it.isNotBlank() && it != "OCTET-STREAM" }

    return when (mimeSubtype) {
        "X-FLAC", "FLAC" -> "FLAC"
        "X-WAV", "WAV", "VND.WAVE" -> "WAV"
        "MPEG" -> "MP3"
        "MP4" -> "M4A"
        else -> mimeSubtype ?: "AUDIO"
    }
}

private fun prepareAudioPathForRust(context: Context, uri: Uri): String? {
    return try {
        val ext = context.contentResolver.getType(uri)
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() && it != "octet-stream" }
            ?: "audio"
        val tempFile = File(context.cacheDir, "current_track.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            tempFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: return null
        tempFile.absolutePath
    } catch (_: Exception) {
        null
    }
}

private fun loadTrackInRust(context: Context, uri: Uri): Boolean {
    val path = prepareAudioPathForRust(context, uri) ?: return false
    return AudioBridge.nativeLoadFile(path)
}
