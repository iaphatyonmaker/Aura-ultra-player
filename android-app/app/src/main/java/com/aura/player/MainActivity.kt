package com.aura.ultraplayer

import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.lazy.items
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
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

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
private val AudioExtensions = setOf("flac", "wav", "mp3", "m4a", "aac", "ogg", "opus", "alac", "aiff", "wma")

private enum class LibrarySection(val title: String) {
    ACTUAL("Actual"),
    ALL_SONGS("Todas las canciones"),
    ALBUMS("Álbumes"),
    ARTISTS("Artistas"),
    GENRE("Género"),
    YEARS("Años"),
    PLAYLISTS("Listas de reproducción"),
    FOLDERS("Carpetas"),
    AUDIO_STUDIO("Ecualizador y Audio")
}

private enum class SortOrder(val label: String) {
    TITLE("Título"),
    ARTIST("Artista"),
    ALBUM("Álbum")
}

private data class TrackMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val year: String,
    val artwork: ImageBitmap?
)

private data class LibraryTrack(
    val uri: Uri,
    val folderUri: Uri,
    val folderName: String,
    val isExternalStorage: Boolean,
    val fileName: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val year: String,
    val artwork: ImageBitmap?
)

private data class CategoryGroup(
    val name: String,
    val tracks: List<LibraryTrack>
)

private object BackgroundLibraryManager {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null
    private var initialized = false

    private val _tracks = MutableStateFlow<List<LibraryTrack>>(emptyList())
    val tracks: StateFlow<List<LibraryTrack>> = _tracks.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    fun ensureLoaded(context: Context, folders: List<Uri>, allowExternalStorage: Boolean) {
        val appContext = context.applicationContext
        if (!initialized) {
            initialized = true
            val cached = loadCachedTracks(appContext)
            if (cached.isNotEmpty()) {
                _tracks.value = cached
                if (folders.isNotEmpty() && scanJob?.isActive != true) {
                    startBackgroundScan(appContext, folders, allowExternalStorage, showFullBlockingSpinner = false)
                }
                return
            }
        }
        if (_tracks.value.isEmpty() && folders.isNotEmpty() && scanJob?.isActive != true) {
            startBackgroundScan(appContext, folders, allowExternalStorage, showFullBlockingSpinner = true)
        }
    }

    fun startBackgroundScan(
        context: Context,
        folders: List<Uri>,
        allowExternalStorage: Boolean,
        showFullBlockingSpinner: Boolean = _tracks.value.isEmpty()
    ) {
        val appContext = context.applicationContext
        scanJob?.cancel()
        if (folders.isEmpty()) {
            _tracks.value = emptyList()
            saveCachedTracks(appContext, emptyList())
            _isScanning.value = false
            return
        }
        scanJob = appScope.launch {
            if (showFullBlockingSpinner) {
                _isScanning.value = true
            }
            try {
                val scanned = scanAllowedFolders(appContext, folders, allowExternalStorage)
                _tracks.value = scanned
                saveCachedTracks(appContext, scanned)
            } finally {
                _isScanning.value = false
            }
        }
    }

    private fun saveCachedTracks(context: Context, list: List<LibraryTrack>) {
        val arr = JSONArray()
        for (t in list) {
            val obj = JSONObject().apply {
                put("uri", t.uri.toString())
                put("folderUri", t.folderUri.toString())
                put("folderName", t.folderName)
                put("isExternalStorage", t.isExternalStorage)
                put("fileName", t.fileName)
                put("title", t.title)
                put("artist", t.artist)
                put("album", t.album)
                put("genre", t.genre)
                put("year", t.year)
            }
            arr.put(obj)
        }
        val prefs = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("cached_library_tracks_v1", arr.toString()).apply()
    }

    private fun loadCachedTracks(context: Context): List<LibraryTrack> {
        val prefs = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("cached_library_tracks_v1", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val loaded = ArrayList<LibraryTrack>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val uri = Uri.parse(obj.getString("uri"))
                val folderUri = Uri.parse(obj.getString("folderUri"))
                loaded.add(
                    LibraryTrack(
                        uri = uri,
                        folderUri = folderUri,
                        folderName = obj.optString("folderName", "Carpeta"),
                        isExternalStorage = obj.optBoolean("isExternalStorage", false),
                        fileName = obj.optString("fileName", "Audio"),
                        title = obj.optString("title", "Sin título"),
                        artist = obj.optString("artist", ""),
                        album = obj.optString("album", ""),
                        genre = obj.optString("genre", ""),
                        year = obj.optString("year", ""),
                        artwork = null
                    )
                )
            }
            loaded
        } catch (_: Exception) {
            emptyList()
        }
    }
}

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

    var allowedFolders by remember { mutableStateOf(loadSavedFolderUris(context)) }
    var allowExternalStorage by remember { mutableStateOf(loadAllowExternalStorage(context)) }
    val allScannedTracks by BackgroundLibraryManager.tracks.collectAsState()
    val isScanning by BackgroundLibraryManager.isScanning.collectAsState()
    var sortOrder by remember { mutableStateOf(SortOrder.TITLE) }
    var selectedCategoryFilter by remember { mutableStateOf<Pair<LibrarySection, String>?>(null) }

    var queue by remember { mutableStateOf(listOf<LibraryTrack>()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var currentTrack by remember { mutableStateOf<LibraryTrack?>(null) }
    var isNowPlayingExpanded by remember { mutableStateOf(false) }
    var isDrawerOpen by remember { mutableStateOf(false) }
    var activeSection by remember { mutableStateOf(LibrarySection.ALL_SONGS) }

    fun refreshAllowedFoldersAndScan(folders: List<Uri>, externalAllowed: Boolean, forceRescan: Boolean = true) {
        val validFolders = folders.filter { uri ->
            hasReadPermission(context, uri) && (externalAllowed || !isExternalStorageUri(uri))
        }
        allowedFolders = validFolders
        saveFolderUris(context, validFolders)
        saveAllowExternalStorage(context, externalAllowed)
        if (forceRescan) {
            BackgroundLibraryManager.startBackgroundScan(
                context = context,
                folders = validFolders,
                allowExternalStorage = externalAllowed,
                showFullBlockingSpinner = allScannedTracks.isEmpty()
            )
        } else {
            BackgroundLibraryManager.ensureLoaded(context, validFolders, externalAllowed)
        }
    }

    LaunchedEffect(Unit) {
        val validFolders = allowedFolders.filter { uri ->
            hasReadPermission(context, uri) && (allowExternalStorage || !isExternalStorageUri(uri))
        }
        allowedFolders = validFolders
        saveFolderUris(context, validFolders)
        BackgroundLibraryManager.ensureLoaded(context, validFolders, allowExternalStorage)
    }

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

    fun playFromQueue(targetQueue: List<LibraryTrack>, idx: Int) {
        if (targetQueue.isEmpty() || idx !in targetQueue.indices) return
        val track = targetQueue[idx]
        if (track.isExternalStorage && (!allowExternalStorage || !hasReadPermission(context, track.folderUri))) {
            return
        }
        queue = targetQueue
        currentIndex = idx
        currentTrack = track
        progress = 0f
        elapsedSeconds = 0.0

        val loaded = loadTrackInRust(context, track.uri)
        if (loaded) {
            AudioBridge.nativeSetGain(dspGain.toDouble())
            for (i in eqGainsDb.indices) {
                AudioBridge.nativeSetEqBand(i, eqGainsDb[i].toDouble())
            }
            durationSeconds = AudioBridge.nativeGetDurationSeconds()
            sampleRateHz = AudioBridge.nativeGetSampleRate()
            trackFormat = detectAudioFormat(context, track.uri, track.fileName)
            setPlaybackPlaying(true)
        } else {
            durationSeconds = 0.0
            sampleRateHz = 0
            trackFormat = "LOSSLESS"
            setPlaybackPlaying(false)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
            } catch (_: SecurityException) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {}
            }
            val external = isExternalStorageUri(treeUri)
            val nextExternalAllowed = if (external) true else allowExternalStorage
            allowExternalStorage = nextExternalAllowed
            val updated = if (allowedFolders.any { it.toString() == treeUri.toString() }) {
                allowedFolders
            } else {
                allowedFolders + treeUri
            }
            refreshAllowedFoldersAndScan(updated, nextExternalAllowed, forceRescan = true)
        }
    }

    LaunchedEffect(isPlaying, queue.size, repeatMode, isUserScrubbing) {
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
                if (realPos >= durationSeconds - 0.15 && queue.isNotEmpty()) {
                    when (repeatMode) {
                        2 -> {
                            AudioBridge.nativeSeekToSeconds(0.0)
                            elapsedSeconds = 0.0
                            progress = 0f
                        }
                        1 -> playFromQueue(queue, (currentIndex + 1) % queue.size)
                        else -> {
                            if (currentIndex < queue.lastIndex) {
                                playFromQueue(queue, currentIndex + 1)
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
        if (queue.isEmpty()) return
        val nextIndex = if (isShuffle && queue.size > 1) {
            var next = queue.indices.random()
            if (next == currentIndex) next = (currentIndex + 1) % queue.size
            next
        } else {
            (currentIndex + 1) % queue.size
        }
        playFromQueue(queue, nextIndex)
    }

    fun skipPrevious() {
        if (queue.isEmpty()) return
        if (elapsedSeconds > 3.0) {
            AudioBridge.nativeSeekToSeconds(0.0)
            progress = 0f
            elapsedSeconds = 0.0
        } else {
            val prevIndex = if (currentIndex > 0) currentIndex - 1 else queue.lastIndex
            playFromQueue(queue, prevIndex)
        }
    }

    val visibleTracks = remember(allScannedTracks, allowExternalStorage, sortOrder, context) {
        val permitted = allScannedTracks.filter { track ->
            hasReadPermission(context, track.folderUri) && (allowExternalStorage || !track.isExternalStorage)
        }
        when (sortOrder) {
            SortOrder.TITLE -> permitted.sortedBy { it.title.lowercase(Locale.getDefault()) }
            SortOrder.ARTIST -> permitted.sortedWith(
                compareBy(
                    { it.artist.ifBlank { "Artista desconocido" }.lowercase(Locale.getDefault()) },
                    { it.title.lowercase(Locale.getDefault()) }
                )
            )
            SortOrder.ALBUM -> permitted.sortedWith(
                compareBy(
                    { it.album.ifBlank { "Álbum desconocido" }.lowercase(Locale.getDefault()) },
                    { it.title.lowercase(Locale.getDefault()) }
                )
            )
        }
    }

    val currentTrackName = remember(currentTrack) {
        currentTrack?.title?.ifBlank { currentTrack?.fileName } ?: "Sin pista activa"
    }

    val sampleRateKhzText = remember(sampleRateHz) {
        if (sampleRateHz > 0) {
            String.format(Locale.US, "%.1f kHz", sampleRateHz / 1000.0)
        } else {
            "--.- kHz"
        }
    }

    val audioSpecBadge = remember(currentTrack, trackFormat, sampleRateKhzText) {
        if (currentTrack == null) "LOSSLESS" else "$trackFormat • $sampleRateKhzText"
    }

    val currentSubtitle = remember(
        currentTrack, currentIndex, queue.size, coreReady, precisionBits, trackFormat, sampleRateKhzText
    ) {
        val track = currentTrack
        if (track == null) {
            if (coreReady) "Motor ${precisionBits}-Bit Float • Elige tus carpetas" else "Elige carpetas de música"
        } else {
            val info = listOf(track.artist, track.album)
                .filter { it.isNotBlank() }
                .joinToString(" — ")
            if (info.isNotBlank()) {
                "$info • $trackFormat • $sampleRateKhzText"
            } else {
                "Pista ${currentIndex + 1} de ${queue.size} • $trackFormat • $sampleRateKhzText"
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
                        albumName = currentTrack?.album.orEmpty(),
                        artwork = currentTrack?.artwork,
                        audioSpecBadge = audioSpecBadge,
                        isPlaying = isPlaying,
                        isShuffle = isShuffle,
                        repeatMode = repeatMode,
                        progress = progress,
                        elapsedSeconds = elapsedSeconds,
                        durationSeconds = durationSeconds,
                        eqGainsDb = eqGainsDb,
                        showEqPanel = showEqPanel,
                        onToggleEqPanel = { showEqPanel = !showEqPanel },
                        onEqBandChange = { band, db -> updateEqBand(band, db) },
                        onResetEq = { resetEqBands() },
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
                        onPickFolder = { folderPicker.launch(null) },
                        onCollapse = { isNowPlayingExpanded = false }
                    )
                } else {
                    CollapsedHomeWithPillPlayer(
                        activeSection = activeSection,
                        selectedCategoryFilter = selectedCategoryFilter,
                        onClearCategoryFilter = { selectedCategoryFilter = null },
                        onSelectCategoryFilter = { sec, name -> selectedCategoryFilter = sec to name },
                        tracks = visibleTracks,
                        allowedFolders = allowedFolders,
                        allowExternalStorage = allowExternalStorage,
                        onToggleExternalStorage = { enabled ->
                            allowExternalStorage = enabled
                            refreshAllowedFoldersAndScan(allowedFolders, enabled, forceRescan = true)
                        },
                        onRemoveFolder = { folderUri ->
                            val updated = allowedFolders.filterNot { it.toString() == folderUri.toString() }
                            refreshAllowedFoldersAndScan(updated, allowExternalStorage, forceRescan = true)
                        },
                        onRescanFolders = {
                            refreshAllowedFoldersAndScan(allowedFolders, allowExternalStorage, forceRescan = true)
                        },
                        isScanning = isScanning,
                        sortOrder = sortOrder,
                        onCycleSortOrder = {
                            sortOrder = when (sortOrder) {
                                SortOrder.TITLE -> SortOrder.ARTIST
                                SortOrder.ARTIST -> SortOrder.ALBUM
                                SortOrder.ALBUM -> SortOrder.TITLE
                            }
                        },
                        currentTrack = currentTrack,
                        currentTrackName = currentTrackName,
                        currentSubtitle = currentSubtitle,
                        isPlaying = isPlaying,
                        dspGain = dspGain,
                        eqGainsDb = eqGainsDb,
                        onDspGainChange = { updateDspGain(it) },
                        onEqBandChange = { band, db -> updateEqBand(band, db) },
                        onResetEq = { resetEqBands() },
                        onOpenDrawer = { isDrawerOpen = true },
                        onPlayTrackList = { list, idx -> playFromQueue(list, idx) },
                        onPickFolder = { folderPicker.launch(null) },
                        onOpenEqSection = {
                            selectedCategoryFilter = null
                            activeSection = LibrarySection.AUDIO_STUDIO
                        },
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
                    selectedCategoryFilter = null
                    isDrawerOpen = false
                    if (section == LibrarySection.ACTUAL) {
                        isNowPlayingExpanded = true
                    } else {
                        isNowPlayingExpanded = false
                        activeSection = section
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
        Triple(LibrarySection.FOLDERS, Icons.Outlined.FolderOpen, "Carpetas"),
        Triple(LibrarySection.AUDIO_STUDIO, Icons.Outlined.GraphicEq, "Ecualizador y Audio")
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
    eqGainsDb: List<Float>,
    showEqPanel: Boolean,
    onToggleEqPanel: () -> Unit,
    onEqBandChange: (Int, Float) -> Unit,
    onResetEq: () -> Unit,
    onScrubbingChange: (Boolean) -> Unit,
    onProgressChange: (Float) -> Unit,
    onSeekCommit: (Float) -> Unit,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onPickFolder: () -> Unit,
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
            CleanTouchBox(size = 44.dp, onClick = onPickFolder) {
                Icon(
                    imageVector = Icons.Outlined.FolderOpen,
                    contentDescription = "Elegir carpeta",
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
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
    selectedCategoryFilter: Pair<LibrarySection, String>?,
    onClearCategoryFilter: () -> Unit,
    onSelectCategoryFilter: (LibrarySection, String) -> Unit,
    tracks: List<LibraryTrack>,
    allowedFolders: List<Uri>,
    allowExternalStorage: Boolean,
    onToggleExternalStorage: (Boolean) -> Unit,
    onRemoveFolder: (Uri) -> Unit,
    onRescanFolders: () -> Unit,
    isScanning: Boolean,
    sortOrder: SortOrder,
    onCycleSortOrder: () -> Unit,
    currentTrack: LibraryTrack?,
    currentTrackName: String,
    currentSubtitle: String,
    isPlaying: Boolean,
    dspGain: Float,
    eqGainsDb: List<Float>,
    onDspGainChange: (Float) -> Unit,
    onEqBandChange: (Int, Float) -> Unit,
    onResetEq: () -> Unit,
    onOpenDrawer: () -> Unit,
    onPlayTrackList: (List<LibraryTrack>, Int) -> Unit,
    onPickFolder: () -> Unit,
    onOpenEqSection: () -> Unit,
    onToggle
