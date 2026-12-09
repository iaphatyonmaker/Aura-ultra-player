package com.aura.ultraplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.media.MediaMetadataRetriever
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import android.support.v4.media.MediaBrowserCompat
import androidx.media.MediaBrowserServiceCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.collection.LruCache
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.PI
import kotlin.math.sin

private enum class AppearanceMode(val title: String, val description: String) {
    AURA_DARK("Oscuro Aura", "Tema actual"),
    OLED_BLACK("Negro OLED", "Negro puro para pantallas OLED"),
    PEARL_WHITE("Blanco Perla", "Claro, con acentos carmesí y oro")
}

private enum class AlbumViewMode(val title: String) {
    COMPACT("Compacta"),
    GRID("Cuadrícula")
}

private data class AppearancePalette(
    val background: Color,
    val cardStart: Color,
    val cardEnd: Color,
    val drawer: Color,
    val border: Color,
    val text: Color,
    val secondaryText: Color,
    val accent: Color,
    val gold: Color,
    val goldGradient: List<Color>
)

private object AppearanceState {
    val mode = mutableStateOf(AppearanceMode.AURA_DARK)

    val palette: AppearancePalette
        get() = when (mode.value) {
            AppearanceMode.AURA_DARK -> AppearancePalette(
                background = Color(0xFF0A0B0E),
                cardStart = Color(0xFF1F2330).copy(alpha = 0.78f),
                cardEnd = Color(0xFF12151E).copy(alpha = 0.88f),
                drawer = Color(0xFF131620).copy(alpha = 0.88f),
                border = Color.White.copy(alpha = 0.11f),
                text = Color(0xFFF3F5F8),
                secondaryText = Color(0xFF98A0B0),
                accent = Color(0xFFA7B8D9),
                gold = Color(0xFFFFD54A),
                goldGradient = listOf(
                    Color(0xFFB8860B),
                    Color(0xFFFFD54A),
                    Color(0xFFFFF6C8),
                    Color(0xFFFFD54A),
                    Color(0xFFB8860B)
                )
            )
            AppearanceMode.OLED_BLACK -> AppearancePalette(
                background = Color.Black,
                cardStart = Color(0xFF111115),
                cardEnd = Color(0xFF08080A),
                drawer = Color(0xFF09090B),
                border = Color.White.copy(alpha = 0.13f),
                text = Color(0xFFF5F5F7),
                secondaryText = Color(0xFFA3A5AE),
                accent = Color(0xFFC1CBE0),
                gold = Color(0xFFFFB300),
                goldGradient = listOf(
                    Color(0xFFD4AF37),
                    Color(0xFFFFB300),
                    Color(0xFFFFD966),
                    Color(0xFFFFB300),
                    Color(0xFFD4AF37)
                )
            )
            AppearanceMode.PEARL_WHITE -> AppearancePalette(
                background = Color(0xFFFAFAFC),
                cardStart = Color.White,
                cardEnd = Color(0xFFFFFFFF),
                drawer = Color.White,
                border = Color(0xFF121318).copy(alpha = 0.14f),
                text = Color(0xFF121318),
                secondaryText = Color(0xFF4C4D55),
                accent = Color(0xFFD91E36),
                gold = Color(0xFFD4AF37),
                goldGradient = listOf(
                    Color(0xFFD4AF37),
                    Color(0xFFFFB300),
                    Color(0xFFFFD45C),
                    Color(0xFFFFB300),
                    Color(0xFFD4AF37)
                )
            )
        }
}

private val BgDark: Color get() = AppearanceState.palette.background
private val CardGlassStart: Color get() = AppearanceState.palette.cardStart
private val CardGlassEnd: Color get() = AppearanceState.palette.cardEnd
private val DrawerGlassBg: Color get() = AppearanceState.palette.drawer
private val SubtleBorder: Color get() = AppearanceState.palette.border
private val TextPrimary: Color get() = AppearanceState.palette.text
private val TextSecondary: Color get() = AppearanceState.palette.secondaryText
private val SoftAccent: Color get() = AppearanceState.palette.accent
private val GoldAccent: Color get() = AppearanceState.palette.gold
private val GoldStaticBrush: Brush get() = Brush.linearGradient(AppearanceState.palette.goldGradient)

@Composable
private fun AuraMaterialTheme(content: @Composable () -> Unit) {
    val mode = AppearanceState.mode.value
    val colorScheme = if (mode == AppearanceMode.PEARL_WHITE) {
        lightColorScheme(
            primary = Color(0xFFD91E36),
            onPrimary = Color.White,
            secondary = Color(0xFFD4AF37),
            onSecondary = Color(0xFF121318),
            tertiary = Color(0xFFFFB300),
            onTertiary = Color(0xFF121318),
            background = Color(0xFFFAFAFC),
            onBackground = Color(0xFF121318),
            surface = Color.White,
            onSurface = Color(0xFF121318),
            surfaceVariant = Color(0xFFF1F1F5),
            onSurfaceVariant = Color(0xFF4C4D55),
            outline = Color(0xFF777880)
        )
    } else {
        darkColorScheme(
            primary = AppearanceState.palette.accent,
            secondary = AppearanceState.palette.gold,
            background = AppearanceState.palette.background,
            surface = AppearanceState.palette.cardEnd,
            onBackground = AppearanceState.palette.text,
            onSurface = AppearanceState.palette.text,
            outline = AppearanceState.palette.secondaryText
        )
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}

private val EqBandLabels = listOf("31 Hz", "62 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")

private val AudioExtensions = setOf("flac", "wav", "mp3", "m4a", "aac", "ogg", "opus", "alac", "aiff", "wma", "dsf", "dff")
private val preloadRequestGeneration = AtomicLong()
private val preloadOperationLock = Any()

private enum class LibrarySection(val title: String) {
    ACTUAL("Actual"),
    ALL_SONGS("Todas las canciones"),
    ALBUMS("Álbumes"),
    ARTISTS("Artistas"),
    GENRE("Género"),
    YEARS("Años"),
    PLAYLISTS("Listas de reproducción"),
    FAVORITES("Favoritas"),
    RECENTLY_PLAYED("Reproducidas recientemente"),
    MOST_PLAYED("Más escuchadas"),
    FOLDERS("Carpetas"),
    AUDIO_STUDIO("Ecualizador y Audio"),
    SETTINGS("Ajustes")
}

private enum class SortOrder(val label: String) {
    TITLE("Título"),
    ARTIST("Artista"),
    ALBUM("Álbum")
}

private enum class LibraryQuickFilter(val label: String) {
    ALL("Todas"),
    HI_RES("Hi-Res"),
    LOSSLESS("Lossless"),
    ALERTS("Alertas")
}

private fun isHiResTrack(track: LibraryTrack): Boolean =
    track.sampleRateHz > 48_000 || track.bitDepth >= 24

private fun isLosslessTrack(track: LibraryTrack): Boolean =
    track.codecName.uppercase(Locale.ROOT) in setOf("FLAC", "ALAC", "PCM", "DSD")

private fun hasScannerAlert(track: LibraryTrack): Boolean =
    track.isDamaged || track.suspiciousHiRes || track.inspectionUnavailable

private data class TrackMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val year: String,
    val artwork: ImageBitmap?
)

private data class TrackMetadataOverride(
    val title: String,
    val artist: String,
    val album: String,
    val year: String
)

private data class AudioInspection(
    val codecName: String = "",
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val isDamaged: Boolean = false,
    val suspiciousHiRes: Boolean = false,
    val unavailable: Boolean = false
)

private data class LyricCue(val timeMs: Long, val text: String)

private data class LyricsDocument(
    val cues: List<LyricCue>,
    val unsyncedText: String? = null
)

private data class LibraryTrack(
    val uri: Uri,
    val sourceUri: Uri = uri,
    val folderUri: Uri,
    val folderName: String,
    val isExternalStorage: Boolean,
    val fileName: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val year: String,
    val artwork: ImageBitmap?,
    val lyricsUri: Uri? = null,
    val fileSize: Long = 0L,
    val lastModified: Long = 0L,
    val codecName: String = "",
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val isDamaged: Boolean = false,
    val suspiciousHiRes: Boolean = false,
    val inspectionUnavailable: Boolean = false,
    val cueSheetUri: Uri? = null,
    val cueSheetFileSize: Long = 0L,
    val cueSheetLastModified: Long = 0L,
    val cueStartSeconds: Double = 0.0,
    val cueEndSeconds: Double? = null
)

private fun LibraryTrack.withMetadataOverride(override: TrackMetadataOverride?): LibraryTrack =
    if (override == null) this else copy(
        title = override.title,
        artist = override.artist,
        album = override.album,
        year = override.year
    )

private fun parseLyrics(text: String): LyricsDocument? {
    val timestampPattern = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")
    val offsetMs = Regex("""\[offset:([+-]?\d+)]""", RegexOption.IGNORE_CASE)
        .find(text)
        ?.groupValues
        ?.getOrNull(1)
        ?.toLongOrNull()
        ?: 0L
    val cues = text.lineSequence().flatMap { line ->
        val timestamps = timestampPattern.findAll(line).toList()
        if (timestamps.isEmpty()) return@flatMap emptySequence()
        val lyricText = line.substring(timestamps.last().range.last + 1).trim()
        if (lyricText.isEmpty()) return@flatMap emptySequence()
        timestamps.asSequence().mapNotNull { match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val seconds = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            if (seconds >= 60) return@mapNotNull null
            val fraction = match.groupValues[3]
            val fractionMs = when (fraction.length) {
                1 -> fraction.toLongOrNull()?.times(100L)
                2 -> fraction.toLongOrNull()?.times(10L)
                3 -> fraction.toLongOrNull()
                else -> 0L
            } ?: 0L
            LyricCue(
                timeMs = (minutes * 60_000L + seconds * 1_000L + fractionMs + offsetMs)
                    .coerceAtLeast(0L),
                text = lyricText
            )
        }
    }.sortedBy { it.timeMs }.toList()
    if (cues.isNotEmpty()) return LyricsDocument(cues)
    val plainText = text.trim().takeIf { it.isNotEmpty() } ?: return null
    return LyricsDocument(emptyList(), plainText)
}

private fun activeLyricIndex(lyrics: LyricsDocument?, timeMs: Long): Int {
    val cues = lyrics?.cues ?: return -1
    var low = 0
    var high = cues.lastIndex
    var active = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (cues[mid].timeMs <= timeMs) {
            active = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return active
}

private suspend fun loadLyrics(context: Context, track: LibraryTrack): LyricsDocument? =
    withContext(Dispatchers.IO) {
        val sidecar = track.lyricsUri?.let { uri ->
            try {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                    it.readText().take(512 * 1024)
                }
            } catch (error: Exception) {
                android.util.Log.w("AuraLyrics", "No se pudo leer el archivo LRC", error)
                null
            }
        }
        parseLyrics(sidecar.orEmpty())?.let { return@withContext it }
        if (!AudioBridge.isNativeLibraryLoaded()) return@withContext null
        val tempFile = prepareAudioFileForRust(context, track.sourceUri, track.fileName)
            ?: return@withContext null
        try {
            parseLyrics(AudioBridge.nativeExtractLyrics(tempFile.absolutePath))
        } catch (error: Exception) {
            android.util.Log.w("AuraLyrics", "No se pudieron leer letras de los metadatos", error)
            null
        } finally {
            tempFile.delete()
        }
    }

private data class CategoryGroup(
    val name: String,
    val tracks: List<LibraryTrack>
)

private object BackgroundLibraryManager {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanLock = Any()
    @Volatile
    private var scanJob: Job? = null
    private var scanGeneration = 0L
    private var initialized = false

    private val _tracks = MutableStateFlow<List<LibraryTrack>>(emptyList())
    val tracks: StateFlow<List<LibraryTrack>> = _tracks.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    fun loadCacheNow(context: Context) {
        if (initialized) return
        initialized = true
        val cached = loadCachedTracks(context.applicationContext)
        if (cached.isNotEmpty()) {
            _tracks.value = cached
        }
    }

    fun replaceTrack(context: Context, updatedTrack: LibraryTrack) {
        val appContext = context.applicationContext
        synchronized(scanLock) {
            scanGeneration += 1
            scanJob?.cancel()
            scanJob = null
            _isScanning.value = false
            val updated = _tracks.value.map { track ->
                if (track.uri == updatedTrack.uri) updatedTrack else track
            }
            _tracks.value = updated
            saveCachedTracks(appContext, updated)
        }
    }

    fun ensureLoaded(context: Context, folders: List<Uri>, allowExternalStorage: Boolean) {
        val appContext = context.applicationContext
        if (!initialized) {
            initialized = true
            appScope.launch(Dispatchers.IO) {
                if (_tracks.value.isEmpty()) {
                    _tracks.value = loadCachedTracks(appContext)
                }
                if (folders.isNotEmpty() && scanJob?.isActive != true) {
                    startBackgroundScan(
                        appContext,
                        folders,
                        allowExternalStorage,
                        showFullBlockingSpinner = _tracks.value.isEmpty()
                    )
                }
            }
            return
        }
        if (folders.isNotEmpty() && scanJob?.isActive != true) {
            startBackgroundScan(
                appContext,
                folders,
                allowExternalStorage,
                showFullBlockingSpinner = _tracks.value.isEmpty()
            )
        }
    }

    fun startBackgroundScan(
        context: Context,
        folders: List<Uri>,
        allowExternalStorage: Boolean,
        showFullBlockingSpinner: Boolean = _tracks.value.isEmpty()
    ) {
        val appContext = context.applicationContext
        val generation = synchronized(scanLock) {
            scanGeneration += 1
            scanJob?.cancel()
            scanGeneration
        }
        if (folders.isEmpty()) {
            synchronized(scanLock) {
                if (generation == scanGeneration) {
                    scanJob = null
                    _tracks.value = emptyList()
                    saveCachedTracks(appContext, emptyList())
                    _isScanning.value = false
                }
            }
            return
        }
        val job = appScope.launch {
            val isCurrentScan = synchronized(scanLock) {
                if (generation == scanGeneration && showFullBlockingSpinner) {
                    _isScanning.value = true
                }
                generation == scanGeneration
            }
            if (!isCurrentScan) return@launch
            try {
                val cachedTracks = loadCachedTracks(appContext).associateBy { it.uri.toString() }
                val scanned = scanAllowedFolders(
                    appContext,
                    folders,
                    allowExternalStorage,
                    cachedTracks
                )
                synchronized(scanLock) {
                    if (generation == scanGeneration) {
                        _tracks.value = scanned
                        saveCachedTracks(appContext, scanned)
                    }
                }
            } finally {
                synchronized(scanLock) {
                    if (generation == scanGeneration) {
                        _isScanning.value = false
                        scanJob = null
                    }
                }
            }
        }
        synchronized(scanLock) {
            if (generation == scanGeneration) {
                scanJob = job
            } else {
                job.cancel()
            }
        }
    }

    private fun saveCachedTracks(context: Context, list: List<LibraryTrack>) {
        val arr = JSONArray()
        for (t in list) {
            val obj = JSONObject().apply {
                put("uri", t.uri.toString())
                put("sourceUri", t.sourceUri.toString())
                put("folderUri", t.folderUri.toString())
                put("lyricsUri", t.lyricsUri?.toString())
                put("folderName", t.folderName)
                put("isExternalStorage", t.isExternalStorage)
                put("fileName", t.fileName)
                put("title", t.title)
                put("artist", t.artist)
                put("album", t.album)
                put("genre", t.genre)
                put("year", t.year)
                put("fileSize", t.fileSize)
                put("lastModified", t.lastModified)
                put("codecName", t.codecName)
                put("sampleRateHz", t.sampleRateHz)
                put("bitDepth", t.bitDepth)
                put("isDamaged", t.isDamaged)
                put("suspiciousHiRes", t.suspiciousHiRes)
                put("inspectionUnavailable", t.inspectionUnavailable)
                put("cueSheetUri", t.cueSheetUri?.toString())
                put("cueSheetFileSize", t.cueSheetFileSize)
                put("cueSheetLastModified", t.cueSheetLastModified)
                put("cueStartSeconds", t.cueStartSeconds)
                t.cueEndSeconds?.let { put("cueEndSeconds", it) }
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
                        sourceUri = Uri.parse(obj.optString("sourceUri").ifBlank { uri.toString() }),
                        folderUri = folderUri,
                        lyricsUri = obj.optString("lyricsUri").takeIf { it.isNotBlank() }?.let(Uri::parse),
                        folderName = obj.optString("folderName", "Carpeta"),
                        isExternalStorage = obj.optBoolean("isExternalStorage", false),
                        fileName = obj.optString("fileName", "Audio"),
                        title = obj.optString("title", "Sin título"),
                        artist = obj.optString("artist", ""),
                        album = obj.optString("album", ""),
                        genre = obj.optString("genre", ""),
                        year = obj.optString("year", ""),
                        artwork = null,
                        fileSize = obj.optLong("fileSize", 0L),
                        lastModified = obj.optLong("lastModified", 0L),
                        codecName = obj.optString("codecName", ""),
                        sampleRateHz = obj.optInt("sampleRateHz", 0),
                        bitDepth = obj.optInt("bitDepth", 0),
                        isDamaged = obj.optBoolean("isDamaged", false),
                        suspiciousHiRes = obj.optBoolean("suspiciousHiRes", false),
                        inspectionUnavailable = obj.optBoolean("inspectionUnavailable", false),
                        cueSheetUri = obj.optString("cueSheetUri")
                            .takeIf { it.isNotBlank() }
                            ?.let(Uri::parse),
                        cueSheetFileSize = obj.optLong("cueSheetFileSize", 0L),
                        cueSheetLastModified = obj.optLong("cueSheetLastModified", 0L),
                        cueStartSeconds = obj.optDouble("cueStartSeconds", 0.0),
                        cueEndSeconds = obj.optDouble("cueEndSeconds", Double.NaN)
                            .takeIf { it.isFinite() }
                    )
                )
            }
            loaded
        } catch (_: Exception) {
            emptyList()
        }
    }
}

private const val TRACK_METADATA_OVERRIDES_KEY = "track_metadata_overrides_v1"
private val trackMetadataOverrideLock = Any()

private fun loadTrackMetadataOverrides(context: Context): Map<String, TrackMetadataOverride> {
    val raw = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getString(TRACK_METADATA_OVERRIDES_KEY, null)
        ?: return emptyMap()
    return try {
        val root = JSONObject(raw)
        root.keys().asSequence().associateWith { uri ->
            val entry = root.getJSONObject(uri)
            TrackMetadataOverride(
                title = entry.optString("title"),
                artist = entry.optString("artist"),
                album = entry.optString("album"),
                year = entry.optString("year")
            )
        }
    } catch (error: Exception) {
        android.util.Log.w("AuraMetadata", "No se pudieron leer las etiquetas locales", error)
        emptyMap()
    }
}

private fun saveTrackMetadataOverride(
    context: Context,
    uri: Uri,
    override: TrackMetadataOverride
): Boolean = synchronized(trackMetadataOverrideLock) {
    val prefs = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
    val overrides = loadTrackMetadataOverrides(context).toMutableMap()
    overrides[uri.toString()] = override
    val root = JSONObject()
    overrides.forEach { (trackUri, metadata) ->
        root.put(
            trackUri,
            JSONObject()
                .put("title", metadata.title)
                .put("artist", metadata.artist)
                .put("album", metadata.album)
                .put("year", metadata.year)
        )
    }
    val saved = prefs.edit().putString(TRACK_METADATA_OVERRIDES_KEY, root.toString()).commit()
    if (!saved) {
        android.util.Log.e("AuraMetadata", "No se pudieron guardar las etiquetas locales de $uri")
    }
    saved
}

private data class SavedPlayback(
    val queueUris: List<String>,
    val index: Int,
    val elapsed: Double,
    val duration: Double,
    val wasPlaying: Boolean
)

private data class UserPlaylist(
    val id: String,
    val name: String,
    val trackUris: List<String>
)

private data class TrackPlayStats(
    val playCount: Int,
    val lastPlayedAt: Long
)

private data class PlayedTrackEvent(
    val uri: String,
    val playedAt: Long
)

private data class PlaybackLibraryStats(
    val tracks: Map<String, TrackPlayStats> = emptyMap(),
    val history: List<PlayedTrackEvent> = emptyList()
)

private data class M3uEntry(val location: String, val displayName: String?)

private data class CueTrackDefinition(
    val fileName: String,
    val number: Int,
    val isAudio: Boolean,
    val title: String?,
    val performer: String?,
    val index01Frames: Long?
)

private data class CueSheet(
    val albumTitle: String?,
    val albumPerformer: String?,
    val tracks: List<CueTrackDefinition>
)

private data class MutableCueTrack(
    val fileName: String,
    val number: Int,
    val isAudio: Boolean,
    var title: String? = null,
    var performer: String? = null,
    var index01Frames: Long? = null
)

private fun parseCueSheet(text: String): CueSheet {
    var sourceFile = ""
    var albumTitle: String? = null
    var albumPerformer: String? = null
    var activeTrack: MutableCueTrack? = null
    val tracks = mutableListOf<MutableCueTrack>()

    text.removePrefix("\uFEFF").lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty()) return@forEach
        val commandEnd = line.indexOfFirst { it.isWhitespace() }
        val command = (if (commandEnd < 0) line else line.substring(0, commandEnd))
            .uppercase(Locale.ROOT)
        val value = if (commandEnd < 0) "" else line.substring(commandEnd).trim()
        when (command) {
            "FILE" -> {
                sourceFile = if (value.startsWith('"')) {
                    value.drop(1).substringBefore('"')
                } else {
                    value.substringBefore(' ')
                }
            }
            "TRACK" -> {
                val parts = value.split(Regex("\\s+"), limit = 2)
                val number = parts.getOrNull(0)?.toIntOrNull() ?: return@forEach
                activeTrack = MutableCueTrack(
                    fileName = sourceFile,
                    number = number,
                    isAudio = parts.getOrNull(1).equals("AUDIO", ignoreCase = true)
                )
                tracks += activeTrack
            }
            "TITLE" -> {
                val title = value.removeSurrounding("\"").takeIf { it.isNotBlank() }
                if (activeTrack == null) albumTitle = title else activeTrack?.title = title
            }
            "PERFORMER" -> {
                val performer = value.removeSurrounding("\"").takeIf { it.isNotBlank() }
                if (activeTrack == null) albumPerformer = performer else activeTrack?.performer = performer
            }
            "INDEX" -> {
                val parts = value.split(Regex("\\s+"), limit = 2)
                if (parts.getOrNull(0) == "01") {
                    activeTrack?.index01Frames = parts.getOrNull(1)?.let(::parseCueTimeFrames)
                }
            }
        }
    }

    return CueSheet(
        albumTitle = albumTitle,
        albumPerformer = albumPerformer,
        tracks = tracks.map {
            CueTrackDefinition(
                fileName = it.fileName,
                number = it.number,
                isAudio = it.isAudio,
                title = it.title,
                performer = it.performer,
                index01Frames = it.index01Frames
            )
        }
    )
}

private fun parseCueTimeFrames(value: String): Long? {
    val parts = value.split(':')
    if (parts.size != 3) return null
    val minutes = parts[0].toLongOrNull() ?: return null
    val seconds = parts[1].toLongOrNull() ?: return null
    val frames = parts[2].toLongOrNull() ?: return null
    if (minutes < 0 || seconds !in 0L..59L || frames !in 0L..74L) return null
    if (minutes > Long.MAX_VALUE / 4_500L) return null
    val totalSeconds = minutes * 60L + seconds
    if (totalSeconds > (Long.MAX_VALUE - frames) / 75L) return null
    return totalSeconds * 75L + frames
}

private val playbackStatsLock = Any()

private fun loadFavoriteUris(context: Context): Set<String> =
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getStringSet("favorite_track_uris_v1", emptySet())
        .orEmpty()
        .toSet()

private fun saveFavoriteUris(context: Context, uris: Set<String>): Boolean {
    val saved = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putStringSet("favorite_track_uris_v1", uris.toSet())
        .commit()
    if (saved) AuraPlaybackService.notifyBrowserLibraryChanged()
    return saved
}

private fun loadPlaybackLibraryStats(context: Context): PlaybackLibraryStats {
    val raw = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getString("playback_library_stats_v1", null) ?: return PlaybackLibraryStats()
    return try {
        val root = JSONObject(raw)
        val tracks = buildMap {
            val entries = root.optJSONArray("tracks") ?: JSONArray()
            for (index in 0 until entries.length()) {
                val item = entries.optJSONObject(index) ?: continue
                val uri = item.optString("uri")
                val count = item.optInt("count", 0)
                if (uri.isNotBlank() && count > 0) {
                    put(uri, TrackPlayStats(count, item.optLong("lastPlayedAt", 0L)))
                }
            }
        }
        val history = buildList {
            val entries = root.optJSONArray("history") ?: JSONArray()
            for (index in 0 until entries.length()) {
                val item = entries.optJSONObject(index) ?: continue
                val uri = item.optString("uri")
                val playedAt = item.optLong("playedAt", 0L)
                if (uri.isNotBlank() && playedAt > 0L) add(PlayedTrackEvent(uri, playedAt))
            }
        }
        PlaybackLibraryStats(tracks, history)
    } catch (error: Exception) {
        android.util.Log.w("AuraPlaybackStats", "No se pudieron leer las estadísticas locales", error)
        PlaybackLibraryStats()
    }
}

private fun recordTrackPlay(context: Context, uri: String): PlaybackLibraryStats? =
    synchronized(playbackStatsLock) {
        val current = loadPlaybackLibraryStats(context)
        val now = System.currentTimeMillis()
        val previous = current.tracks[uri]
        val updated = PlaybackLibraryStats(
            tracks = current.tracks + (
                uri to TrackPlayStats((previous?.playCount ?: 0) + 1, now)
            ),
            history = (listOf(PlayedTrackEvent(uri, now)) + current.history).take(500)
        )
        val saved = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("playback_library_stats_v1", playbackStatsToJson(updated).toString())
            .commit()
        if (!saved) {
            android.util.Log.e("AuraPlaybackStats", "No se pudieron guardar las estadísticas de reproducción")
            null
        } else {
            updated
        }
    }

private fun parseM3u(text: String): List<M3uEntry> {
    val entries = mutableListOf<M3uEntry>()
    var pendingName: String? = null
    text.lineSequence().forEach { rawLine ->
        val line = rawLine.removePrefix("\uFEFF").trim()
        when {
            line.isEmpty() -> Unit
            line.startsWith("#EXTINF:", ignoreCase = true) -> {
                pendingName = line.substringAfter(',', missingDelimiterValue = "")
                    .trim()
                    .takeIf { it.isNotEmpty() }
            }
            line.startsWith("#") -> Unit
            else -> {
                entries += M3uEntry(line, pendingName)
                pendingName = null
            }
        }
    }
    return entries
}

private fun resolveM3uEntries(entries: List<M3uEntry>, tracks: List<LibraryTrack>): List<LibraryTrack> {
    val byUri = tracks.associateBy { it.uri.toString() }
    return entries.mapNotNull { entry ->
        val raw = entry.location.trim()
        byUri[raw] ?: run {
            val fileName = Uri.decode(raw.replace('\\', '/').substringAfterLast('/'))
                .substringAfterLast(':')
                .trim()
                .takeIf { it.isNotEmpty() }
            val nameMatches = fileName?.let { name ->
                tracks.filter { it.fileName.equals(name, ignoreCase = true) }
            }.orEmpty()
            if (nameMatches.size == 1) {
                nameMatches.single()
            } else {
                val display = entry.displayName?.substringAfter(" - ", entry.displayName)
                    ?.trim()
                    ?.lowercase(Locale.ROOT)
                val metadataMatches = tracks.filter { track ->
                    val title = track.title.trim().lowercase(Locale.ROOT)
                    title.isNotEmpty() && (
                        title == display ||
                            display == "${track.artist.trim()} - $title".lowercase(Locale.ROOT) ||
                            entry.displayName?.trim()?.equals(
                                "${track.artist} - ${track.title}",
                                ignoreCase = true
                            ) == true
                        )
                }
                metadataMatches.singleOrNull()
            }
        }
    }.distinctBy { it.uri.toString() }
}

private fun buildM3u(playlist: UserPlaylist, tracksByUri: Map<String, LibraryTrack>): String =
    buildString {
        appendLine("#EXTM3U")
        playlist.trackUris.forEach { uri ->
            val track = tracksByUri[uri] ?: return@forEach
            val description = listOf(track.artist, track.title).filter { it.isNotBlank() }
                .joinToString(" - ")
            appendLine("#EXTINF:-1,${description.ifBlank { track.fileName }}")
            appendLine(track.uri.toString())
        }
    }

private data class EqPreset(
    val name: String,
    val gainsDb: List<Float>,
    val isCustom: Boolean = false
)

private data class PlayerBackupData(
    val playlists: List<UserPlaylist>,
    val favoriteUris: Set<String>,
    val playbackStats: PlaybackLibraryStats,
    val eqPresets: List<EqPreset>
)

private val builtInEqPresets = listOf(
    EqPreset("Plano", List(10) { 0f }),
    EqPreset("Bass Boost", listOf(6f, 5f, 4f, 3f, 1f, 0f, 0f, 0f, 0f, 0f)),
    EqPreset("Vocal", listOf(-2f, -1f, 0f, 2f, 4f, 4f, 3f, 1f, 0f, 0f)),
    EqPreset("Hi-Res", listOf(0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 2f, 2f))
)

private fun playlistsToJson(playlists: List<UserPlaylist>): JSONArray =
    JSONArray().apply {
        playlists.forEach { playlist ->
            put(
                JSONObject().apply {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("tracks", JSONArray(playlist.trackUris.distinct()))
                }
            )
        }
    }

private fun playbackStatsToJson(stats: PlaybackLibraryStats): JSONObject {
    val tracks = JSONArray().apply {
        stats.tracks.toSortedMap().forEach { (uri, item) ->
            put(
                JSONObject().apply {
                    put("uri", uri)
                    put("count", item.playCount)
                    put("lastPlayedAt", item.lastPlayedAt)
                }
            )
        }
    }
    val history = JSONArray().apply {
        stats.history.forEach { event ->
            put(
                JSONObject().apply {
                    put("uri", event.uri)
                    put("playedAt", event.playedAt)
                }
            )
        }
    }
    return JSONObject().put("tracks", tracks).put("history", history)
}

private fun eqPresetsToJson(presets: List<EqPreset>): JSONArray =
    JSONArray().apply {
        presets.forEach { preset ->
            put(
                JSONObject().apply {
                    put("name", preset.name)
                    put("gains", JSONArray(preset.gainsDb))
                }
            )
        }
    }

private fun buildPlayerBackupJson(
    playlists: List<UserPlaylist>,
    favoriteUris: Set<String>,
    playbackStats: PlaybackLibraryStats,
    eqPresets: List<EqPreset>
): String =
    JSONObject().apply {
        put("format", "aura-ultra-player-backup")
        put("version", 1)
        put("exportedAt", System.currentTimeMillis())
        put("playlists", playlistsToJson(playlists))
        put("favorites", JSONArray(favoriteUris.sorted()))
        put("playbackStats", playbackStatsToJson(playbackStats))
        put("eqPresets", eqPresetsToJson(eqPresets))
    }.toString()

private fun parsePlayerBackup(json: String): PlayerBackupData {
    val root = JSONObject(json)
    require(root.optString("format") == "aura-ultra-player-backup") {
        "El archivo no es un respaldo de Aura Ultra Player."
    }
    require(root.optInt("version", -1) == 1) {
        "La versión del respaldo no es compatible."
    }

    val playlists = buildList {
        val entries = root.getJSONArray("playlists")
        for (index in 0 until entries.length()) {
            val item = entries.getJSONObject(index)
            val id = item.getString("id").trim()
            val name = item.getString("name").trim()
            require(id.isNotBlank() && name.isNotBlank()) {
                "El respaldo contiene una playlist sin ID o nombre."
            }
            val tracks = buildList {
                val trackEntries = item.getJSONArray("tracks")
                for (trackIndex in 0 until trackEntries.length()) {
                    val uri = trackEntries.getString(trackIndex).trim()
                    require(uri.isNotBlank()) { "El respaldo contiene una URI de pista vacía." }
                    add(uri)
                }
            }.distinct()
            add(UserPlaylist(id, name, tracks))
        }
    }

    val favorites = buildSet {
        val entries = root.getJSONArray("favorites")
        for (index in 0 until entries.length()) {
            val uri = entries.getString(index).trim()
            require(uri.isNotBlank()) { "El respaldo contiene un favorito vacío." }
            add(uri)
        }
    }

    val statsJson = root.getJSONObject("playbackStats")
    val statsTracks = buildMap {
        val entries = statsJson.getJSONArray("tracks")
        for (index in 0 until entries.length()) {
            val item = entries.getJSONObject(index)
            val uri = item.getString("uri").trim()
            val count = item.getInt("count")
            val lastPlayedAt = item.getLong("lastPlayedAt")
            require(uri.isNotBlank() && count >= 0 && lastPlayedAt >= 0L) {
                "El respaldo contiene estadísticas de reproducción inválidas."
            }
            if (count > 0) put(uri, TrackPlayStats(count, lastPlayedAt))
        }
    }
    val history = buildList {
        val entries = statsJson.getJSONArray("history")
        for (index in 0 until entries.length()) {
            val item = entries.getJSONObject(index)
            val uri = item.getString("uri").trim()
            val playedAt = item.getLong("playedAt")
            require(uri.isNotBlank() && playedAt > 0L) {
                "El respaldo contiene entradas de historial inválidas."
            }
            add(PlayedTrackEvent(uri, playedAt))
        }
    }.distinctBy { it.uri to it.playedAt }
        .sortedByDescending { it.playedAt }
        .take(500)

    val presetsByName = linkedMapOf<String, EqPreset>()
    val presetEntries = root.getJSONArray("eqPresets")
    for (index in 0 until presetEntries.length()) {
        val item = presetEntries.getJSONObject(index)
        val name = item.getString("name").trim()
        require(name.isNotBlank() && builtInEqPresets.none { it.name.equals(name, true) }) {
            "El respaldo contiene un nombre de preset no válido."
        }
        val values = item.getJSONArray("gains")
        require(values.length() == 5 || values.length() == 10) {
            "El respaldo contiene un preset EQ con un número de bandas no válido."
        }
        val gains = buildList {
            for (band in 0 until values.length()) {
                val gain = values.getDouble(band)
                require(gain.isFinite()) { "El respaldo contiene una ganancia EQ no válida." }
                add(gain.toFloat().coerceIn(-12f, 12f))
            }
        }
        val expandedGains = if (gains.size == 5) expandLegacyEqPreset(gains) else gains
        presetsByName[name.lowercase(Locale.ROOT)] = EqPreset(name, expandedGains, isCustom = true)
    }

    return PlayerBackupData(
        playlists = playlists,
        favoriteUris = favorites,
        playbackStats = PlaybackLibraryStats(statsTracks, history),
        eqPresets = presetsByName.values.toList()
    )
}

private fun mergePlayerBackup(
    local: PlayerBackupData,
    imported: PlayerBackupData
): PlayerBackupData {
    val playlists = local.playlists.toMutableList()
    imported.playlists.forEach { incoming ->
        val existingIndex = playlists.indexOfFirst { it.name.equals(incoming.name, ignoreCase = true) }
        if (existingIndex >= 0) {
            val existing = playlists[existingIndex]
            playlists[existingIndex] = existing.copy(
                trackUris = (existing.trackUris + incoming.trackUris).distinct()
            )
        } else {
            val id = incoming.id.takeIf { candidate -> playlists.none { it.id == candidate } }
                ?: UUID.randomUUID().toString()
            playlists += incoming.copy(id = id)
        }
    }

    val mergedStatsTracks = (local.playbackStats.tracks.keys + imported.playbackStats.tracks.keys)
        .associateWith { uri ->
            val localStats = local.playbackStats.tracks[uri]
            val importedStats = imported.playbackStats.tracks[uri]
            TrackPlayStats(
                playCount = maxOf(localStats?.playCount ?: 0, importedStats?.playCount ?: 0),
                lastPlayedAt = maxOf(localStats?.lastPlayedAt ?: 0L, importedStats?.lastPlayedAt ?: 0L)
            )
        }
    val mergedHistory = (local.playbackStats.history + imported.playbackStats.history)
        .distinctBy { it.uri to it.playedAt }
        .sortedByDescending { it.playedAt }
        .take(500)
    val presetsByName = linkedMapOf<String, EqPreset>()
    local.eqPresets.forEach { presetsByName[it.name.lowercase(Locale.ROOT)] = it }
    imported.eqPresets.forEach { presetsByName[it.name.lowercase(Locale.ROOT)] = it }

    return PlayerBackupData(
        playlists = playlists,
        favoriteUris = local.favoriteUris + imported.favoriteUris,
        playbackStats = PlaybackLibraryStats(mergedStatsTracks, mergedHistory),
        eqPresets = presetsByName.values.toList()
    )
}

private fun persistPlayerBackup(context: Context, data: PlayerBackupData): Boolean =
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("user_playlists_v1", playlistsToJson(data.playlists).toString())
        .putStringSet("favorite_track_uris_v1", data.favoriteUris.toSet())
        .putString("playback_library_stats_v1", playbackStatsToJson(data.playbackStats).toString())
        .putString("custom_eq_presets_v1", eqPresetsToJson(data.eqPresets).toString())
        .commit()

private const val MAX_PLAYER_BACKUP_CHARS = 16 * 1024 * 1024

private fun readPlayerBackupText(context: Context, uri: Uri): String {
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalStateException("No se pudo abrir el archivo seleccionado.")
    return input.bufferedReader(Charsets.UTF_8).use { reader ->
        val text = StringBuilder()
        val buffer = CharArray(8_192)
        while (true) {
            val remaining = MAX_PLAYER_BACKUP_CHARS + 1 - text.length
            if (remaining <= 0) throw IllegalArgumentException("El archivo de respaldo es demasiado grande.")
            val count = reader.read(buffer, 0, minOf(buffer.size, remaining))
            if (count < 0) break
            text.append(buffer, 0, count)
        }
        if (text.length > MAX_PLAYER_BACKUP_CHARS) {
            throw IllegalArgumentException("El archivo de respaldo es demasiado grande.")
        }
        text.toString()
    }
}

private fun loadUserPlaylists(context: Context): List<UserPlaylist> {
    val raw = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getString("user_playlists_v1", null) ?: return emptyList()
    return try {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val id = item.optString("id")
                val name = item.optString("name").trim()
                val uris = item.optJSONArray("tracks") ?: JSONArray()
                val tracks = buildList {
                    for (trackIndex in 0 until uris.length()) {
                        add(uris.getString(trackIndex))
                    }
                }.distinct()
                if (id.isNotBlank() && name.isNotBlank()) {
                    add(UserPlaylist(id, name, tracks))
                }
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveUserPlaylists(context: Context, playlists: List<UserPlaylist>): Boolean {
    val saved = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("user_playlists_v1", playlistsToJson(playlists).toString())
        .commit()
    if (saved) AuraPlaybackService.notifyBrowserLibraryChanged()
    return saved
}

private fun loadCustomEqPresets(context: Context): List<EqPreset> {
    val raw = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getString("custom_eq_presets_v1", null) ?: return emptyList()
    return try {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val name = item.optString("name").trim()
                val values = item.optJSONArray("gains") ?: continue
                if (name.isBlank() || values.length() !in setOf(5, 10)) continue
                val gains = buildList {
                    for (band in 0 until values.length()) {
                        val value = values.optDouble(band, Double.NaN)
                        if (!value.isFinite()) break
                        add(value.toFloat().coerceIn(-12f, 12f))
                    }
                }
                if (gains.size == values.length() && builtInEqPresets.none { it.name.equals(name, true) }) {
                    add(EqPreset(name, if (gains.size == 5) expandLegacyEqPreset(gains) else gains, isCustom = true))
                }
            }
        }.distinctBy { it.name.lowercase(Locale.ROOT) }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun expandLegacyEqPreset(gains: List<Float>): List<Float> =
    listOf(31.25, 62.5, 125.0, 250.0, 500.0, 1_000.0, 2_000.0, 4_000.0, 8_000.0, 16_000.0)
        .map { frequency ->
            val oldFrequencies = listOf(60.0, 230.0, 910.0, 3_600.0, 14_000.0)
            val upperIndex = oldFrequencies.indexOfFirst { it >= frequency }
            if (upperIndex < 0) gains.last()
            else if (upperIndex == 0) gains[0]
            else {
                val lowerIndex = upperIndex - 1
                val proportion =
                    (kotlin.math.ln(frequency) - kotlin.math.ln(oldFrequencies[lowerIndex])) /
                        (kotlin.math.ln(oldFrequencies[upperIndex]) - kotlin.math.ln(oldFrequencies[lowerIndex]))
                (gains[lowerIndex] + (gains[upperIndex] - gains[lowerIndex]) * proportion.toFloat())
                    .coerceIn(-12f, 12f)
            }
        }

private fun saveCustomEqPresets(context: Context, presets: List<EqPreset>): Boolean {
    return context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("custom_eq_presets_v1", eqPresetsToJson(presets).toString())
        .commit()
}

private fun installCrashCapture(context: Context) {
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        try {
            val text = buildString {
                append(thread.name)
                append(": ")
                append(throwable.javaClass.name)
                append(": ")
                append(throwable.message ?: "(sin mensaje)")
                append('\n')
                throwable.stackTrace.take(8).forEach {
                    append("  at ")
                    append(it.toString())
                    append('\n')
                }
                throwable.cause?.let {
                    append("Caused by: ")
                    append(it.javaClass.name)
                    append(": ")
                    append(it.message ?: "")
                }
            }
            context.getFileStreamPath("aura_crash.txt").writeText(text)
        } catch (_: Exception) {
        }
        previous?.uncaughtException(thread, throwable)
    }
}

private fun showLastCrashIfAny(context: Context) {
    try {
        val file = context.getFileStreamPath("aura_crash.txt")
        if (file.exists()) {
            val text = file.readText().take(500)
            file.delete()
            android.app.AlertDialog.Builder(context)
                .setTitle("Aura — diagnóstico")
                .setMessage(text)
                .setPositiveButton("Cerrar", null)
                .show()
        }
    } catch (_: Exception) {
    }
}

private fun recordServiceError(context: Context, throwable: Throwable) {
    try {
        val text = buildString {
            append("[svc] ")
            append(throwable.javaClass.name)
            append(": ")
            append(throwable.message ?: "(sin mensaje)")
            append('\n')
            throwable.stackTrace.take(6).forEach {
                append("  at ")
                append(it.toString())
                append('\n')
            }
            append('\n')
        }
        val file = context.getFileStreamPath("aura_crash.txt")
        val existing = if (file.exists()) file.readText() else ""
        file.writeText((text + existing).take(6000))
    } catch (_: Exception) {
    }
}

private fun savePlaybackState(context: Context) {
    try {
        val preferences = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        if (PlaybackStateHolder.queueUris.isEmpty() || PlaybackStateHolder.index !in PlaybackStateHolder.queueUris.indices) {
            preferences.edit().remove("last_playback_v1").apply()
            return
        }
        val obj = JSONObject().apply {
            put("queue", JSONArray(PlaybackStateHolder.queueUris))
            put("index", PlaybackStateHolder.index)
            put("elapsed", PlaybackStateHolder.elapsed)
            put("duration", PlaybackStateHolder.duration)
            put("wasPlaying", PlaybackStateHolder.wasPlaying)
        }
        preferences.edit()
            .putString("last_playback_v1", obj.toString())
            .apply()
    } catch (_: Exception) {
    }
}

private fun tracePlaybackStep(context: Context, step: String) {
    try {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(java.util.Date())
        context.getFileStreamPath("aura_trace.txt").appendText("$stamp · $step\n")
    } catch (_: Exception) {
    }
}

private fun clearPlaybackTrace(context: Context) {
    try {
        context.getFileStreamPath("aura_trace.txt").delete()
    } catch (_: Exception) {
    }
}

private fun showPlaybackTraceIfCrashed(context: Context) {
    try {
        if (context.getFileStreamPath("aura_crash.txt").exists()) return
        val file = context.getFileStreamPath("aura_trace.txt")
        if (!file.exists()) return
        val text = file.readText().take(500)
        file.delete()
        val interesting = text.contains("FALLO") || text.contains("Bloqueado") || text.contains("Leyendo el archivo")
        if (!interesting) return
        android.app.AlertDialog.Builder(context)
            .setTitle("Aura — diagnóstico de cierre")
            .setMessage("La app se cerró de golpe durante la reproducción. Últimos pasos registrados:\n\n$text")
            .setPositiveButton("Copiar") { _, _ ->
                try {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Aura", text))
                    android.widget.Toast.makeText(context, "Diagnóstico copiado — pégalo en el chat", android.widget.Toast.LENGTH_LONG).show()
                } catch (_: Exception) {
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    } catch (_: Exception) {
    }
}

private object EngineGate {
    @Volatile
    var ready: Boolean = false

    @Volatile
    var failed: Boolean = false
}

private fun loadPlaybackState(context: Context): SavedPlayback? {
    return try {
        val prefs = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("last_playback_v1", null) ?: return null
        val obj = JSONObject(raw)
        val arr = obj.optJSONArray("queue") ?: return null
        val queueUris = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            queueUris.add(arr.getString(i))
        }
        SavedPlayback(
            queueUris = queueUris,
            index = obj.optInt("index", -1),
            elapsed = obj.optDouble("elapsed", 0.0),
            duration = obj.optDouble("duration", 0.0),
            wasPlaying = obj.optBoolean("wasPlaying", false)
        )
    } catch (_: Exception) {
        null
    }
}

private object PlaybackStateHolder {
    @Volatile
    var queueUris: List<String> = emptyList()

    @Volatile
    var index: Int = -1

    @Volatile
    var elapsed: Double = 0.0

    @Volatile
    var duration: Double = 0.0

    @Volatile
    var wasPlaying: Boolean = false

    @Volatile
    var repeatMode: Int = 0

    @Volatile
    var shuffle: Boolean = false

    @Volatile
    var handledTrackGeneration: Long = 0L

    @Volatile
    var dspGain: Float = 1.0f

    @Volatile
    var focusDuckMultiplier: Float = 1.0f

    @Volatile
    var sleepTimerDeadlineMs: Long = 0L

    @Volatile
    var sleepTimerEndOfTrack: Boolean = false

    @Volatile
    var sleepTimerTrackGeneration: Long = 0L

    @Volatile
    var sleepTimerFading: Boolean = false

    @Volatile
    var bitPerfectMixerEnabled: Boolean = false

    @Volatile
    var preferredMixerDeviceId: Int = -1

    @Volatile
    var preferredMixerSampleRate: Int = 0

    @Volatile
    var lastMixerRouteDeviceId: Int = Int.MIN_VALUE

    @Volatile
    var lastMixerSourceSampleRate: Int = Int.MIN_VALUE

    @Volatile
    var lastMixerSourceIsDsd: Boolean = false
}

private fun playbackAudioAttributes(): AudioAttributes =
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

private fun currentOutputDeviceInfo(context: Context): AudioDeviceInfo? {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val routedId = if (AudioBridge.isNativeLibraryLoaded()) {
        AudioBridge.nativeGetOutputDeviceId()
    } else {
        -1
    }
    outputs.firstOrNull { it.id == routedId }?.let { return it }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return audioManager.getAudioDevicesForAttributes(playbackAudioAttributes()).firstOrNull()
    }
    return null
}

private fun isUsbAudioDevice(device: AudioDeviceInfo): Boolean =
    device.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
        device.type == AudioDeviceInfo.TYPE_USB_HEADSET

private fun outputDeviceName(device: AudioDeviceInfo?): String = when (device?.type) {
    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "DAC USB"
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Bluetooth"
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Auriculares"
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Altavoz"
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Auricular del teléfono"
    null -> "Salida no identificada"
    else -> "Salida externa"
}

private fun clearMixerPreference(audioManager: AudioManager, device: AudioDeviceInfo) {
    try {
        if (!audioManager.clearPreferredMixerAttributes(playbackAudioAttributes(), device)) {
            android.util.Log.w("AuraAudio", "Android no pudo borrar la preferencia del mezclador")
        }
    } catch (error: IllegalArgumentException) {
        android.util.Log.w("AuraAudio", "El dispositivo salió de ruta antes de borrar su preferencia", error)
    } catch (error: SecurityException) {
        android.util.Log.e("AuraAudio", "No se pudo borrar la preferencia del mezclador", error)
    }
}

private fun clearPreferredMixerAttributes(context: Context) {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val previousDeviceId = PlaybackStateHolder.preferredMixerDeviceId
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && previousDeviceId >= 0) {
        val device = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.id == previousDeviceId }
        if (device != null) clearMixerPreference(audioManager, device)
    }
    PlaybackStateHolder.bitPerfectMixerEnabled = false
    PlaybackStateHolder.preferredMixerDeviceId = -1
    PlaybackStateHolder.preferredMixerSampleRate = 0
}

private fun isDsdTrack(track: LibraryTrack): Boolean =
    track.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("dsf", "dff")

private fun configureUsbBitPerfectMixer(context: Context, track: LibraryTrack) {
    val outputDevice = currentOutputDeviceInfo(context)
    val sourceRate = track.sampleRateHz
    val isDsd = isDsdTrack(track)
    PlaybackStateHolder.lastMixerRouteDeviceId = outputDevice?.id ?: -1
    PlaybackStateHolder.lastMixerSourceSampleRate = sourceRate
    PlaybackStateHolder.lastMixerSourceIsDsd = isDsd

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        clearPreferredMixerAttributes(context)
        return
    }

    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    if (outputDevice == null || !isUsbAudioDevice(outputDevice)) {
        clearPreferredMixerAttributes(context)
        return
    }
    if (isDsd || sourceRate <= 0) {
        clearPreferredMixerAttributes(context)
        return
    }

    val supportedAttributes = try {
        audioManager.getSupportedMixerAttributes(outputDevice)
    } catch (error: IllegalArgumentException) {
        clearPreferredMixerAttributes(context)
        android.util.Log.w("AuraAudio", "El DAC USB dejó de estar disponible al consultar sus formatos", error)
        return
    } catch (error: SecurityException) {
        clearPreferredMixerAttributes(context)
        android.util.Log.e("AuraAudio", "No se pudieron consultar los formatos del DAC USB", error)
        return
    }
    val supportedFormat = supportedAttributes.firstOrNull { attributes ->
        val format = attributes.format
        format.sampleRate == sourceRate &&
            format.channelCount == 2 &&
            format.encoding in setOf(
                AudioFormat.ENCODING_PCM_16BIT,
                AudioFormat.ENCODING_PCM_24BIT_PACKED,
                AudioFormat.ENCODING_PCM_32BIT,
                AudioFormat.ENCODING_PCM_FLOAT
            )
    }?.format
    if (supportedFormat == null) {
        clearPreferredMixerAttributes(context)
        android.util.Log.i(
            "AuraAudio",
            "El DAC USB no ofrece mezcla bit-perfect a ${sourceRate} Hz; se mantiene la ruta estándar"
        )
        return
    }

    if (PlaybackStateHolder.preferredMixerDeviceId != outputDevice.id) {
        clearPreferredMixerAttributes(context)
    }
    val attributes = AudioMixerAttributes.Builder(supportedFormat)
        .setMixerBehavior(AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT)
        .build()
    try {
        val accepted = audioManager.setPreferredMixerAttributes(
            playbackAudioAttributes(),
            outputDevice,
            attributes
        )
        val applied = audioManager.getPreferredMixerAttributes(
            playbackAudioAttributes(),
            outputDevice
        )
        val isApplied = accepted &&
            applied != null &&
            applied.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
            applied.format.sampleRate == sourceRate
        if (isApplied) {
            PlaybackStateHolder.bitPerfectMixerEnabled = true
            PlaybackStateHolder.preferredMixerDeviceId = outputDevice.id
            PlaybackStateHolder.preferredMixerSampleRate = sourceRate
        } else {
            if (PlaybackStateHolder.preferredMixerDeviceId != outputDevice.id) {
                clearMixerPreference(audioManager, outputDevice)
            }
            clearPreferredMixerAttributes(context)
            android.util.Log.i(
                "AuraAudio",
                "Android rechazó la preferencia bit-perfect; se mantiene la ruta estándar"
            )
        }
    } catch (error: IllegalArgumentException) {
        clearPreferredMixerAttributes(context)
        android.util.Log.w("AuraAudio", "El DAC USB dejó de estar disponible al configurar el mezclador", error)
    } catch (error: SecurityException) {
        clearPreferredMixerAttributes(context)
        android.util.Log.e("AuraAudio", "No se pudo configurar el mezclador del DAC USB", error)
    }
}

private fun verifyPreferredMixerOutput(context: Context) {
    if (!PlaybackStateHolder.bitPerfectMixerEnabled || !AudioBridge.isNativeLibraryLoaded()) return
    val outputDeviceId = AudioBridge.nativeGetOutputDeviceId()
    val outputRate = AudioBridge.nativeGetOutputSampleRate()
    val expectedDeviceId = PlaybackStateHolder.preferredMixerDeviceId
    val expectedRate = PlaybackStateHolder.preferredMixerSampleRate
    val outputDevice = currentOutputDeviceInfo(context)
    if (outputDeviceId != expectedDeviceId ||
        outputRate != expectedRate ||
        outputDevice?.id != expectedDeviceId ||
        outputDevice?.let(::isUsbAudioDevice) != true
    ) {
        android.util.Log.w(
            "AuraAudio",
            "La salida real (${outputDeviceId}, ${outputRate} Hz) no coincide con la preferencia del DAC USB; se desactiva el estado bit-perfect"
        )
        clearPreferredMixerAttributes(context)
    }
}

private fun refreshActiveOutputMixerPreference(context: Context) {
    if (!AudioBridge.isNativeLibraryLoaded()) {
        clearPreferredMixerAttributes(context)
        return
    }
    val currentUri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index)
        ?: run {
            clearPreferredMixerAttributes(context)
            return
        }
    val track = BackgroundLibraryManager.tracks.value
        .firstOrNull { it.uri.toString() == currentUri }
    if (track == null) {
        clearPreferredMixerAttributes(context)
        return
    }
    val outputDeviceId = currentOutputDeviceInfo(context)?.id ?: -1
    val isDsd = isDsdTrack(track)
    if (PlaybackStateHolder.lastMixerRouteDeviceId == outputDeviceId &&
        PlaybackStateHolder.lastMixerSourceSampleRate == track.sampleRateHz &&
        PlaybackStateHolder.lastMixerSourceIsDsd == isDsd
    ) {
        verifyPreferredMixerOutput(context)
        return
    }
    configureUsbBitPerfectMixer(context, track)
    verifyPreferredMixerOutput(context)
}

private fun audioOutputDescription(
    context: Context,
    trackSampleRate: Int,
    isDsd: Boolean
): String {
    val device = currentOutputDeviceInfo(context)
    val outputName = outputDeviceName(device)
    val outputRate = if (AudioBridge.isNativeLibraryLoaded()) {
        AudioBridge.nativeGetOutputSampleRate()
    } else {
        0
    }
    fun formatHz(rate: Int): String =
        rate.takeIf { it > 0 }
            ?.let { String.format(Locale.US, "%,d Hz", it) }
            ?: "frecuencia desconocida"

    val source = "Archivo origen · ${formatHz(trackSampleRate)}"
    val processing = if (isDsd) "DSD→PCM/DSP" else "DSP"
    val finalRate = formatHz(outputRate)
    val mixerStatus = if (device?.let(::isUsbAudioDevice) == true) {
        if (PlaybackStateHolder.bitPerfectMixerEnabled &&
            PlaybackStateHolder.preferredMixerDeviceId == device.id &&
            PlaybackStateHolder.preferredMixerSampleRate == outputRate
        ) {
            " · Mezclador HAL bit-perfect"
        } else {
            " · Mezclador estándar"
        }
    } else {
        ""
    }
    return "$source → $processing → $outputName · $finalRate$mixerStatus"
}

private fun applyPlaybackOutputGain(scale: Float = 1.0f) {
    val gain = PlaybackStateHolder.dspGain *
        PlaybackStateHolder.focusDuckMultiplier *
        scale.coerceIn(0f, 1f)
    AudioBridge.nativeSetGain(gain.coerceIn(0f, 2f).toDouble())
}

private fun loadStereoBalance(context: Context): Float =
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getFloat("stereo_balance_v1", 0f)
        .coerceIn(-1f, 1f)

private fun saveStereoBalance(context: Context, balance: Float) {
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putFloat("stereo_balance_v1", balance.coerceIn(-1f, 1f))
        .apply()
}

private fun loadAppearanceMode(context: Context): AppearanceMode {
    val value = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getString("appearance_mode_v1", AppearanceMode.AURA_DARK.name)
    return AppearanceMode.values().firstOrNull { it.name == value } ?: AppearanceMode.AURA_DARK
}

private fun saveAppearanceMode(context: Context, mode: AppearanceMode) {
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("appearance_mode_v1", mode.name)
        .apply()
}

private fun loadAlbumViewMode(context: Context): AlbumViewMode {
    val value = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getString("album_view_mode_v1", AlbumViewMode.COMPACT.name)
    return AlbumViewMode.values().firstOrNull { it.name == value } ?: AlbumViewMode.COMPACT
}

private fun saveAlbumViewMode(context: Context, mode: AlbumViewMode) {
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("album_view_mode_v1", mode.name)
        .apply()
}

private fun loadReplayGainMode(context: Context): Int =
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getInt("replay_gain_mode_v1", 0)
        .coerceIn(0, 2)

private fun saveReplayGainMode(context: Context, mode: Int) {
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putInt("replay_gain_mode_v1", mode.coerceIn(0, 2))
        .apply()
}

private fun loadCrossfadeSeconds(context: Context): Float =
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .getFloat("crossfade_seconds_v1", 0f)
        .coerceIn(0f, 10f)

private fun saveCrossfadeSeconds(context: Context, seconds: Float) {
    context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
        .edit()
        .putFloat("crossfade_seconds_v1", seconds.coerceIn(0f, 10f))
        .apply()
}

private fun isContinuousAlbumPair(current: LibraryTrack?, next: LibraryTrack?): Boolean {
    if (current == null || next == null) return false
    return current.album.isNotBlank() &&
        next.album.isNotBlank() &&
        current.artist.isNotBlank() &&
        next.artist.isNotBlank() &&
        current.album.trim().equals(next.album.trim(), ignoreCase = true) &&
        current.artist.trim().equals(next.artist.trim(), ignoreCase = true)
}

private fun beginSleepTimerFade(context: Context) {
    synchronized(PlaybackStateHolder) {
        if (PlaybackStateHolder.sleepTimerFading) return
        PlaybackStateHolder.sleepTimerFading = true
        PlaybackStateHolder.sleepTimerDeadlineMs = 0L
        PlaybackStateHolder.sleepTimerEndOfTrack = false
        PlaybackStateHolder.sleepTimerTrackGeneration = 0L
    }

    val handler = Handler(Looper.getMainLooper())
    val startGain = PlaybackStateHolder.dspGain * PlaybackStateHolder.focusDuckMultiplier
    val steps = 36
    var step = 0
    val fade = object : Runnable {
        override fun run() {
            step += 1
            AudioBridge.nativeSetGain((startGain * (1f - step.toFloat() / steps).coerceAtLeast(0f)).toDouble())
            if (step < steps) {
                handler.postDelayed(this, 50L)
                return
            }

            AudioBridge.nativePause()
            applyPlaybackOutputGain()
            PlaybackStateHolder.wasPlaying = false
            PlaybackCommandBus.onPause?.invoke()
            AuraPlaybackService.refreshFromState(context)
            savePlaybackState(context.applicationContext)
            PlaybackStateHolder.sleepTimerFading = false
        }
    }
    handler.post(fade)
}

private fun consumeNativeTrackChange(generation: Long, queueIndex: Int): Int? =
    synchronized(PlaybackStateHolder) {
    if (generation <= PlaybackStateHolder.handledTrackGeneration) {
        return@synchronized null
    }
    PlaybackStateHolder.handledTrackGeneration = generation
    val index = queueIndex
    if (index !in PlaybackStateHolder.queueUris.indices) {
        return@synchronized null
    }
    PlaybackStateHolder.index = index
    PlaybackStateHolder.elapsed = 0.0
    PlaybackStateHolder.duration = 0.0
    index
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        installCrashCapture(applicationContext)
        showLastCrashIfAny(applicationContext)
        showPlaybackTraceIfCrashed(applicationContext)
        BackgroundLibraryManager.loadCacheNow(applicationContext)
        var coreReady by mutableStateOf(false)
        var precisionBits by mutableIntStateOf(0)
        Thread {
            val libOk = AudioBridge.isNativeLibraryLoaded()
            val ok = libOk && try {
                AudioBridge.nativeInit()
            } catch (_: Throwable) {
                false
            }
            EngineGate.ready = ok
            EngineGate.failed = !ok
            val engineError = if (!ok) {
                try {
                    AudioBridge.nativeGetLastError()
                } catch (_: Throwable) {
                    ""
                }
            } else ""
            val bits = if (ok) {
                try {
                    AudioBridge.nativeGetPrecisionBits()
                } catch (_: Throwable) {
                    0
                }
            } else 0
            coreReady = ok
            precisionBits = bits
            tracePlaybackStep(
                applicationContext,
                when {
                    ok -> "Motor de audio: OK ($bits bits)"
                    !libOk -> "FALLO: la librería del motor no cargó en este sistema — ${AudioBridge.loadError ?: "(sin detalle)"}"
                    engineError.isNotBlank() -> "FALLO canal de audio: $engineError"
                    else -> "FALLO: el motor no pudo abrir el canal de audio (sin detalle)"
                }
            )
        }.start()

        AppearanceState.mode.value = loadAppearanceMode(applicationContext)
        setContent {
            AuraMaterialTheme {
                AuraSwayInspiredApp(
                    coreReady = coreReady,
                    precisionBits = precisionBits
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        savePlaybackState(applicationContext)
    }

    override fun onStart() {
        super.onStart()
        if (PlaybackStateHolder.wasPlaying) {
            try {
                AudioBridge.nativePlay()
            } catch (_: Throwable) {
            }
        }
    }
}

@Composable
fun AuraSwayInspiredApp(coreReady: Boolean, precisionBits: Int) {
    val context = LocalContext.current

    var appearanceMode by remember { mutableStateOf(loadAppearanceMode(context)) }
    var albumViewMode by remember { mutableStateOf(loadAlbumViewMode(context)) }
    SideEffect {
        AppearanceState.mode.value = appearanceMode
        val activity = context as? ComponentActivity
        if (activity != null) {
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                isAppearanceLightStatusBars = appearanceMode == AppearanceMode.PEARL_WHITE
                isAppearanceLightNavigationBars = appearanceMode == AppearanceMode.PEARL_WHITE
            }
        }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var isShuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    var elapsedSeconds by remember { mutableDoubleStateOf(0.0) }
    var durationSeconds by remember { mutableDoubleStateOf(0.0) }
    var sampleRateHz by remember { mutableIntStateOf(0) }
    var audioOutputInfo by remember { mutableStateOf(audioOutputDescription(context, 0, false)) }
    var bitDepth by remember { mutableIntStateOf(0) }
    var realFormat by remember { mutableStateOf("") }
    var trackFormat by remember { mutableStateOf("LOSSLESS") }
    var dspGain by remember { mutableFloatStateOf(1.0f) }
    var stereoBalance by remember { mutableFloatStateOf(loadStereoBalance(context)) }
    var replayGainMode by remember { mutableIntStateOf(loadReplayGainMode(context)) }
    var crossfadeSeconds by remember { mutableFloatStateOf(loadCrossfadeSeconds(context)) }
    var playbackSpeed by remember { mutableFloatStateOf(1f) }
    var preservePitch by remember { mutableStateOf(true) }
    var loopStartSeconds by remember { mutableStateOf<Double?>(null) }
    var loopEndSeconds by remember { mutableStateOf<Double?>(null) }
    var sleepTimerDeadlineMs by remember { mutableLongStateOf(PlaybackStateHolder.sleepTimerDeadlineMs) }
    var sleepTimerEndOfTrack by remember { mutableStateOf(PlaybackStateHolder.sleepTimerEndOfTrack) }
    var lyricsDocument by remember { mutableStateOf<LyricsDocument?>(null) }
    var timerClockMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var spectrumLevels by remember { mutableStateOf(List(24) { 0f }) }
    val eqGainsDb = remember { mutableStateListOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f) }
    var customEqPresets by remember { mutableStateOf(loadCustomEqPresets(context)) }
    var userPlaylists by remember { mutableStateOf(loadUserPlaylists(context)) }
    var favoriteUris by remember { mutableStateOf(loadFavoriteUris(context)) }
    var playbackLibraryStats by remember { mutableStateOf(loadPlaybackLibraryStats(context)) }
    var pendingExportPlaylist by remember { mutableStateOf<UserPlaylist?>(null) }
    var pendingBackupExportJson by remember { mutableStateOf<String?>(null) }
    var isUserScrubbing by remember { mutableStateOf(false) }
    var finishedTrackHandled by remember { mutableStateOf(false) }

    var allowedFolders by remember { mutableStateOf(loadSavedFolderUris(context)) }
    var allowExternalStorage by remember { mutableStateOf(loadAllowExternalStorage(context)) }
    var persistedReadUris by remember { mutableStateOf(readPersistedReadUriSet(context)) }

    fun refreshPersistedReadUris() {
        persistedReadUris = readPersistedReadUriSet(context)
    }
    fun updateAppearanceMode(mode: AppearanceMode) {
        appearanceMode = mode
        AppearanceState.mode.value = mode
        saveAppearanceMode(context, mode)
    }
    fun updateAlbumViewMode(mode: AlbumViewMode) {
        albumViewMode = mode
        saveAlbumViewMode(context, mode)
    }
    val allScannedTracks by BackgroundLibraryManager.tracks.collectAsState()
    val isScanning by BackgroundLibraryManager.isScanning.collectAsState()
    var sortOrder by remember { mutableStateOf(SortOrder.TITLE) }
    var selectedCategoryFilter by remember { mutableStateOf<Pair<LibrarySection, String>?>(null) }

    var queue by remember { mutableStateOf(listOf<LibraryTrack>()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var currentTrack by remember { mutableStateOf<LibraryTrack?>(null) }
    var preloadedQueueIndex by remember { mutableIntStateOf(-1) }
    var isNowPlayingExpanded by remember { mutableStateOf(false) }
    var isDrawerOpen by remember { mutableStateOf(false) }
    var activeSection by remember { mutableStateOf(LibrarySection.ALL_SONGS) }
    val libraryListState = rememberLazyListState()
    val categoryListState = rememberLazyListState()

    LaunchedEffect(Unit) {
        while (true) {
            sleepTimerDeadlineMs = PlaybackStateHolder.sleepTimerDeadlineMs
            sleepTimerEndOfTrack = PlaybackStateHolder.sleepTimerEndOfTrack
            timerClockMs = System.currentTimeMillis()
            preloadedQueueIndex = if (AudioBridge.isNativeLibraryLoaded()) {
                AudioBridge.nativeGetPreloadedQueueIndex()
            } else {
                -1
            }
            val isDsd = realFormat.contains("DSD", ignoreCase = true) ||
                realFormat.contains("DSF", ignoreCase = true) ||
                realFormat.contains("DFF", ignoreCase = true)
            audioOutputInfo = audioOutputDescription(context, sampleRateHz, isDsd)
            delay(250L)
        }
    }

    LaunchedEffect(coreReady, playbackSpeed) {
        if (coreReady && AudioBridge.isNativeLibraryLoaded()) {
            AudioBridge.nativeSetPlaybackSpeed(playbackSpeed.toDouble())
        }
    }

    LaunchedEffect(coreReady, preservePitch) {
        if (coreReady && AudioBridge.isNativeLibraryLoaded()) {
            AudioBridge.nativeSetPitchPreservation(preservePitch)
        }
    }

    LaunchedEffect(crossfadeSeconds) {
        if (AudioBridge.isNativeLibraryLoaded()) {
            AudioBridge.nativeSetCrossfadeSeconds(crossfadeSeconds.toDouble())
        }
    }

    LaunchedEffect(currentTrack?.uri) {
        loopStartSeconds = null
        loopEndSeconds = null
        if (AudioBridge.isNativeLibraryLoaded()) {
            AudioBridge.nativeClearLoopPoints()
        }
    }

    LaunchedEffect(replayGainMode) {
        if (AudioBridge.isNativeLibraryLoaded()) {
            AudioBridge.nativeSetReplayGainMode(replayGainMode)
        }
    }

    LaunchedEffect(currentTrack?.uri, currentTrack?.lyricsUri) {
        val track = currentTrack
        lyricsDocument = track?.let { loadLyrics(context, it) }
    }

    fun refreshAllowedFoldersAndScan(folders: List<Uri>, externalAllowed: Boolean, forceRescan: Boolean = true) {
        refreshPersistedReadUris()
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
        refreshPersistedReadUris()
        val validFolders = allowedFolders.filter { uri ->
            hasReadPermission(context, uri) && (allowExternalStorage || !isExternalStorageUri(uri))
        }
        allowedFolders = validFolders
        saveFolderUris(context, validFolders)
        BackgroundLibraryManager.ensureLoaded(context, validFolders, allowExternalStorage)
    }

    var playbackRestored by remember { mutableStateOf(false) }
    LaunchedEffect(allScannedTracks) {
        if (playbackRestored || allScannedTracks.isEmpty()) return@LaunchedEffect
        playbackRestored = true
        val saved = loadPlaybackState(context) ?: return@LaunchedEffect
        val byUri = allScannedTracks.associateBy { it.uri.toString() }
        val restoredQueue = saved.queueUris.mapNotNull { byUri[it] }
        if (restoredQueue.isEmpty() || saved.index !in restoredQueue.indices) return@LaunchedEffect
        val track = restoredQueue[saved.index]
        queue = restoredQueue
        currentIndex = saved.index
        currentTrack = track
        elapsedSeconds = saved.elapsed
        durationSeconds = saved.duration
        progress = if (saved.duration > 0.0) {
            (saved.elapsed / saved.duration).toFloat().coerceIn(0f, 1f)
        } else 0f
        PlaybackStateHolder.queueUris = saved.queueUris
        PlaybackStateHolder.index = saved.index
        PlaybackStateHolder.elapsed = saved.elapsed
        PlaybackStateHolder.duration = saved.duration
        PlaybackStateHolder.repeatMode = repeatMode
        PlaybackStateHolder.shuffle = isShuffle
        PlaybackStateHolder.dspGain = dspGain
        val engineLoaded = withContext(Dispatchers.IO) {
            val loaded = loadTrackInRust(context, track)
            if (loaded) {
                AudioBridge.nativeSetCurrentQueueIndex(saved.index)
                AudioBridge.nativeSeekToSeconds(saved.elapsed)
                applyPlaybackOutputGain()
                AudioBridge.nativeSetStereoBalance(stereoBalance.toDouble())
                AudioBridge.nativeSetReplayGainMode(replayGainMode)
                for (i in eqGainsDb.indices) {
                    AudioBridge.nativeSetEqBand(i, eqGainsDb[i].toDouble())
                }
                PlaybackStateHolder.handledTrackGeneration = AudioBridge.nativeGetTrackGeneration()
                preloadNextTrack(context, restoredQueue, saved.index, repeatMode, isShuffle)
            }
            loaded
        }
        if (engineLoaded) {
            sampleRateHz = AudioBridge.nativeGetSampleRate()
            bitDepth = AudioBridge.nativeGetBitDepth()
            realFormat = AudioBridge.nativeGetCodecName()
            trackFormat = detectAudioFormat(context, track.sourceUri, track.fileName)
        }
        if (engineLoaded && saved.wasPlaying) {
            AudioBridge.nativePlay()
            isPlaying = true
            PlaybackStateHolder.wasPlaying = true
            if (!AuraPlaybackService.isRunning) AuraPlaybackService.start(context)
        }
    }

    fun updateDspGain(newGain: Float) {
        val clamped = newGain.coerceIn(0f, 1.5f)
        dspGain = clamped
        PlaybackStateHolder.dspGain = clamped
        applyPlaybackOutputGain()
    }

    fun updateStereoBalance(newBalance: Float) {
        val clamped = newBalance.coerceIn(-1f, 1f)
        stereoBalance = clamped
        AudioBridge.nativeSetStereoBalance(clamped.toDouble())
        saveStereoBalance(context, clamped)
    }

    fun updateReplayGainMode(mode: Int) {
        val clamped = mode.coerceIn(0, 2)
        replayGainMode = clamped
        AudioBridge.nativeSetReplayGainMode(clamped)
        saveReplayGainMode(context, clamped)
    }

    fun updateCrossfadeSeconds(seconds: Float) {
        val clamped = seconds.coerceIn(0f, 10f)
        crossfadeSeconds = clamped
        saveCrossfadeSeconds(context, clamped)
    }

    fun setSleepTimer(minutes: Int?, atTrackEnd: Boolean = false) {
        if (PlaybackStateHolder.sleepTimerFading) return
        PlaybackStateHolder.sleepTimerDeadlineMs =
            minutes?.let { System.currentTimeMillis() + it * 60_000L } ?: 0L
        PlaybackStateHolder.sleepTimerEndOfTrack = atTrackEnd
        PlaybackStateHolder.sleepTimerTrackGeneration =
            if (atTrackEnd) AudioBridge.nativeGetTrackGeneration() else 0L
        sleepTimerDeadlineMs = PlaybackStateHolder.sleepTimerDeadlineMs
        sleepTimerEndOfTrack = atTrackEnd
        timerClockMs = System.currentTimeMillis()
        AuraPlaybackService.refreshFromState(context)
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

    fun applyEqPreset(preset: EqPreset) {
        preset.gainsDb.forEachIndexed { index, gain ->
            updateEqBand(index, gain)
        }
    }

    fun persistPlaylists(updated: List<UserPlaylist>): Boolean {
        if (!saveUserPlaylists(context, updated)) {
            android.widget.Toast.makeText(
                context,
                "No se pudieron guardar las listas en el almacenamiento local.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
        userPlaylists = updated
        return true
    }

    fun createPlaylist(name: String): Boolean {
        val cleanName = name.trim()
        if (cleanName.isBlank() || userPlaylists.any { it.name.equals(cleanName, true) }) {
            android.widget.Toast.makeText(context, "El nombre está vacío o ya existe.", android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        return persistPlaylists(userPlaylists + UserPlaylist(UUID.randomUUID().toString(), cleanName, emptyList()))
    }

    fun renamePlaylist(id: String, name: String): Boolean {
        val cleanName = name.trim()
        if (cleanName.isBlank() || userPlaylists.any { it.id != id && it.name.equals(cleanName, true) }) {
            android.widget.Toast.makeText(context, "El nombre está vacío o ya existe.", android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        return persistPlaylists(userPlaylists.map { if (it.id == id) it.copy(name = cleanName) else it })
    }

    fun deletePlaylist(id: String): Boolean =
        persistPlaylists(userPlaylists.filterNot { it.id == id })

    fun addTrackToPlaylist(id: String, uri: String): Boolean {
        val updated = userPlaylists.map { playlist ->
            if (playlist.id == id && uri !in playlist.trackUris) {
                playlist.copy(trackUris = playlist.trackUris + uri)
            } else {
                playlist
            }
        }
        return persistPlaylists(updated)
    }

    fun removeTrackFromPlaylist(id: String, uri: String): Boolean {
        val updated = userPlaylists.map { playlist ->
            if (playlist.id == id) playlist.copy(trackUris = playlist.trackUris.filterNot { it == uri })
            else playlist
        }
        return persistPlaylists(updated)
    }

    fun toggleFavorite(uri: String): Boolean {
        val updated = if (uri in favoriteUris) favoriteUris - uri else favoriteUris + uri
        if (!saveFavoriteUris(context, updated)) {
            android.widget.Toast.makeText(
                context,
                "No se pudo guardar el cambio de Favoritos.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
        favoriteUris = updated
        return true
    }

    fun recordPlayedTrack(uri: String) {
        val updated = recordTrackPlay(context.applicationContext, uri)
        if (updated == null) {
            android.widget.Toast.makeText(
                context,
                "No se pudo actualizar el historial de reproducción.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        } else {
            playbackLibraryStats = updated
        }
    }

    fun importPlaylistText(text: String, fileName: String) {
        val entries = parseM3u(text)
        val matchedTracks = resolveM3uEntries(entries, allScannedTracks)
        if (matchedTracks.isEmpty()) {
            android.widget.Toast.makeText(
                context,
                "El M3U no contiene canciones disponibles en la biblioteca.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }
        val baseName = fileName.substringBeforeLast('.', fileName).trim().ifBlank { "Lista importada" }
        var importedName = baseName
        var suffix = 2
        while (userPlaylists.any { it.name.equals(importedName, ignoreCase = true) }) {
            importedName = "$baseName ($suffix)"
            suffix += 1
        }
        val playlist = UserPlaylist(
            id = UUID.randomUUID().toString(),
            name = importedName,
            trackUris = matchedTracks.map { it.uri.toString() }
        )
        if (persistPlaylists(userPlaylists + playlist)) {
            val skipped = entries.size - matchedTracks.size
            android.widget.Toast.makeText(
                context,
                "Lista «$importedName» importada: ${matchedTracks.size} canciones${if (skipped > 0) " · $skipped no encontradas" else ""}.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    val importPlaylistScope = rememberCoroutineScope()
    val metadataEditScope = rememberCoroutineScope()
    val importPlaylistLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importPlaylistScope.launch {
                val imported = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                            it.readText().take(2 * 1024 * 1024)
                        }
                    } catch (error: Exception) {
                        android.util.Log.e("AuraPlaylist", "No se pudo leer el archivo M3U", error)
                        null
                    }
                }
                if (imported == null) {
                    android.widget.Toast.makeText(
                        context,
                        "No se pudo leer el archivo M3U.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                } else {
                    importPlaylistText(
                        imported,
                        Uri.decode(uri.lastPathSegment ?: "Lista importada.m3u")
                    )
                }
            }
        }
    }
    val exportPlaylistLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { uri ->
        val playlist = pendingExportPlaylist
        pendingExportPlaylist = null
        if (uri != null && playlist != null) {
            val tracksByUri = allScannedTracks.associateBy { it.uri.toString() }
            val exported = try {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(buildM3u(playlist, tracksByUri))
                } ?: throw IllegalStateException("No se pudo abrir el destino del archivo M3U.")
                true
            } catch (error: Exception) {
                android.util.Log.e("AuraPlaylist", "No se pudo exportar la lista M3U", error)
                false
            }
            android.widget.Toast.makeText(
                context,
                if (exported) "Lista exportada como M3U." else "No se pudo exportar la lista M3U.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }
    val backupScope = rememberCoroutineScope()
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = pendingBackupExportJson
        pendingBackupExportJson = null
        if (uri != null && json != null) {
            backupScope.launch {
                val exported = try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                            it.write(json)
                        } ?: throw IllegalStateException("No se pudo abrir el destino del respaldo.")
                    }
                    true
                } catch (error: Exception) {
                    android.util.Log.e("AuraBackup", "No se pudo exportar el respaldo", error)
                    false
                }
                android.widget.Toast.makeText(
                    context,
                    if (exported) "Respaldo JSON exportado." else "No se pudo exportar el respaldo JSON.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            backupScope.launch {
                var importError: Exception? = null
                val imported = try {
                    withContext(Dispatchers.IO) {
                        parsePlayerBackup(readPlayerBackupText(context, uri).removePrefix("\uFEFF"))
                    }
                } catch (error: Exception) {
                    importError = error
                    android.util.Log.e("AuraBackup", "No se pudo leer o validar el respaldo", error)
                    null
                }
                if (imported == null) {
                    android.widget.Toast.makeText(
                        context,
                        "No se pudo importar el respaldo: ${importError?.message ?: "archivo inválido"}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                val merged = mergePlayerBackup(
                    PlayerBackupData(userPlaylists, favoriteUris, playbackLibraryStats, customEqPresets),
                    imported
                )
                val persisted = try {
                    withContext(Dispatchers.IO) { persistPlayerBackup(context, merged) }
                } catch (error: Exception) {
                    android.util.Log.e("AuraBackup", "No se pudieron guardar los datos importados", error)
                    false
                }
                if (!persisted) {
                    android.widget.Toast.makeText(
                        context,
                        "No se pudieron guardar los datos importados.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                userPlaylists = merged.playlists
                favoriteUris = merged.favoriteUris
                playbackLibraryStats = merged.playbackStats
                customEqPresets = merged.eqPresets
                android.widget.Toast.makeText(
                    context,
                    "Respaldo fusionado: playlists, favoritos, estadísticas y presets EQ actualizados.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun saveEqPreset(name: String): Boolean {
        val cleanName = name.trim()
        if (cleanName.isBlank() || builtInEqPresets.any { it.name.equals(cleanName, true) }) {
            android.widget.Toast.makeText(context, "Elige un nombre distinto a los presets base.", android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        val preset = EqPreset(cleanName, eqGainsDb.toList(), isCustom = true)
        val updated = customEqPresets.filterNot { it.name.equals(cleanName, true) } + preset
        if (!saveCustomEqPresets(context, updated)) {
            android.widget.Toast.makeText(
                context,
                "No se pudo guardar el preset en el almacenamiento local.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
        customEqPresets = updated
        return true
    }

    fun deleteEqPreset(name: String): Boolean {
        val updated = customEqPresets.filterNot { it.name == name }
        if (!saveCustomEqPresets(context, updated)) {
            android.widget.Toast.makeText(
                context,
                "No se pudo borrar el preset del almacenamiento local.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return false
        }
        customEqPresets = updated
        return true
    }

    LaunchedEffect(isPlaying) {
        if (!isPlaying || !AudioBridge.isNativeLibraryLoaded()) {
            spectrumLevels = List(24) { 0f }
            return@LaunchedEffect
        }
        while (isPlaying) {
            spectrumLevels = AudioBridge.nativeGetSpectrumLevels()
                .take(24)
                .map { it.coerceIn(0f, 1f) }
                .let { levels -> levels + List((24 - levels.size).coerceAtLeast(0)) { 0f } }
            delay(50L)
        }
    }

    fun setPlaybackPlaying(play: Boolean) {
        PlaybackStateHolder.wasPlaying = play
        if (play) {
            tracePlaybackStep(context, "Abriendo el stream de audio")
            AudioBridge.nativePlay()
            isPlaying = true
            if (!AuraPlaybackService.isRunning) {
                tracePlaybackStep(context, "Iniciando el servicio de notificación")
                AuraPlaybackService.start(context)
            }
        } else {
            AudioBridge.nativePause()
            isPlaying = false
        }
        AuraPlaybackService.refreshFromState(context)
        if (play) {
            Handler(Looper.getMainLooper()).postDelayed({
                clearPlaybackTrace(context)
            }, 3000L)
        }
    }

    var playRequestGeneration = 0
    val playLoadLock = Any()

    fun playFromQueue(targetQueue: List<LibraryTrack>, idx: Int) {
        if (targetQueue.isEmpty() || idx !in targetQueue.indices) return
        if (!AudioBridge.isNativeLibraryLoaded() || EngineGate.failed) {
            val libOk = AudioBridge.isNativeLibraryLoaded()
            val reason = if (libOk) {
                try {
                    AudioBridge.nativeGetLastError()
                } catch (t: Throwable) {
                    "${t.javaClass.simpleName}: ${t.message ?: "(sin mensaje)"}"
                }
            } else ""
            val detail = when {
                !libOk -> "La librería del motor no cargó — ${AudioBridge.loadError ?: "(sin detalle)"}"
                reason.isNotBlank() -> reason
                else -> "(sin detalle del motor)"
            }
            tracePlaybackStep(context, "Bloqueado: motor de audio no disponible — $detail")
            val dialogShown = try {
                android.app.AlertDialog.Builder(context)
                    .setTitle("Aura — diagnóstico del motor")
                    .setMessage("El motor de audio no pudo iniciarse en este teléfono.\n\nLibrería cargada: ${if (libOk) "sí" else "no"}\n\nDetalle:\n$detail")
                    .setPositiveButton("Copiar") { _, _ ->
                        try {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("Aura", detail))
                            android.widget.Toast.makeText(context, "Diagnóstico copiado — pégalo en el chat", android.widget.Toast.LENGTH_LONG).show()
                        } catch (_: Exception) {
                        }
                    }
                    .setNegativeButton("Cerrar", null)
                    .show()
                true
            } catch (_: Exception) {
                false
            }
            if (!dialogShown) {
                android.widget.Toast.makeText(
                    context,
                    "El motor de audio no está disponible en este teléfono",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        val rawTrack = targetQueue[idx]
        if (rawTrack.isExternalStorage && (!allowExternalStorage || !hasReadPermission(context, rawTrack.folderUri))) {
            return
        }
        val trackWithArt = rawTrack
        queue = targetQueue
        currentIndex = idx
        currentTrack = trackWithArt
        PlaybackStateHolder.queueUris = targetQueue.map { it.uri.toString() }
        PlaybackStateHolder.index = idx
        PlaybackStateHolder.repeatMode = repeatMode
        PlaybackStateHolder.shuffle = isShuffle
        PlaybackStateHolder.dspGain = dspGain
        progress = 0f
        elapsedSeconds = 0.0

        val generation = synchronized(playLoadLock) { ++playRequestGeneration }
        val appContext = context.applicationContext
        val trackUri = trackWithArt.uri
        val trackName = trackWithArt.fileName
        Thread {
            synchronized(playLoadLock) {
                if (generation != playRequestGeneration) return@Thread
                tracePlaybackStep(appContext, "Leyendo el archivo ($trackName)")
                val loaded = loadTrackInRust(appContext, trackWithArt)
                if (generation != playRequestGeneration) return@Thread
                if (loaded) {
                    AudioBridge.nativeSetCurrentQueueIndex(idx)
                    PlaybackStateHolder.handledTrackGeneration = AudioBridge.nativeGetTrackGeneration()
                    applyPlaybackOutputGain()
                    AudioBridge.nativeSetStereoBalance(stereoBalance.toDouble())
                    AudioBridge.nativeSetReplayGainMode(replayGainMode)
                    val updatedStats = recordTrackPlay(appContext, trackUri.toString())
                    Handler(Looper.getMainLooper()).post {
                        if (updatedStats != null) {
                            playbackLibraryStats = updatedStats
                        } else {
                            android.widget.Toast.makeText(
                                appContext,
                                "No se pudo actualizar el historial de reproducción.",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    for (i in eqGainsDb.indices) {
                        AudioBridge.nativeSetEqBand(i, eqGainsDb[i].toDouble())
                    }
                    preloadNextTrack(appContext, targetQueue, idx, repeatMode, isShuffle)
                    durationSeconds = AudioBridge.nativeGetDurationSeconds()
                    sampleRateHz = AudioBridge.nativeGetSampleRate()
                    bitDepth = AudioBridge.nativeGetBitDepth()
                    realFormat = AudioBridge.nativeGetCodecName()
                    trackFormat = detectAudioFormat(appContext, trackWithArt.sourceUri, trackName)
                    setPlaybackPlaying(true)
                } else {
                    clearPlaybackTrace(appContext)
                    val detail = try {
                        AudioBridge.nativeGetLastError().takeIf { it.isNotBlank() }
                    } catch (_: Throwable) {
                        null
                    } ?: "No se pudo abrir o decodificar el archivo."
                    Handler(Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(
                            appContext,
                            "No se pudo reproducir $trackName: ${detail.take(180)}",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    durationSeconds = 0.0
                    sampleRateHz = 0
                    trackFormat = "LOSSLESS"
                    setPlaybackPlaying(false)
                }
            }
        }.start()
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

    fun syncNativeTrack(index: Int) {
        val track = queue.getOrNull(index) ?: return
        currentIndex = index
        currentTrack = track
        elapsedSeconds = 0.0
        progress = 0f
        durationSeconds = AudioBridge.nativeGetDurationSeconds()
        sampleRateHz = AudioBridge.nativeGetSampleRate()
        bitDepth = AudioBridge.nativeGetBitDepth()
        realFormat = AudioBridge.nativeGetCodecName()
        trackFormat = detectAudioFormat(context, track.sourceUri, track.fileName)
        finishedTrackHandled = false
        PlaybackStateHolder.index = index
        PlaybackStateHolder.elapsed = 0.0
        PlaybackStateHolder.duration = durationSeconds
        recordPlayedTrack(track.uri.toString())
        preloadNextTrackAsync(context.applicationContext, queue.toList(), index, repeatMode, isShuffle)
        AuraPlaybackService.refreshFromState(context)
    }

    LaunchedEffect(repeatMode, isShuffle) {
        PlaybackStateHolder.repeatMode = repeatMode
        PlaybackStateHolder.shuffle = isShuffle
        if (queue.isNotEmpty()) {
            val requestGeneration = preloadRequestGeneration.incrementAndGet()
            withContext(Dispatchers.IO) {
                preloadNextTrack(
                    context,
                    queue,
                    currentIndex,
                    repeatMode,
                    isShuffle,
                    requestGeneration
                )
            }
        }
    }

    LaunchedEffect(isPlaying, queue.size, repeatMode, isUserScrubbing) {
        while (isPlaying) {
            delay(150L)
            if (isUserScrubbing) continue
            val generation = AudioBridge.nativeGetTrackGeneration()
            val sleepAtTrackEnd = PlaybackStateHolder.sleepTimerEndOfTrack &&
                generation > PlaybackStateHolder.sleepTimerTrackGeneration
            val sleepByDeadline = PlaybackStateHolder.sleepTimerDeadlineMs > 0L &&
                System.currentTimeMillis() >= PlaybackStateHolder.sleepTimerDeadlineMs
            if (sleepAtTrackEnd || sleepByDeadline) {
                beginSleepTimerFade(context)
            }
            val changedIndex = consumeNativeTrackChange(
                generation,
                AudioBridge.nativeGetCurrentQueueIndex()
            )
            if (changedIndex != null) syncNativeTrack(changedIndex)
            val realPos = AudioBridge.nativeGetPositionSeconds()
            val realDur = AudioBridge.nativeGetDurationSeconds()
            if (realDur > 0.0) {
                durationSeconds = realDur
            }
            elapsedSeconds = realPos
            PlaybackStateHolder.elapsed = realPos
            if (realDur > 0.0) {
                PlaybackStateHolder.duration = realDur
            }
            val trackFinished = AudioBridge.nativeIsTrackFinished()
            if (!trackFinished) {
                finishedTrackHandled = false
            } else if (!finishedTrackHandled) {
                finishedTrackHandled = true
                if (PlaybackStateHolder.sleepTimerEndOfTrack || PlaybackStateHolder.sleepTimerFading) {
                    beginSleepTimerFade(context)
                    continue
                }
                val decodeError = AudioBridge.nativeGetLastError()
                if (decodeError.isNotBlank()) {
                    android.widget.Toast.makeText(
                        context,
                        "Error de reproducción: ${decodeError.take(180)}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    setPlaybackPlaying(false)
                    AuraPlaybackService.stop(context)
                    continue
                }
                when (repeatMode) {
                    2 -> {
                        AudioBridge.nativeSeekToSeconds(0.0)
                        elapsedSeconds = 0.0
                        progress = 0f
                    }
                    1 -> if (queue.isNotEmpty()) {
                        playFromQueue(queue, (currentIndex + 1) % queue.size)
                    } else {
                        setPlaybackPlaying(false)
                        AuraPlaybackService.stop(context)
                    }
                    else -> {
                        if (currentIndex < queue.lastIndex) {
                            playFromQueue(queue, currentIndex + 1)
                        } else {
                            setPlaybackPlaying(false)
                            AuraPlaybackService.stop(context)
                        }
                    }
                }
                continue
            }
            if (durationSeconds > 0.0) {
                progress = (realPos / durationSeconds).toFloat().coerceIn(0f, 1f)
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

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return
        val updated = queue.toMutableList().apply {
            add(toIndex, removeAt(fromIndex))
        }
        val updatedCurrentIndex = when {
            currentIndex == fromIndex -> toIndex
            fromIndex < currentIndex && toIndex >= currentIndex -> currentIndex - 1
            fromIndex > currentIndex && toIndex <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }
        queue = updated
        currentIndex = updatedCurrentIndex
        PlaybackStateHolder.queueUris = updated.map { it.uri.toString() }
        PlaybackStateHolder.index = updatedCurrentIndex
        AudioBridge.nativeSetCurrentQueueIndex(updatedCurrentIndex)
        invalidatePreloadedTrack()
        preloadNextTrackAsync(context.applicationContext, updated, updatedCurrentIndex, repeatMode, isShuffle)
        savePlaybackState(context)
        AuraPlaybackService.refreshFromState(context)
    }

    fun removeQueueItem(removeIndex: Int) {
        if (removeIndex !in queue.indices) return
        val removedCurrent = removeIndex == currentIndex
        val updated = queue.toMutableList().apply { removeAt(removeIndex) }
        if (updated.isEmpty()) {
            queue = emptyList()
            currentIndex = 0
            PlaybackStateHolder.queueUris = emptyList()
            PlaybackStateHolder.index = -1
            AudioBridge.nativeSetCurrentQueueIndex(-1)
            invalidatePreloadedTrack()
            setPlaybackPlaying(false)
            savePlaybackState(context)
            return
        }
        val nextCurrentIndex = when {
            removedCurrent -> removeIndex.coerceAtMost(updated.lastIndex)
            removeIndex < currentIndex -> currentIndex - 1
            else -> currentIndex
        }
        if (removedCurrent) {
            playFromQueue(updated, nextCurrentIndex)
        } else {
            queue = updated
            currentIndex = nextCurrentIndex
            PlaybackStateHolder.queueUris = updated.map { it.uri.toString() }
            PlaybackStateHolder.index = nextCurrentIndex
            AudioBridge.nativeSetCurrentQueueIndex(nextCurrentIndex)
            invalidatePreloadedTrack()
            preloadNextTrackAsync(context.applicationContext, updated, nextCurrentIndex, repeatMode, isShuffle)
            savePlaybackState(context)
            AuraPlaybackService.refreshFromState(context)
        }
    }

    DisposableEffect(Unit) {
        PlaybackCommandBus.onPlay = { setPlaybackPlaying(true) }
        PlaybackCommandBus.onPause = { setPlaybackPlaying(false) }
        PlaybackCommandBus.onNext = { skipNext() }
        PlaybackCommandBus.onPrevious = { skipPrevious() }
        PlaybackCommandBus.onNativeTrackChanged = { syncNativeTrack(it) }
        PlaybackCommandBus.onPlaybackStatsChanged = { playbackLibraryStats = it }
        PlaybackCommandBus.isPlayingProvider = { isPlaying }
        PlaybackCommandBus.metadataProvider = {
            currentTrack?.let { PlaybackMetadata(it.title, it.artist, (durationSeconds * 1000).toLong()) }
        }
        PlaybackCommandBus.onExternalQueueChanged = { externalQueue ->
            queue = externalQueue
            currentIndex = PlaybackStateHolder.index.coerceIn(externalQueue.indices)
            currentTrack = externalQueue.getOrNull(currentIndex)
            repeatMode = 0
            isShuffle = false
            elapsedSeconds = 0.0
            durationSeconds = AudioBridge.nativeGetDurationSeconds()
            progress = 0f
            sampleRateHz = AudioBridge.nativeGetSampleRate()
            bitDepth = AudioBridge.nativeGetBitDepth()
            realFormat = AudioBridge.nativeGetCodecName()
            currentTrack?.let { trackFormat = detectAudioFormat(context, it.sourceUri, it.fileName) }
            isPlaying = true
            finishedTrackHandled = false
            PlaybackStateHolder.elapsed = 0.0
            PlaybackStateHolder.duration = durationSeconds
        }
        onDispose {
            PlaybackCommandBus.onPlay = null
            PlaybackCommandBus.onPause = null
            PlaybackCommandBus.onNext = null
            PlaybackCommandBus.onPrevious = null
            PlaybackCommandBus.onNativeTrackChanged = null
            PlaybackCommandBus.onPlaybackStatsChanged = null
            PlaybackCommandBus.isPlayingProvider = null
            PlaybackCommandBus.metadataProvider = null
            PlaybackCommandBus.onExternalQueueChanged = null
        }
    }

    val visibleTracks = remember(allScannedTracks, allowExternalStorage, sortOrder, persistedReadUris) {
        val permitted = allScannedTracks.filter { track ->
            track.folderUri.toString() in persistedReadUris && (allowExternalStorage || !track.isExternalStorage)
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

    LaunchedEffect(visibleTracks) {
        val toPrefetch = visibleTracks.take(100)
        if (toPrefetch.isEmpty()) return@LaunchedEffect
        val parallelism = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
        val permits = Semaphore(permits = parallelism)
        coroutineScope {
            toPrefetch.map { track ->
                async(Dispatchers.IO) {
                    permits.withPermit {
                        val key = artworkCacheKey(track.uri.toString(), 256)
                        if (ArtworkMemoryCache.get(key) == null) {
                            (loadArtworkFromDisk(context, track.uri, maxDim = 256)
                                ?: loadArtworkFromDisk(context, track.sourceUri, maxDim = 256))?.let {
                                ArtworkMemoryCache.put(key, it)
                            }
                        }
                    }
                }
            }.awaitAll()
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

    val audioSpecBadge = remember(currentTrack, trackFormat, realFormat, sampleRateKhzText, bitDepth) {
        when {
            currentTrack == null -> "LOSSLESS"
            else -> {
                val compatible = when (trackFormat.uppercase()) {
                    "WAV" -> realFormat == "PCM"
                    "M4A" -> realFormat == "AAC" || realFormat == "ALAC"
                    "FLAC" -> realFormat == "FLAC" || realFormat.isBlank()
                    "MP3" -> realFormat == "MP3" || realFormat.isBlank()
                    "OGG" -> realFormat == "VORBIS" || realFormat == "OPUS" || realFormat.isBlank()
                    else -> true
                }
                val shown = if (compatible) trackFormat else realFormat
                val base = if (bitDepth > 0) "$shown • $sampleRateKhzText • ${bitDepth}-BIT"
                           else "$shown • $sampleRateKhzText"
                if (compatible) base else "⚠ $base"
            }
        }
    }

    val currentSubtitle = remember(
        currentTrack, currentIndex, queue.size, coreReady, precisionBits
    ) {
        val track = currentTrack
        if (track == null) {
            if (coreReady) "Motor ${precisionBits}-Bit Float • Elige tus carpetas" else "Elige carpetas de música"
        } else {
            val info = listOf(track.artist, track.album)
                .filter { it.isNotBlank() }
                .joinToString(" — ")
            if (info.isNotBlank()) {
                info
            } else {
                "Pista ${currentIndex + 1} de ${queue.size}"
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

    val currentArtwork = currentTrack?.let { rememberTrackArtwork(it, allowExtract = true, maxDim = 512) }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BgDark)
                .blur(contentBlurRadius)
        ) {
            BlurredCoverBackdrop(artwork = currentArtwork, darkAlpha = 0.88f, bottomLift = 0.30f)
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
                        artwork = currentArtwork,
                        audioSpecBadge = audioSpecBadge,
                        audioOutputInfo = audioOutputInfo,
                        spectrumLevels = spectrumLevels,
                        isPlaying = isPlaying,
                        isShuffle = isShuffle,
                        repeatMode = repeatMode,
                        isFavorite = currentTrack?.uri?.toString()?.let { it in favoriteUris } == true,
                        onToggleFavorite = {
                            currentTrack?.uri?.toString()?.let { toggleFavorite(it) }
                        },
                        playbackSpeed = playbackSpeed,
                        preservePitch = preservePitch,
                        loopStartSeconds = loopStartSeconds,
                        loopEndSeconds = loopEndSeconds,
                        onPlaybackSpeedChange = { playbackSpeed = it },
                        onPreservePitchChange = { preservePitch = it },
                        onMarkLoopStart = {
                            val position = AudioBridge.nativeGetPositionSeconds()
                                .coerceIn(0.0, durationSeconds.takeIf { it > 0.0 } ?: Double.MAX_VALUE)
                            loopStartSeconds = position
                            loopEndSeconds = null
                            AudioBridge.nativeClearLoopPoints()
                        },
                        onMarkLoopEnd = {
                            val start = loopStartSeconds
                            val end = AudioBridge.nativeGetPositionSeconds()
                            if (start == null || end <= start + 0.05 ||
                                (durationSeconds > 0.0 && end > durationSeconds)
                            ) {
                                android.widget.Toast.makeText(
                                    context,
                                    "Marca A y luego B en un punto posterior.",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else if (AudioBridge.nativeSetLoopPoints(start, end)) {
                                loopEndSeconds = end
                            } else {
                                android.widget.Toast.makeText(
                                    context,
                                    "No se pudo activar el bucle A–B.",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onClearLoop = {
                            AudioBridge.nativeClearLoopPoints()
                            loopStartSeconds = null
                            loopEndSeconds = null
                        },
                        progress = progress,
                        elapsedSeconds = elapsedSeconds,
                        durationSeconds = durationSeconds,
                        lyrics = lyricsDocument,
                        currentLyricTimeMs = (elapsedSeconds * 1_000.0).toLong(),
                        queue = queue,
                        currentQueueIndex = currentIndex,
                        sleepTimerDeadlineMs = sleepTimerDeadlineMs,
                        sleepTimerEndOfTrack = sleepTimerEndOfTrack,
                        timerClockMs = timerClockMs,
                        onQueueSelect = { playFromQueue(queue, it) },
                        onQueueMove = { from, to -> moveQueueItem(from, to) },
                        onQueueRemove = { removeQueueItem(it) },
                        onSetSleepTimer = { minutes, endOfTrack -> setSleepTimer(minutes, endOfTrack) },
                        onScrubbingChange = { scrubbing -> isUserScrubbing = scrubbing },
                        onProgressChange = { newProg ->
                            progress = newProg
                            val effectiveDuration = if (durationSeconds > 0.0) durationSeconds else 240.0
                            elapsedSeconds = newProg * effectiveDuration
                            PlaybackStateHolder.elapsed = newProg * effectiveDuration
                        },
                        onSeekCommit = { finalProg ->
                            val effectiveDuration = if (durationSeconds > 0.0) durationSeconds else 240.0
                            val targetSec = finalProg * effectiveDuration
                            elapsedSeconds = targetSec
                            PlaybackStateHolder.elapsed = targetSec
                            AudioBridge.nativeSeekToSeconds(targetSec)
                        },
                        onTogglePlay = { setPlaybackPlaying(!isPlaying) },
                        onSkipNext = { skipNext() },
                        onSkipPrevious = { skipPrevious() },
                        onToggleShuffle = { isShuffle = !isShuffle },
                        onCycleRepeat = { repeatMode = (repeatMode + 1) % 3 },
                        onCollapse = { isNowPlayingExpanded = false }
                    )
                } else {
                    CollapsedHomeWithPillPlayer(
                        songsListState = libraryListState,
                        categoriesListState = categoryListState,
                        activeSection = activeSection,
                        appearanceMode = appearanceMode,
                        albumViewMode = albumViewMode,
                        onAppearanceModeChange = { updateAppearanceMode(it) },
                        onAlbumViewModeChange = { updateAlbumViewMode(it) },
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
                        spectrumLevels = spectrumLevels,
                        favoriteUris = favoriteUris,
                        playbackStats = playbackLibraryStats.tracks,
                        recentHistory = playbackLibraryStats.history,
                        onToggleFavorite = { toggleFavorite(it) },
                        onSaveTrackMetadata = { track, metadata, artworkBytes ->
                            metadataEditScope.launch {
                                try {
                                    val (result, updatedTrack) = withContext(Dispatchers.IO) {
                                        val editResult = persistTrackMetadataEdit(
                                            context,
                                            track,
                                            metadata,
                                            artworkBytes
                                        )
                                        val editedTrack = track.copy(
                                            title = metadata.title,
                                            artist = metadata.artist,
                                            album = metadata.album,
                                            year = metadata.year,
                                            artwork = editResult.artwork ?: track.artwork
                                        )
                                        BackgroundLibraryManager.replaceTrack(context, editedTrack)
                                        editResult to editedTrack
                                    }
                                    queue = queue.map { queued ->
                                        if (queued.uri == track.uri) updatedTrack else queued
                                    }
                                    if (currentTrack?.uri == track.uri) {
                                        currentTrack = updatedTrack
                                    }
                                    result.artwork?.let { artwork ->
                                        ArtworkMemoryCache.put(
                                            artworkCacheKey(track.uri.toString(), 256),
                                            artwork
                                        )
                                        ArtworkMemoryCache.put(
                                            artworkCacheKey(track.uri.toString(), 512),
                                            artwork
                                        )
                                    }
                                    if (allowedFolders.isNotEmpty()) {
                                        BackgroundLibraryManager.startBackgroundScan(
                                            context,
                                            allowedFolders,
                                            allowExternalStorage,
                                            showFullBlockingSpinner = false
                                        )
                                    }
                                    AuraPlaybackService.refreshFromState(context)
                                    android.widget.Toast.makeText(
                                        context,
                                        when (result.sourceWrite) {
                                            MetadataSourceWrite.WRITTEN ->
                                                "Etiquetas guardadas en el archivo."
                                            MetadataSourceWrite.FALLBACK ->
                                                "Cambios guardados en Aura; el archivo no permitió escritura."
                                            MetadataSourceWrite.RESTORE_FAILED ->
                                                "Cambios locales guardados, pero no se pudo restaurar el archivo original."
                                        },
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                } catch (error: Exception) {
                                    android.util.Log.e(
                                        "AuraMetadata",
                                        "No se pudieron guardar los cambios de ${track.fileName}",
                                        error
                                    )
                                    android.widget.Toast.makeText(
                                        context,
                                        "No se pudieron guardar los cambios: ${error.message ?: "error desconocido"}",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        userPlaylists = userPlaylists,
                        onCreatePlaylist = { createPlaylist(it) },
                        onRenamePlaylist = { id, name -> renamePlaylist(id, name) },
                        onDeletePlaylist = { deletePlaylist(it) },
                        onImportPlaylist = { importPlaylistLauncher.launch(arrayOf("audio/x-mpegurl", "application/x-mpegurl", "text/plain")) },
                        onExportPlaylist = { playlist ->
                            pendingExportPlaylist = playlist
                            val safeName = playlist.name.replace(Regex("""[\\/:*?"<>|]"""), "_")
                            exportPlaylistLauncher.launch("$safeName.m3u")
                        },
                        onAddTrackToPlaylist = { id, uri -> addTrackToPlaylist(id, uri) },
                        onRemoveTrackFromPlaylist = { id, uri -> removeTrackFromPlaylist(id, uri) },
                        dspGain = dspGain,
                        stereoBalance = stereoBalance,
                        replayGainMode = replayGainMode,
                        eqGainsDb = eqGainsDb,
                        onDspGainChange = { updateDspGain(it) },
                        onStereoBalanceChange = { updateStereoBalance(it) },
                        onReplayGainModeChange = { updateReplayGainMode(it) },
                        crossfadeSeconds = crossfadeSeconds,
                        continuousAlbumNext = isContinuousAlbumPair(
                            currentTrack,
                            queue.getOrNull(preloadedQueueIndex)
                                ?: if (!isShuffle) {
                                    nextQueueIndex(queue.size, currentIndex, repeatMode, false)
                                        ?.let(queue::getOrNull)
                                } else {
                                    null
                                }
                        ),
                        onCrossfadeSecondsChange = { updateCrossfadeSeconds(it) },
                        onEqBandChange = { band, db -> updateEqBand(band, db) },
                        onResetEq = { resetEqBands() },
                        eqPresets = builtInEqPresets + customEqPresets,
                        onApplyEqPreset = { applyEqPreset(it) },
                        onSaveEqPreset = { saveEqPreset(it) },
                        onDeleteEqPreset = { deleteEqPreset(it) },
                        onExportBackup = {
                            pendingBackupExportJson = buildPlayerBackupJson(
                                userPlaylists,
                                favoriteUris,
                                playbackLibraryStats,
                                customEqPresets
                            )
                            exportBackupLauncher.launch("Aura-Ultra-Player-backup.json")
                        },
                        onImportBackup = {
                            importBackupLauncher.launch(arrayOf("application/json", "text/json", "text/plain"))
                        },
                        onOpenDrawer = { isDrawerOpen = true },
                        onPlayTrackList = { list, idx -> playFromQueue(list, idx) },
                        onPickFolder = { folderPicker.launch(null) },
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
        Triple(LibrarySection.FAVORITES, Icons.Outlined.Favorite, "Favoritas"),
        Triple(LibrarySection.RECENTLY_PLAYED, Icons.Outlined.History, "Reproducidas recientemente"),
        Triple(LibrarySection.MOST_PLAYED, Icons.Outlined.Leaderboard, "Más escuchadas"),
        Triple(LibrarySection.FOLDERS, Icons.Outlined.FolderOpen, "Carpetas"),
        Triple(LibrarySection.AUDIO_STUDIO, Icons.Outlined.GraphicEq, "Ecualizador y Audio"),
        Triple(LibrarySection.SETTINGS, Icons.Outlined.Settings, "Ajustes")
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
            .padding(horizontal = 14.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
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
private fun MiniNowPlayingWave(isPlaying: Boolean) {
    val phase = rememberInfiniteTransition(label = "miniWave").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "miniWavePhase"
    ).value
    val heights = if (isPlaying) {
        List(4) { i -> 0.4f + 0.45f * abs(sin(2.0 * PI * (phase + i * 0.23)).toFloat()) }
    } else {
        listOf(0.5f, 0.78f, 0.55f, 0.82f)
    }
    Canvas(modifier = Modifier.size(18.dp, 14.dp)) {
        val slot = size.width / 4f
        val barWidth = slot * 0.5f
        for (i in 0..3) {
            val h = size.height * heights[i]
            drawRoundRect(
                brush = GoldStaticBrush,
                topLeft = Offset(x = slot * i + (slot - barWidth) / 2f, y = (size.height - h) / 2f),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
private fun LivingWaveformMenuButton(isPlaying: Boolean, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val phase = rememberInfiniteTransition(label = "livingWave").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "livingWavePhase"
    ).value
    val barHeights = if (isPlaying) {
        List(5) { i ->
            0.35f + 0.45f * abs(sin(2.0 * PI * (phase + i * 0.17)).toFloat())
        }
    } else {
        listOf(0.40f, 0.65f, 0.50f, 0.72f, 0.42f)
    }
    Box(
        modifier = Modifier
            .size(width = 46.dp, height = 34.dp)
            .clip(RoundedCornerShape(50))
            .background(
                if (isPlaying) SoftAccent.copy(alpha = 0.10f)
                else Color.White.copy(alpha = 0.08f)
            )
            .border(
                1.dp,
                if (isPlaying) SoftAccent.copy(alpha = 0.40f) else SubtleBorder,
                RoundedCornerShape(50)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(22.dp, 15.dp)) {
            val slot = size.width / 5f
            val barWidth = slot * 0.5f
            for (i in 0..4) {
                val h = size.height * barHeights[i]
                drawRoundRect(
                    brush = if (isPlaying) GoldStaticBrush else SolidColor(TextSecondary.copy(alpha = 0.8f)),
                    topLeft = Offset(x = slot * i + (slot - barWidth) / 2f, y = (size.height - h) / 2f),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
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
private fun PlaybackSpeedAndLoopPanel(
    speed: Float,
    preservePitch: Boolean,
    loopStartSeconds: Double?,
    loopEndSeconds: Double?,
    onSpeedChange: (Float) -> Unit,
    onPreservePitchChange: (Boolean) -> Unit,
    onMarkLoopStart: () -> Unit,
    onMarkLoopEnd: () -> Unit,
    onClearLoop: () -> Unit
) {
    fun formatTime(seconds: Double?): String {
        if (seconds == null || !seconds.isFinite()) return "--:--"
        val total = seconds.toInt().coerceAtLeast(0)
        return "%02d:%02d".format(total / 60, total % 60)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Velocidad",
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format(Locale.US, "%.1fx", speed),
                color = SoftAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = speed,
            onValueChange = onSpeedChange,
            valueRange = 0.5f..2f,
            steps = 14,
            colors = SliderDefaults.colors(
                thumbColor = TextPrimary,
                activeTrackColor = SoftAccent,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f)
            )
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (preservePitch) "Preservar tono" else "Pitch vinculado",
                color = TextSecondary,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = preservePitch,
                onCheckedChange = onPreservePitchChange
            )
        }
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(SubtleBorder)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Bucle A–B  ${formatTime(loopStartSeconds)} → ${formatTime(loopEndSeconds)}",
                color = if (loopEndSeconds != null) SoftAccent else TextSecondary,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = onMarkLoopStart,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Text("Marcar A", fontSize = 11.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = onMarkLoopEnd,
                enabled = loopStartSeconds != null,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Text("Marcar B", fontSize = 11.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = onClearLoop,
                enabled = loopStartSeconds != null || loopEndSeconds != null,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Text("Quitar", fontSize = 11.sp, maxLines = 1)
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
    audioOutputInfo: String,
    spectrumLevels: List<Float>,
    isPlaying: Boolean,
    isShuffle: Boolean,
    repeatMode: Int,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    playbackSpeed: Float,
    preservePitch: Boolean,
    loopStartSeconds: Double?,
    loopEndSeconds: Double?,
    onPlaybackSpeedChange: (Float) -> Unit,
    onPreservePitchChange: (Boolean) -> Unit,
    onMarkLoopStart: () -> Unit,
    onMarkLoopEnd: () -> Unit,
    onClearLoop: () -> Unit,
    progress: Float,
    elapsedSeconds: Double,
    durationSeconds: Double,
    lyrics: LyricsDocument?,
    currentLyricTimeMs: Long,
    queue: List<LibraryTrack>,
    currentQueueIndex: Int,
    sleepTimerDeadlineMs: Long,
    sleepTimerEndOfTrack: Boolean,
    timerClockMs: Long,
    onQueueSelect: (Int) -> Unit,
    onQueueMove: (Int, Int) -> Unit,
    onQueueRemove: (Int) -> Unit,
    onSetSleepTimer: (Int?, Boolean) -> Unit,
    onScrubbingChange: (Boolean) -> Unit,
    onProgressChange: (Float) -> Unit,
    onSeekCommit: (Float) -> Unit,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onCollapse: () -> Unit
) {
    var dragY by remember { mutableFloatStateOf(0f) }
    var showQueue by remember { mutableStateOf(false) }
    var showSleepTimer by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var showPlaybackTools by remember { mutableStateOf(false) }
    val activeCueIndex = activeLyricIndex(lyrics, currentLyricTimeMs)
    val activeLyric = lyrics?.cues?.getOrNull(activeCueIndex)?.text
        ?: lyrics?.unsyncedText?.lineSequence()?.firstOrNull()

    Box(modifier = Modifier.fillMaxSize()) {
        BlurredCoverBackdrop(artwork = artwork)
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
            Text(
                text = if (coreReady) "${precisionBits}-BIT DIRECT" else "HI-RES",
                color = TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.4.sp,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                CleanTouchBox(size = 36.dp, onClick = { showPlaybackTools = true }) {
                    Text(
                        text = String.format(Locale.US, "%.1fx", playbackSpeed),
                        color = SoftAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                CleanTouchBox(size = 36.dp, onClick = { showPlaybackTools = true }) {
                    Icon(
                        imageVector = Icons.Outlined.Repeat,
                        contentDescription = "Velocidad y bucle A–B",
                        tint = if (loopEndSeconds != null) SoftAccent else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                CleanTouchBox(size = 36.dp, onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = if (isFavorite) "Quitar de Favoritos" else "Agregar a Favoritos",
                        tint = if (isFavorite) Color(0xFFFF5C78) else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                CleanTouchBox(size = 36.dp, onClick = { showQueue = true }) {
                    Icon(
                        imageVector = Icons.Outlined.QueueMusic,
                        contentDescription = "Cola de reproducción",
                        tint = TextPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                }
                CleanTouchBox(size = 36.dp, onClick = { showSleepTimer = true }) {
                    Icon(
                        imageVector = Icons.Outlined.Timer,
                        contentDescription = "Temporizador",
                        tint = if (sleepTimerDeadlineMs > timerClockMs || sleepTimerEndOfTrack) TextPrimary else TextSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                }
                CleanTouchBox(size = 36.dp, onClick = { showLyrics = true }) {
                    Icon(
                        imageVector = Icons.Outlined.MusicNote,
                        contentDescription = "Letras",
                        tint = if (lyrics != null) TextPrimary else TextSecondary.copy(alpha = 0.55f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        SmokedArtworkCard(
            isPlaying = isPlaying,
            artwork = artwork,
            albumName = albumName
        )

        SpectrumVisualizer(
            levels = spectrumLevels,
            isPlaying = isPlaying,
            modifier = Modifier.fillMaxWidth().height(62.dp),
            showLabel = true
        )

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
            if (!activeLyric.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = activeLyric,
                    color = GoldAccent,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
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
                ShimmeringGoldFormatBadge(badge = audioSpecBadge)
                Text(
                    text = if (durSecs > 0) "%02d:%02d".format(durSecs / 60, durSecs % 60) else "--:--",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (loopEndSeconds != null) {
                    "Bucle A–B activo · $audioOutputInfo"
                } else {
                    audioOutputInfo
                },
                color = TextSecondary,
                fontSize = 11.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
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
            if (showQueue) {
                QueueDialog(
                    queue = queue,
                    currentIndex = currentQueueIndex,
                    onDismiss = { showQueue = false },
                    onSelect = {
                        onQueueSelect(it)
                        showQueue = false
                    },
                    onMove = onQueueMove,
                    onRemove = onQueueRemove
                )
            }
            if (showSleepTimer) {
                SleepTimerDialog(
                    deadlineMs = sleepTimerDeadlineMs,
                    endOfTrack = sleepTimerEndOfTrack,
                    nowMs = timerClockMs,
                    onDismiss = { showSleepTimer = false },
                    onSetTimer = onSetSleepTimer
                )
            }
            if (showLyrics) {
                LyricsDialog(
                    lyrics = lyrics,
                    activeIndex = activeCueIndex,
                    onDismiss = { showLyrics = false }
                )
            }
            if (showPlaybackTools) {
                AlertDialog(
                    onDismissRequest = { showPlaybackTools = false },
                    title = { Text("Velocidad y bucle A–B") },
                    text = {
                        PlaybackSpeedAndLoopPanel(
                            speed = playbackSpeed,
                            preservePitch = preservePitch,
                            loopStartSeconds = loopStartSeconds,
                            loopEndSeconds = loopEndSeconds,
                            onSpeedChange = onPlaybackSpeedChange,
                            onPreservePitchChange = onPreservePitchChange,
                            onMarkLoopStart = onMarkLoopStart,
                            onMarkLoopEnd = onMarkLoopEnd,
                            onClearLoop = onClearLoop
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { showPlaybackTools = false }) {
                            Text("Cerrar")
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun QueueDialog(
    queue: List<LibraryTrack>,
    currentIndex: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cola de reproducción") },
        text = {
            if (queue.isEmpty()) {
                Text("La cola está vacía.", color = TextSecondary)
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp)
                ) {
                    itemsIndexed(queue, key = { index, track -> "${track.uri}-$index" }) { index, track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(index) }
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    color = if (index == currentIndex) GoldAccent else TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = track.artist.ifBlank { track.album },
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onMove(index, index - 1) },
                                enabled = index > 0,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Outlined.KeyboardArrowUp, "Mover arriba")
                            }
                            IconButton(
                                onClick = { onMove(index, index + 1) },
                                enabled = index < queue.lastIndex,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Outlined.KeyboardArrowDown, "Mover abajo")
                            }
                            IconButton(
                                onClick = { onRemove(index) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Outlined.Close, "Quitar de la cola")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cerrar") }
        }
    )
}

@Composable
private fun SleepTimerDialog(
    deadlineMs: Long,
    endOfTrack: Boolean,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSetTimer: (Int?, Boolean) -> Unit
) {
    val remainingSeconds = ((deadlineMs - nowMs) / 1_000L).coerceAtLeast(0L)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Temporizador") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    deadlineMs > nowMs -> Text(
                        "Se pausará en %02d:%02d.".format(remainingSeconds / 60, remainingSeconds % 60),
                        color = TextSecondary
                    )
                    endOfTrack -> Text("Se pausará al terminar esta pista.", color = TextSecondary)
                    else -> Text("Elige cuándo pausar la reproducción.", color = TextSecondary)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(15, 30, 60).forEach { minutes ->
                        OutlinedButton(
                            onClick = {
                                onSetTimer(minutes, false)
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Text("$minutes min", maxLines = 1)
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        onSetTimer(null, true)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Al terminar la pista")
                }
            }
        },
        confirmButton = {
            Row {
                if (deadlineMs > nowMs || endOfTrack) {
                    TextButton(onClick = {
                        onSetTimer(null, false)
                        onDismiss()
                    }) {
                        Text("Cancelar temporizador")
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        }
    )
}

@Composable
private fun LyricsDialog(
    lyrics: LyricsDocument?,
    activeIndex: Int,
    onDismiss: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(activeIndex, lyrics?.cues?.size) {
        if (activeIndex >= 0) listState.animateScrollToItem(activeIndex)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Letras") },
        text = {
            when {
                lyrics == null -> Text("No se encontraron letras para esta canción.", color = TextSecondary)
                lyrics.cues.isNotEmpty() -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                ) {
                    itemsIndexed(lyrics.cues) { index, cue ->
                        Text(
                            text = cue.text,
                            color = if (index == activeIndex) GoldAccent else TextSecondary,
                            fontWeight = if (index == activeIndex) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 7.dp)
                        )
                    }
                }
                else -> Text(
                    text = lyrics.unsyncedText.orEmpty(),
                    color = TextPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cerrar") }
        }
    )
}

@Composable
private fun BlurredCoverBackdrop(
    artwork: ImageBitmap?,
    darkAlpha: Float = 0.85f,
    bottomLift: Float = 0f
) {
    val tinyBitmap = remember(artwork) {
        artwork?.let {
            try {
                val src = it.asAndroidBitmap()
                val w = 16
                val h = (src.height * (w.toFloat() / src.width)).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(src, w, h, true).asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }
    Crossfade(targetState = tinyBitmap, label = "coverBackdropCrossfade") { bitmap ->
        Box(modifier = Modifier.fillMaxSize()) {
            if (bitmap == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(BgDark)
                )
            } else {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.High,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (bottomLift > 0f) {
                                Brush.verticalGradient(
                                    colors = listOf(
                                        BgDark.copy(alpha = darkAlpha),
                                        BgDark.copy(alpha = (darkAlpha - bottomLift).coerceAtLeast(0f))
                                    )
                                )
                            } else {
                                SolidColor(BgDark.copy(alpha = darkAlpha))
                            }
                        )
                )
            }
        }
    }
}

@Composable
private fun ShimmeringGoldFormatBadge(badge: String) {
    val shimmer = rememberInfiniteTransition(label = "goldShimmer").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "goldShimmerProgress"
    ).value
    val formatName = badge.substringBefore(" • ")
    val rest = if (badge.contains(" • ")) " • " + badge.substringAfter(" • ") else ""
    val goldBrush = Brush.linearGradient(
        colorStops = arrayOf(
            0.00f to Color(0xFF8A6A1F),
            0.40f to Color(0xFF8A6A1F),
            0.45f to Color(0xFFFFD54A),
            0.50f to Color(0xFFFFF6C8),
            0.55f to Color(0xFFFFD54A),
            0.60f to Color(0xFF8A6A1F),
            1.00f to Color(0xFF8A6A1F)
        ),
        start = Offset(x = -350f + 440f * shimmer, y = 0f),
        end = Offset(x = 150f + 440f * shimmer, y = 40f)
    )
    val frameBrush = goldBrush
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xFF16120A).copy(alpha = 0.55f))
            .border(1.dp, frameBrush, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatName,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
            style = TextStyle(brush = goldBrush)
        )
        if (rest.isNotEmpty()) {
            Text(
                text = rest,
                color = TextSecondary,
                fontSize = 10.sp,
                letterSpacing = 1.2.sp
            )
        }
    }
}

@Composable
private fun UserPlaylistsPanel(
    playlists: List<UserPlaylist>,
    libraryTracks: List<LibraryTrack>,
    onCreatePlaylist: (String) -> Boolean,
    onRenamePlaylist: (String, String) -> Boolean,
    onDeletePlaylist: (String) -> Boolean,
    onImportPlaylist: () -> Unit,
    onExportPlaylist: (UserPlaylist) -> Unit,
    onAddTrack: (String, String) -> Boolean,
    onRemoveTrack: (String, String) -> Boolean,
    onPlayTrackList: (List<LibraryTrack>, Int) -> Unit
) {
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingPlaylist by remember { mutableStateOf<UserPlaylist?>(null) }
    var deletingPlaylist by remember { mutableStateOf<UserPlaylist?>(null) }
    var showAddTracks by remember { mutableStateOf(false) }
    val selectedPlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }
    val tracksByUri = remember(libraryTracks) { libraryTracks.associateBy { it.uri.toString() } }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (selectedPlaylist == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { showCreateDialog = true },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Crear lista")
                }
                OutlinedButton(
                    onClick = onImportPlaylist,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.FileOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Importar M3U")
                }
            }
            if (playlists.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Crea una lista propia para guardar y organizar tus canciones.",
                        color = TextSecondary,
                        fontSize = 14.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 100.dp)
                ) {
                    items(playlists, key = { it.id }) { playlist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
                                .clickable { selectedPlaylistId = playlist.id }
                                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.QueueMusic,
                                contentDescription = null,
                                tint = SoftAccent,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playlist.name,
                                    color = TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${playlist.trackUris.size} canciones",
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            IconButton(onClick = { editingPlaylist = playlist }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Renombrar lista", tint = TextSecondary)
                            }
                            IconButton(onClick = { deletingPlaylist = playlist }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Eliminar lista", tint = TextSecondary)
                            }
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { selectedPlaylistId = null }) {
                    Icon(Icons.Outlined.ArrowBack, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Listas")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selectedPlaylist.name,
                        color = TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text("${selectedPlaylist.trackUris.size} canciones", color = TextSecondary, fontSize = 12.sp)
                }
                IconButton(onClick = { editingPlaylist = selectedPlaylist }) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Renombrar lista", tint = TextSecondary)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onExportPlaylist(selectedPlaylist) },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.FileDownload, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Exportar M3U")
                }
                Button(
                    onClick = { showAddTracks = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Agregar canciones")
                }
                val playableTracks = selectedPlaylist.trackUris.mapNotNull { tracksByUri[it] }
                OutlinedButton(
                    onClick = { if (playableTracks.isNotEmpty()) onPlayTrackList(playableTracks, 0) },
                    enabled = playableTracks.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = "Reproducir lista")
                }
            }
            if (selectedPlaylist.trackUris.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("Esta lista aún no tiene canciones.", color = TextSecondary, fontSize = 14.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 100.dp)
                ) {
                    items(selectedPlaylist.trackUris, key = { it }) { uri ->
                        val track = tracksByUri[uri]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .clickable(enabled = track != null) {
                                    val playableTracks = selectedPlaylist.trackUris.mapNotNull { tracksByUri[it] }
                                    val playableIndex = playableTracks.indexOfFirst { it.uri.toString() == uri }
                                    if (playableIndex >= 0) onPlayTrackList(playableTracks, playableIndex)
                                }
                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MusicNote,
                                contentDescription = null,
                                tint = if (track == null) TextSecondary else SoftAccent,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track?.title ?: Uri.parse(uri).lastPathSegment ?: "Pista no disponible",
                                    color = if (track == null) TextSecondary else TextPrimary,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = track?.let { it.artist.ifBlank { it.album } }
                                        ?: "No está disponible en la biblioteca",
                                    color = TextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { onRemoveTrack(selectedPlaylist.id, uri) }) {
                                Icon(Icons.Outlined.RemoveCircleOutline, contentDescription = "Quitar canción", tint = TextSecondary)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        PlaylistNameDialog(
            title = "Crear lista",
            initialName = "",
            confirmLabel = "Crear",
            onDismiss = { showCreateDialog = false },
            onConfirm = { name ->
                if (onCreatePlaylist(name)) showCreateDialog = false
            }
        )
    }
    editingPlaylist?.let { playlist ->
        PlaylistNameDialog(
            title = "Renombrar lista",
            initialName = playlist.name,
            confirmLabel = "Guardar",
            onDismiss = { editingPlaylist = null },
            onConfirm = { name ->
                if (onRenamePlaylist(playlist.id, name)) editingPlaylist = null
            }
        )
    }
    deletingPlaylist?.let { playlist ->
        AlertDialog(
            onDismissRequest = { deletingPlaylist = null },
            title = { Text("Eliminar lista") },
            text = { Text("¿Eliminar “${playlist.name}”? Las canciones originales no se borrarán.") },
            confirmButton = {
                TextButton(onClick = {
                    if (onDeletePlaylist(playlist.id)) {
                        deletingPlaylist = null
                        if (selectedPlaylistId == playlist.id) selectedPlaylistId = null
                    }
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { deletingPlaylist = null }) { Text("Cancelar") } }
        )
    }
    if (showAddTracks && selectedPlaylist != null) {
        val tracksToAdd = libraryTracks.filter { it.uri.toString() !in selectedPlaylist.trackUris }
        AlertDialog(
            onDismissRequest = { showAddTracks = false },
            title = { Text("Agregar canciones") },
            text = {
                if (tracksToAdd.isEmpty()) {
                    Text("No hay más canciones disponibles para agregar.", color = TextSecondary)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 400.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(tracksToAdd, key = { it.uri.toString() }) { track ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onAddTrack(selectedPlaylist.id, track.uri.toString()) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(track.title, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.artist.ifBlank { track.album }, color = TextSecondary, fontSize = 12.sp, maxLines = 1)
                                }
                                Icon(Icons.Outlined.Add, contentDescription = "Agregar", tint = SoftAccent)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAddTracks = false }) { Text("Listo") } }
        )
    }
}

@Composable
private fun PlaylistNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(title, initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nombre") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedBorderColor = SoftAccent,
                    unfocusedBorderColor = SubtleBorder
                )
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun EqualizerPresetSelector(
    presets: List<EqPreset>,
    gainsDb: List<Float>,
    onApply: (EqPreset) -> Unit,
    onSave: (String) -> Boolean,
    onDelete: (String) -> Boolean
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    val selectedPreset = presets.firstOrNull { it.gainsDb == gainsDb }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Preset EQ", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(modifier = Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f)) {
            TextButton(onClick = { menuExpanded = true }) {
                Text(
                    selectedPreset?.name ?: "Personalizado",
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(Icons.Outlined.ArrowDropDown, contentDescription = "Seleccionar preset", tint = SoftAccent)
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                presets.forEach { preset ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(preset.name)
                                Text(
                                    if (preset.isCustom) "Personalizado" else "Preset base",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            onApply(preset)
                        }
                    )
                }
            }
        }
        IconButton(onClick = { showSaveDialog = true }) {
            Icon(Icons.Outlined.Save, contentDescription = "Guardar preset", tint = SoftAccent)
        }
        if (selectedPreset?.isCustom == true) {
            IconButton(onClick = { onDelete(selectedPreset.name) }) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Borrar preset", tint = TextSecondary)
            }
        }
    }
    if (showSaveDialog) {
        PresetNameDialog(
            onDismiss = { showSaveDialog = false },
            onConfirm = { name -> if (onSave(name)) showSaveDialog = false }
        )
    }
}

@Composable
private fun PresetNameDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Guardar preset del ecualizador") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nombre del preset") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedBorderColor = SoftAccent,
                    unfocusedBorderColor = SubtleBorder
                )
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun SpectrumVisualizer(
    levels: List<Float>,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    showLabel: Boolean = false
) {
    val barBrush = remember {
        Brush.verticalGradient(
            colors = listOf(Color(0xFFFFD54A), Color(0xFFA7B8D9), Color(0xFF52617A))
        )
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (showLabel) {
            Text(
                text = "ESPECTRO FFT • 30 Hz-18 kHz",
                color = TextSecondary,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.0.sp
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            for (index in 0 until 24) {
                val target = levels.getOrElse(index) { 0f }.coerceIn(0f, 1f)
                val animatedLevel by animateFloatAsState(
                    targetValue = if (isPlaying) target else 0f,
                    animationSpec = tween(durationMillis = 90),
                    label = "spectrumBar$index"
                )
                Canvas(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    val barHeight = (size.height * animatedLevel).coerceAtLeast(1.dp.toPx())
                    drawRoundRect(
                        brush = barBrush,
                        topLeft = Offset(0f, size.height - barHeight),
                        size = Size(size.width, barHeight),
                        cornerRadius = CornerRadius(size.width / 2f)
                    )
                }
            }
        }
    }
}

@Composable
private fun Equalizer10BandCard(
    gainsDb: List<Float>,
    onBandChange: (Int, Float) -> Unit,
    onReset: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(360.dp)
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
                text = "ECUALIZADOR DE 10 BANDAS • 64-BIT",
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
private fun ReplayGainModeSelector(
    mode: Int,
    onModeChange: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "ReplayGain",
            color = TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Desactivado", 1 to "Pista", 2 to "Álbum").forEach { (value, label) ->
                FilterChip(
                    selected = mode == value,
                    onClick = { onModeChange(value) },
                    label = { Text(label) }
                )
            }
        }
        Text(
            text = "Ajuste estático con peak; no comprime el rango dinámico.",
            color = TextSecondary,
            fontSize = 11.sp
        )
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
private fun StereoBalanceControlBar(
    balance: Float,
    onBalanceChange: (Float) -> Unit
) {
    val balanceLabel = when {
        balance < -0.01f -> "L ${(-balance * 100).toInt()}%"
        balance > 0.01f -> "R ${(balance * 100).toInt()}%"
        else -> "Centro"
    }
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
            imageVector = Icons.Outlined.SurroundSound,
            contentDescription = "Balance estéreo",
            tint = TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        Text("L", color = TextSecondary, fontSize = 11.sp)
        Slider(
            value = balance,
            onValueChange = { onBalanceChange(if (abs(it) < 0.02f) 0f else it) },
            valueRange = -1f..1f,
            modifier = Modifier
                .weight(1f)
                .height(24.dp),
            colors = SliderDefaults.colors(
                thumbColor = TextPrimary,
                activeTrackColor = SoftAccent,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f)
            )
        )
        Text("R", color = TextSecondary, fontSize = 11.sp)
        Text(
            text = balanceLabel,
            color = if (abs(balance) > 0.01f) SoftAccent else TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.widthIn(min = 45.dp),
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun CrossfadeControlBar(
    seconds: Float,
    disabledForAlbumGapless: Boolean,
    onSecondsChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Crossfade", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                if (seconds <= 0f) "Desactivado" else String.format(Locale.US, "%.1f s", seconds),
                color = SoftAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = seconds,
            onValueChange = onSecondsChange,
            valueRange = 0f..10f,
            steps = 19,
            enabled = !disabledForAlbumGapless,
            colors = SliderDefaults.colors(
                thumbColor = TextPrimary,
                activeTrackColor = SoftAccent,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                disabledThumbColor = TextSecondary,
                disabledActiveTrackColor = TextSecondary.copy(alpha = 0.5f)
            )
        )
        Text(
            if (disabledForAlbumGapless) {
                "Desactivado automáticamente entre pistas del mismo álbum en Gapless."
            } else {
                "Solapa el final y el inicio de pistas distintas. 0–10 segundos."
            },
            color = TextSecondary,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun PlayerBackupSettingsPanel(
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, SubtleBorder, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Respaldo de datos",
            color = TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Exporta o importa playlists, favoritos, estadísticas de reproducción y presets personalizados del ecualizador en un solo archivo JSON.",
            color = TextSecondary,
            fontSize = 13.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onExportBackup,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Exportar JSON")
            }
            OutlinedButton(
                onClick = onImportBackup,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Importar JSON")
            }
        }
        Text(
            text = "Al importar, las listas se combinan por nombre, los favoritos por URI, se conserva el mayor contador por pista y los presets con el mismo nombre se actualizan.",
            color = TextSecondary,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun AppearanceSettingsPanel(
    appearanceMode: AppearanceMode,
    albumViewMode: AlbumViewMode,
    onAppearanceModeChange: (AppearanceMode) -> Unit,
    onAlbumViewModeChange: (AlbumViewMode) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardGlassEnd)
            .border(1.dp, SubtleBorder, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Apariencia",
            color = TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text("Tema", color = TextSecondary, fontSize = 13.sp)
        AppearanceMode.values().forEach { mode ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onAppearanceModeChange(mode) }
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = appearanceMode == mode,
                    onClick = { onAppearanceModeChange(mode) }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(mode.title, color = TextPrimary, fontSize = 14.sp)
                    Text(mode.description, color = TextSecondary, fontSize = 11.sp)
                }
                val swatch = when (mode) {
                    AppearanceMode.AURA_DARK -> Color(0xFF0A0B0E)
                    AppearanceMode.OLED_BLACK -> Color.Black
                    AppearanceMode.PEARL_WHITE -> Color(0xFFFAFAFC)
                }
                Box(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(swatch)
                        .border(1.dp, SubtleBorder, CircleShape)
                )
            }
        }
        HorizontalDivider(color = SubtleBorder)
        Text("Vista de álbumes", color = TextSecondary, fontSize = 13.sp)
        AlbumViewMode.values().forEach { mode ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onAlbumViewModeChange(mode) }
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = albumViewMode == mode,
                    onClick = { onAlbumViewModeChange(mode) }
                )
                Text(mode.title, color = TextPrimary, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun CollapsedHomeWithPillPlayer(
    songsListState: LazyListState,
    categoriesListState: LazyListState,
    activeSection: LibrarySection,
    appearanceMode: AppearanceMode,
    albumViewMode: AlbumViewMode,
    onAppearanceModeChange: (AppearanceMode) -> Unit,
    onAlbumViewModeChange: (AlbumViewMode) -> Unit,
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
    spectrumLevels: List<Float>,
    favoriteUris: Set<String>,
    playbackStats: Map<String, TrackPlayStats>,
    recentHistory: List<PlayedTrackEvent>,
    onToggleFavorite: (String) -> Boolean,
    onSaveTrackMetadata: (LibraryTrack, TrackMetadataOverride, ByteArray?) -> Unit,
    userPlaylists: List<UserPlaylist>,
    onCreatePlaylist: (String) -> Boolean,
    onRenamePlaylist: (String, String) -> Boolean,
    onDeletePlaylist: (String) -> Boolean,
    onImportPlaylist: () -> Unit,
    onExportPlaylist: (UserPlaylist) -> Unit,
    onAddTrackToPlaylist: (String, String) -> Boolean,
    onRemoveTrackFromPlaylist: (String, String) -> Boolean,
    dspGain: Float,
    stereoBalance: Float,
    replayGainMode: Int,
    crossfadeSeconds: Float,
    continuousAlbumNext: Boolean,
    eqGainsDb: List<Float>,
    onDspGainChange: (Float) -> Unit,
    onStereoBalanceChange: (Float) -> Unit,
    onReplayGainModeChange: (Int) -> Unit,
    onCrossfadeSecondsChange: (Float) -> Unit,
    onEqBandChange: (Int, Float) -> Unit,
    onResetEq: () -> Unit,
    eqPresets: List<EqPreset>,
    onApplyEqPreset: (EqPreset) -> Unit,
    onSaveEqPreset: (String) -> Boolean,
    onDeleteEqPreset: (String) -> Boolean,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onOpenDrawer: () -> Unit,
    onPlayTrackList: (List<LibraryTrack>, Int) -> Unit,
    onPickFolder: () -> Unit,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onExpand: () -> Unit
) {
    val context = LocalContext.current
    val editArtworkScope = rememberCoroutineScope()
    var editingTrack by remember { mutableStateOf<LibraryTrack?>(null) }
    var openTrackMenuUri by remember { mutableStateOf<String?>(null) }
    var editTitle by remember(editingTrack?.uri) {
        mutableStateOf(editingTrack?.title.orEmpty())
    }
    var editArtist by remember(editingTrack?.uri) {
        mutableStateOf(editingTrack?.artist.orEmpty())
    }
    var editAlbum by remember(editingTrack?.uri) {
        mutableStateOf(editingTrack?.album.orEmpty())
    }
    var editYear by remember(editingTrack?.uri) {
        mutableStateOf(editingTrack?.year.orEmpty())
    }
    var editArtworkBytes by remember(editingTrack?.uri) {
        mutableStateOf<ByteArray?>(null)
    }
    var editArtwork by remember(editingTrack?.uri) {
        mutableStateOf(editingTrack?.artwork)
    }
    val editArtworkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { imageUri ->
        if (imageUri != null) {
            editArtworkScope.launch {
                try {
                    val (bytes, bitmap) = withContext(Dispatchers.IO) {
                        val imageBytes = readBoundedImageBytes(context, imageUri)
                        val decoded = decodeScaledBitmap(imageBytes, maxDim = 1024)
                            ?: throw java.io.IOException("La imagen seleccionada no es válida.")
                        val normalized = java.io.ByteArrayOutputStream()
                        if (!decoded.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 90, normalized)) {
                            throw java.io.IOException("No se pudo preparar la carátula.")
                        }
                        val normalizedBytes = normalized.toByteArray()
                        val preview = decodeScaledBitmap(normalizedBytes, maxDim = 512)
                            ?: throw java.io.IOException("No se pudo mostrar la carátula.")
                        normalizedBytes to preview
                    }
                    editArtworkBytes = bytes
                    editArtwork = bitmap
                } catch (error: Exception) {
                    android.util.Log.w("AuraMetadata", "No se pudo cargar la carátula", error)
                    android.widget.Toast.makeText(
                        context,
                        "No se pudo cargar la imagen seleccionada.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
    var searchQuery by remember { mutableStateOf("") }
    var libraryQuickFilter by remember(activeSection) {
        mutableStateOf(LibraryQuickFilter.ALL)
    }
    var showSearchBar by remember { mutableStateOf(false) }
    var showTopMenu by remember { mutableStateOf(false) }

    editingTrack?.let { track ->
        AlertDialog(
            onDismissRequest = { editingTrack = null },
            title = { Text("Editar canción", color = TextPrimary) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("Título") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editArtist,
                        onValueChange = { editArtist = it },
                        label = { Text("Artista") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editAlbum,
                        onValueChange = { editAlbum = it },
                        label = { Text("Álbum") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editYear,
                        onValueChange = { editYear = it },
                        label = { Text("Año") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { editArtworkPicker.launch("image/*") }) {
                            Icon(Icons.Outlined.Image, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Cambiar carátula")
                        }
                        editArtwork?.let { artwork ->
                            Image(
                                bitmap = artwork,
                                contentDescription = "Vista previa de carátula",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (editTitle.isBlank()) {
                            android.widget.Toast.makeText(
                                context,
                                "El título no puede estar vacío.",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            onSaveTrackMetadata(
                                track,
                                TrackMetadataOverride(
                                    title = editTitle.trim(),
                                    artist = editArtist.trim(),
                                    album = editAlbum.trim(),
                                    year = editYear.trim()
                                ),
                                editArtworkBytes
                            )
                            editingTrack = null
                        }
                    }
                ) {
                    Text("Guardar")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingTrack = null }) {
                    Text("Cancelar")
                }
            },
            containerColor = Color(0xFF17191F),
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary
        )
    }

    val sectionTracks = remember(tracks, activeSection, favoriteUris, playbackStats, recentHistory) {
        when (activeSection) {
            LibrarySection.FAVORITES -> tracks.filter { it.uri.toString() in favoriteUris }
            LibrarySection.RECENTLY_PLAYED -> {
                val byUri = tracks.associateBy { it.uri.toString() }
                recentHistory.mapNotNull { byUri[it.uri] }
            }
            LibrarySection.MOST_PLAYED -> tracks
                .filter { (playbackStats[it.uri.toString()]?.playCount ?: 0) > 0 }
                .sortedWith(
                    compareByDescending<LibraryTrack> { playbackStats[it.uri.toString()]?.playCount ?: 0 }
                        .thenByDescending { playbackStats[it.uri.toString()]?.lastPlayedAt ?: 0L }
                )
            else -> tracks
        }
    }

    val filteredTracks = remember(
        sectionTracks,
        searchQuery,
        selectedCategoryFilter,
        libraryQuickFilter
    ) {
        val byCategory = if (selectedCategoryFilter != null) {
            val (sec, catName) = selectedCategoryFilter
            sectionTracks.filter { track ->
                when (sec) {
                    LibrarySection.ARTISTS -> (track.artist.ifBlank { "Artista desconocido" }) == catName
                    LibrarySection.ALBUMS -> (track.album.ifBlank { "Álbum desconocido" }) == catName
                    LibrarySection.GENRE -> (track.genre.ifBlank { "Sin género" }) == catName
                    LibrarySection.YEARS -> (track.year.ifBlank { "Sin año" }) == catName
                    LibrarySection.FOLDERS -> track.folderName == catName
                    else -> true
                }
            }
        } else {
            sectionTracks
        }
        val byQuickFilter = when (libraryQuickFilter) {
            LibraryQuickFilter.ALL -> byCategory
            LibraryQuickFilter.HI_RES -> byCategory.filter(::isHiResTrack)
            LibraryQuickFilter.LOSSLESS -> byCategory.filter(::isLosslessTrack)
            LibraryQuickFilter.ALERTS -> byCategory.filter(::hasScannerAlert)
        }

        if (searchQuery.isBlank()) {
            byQuickFilter
        } else {
            val q = searchQuery.trim().lowercase(Locale.getDefault())
            byQuickFilter.filter {
                it.title.lowercase(Locale.getDefault()).contains(q) ||
                    it.artist.lowercase(Locale.getDefault()).contains(q) ||
                    it.album.lowercase(Locale.getDefault()).contains(q)
            }
        }
    }

    val categories = remember(filteredTracks, activeSection, context) {
        when (activeSection) {
            LibrarySection.ARTISTS -> filteredTracks
                .groupBy { it.artist.ifBlank { "Artista desconocido" } }
                .map { (k, v) -> CategoryGroup(k, v) }
                .sortedBy { it.name.lowercase(Locale.getDefault()) }
            LibrarySection.ALBUMS -> filteredTracks
                .groupBy { it.album.ifBlank { "Álbum desconocido" } }
                .map { (k, v) -> CategoryGroup(k, v) }
                .sortedBy { it.name.lowercase(Locale.getDefault()) }
            LibrarySection.GENRE -> filteredTracks
                .groupBy { it.genre.ifBlank { "Sin género" } }
                .map { (k, v) -> CategoryGroup(k, v) }
                .sortedBy { it.name.lowercase(Locale.getDefault()) }
            LibrarySection.YEARS -> filteredTracks
                .groupBy { it.year.ifBlank { "Sin año" } }
                .map { (k, v) -> CategoryGroup(k, v) }
                .sortedByDescending { it.name }
            LibrarySection.FOLDERS -> allowedFolders
                .filter { hasReadPermission(context, it) && (allowExternalStorage || !isExternalStorageUri(it)) }
                .map { folderUri ->
                    val folderLabel = getFolderDisplayName(context, folderUri)
                    val matching = filteredTracks.filter { it.folderUri.toString() == folderUri.toString() }
                    CategoryGroup(folderLabel, matching)
                }
            else -> emptyList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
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
                    .clickable { showSearchBar = !showSearchBar }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = "Buscar",
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (searchQuery.isBlank()) "Buscar canciones o artistas" else searchQuery,
                    color = if (searchQuery.isBlank()) TextSecondary else TextPrimary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box {
                LivingWaveformMenuButton(
                    isPlaying = isPlaying,
                    onClick = { showTopMenu = true }
                )

                DropdownMenu(
                    expanded = showTopMenu,
                    onDismissRequest = { showTopMenu = false },
                    modifier = Modifier.background(Color(0xFF1A1D26))
                ) {
                    DropdownMenuItem(
                        text = { Text("Reescanear ahora", color = TextPrimary) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = null,
                                tint = TextSecondary
                            )
                        },
                        onClick = {
                            showTopMenu = false
                            onRescanFolders()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Ordenar (${sortOrder.label})", color = TextPrimary) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Sort,
                                contentDescription = null,
                                tint = TextSecondary
                            )
                        },
                        onClick = {
                            showTopMenu = false
                            onCycleSortOrder()
                        }
                    )
                }
            }
        }

        if (showSearchBar) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Escribe título, artista o álbum...", color = TextSecondary) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 4.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedBorderColor = SoftAccent,
                    unfocusedBorderColor = SubtleBorder
                )
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp)
            ) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val heading = selectedCategoryFilter?.second ?: activeSection.title
                Text(
                    text = heading,
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (selectedCategoryFilter != null) {
                    Text(
                        text = "Volver",
                        color = SoftAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable { onClearCategoryFilter() }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                } else if (activeSection == LibrarySection.ALL_SONGS) {
                    Text(
                        text = "${filteredTracks.size} pistas",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            if (activeSection == LibrarySection.ALL_SONGS && selectedCategoryFilter == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LibraryQuickFilter.values().forEach { filter ->
                        FilterChip(
                            selected = libraryQuickFilter == filter,
                            onClick = { libraryQuickFilter = filter },
                            label = { Text(filter.label) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }

            if (activeSection == LibrarySection.AUDIO_STUDIO) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SpectrumVisualizer(
                        levels = spectrumLevels,
                        isPlaying = isPlaying,
                        modifier = Modifier.fillMaxWidth().height(76.dp),
                        showLabel = true
                    )
                    EqualizerPresetSelector(
                        presets = eqPresets,
                        gainsDb = eqGainsDb,
                        onApply = onApplyEqPreset,
                        onSave = onSaveEqPreset,
                        onDelete = onDeleteEqPreset
                    )
                    Equalizer10BandCard(
                        gainsDb = eqGainsDb,
                        onBandChange = onEqBandChange,
                        onReset = onResetEq
                    )
                    DspGainControlBar(
                        gain = dspGain,
                        onGainChange = onDspGainChange
                    )
                    StereoBalanceControlBar(
                        balance = stereoBalance,
                        onBalanceChange = onStereoBalanceChange
                    )
                    ReplayGainModeSelector(
                        mode = replayGainMode,
                        onModeChange = onReplayGainModeChange
                    )
                    CrossfadeControlBar(
                        seconds = crossfadeSeconds,
                        disabledForAlbumGapless = continuousAlbumNext,
                        onSecondsChange = onCrossfadeSecondsChange
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.05f))
                            .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Memoria externa / tarjeta SD",
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (allowExternalStorage) {
                                    "Permitida solo en carpetas con acceso concedido"
                                } else {
                                    "Bloqueada: no se mezclan pistas externas sin permiso"
                                },
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = allowExternalStorage,
                            onCheckedChange = onToggleExternalStorage
                        )
                    }
                }
            } else if (activeSection == LibrarySection.SETTINGS) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 100.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AppearanceSettingsPanel(
                        appearanceMode = appearanceMode,
                        albumViewMode = albumViewMode,
                        onAppearanceModeChange = onAppearanceModeChange,
                        onAlbumViewModeChange = onAlbumViewModeChange
                    )
                    PlayerBackupSettingsPanel(
                        onExportBackup = onExportBackup,
                        onImportBackup = onImportBackup
                    )
                }
            } else if (activeSection == LibrarySection.PLAYLISTS) {
                UserPlaylistsPanel(
                    playlists = userPlaylists,
                    libraryTracks = tracks,
                    onCreatePlaylist = onCreatePlaylist,
                    onRenamePlaylist = onRenamePlaylist,
                    onDeletePlaylist = onDeletePlaylist,
                    onImportPlaylist = onImportPlaylist,
                    onExportPlaylist = onExportPlaylist,
                    onAddTrack = onAddTrackToPlaylist,
                    onRemoveTrack = onRemoveTrackFromPlaylist,
                    onPlayTrackList = onPlayTrackList
                )
            } else if (isScanning && filteredTracks.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Escaneando carpetas permitidas...",
                        color = TextSecondary,
                        fontSize = 14.sp
                    )
                }
            } else if (activeSection == LibrarySection.FOLDERS && selectedCategoryFilter == null) {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 100.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Incluir memoria externa / SD",
                                    color = TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (allowExternalStorage) {
                                        "Solo se leen carpetas autorizadas por ti"
                                    } else {
                                        "Oculta pistas de memoria externa sin permiso"
                                    },
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            Switch(
                                checked = allowExternalStorage,
                                onCheckedChange = onToggleExternalStorage
                            )
                        }
                    }

                    item {
                        Button(
                            onClick = onPickFolder,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Agregar carpeta de música")
                        }
                    }

                    items(allowedFolders, key = { it.toString() }) { folderUri ->
                        val folderName = getFolderDisplayName(context, folderUri)
                        val external = isExternalStorageUri(folderUri)
                        val permitted = hasReadPermission(context, folderUri) && (allowExternalStorage || !external)
                        val countInFolder = tracks.count { it.folderUri.toString() == folderUri.toString() }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
                                .clickable(enabled = permitted) {
                                    onSelectCategoryFilter(LibrarySection.FOLDERS, folderName)
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                tint = if (permitted) SoftAccent else TextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folderName,
                                    color = if (permitted) TextPrimary else TextSecondary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (!permitted) {
                                        "Sin permiso para memoria externa o acceso revocado"
                                    } else {
                                        "$countInFolder canciones • ${if (external) "Memoria externa" else "Almacenamiento interno"}"
                                    },
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            IconButton(onClick = { onRemoveFolder(folderUri) }) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Quitar carpeta",
                                    tint = TextSecondary
                                )
                            }
                        }
                    }
                }
            } else if (selectedCategoryFilter == null && activeSection in setOf(
                    LibrarySection.ARTISTS,
                    LibrarySection.ALBUMS,
                    LibrarySection.GENRE,
                    LibrarySection.YEARS
                )
            ) {
                if (categories.isEmpty()) {
                    EmptyLibraryPlaceholder(
                        message = "No hay elementos en ${activeSection.title.lowercase(Locale.getDefault())}. Elige una carpeta primero.",
                        onPickFolder = onPickFolder
                    )
                } else if (activeSection == LibrarySection.ALBUMS && albumViewMode == AlbumViewMode.GRID) {
                    LazyColumn(
                        state = categoriesListState,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 100.dp)
                    ) {
                        items(
                            categories.chunked(2),
                            key = { row -> row.joinToString("|") { it.name } }
                        ) { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AlbumCategoryGridCard(row[0]) {
                                    onSelectCategoryFilter(LibrarySection.ALBUMS, row[0].name)
                                }
                                if (row.size > 1) {
                                    AlbumCategoryGridCard(row[1]) {
                                        onSelectCategoryFilter(LibrarySection.ALBUMS, row[1].name)
                                    }
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = categoriesListState,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 100.dp)
                    ) {
                        items(categories, key = { it.name }) { cat ->
                            val firstArt = cat.tracks.firstOrNull()?.let { rememberTrackArtwork(it) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .clickable { onSelectCategoryFilter(activeSection, cat.name) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = 0.08f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (firstArt != null) {
                                        Image(
                                            bitmap = firstArt,
                                            contentDescription = cat.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Outlined.Album,
                                            contentDescription = null,
                                            tint = SoftAccent,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cat.name,
                                        color = TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${cat.tracks.size} canciones",
                                        color = TextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Outlined.ChevronRight,
                                    contentDescription = null,
                                    tint = TextSecondary
                                )
                            }
                        }
                    }
                }
            } else {
                if (filteredTracks.isEmpty() &&
                    activeSection == LibrarySection.ALL_SONGS &&
                    (libraryQuickFilter != LibraryQuickFilter.ALL || searchQuery.isNotBlank())
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No se encontraron pistas con los filtros actuales.",
                            color = TextSecondary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                } else if (filteredTracks.isEmpty() && activeSection in setOf(
                        LibrarySection.FAVORITES,
                        LibrarySection.RECENTLY_PLAYED,
                        LibrarySection.MOST_PLAYED
                    )
                ) {
                    val emptyMessage = when (activeSection) {
                        LibrarySection.FAVORITES -> "Todavía no has marcado canciones como favoritas."
                        LibrarySection.RECENTLY_PLAYED -> "Las canciones que reproduzcas aparecerán aquí."
                        else -> "Aún no hay canciones reproducidas para contar."
                    }
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(emptyMessage, color = TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
                    }
                } else if (filteredTracks.isEmpty()) {
                    EmptyLibraryPlaceholder(
                        message = "Toca aquí para elegir las carpetas que quieres escanear y reproducir",
                        onPickFolder = onPickFolder
                    )
                } else {
                    LazyColumn(
                        state = songsListState,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 100.dp)
                    ) {
                        itemsIndexed(filteredTracks, key = { index, item -> "${item.uri}-$index" }) { index, item ->
                            val isCurrent = currentTrack?.uri?.toString() == item.uri.toString()
                            val itemFormat = remember(
                                item.uri,
                                item.fileName,
                                item.codecName,
                                item.sampleRateHz,
                                item.bitDepth
                            ) {
                                if (item.codecName.isBlank()) {
                                    detectAudioFormat(context, item.sourceUri, item.fileName)
                                } else {
                                    buildList {
                                        add(item.codecName)
                                        if (item.sampleRateHz > 0) {
                                            add(
                                                String.format(
                                                    Locale.US,
                                                    "%.1f kHz",
                                                    item.sampleRateHz / 1000.0
                                                )
                                            )
                                        }
                                        if (item.bitDepth > 0) add("${item.bitDepth} bit")
                                    }.joinToString(" • ")
                                }
                            }
                            val inspectionWarning = when {
                                item.isDamaged -> "Archivo posiblemente dañado"
                                item.suspiciousHiRes -> "Hi-Res sospechoso: posible conversión desde una fuente de menor calidad"
                                item.inspectionUnavailable -> "No se pudo verificar el archivo"
                                else -> null
                            }
                            val playCount = playbackStats[item.uri.toString()]?.playCount ?: 0
                            val detailText = remember(item, playCount) {
                                val metaLine = listOf(item.artist, item.album)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • ")
                                buildList {
                                    if (metaLine.isNotBlank()) add(metaLine)
                                    if (playCount > 0) add("$playCount reproducciones")
                                    if (isEmpty()) add("64-Bit Float")
                                }.joinToString(" • ")
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onPlayTrackList(filteredTracks, index) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (isCurrent) Color.White.copy(alpha = 0.14f)
                                            else Color.White.copy(alpha = 0.06f)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val rowArt = rememberTrackArtwork(item)
                                    if (rowArt != null) {
                                        Image(
                                            bitmap = rowArt,
                                            contentDescription = item.title,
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
                                        text = item.title,
                                        color = TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = if (isCurrent) TextStyle(brush = GoldStaticBrush) else TextStyle.Default
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = detailText,
                                        color = TextSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = itemFormat,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 1.0.sp,
                                        style = TextStyle(brush = GoldStaticBrush)
                                    )
                                }
                                if (inspectionWarning != null) {
                                    Icon(
                                        imageVector = Icons.Outlined.Warning,
                                        contentDescription = inspectionWarning,
                                        tint = Color(0xFFFFB74D),
                                        modifier = Modifier.size(19.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                IconButton(
                                    onClick = { onToggleFavorite(item.uri.toString()) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = if (item.uri.toString() in favoriteUris) {
                                            Icons.Outlined.Favorite
                                        } else {
                                            Icons.Outlined.FavoriteBorder
                                        },
                                        contentDescription = if (item.uri.toString() in favoriteUris) {
                                            "Quitar de Favoritos"
                                        } else {
                                            "Agregar a Favoritos"
                                        },
                                        tint = if (item.uri.toString() in favoriteUris) {
                                            Color(0xFFFF5C78)
                                        } else {
                                            TextSecondary
                                        }
                                    )
                                }
                                if (isCurrent) {
                                    MiniNowPlayingWave(isPlaying = isPlaying)
                                }
                                Box {
                                    IconButton(
                                        onClick = { openTrackMenuUri = item.uri.toString() },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.MoreVert,
                                            contentDescription = "Opciones de pista",
                                            tint = TextSecondary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = openTrackMenuUri == item.uri.toString(),
                                        onDismissRequest = { openTrackMenuUri = null }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Editar metadatos") },
                                            leadingIcon = {
                                                Icon(Icons.Outlined.Edit, contentDescription = null)
                                            },
                                            onClick = {
                                                openTrackMenuUri = null
                                                editingTrack = item
                                                editTitle = item.title
                                                editArtist = item.artist
                                                editAlbum = item.album
                                                editYear = item.year
                                                editArtwork = item.artwork
                                                editArtworkBytes = null
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
            Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                SwayFloatingPillMiniPlayer(
                    trackName = currentTrackName,
                    subtitle = currentSubtitle,
                    artwork = currentTrack?.artwork,
                    isPlaying = isPlaying,
                    onTogglePlay = onTogglePlay,
                    onSkipNext = onSkipNext,
                    onExpand = onExpand
                )
            }
        }
    }
}

@Composable
private fun RowScope.AlbumCategoryGridCard(
    category: CategoryGroup,
    onClick: () -> Unit
) {
    val artwork = category.tracks.firstOrNull()?.let { rememberTrackArtwork(it) }
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .clickable(onClick = onClick)
            .padding(10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center
        ) {
            if (artwork != null) {
                Image(
                    bitmap = artwork,
                    contentDescription = category.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Album,
                    contentDescription = null,
                    tint = SoftAccent,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = category.name,
            color = TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "${category.tracks.size} canciones",
            color = TextSecondary,
            fontSize = 11.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun EmptyLibraryPlaceholder(
    message: String,
    onPickFolder: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable { onPickFolder() },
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
                text = message,
                color = TextSecondary,
                fontSize = 14.sp
            )
        }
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

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp)
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(32.dp),
                ambientColor = Color.Black,
                spotColor = Color.Black
            )
            .clip(RoundedCornerShape(32.dp))
            .border(1.dp, SubtleBorder, RoundedCornerShape(32.dp))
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
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color.Black.copy(alpha = 0.32f))
        )
        Row(
            modifier = Modifier
                .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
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

private fun isExternalStorageUri(uri: Uri): Boolean {
    val docId = try {
        android.provider.DocumentsContract.getTreeDocumentId(uri)
    } catch (_: Exception) {
        uri.toString()
    }
    val root = docId.substringBefore(':').lowercase(Locale.US)
    return root.isNotBlank() && root != "primary" && root != "raw"
}

private fun readPersistedReadUriSet(context: Context): Set<String> {
    return try {
        context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }
            .toSet()
    } catch (_: Exception) {
        emptySet()
    }
}

private fun hasReadPermission(context: Context, uri: Uri): Boolean {
    return try {
        context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri.toString() == uri.toString() && perm.isReadPermission
        }
    } catch (_: Exception) {
        false
    }
}

private fun loadSavedFolderUris(context: Context): List<Uri> {
    val prefs = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
    val raw = prefs.getStringSet("allowed_folder_uris", emptySet()).orEmpty()
    return raw.mapNotNull { str -> runCatching { Uri.parse(str) }.getOrNull() }
}

private fun saveFolderUris(context: Context, uris: List<Uri>) {
    val prefs = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
    prefs.edit().putStringSet("allowed_folder_uris", uris.map { it.toString() }.toSet()).apply()
}

private fun loadAllowExternalStorage(context: Context): Boolean {
    val prefs = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
    return prefs.getBoolean("allow_external_storage", true)
}

private fun saveAllowExternalStorage(context: Context, allow: Boolean) {
    val prefs = context.getSharedPreferences("aura_player_prefs", Context.MODE_PRIVATE)
    prefs.edit().putBoolean("allow_external_storage", allow).apply()
}

private fun getFolderDisplayName(context: Context, folderUri: Uri): String {
    val fromDoc = runCatching { DocumentFile.fromTreeUri(context, folderUri)?.name }.getOrNull()
    if (!fromDoc.isNullOrBlank()) return fromDoc
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(folderUri) }.getOrNull()
    return docId?.substringAfterLast('/')?.substringAfterLast(':') ?: "Carpeta"
}

private fun readCueSheetText(context: Context, document: DocumentFile): String? {
    return try {
        val input = context.contentResolver.openInputStream(document.uri) ?: return null
        input.bufferedReader().use { reader ->
            val text = StringBuilder()
            val buffer = CharArray(8_192)
            while (text.length < 512 * 1024) {
                val count = reader.read(buffer, 0, minOf(buffer.size, 512 * 1024 - text.length))
                if (count < 0) break
                text.append(buffer, 0, count)
            }
            text.toString()
        }
    } catch (error: Exception) {
        android.util.Log.w("AuraScanner", "No se pudo leer una hoja CUE", error)
        null
    }
}

private suspend fun scanAllowedFolders(
    context: Context,
    folders: List<Uri>,
    allowExternalStorage: Boolean,
    cachedTracks: Map<String, LibraryTrack>
): List<LibraryTrack> = withContext(Dispatchers.IO) {
    val metadataOverrides = loadTrackMetadataOverrides(context)
    data class FoundFile(
        val uri: Uri,
        val sourceUri: Uri = uri,
        val folderUri: Uri,
        val folderName: String,
        val isExternal: Boolean,
        val fileName: String,
        val lyricsUri: Uri?,
        val fileSize: Long,
        val lastModified: Long,
        val cueTitle: String? = null,
        val cuePerformer: String? = null,
        val cueAlbum: String? = null,
        val cueSheetUri: Uri? = null,
        val cueSheetFileSize: Long = 0L,
        val cueSheetLastModified: Long = 0L,
        val cueStartSeconds: Double = 0.0,
        val cueEndSeconds: Double? = null
    )

    val found = mutableListOf<FoundFile>()
    val seenUris = mutableSetOf<String>()

    fun walkDocument(
        doc: DocumentFile,
        folderUri: Uri,
        folderName: String,
        isExternal: Boolean,
        siblingLyrics: Map<String, Uri> = emptyMap()
    ) {
        if (!doc.exists() || !doc.canRead()) return
        if (doc.isDirectory) {
            val children = doc.listFiles()
            fun isAudioFile(file: DocumentFile): Boolean {
                if (!file.isFile) return false
                val name = file.name ?: return false
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                return ext in AudioExtensions ||
                    file.type?.startsWith("audio/", ignoreCase = true) == true
            }

            val lyricsByTrack = mutableMapOf<String, Uri>()
            children.filter { it.isFile && it.name?.endsWith(".lrc", true) == true }
                .sortedBy { it.name?.lowercase(Locale.ROOT) }
                .forEach { lyricFile ->
                    val lyricName = lyricFile.name ?: return@forEach
                    val audioName = lyricName.dropLast(4)
                    lyricsByTrack.putIfAbsent(
                        audioName.substringBeforeLast('.', audioName).lowercase(Locale.ROOT),
                        lyricFile.uri
                    )
                    lyricsByTrack.putIfAbsent(audioName.lowercase(Locale.ROOT), lyricFile.uri)
            }
            val audioFiles = children.filter(::isAudioFile)
            val audioByName = audioFiles.mapNotNull { audio ->
                audio.name?.let { it.lowercase(Locale.ROOT) to audio }
            }.toMap()
            val cueCoveredSources = mutableSetOf<String>()
            children.filter { it.isFile && it.name?.endsWith(".cue", true) == true }
                .forEach { cueDocument ->
                    val cueName = cueDocument.name ?: return@forEach
                    val cueText = readCueSheetText(context, cueDocument)
                    if (cueText == null) {
                        android.util.Log.w("AuraScanner", "No se pudo leer la hoja CUE $cueName")
                        return@forEach
                    }
                    val cue = parseCueSheet(cueText)
                    val tracksBySource = cue.tracks
                        .asSequence()
                        .filter { it.isAudio && it.index01Frames != null && it.fileName.isNotBlank() }
                        .groupBy {
                            it.fileName.replace('\\', '/')
                                .substringAfterLast('/')
                                .lowercase(Locale.ROOT)
                        }
                    tracksBySource.forEach sourceTracks@{ (sourceName, cueTracks) ->
                        val source = audioByName[sourceName] ?: return@sourceTracks
                        val sourceUri = source.uri.toString()
                        if (sourceUri in cueCoveredSources) return@sourceTracks
                        val sourceFileName = source.name ?: return@sourceTracks
                        val ordered = cueTracks.sortedBy { it.index01Frames }
                        val virtualTracks = ordered.mapIndexedNotNull { index, cueTrack ->
                            val startFrames = cueTrack.index01Frames ?: return@mapIndexedNotNull null
                            val startSeconds = startFrames / 75.0
                            val endSeconds = ordered.getOrNull(index + 1)
                                ?.index01Frames
                                ?.div(75.0)
                            if (endSeconds != null && endSeconds <= startSeconds) {
                                return@mapIndexedNotNull null
                            }
                            val logicalUri = source.uri.buildUpon()
                                .appendQueryParameter(
                                    "aura_cue",
                                    "${cueDocument.uri}#${cueTrack.number}"
                                )
                                .build()
                            if (!seenUris.add(logicalUri.toString())) {
                                return@mapIndexedNotNull null
                            }
                            val sourceBaseName = sourceFileName.substringBeforeLast('.', sourceFileName)
                            FoundFile(
                                uri = logicalUri,
                                sourceUri = source.uri,
                                folderUri = folderUri,
                                folderName = folderName,
                                isExternal = isExternal,
                                fileName = sourceFileName,
                                lyricsUri = lyricsByTrack[sourceBaseName.lowercase(Locale.ROOT)],
                                fileSize = source.length(),
                                lastModified = source.lastModified(),
                                cueTitle = cueTrack.title
                                    ?: "${cueTrack.number.toString().padStart(2, '0')} - $sourceBaseName",
                                cuePerformer = cueTrack.performer ?: cue.albumPerformer,
                                cueAlbum = cue.albumTitle,
                                cueSheetUri = cueDocument.uri,
                                cueSheetFileSize = cueDocument.length(),
                                cueSheetLastModified = cueDocument.lastModified(),
                                cueStartSeconds = startSeconds,
                                cueEndSeconds = endSeconds
                            )
                        }
                        if (virtualTracks.isNotEmpty()) {
                            found.addAll(virtualTracks)
                            cueCoveredSources += sourceUri
                        }
                    }
                }
            for (child in children) {
                if (child.isFile && child.uri.toString() in cueCoveredSources) continue
                walkDocument(child, folderUri, folderName, isExternal, lyricsByTrack)
            }
        } else if (doc.isFile) {
            val fileName = doc.name ?: return
            val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)
            val mime = doc.type?.lowercase(Locale.US).orEmpty()
            if (ext in AudioExtensions || mime.startsWith("audio/")) {
                val uriStr = doc.uri.toString()
                if (seenUris.add(uriStr)) {
                    val trackBaseName = fileName.substringBeforeLast('.', fileName).lowercase(Locale.ROOT)
                    found.add(
                        FoundFile(
                            uri = doc.uri,
                            folderUri = folderUri,
                            folderName = folderName,
                            isExternal = isExternal,
                            fileName = fileName,
                            lyricsUri = siblingLyrics[trackBaseName],
                            fileSize = doc.length(),
                            lastModified = doc.lastModified()
                        )
                    )
                }
            }
        }
    }

    for (folderUri in folders) {
        val isExternal = isExternalStorageUri(folderUri)
        if (!hasReadPermission(context, folderUri)) continue
        if (isExternal && !allowExternalStorage) continue
        val folderName = getFolderDisplayName(context, folderUri)
        val tree = DocumentFile.fromTreeUri(context, folderUri)
        if (tree != null) {
            walkDocument(tree, folderUri, folderName, isExternal)
        }
    }

    val parallelism = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
    val permits = Semaphore(permits = parallelism)

    coroutineScope {
        found.map { f ->
            async(Dispatchers.IO) {
                permits.withPermit {
                    val cached = cachedTracks[f.uri.toString()]
                    val metadataOverride = metadataOverrides[f.uri.toString()]
                    if (
                        cached != null &&
                        f.fileSize > 0L &&
                        f.lastModified > 0L &&
                        cached.fileSize == f.fileSize &&
                        cached.lastModified == f.lastModified &&
                        cached.fileName == f.fileName &&
                        cached.sourceUri == f.sourceUri &&
                        cached.cueSheetUri == f.cueSheetUri &&
                        cached.cueSheetFileSize == f.cueSheetFileSize &&
                        cached.cueSheetLastModified == f.cueSheetLastModified &&
                        cached.cueStartSeconds == f.cueStartSeconds &&
                        cached.cueEndSeconds == f.cueEndSeconds &&
                        !cached.inspectionUnavailable
                    ) {
                        return@withPermit cached.copy(
                            folderUri = f.folderUri,
                            lyricsUri = f.lyricsUri,
                            folderName = f.folderName,
                            isExternalStorage = f.isExternal,
                            sourceUri = f.sourceUri,
                            cueSheetUri = f.cueSheetUri,
                            cueSheetFileSize = f.cueSheetFileSize,
                            cueSheetLastModified = f.cueSheetLastModified,
                            cueStartSeconds = f.cueStartSeconds,
                            cueEndSeconds = f.cueEndSeconds
                        ).withMetadataOverride(metadataOverride)
                    }

                    val meta = extractTrackMetadata(context, f.sourceUri, f.fileName)
                    val inspection = inspectAudioFile(context, f.sourceUri, f.fileName)
                    val logicalArtwork = loadArtworkFromDisk(context, f.uri, maxDim = 512)
                    LibraryTrack(
                        uri = f.uri,
                        sourceUri = f.sourceUri,
                        folderUri = f.folderUri,
                        lyricsUri = f.lyricsUri,
                        folderName = f.folderName,
                        isExternalStorage = f.isExternal,
                        fileName = f.fileName,
                        title = metadataOverride?.title ?: f.cueTitle ?: meta.title,
                        artist = metadataOverride?.artist ?: f.cuePerformer ?: meta.artist,
                        album = metadataOverride?.album ?: f.cueAlbum ?: meta.album,
                        genre = meta.genre,
                        year = metadataOverride?.year ?: meta.year,
                        artwork = logicalArtwork ?: meta.artwork,
                        fileSize = f.fileSize,
                        lastModified = f.lastModified,
                        codecName = inspection.codecName,
                        sampleRateHz = inspection.sampleRateHz,
                        bitDepth = inspection.bitDepth,
                        isDamaged = inspection.isDamaged,
                        suspiciousHiRes = inspection.suspiciousHiRes,
                        inspectionUnavailable = inspection.unavailable,
                        cueSheetUri = f.cueSheetUri,
                        cueSheetFileSize = f.cueSheetFileSize,
                        cueSheetLastModified = f.cueSheetLastModified,
                        cueStartSeconds = f.cueStartSeconds,
                        cueEndSeconds = f.cueEndSeconds
                    )
                }
            }
        }.awaitAll()
    }
}

private fun extractTrackMetadata(context: Context, uri: Uri, fallbackName: String): TrackMetadata {
    val fallbackTitle = fallbackName.substringBeforeLast('.').ifBlank { fallbackName }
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
        val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
            ?.trim()
            ?: ""
        val year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
            ?.trim()
            ?.take(4)
            ?: ""
        val pictureBytes = retriever.embeddedPicture
        val bitmap = pictureBytes?.let { bytes -> decodeScaledBitmap(bytes) }
        bitmap?.let { saveArtworkToDisk(context, uri, it) }
        TrackMetadata(
            title = title,
            artist = artist,
            album = album,
            genre = genre,
            year = year,
            artwork = bitmap
        )
    } catch (_: Exception) {
        TrackMetadata(
            title = fallbackTitle,
            artist = "",
            album = "",
            genre = "",
            year = "",
            artwork = null
        )
    } finally {
        try {
            retriever.release()
        } catch (_: Exception) {}
    }
}

private object ArtworkMemoryCache {
    private const val MAX_CACHED_COVERS = 100
    private val lru = object : LruCache<String, ImageBitmap>(MAX_CACHED_COVERS) {}

    fun get(key: String): ImageBitmap? = synchronized(lru) { lru.get(key) }
    fun put(key: String, value: ImageBitmap) = synchronized(lru) { lru.put(key, value) }
}

private fun artworkCacheKey(uri: String, maxDim: Int): String = "$uri@$maxDim"

@Composable
private fun rememberTrackArtwork(
    track: LibraryTrack,
    allowExtract: Boolean = false,
    maxDim: Int = 256
): ImageBitmap? {
    val context = LocalContext.current
    val cacheKey = artworkCacheKey(track.uri.toString(), maxDim)
    var art by remember(track.uri, track.artwork, maxDim) {
        mutableStateOf(track.artwork ?: ArtworkMemoryCache.get(cacheKey))
    }
    LaunchedEffect(track.uri, track.artwork, maxDim) {
        if (art != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            ArtworkMemoryCache.get(cacheKey)?.let { return@withContext it }
            val fromDisk = loadArtworkFromDisk(context, track.uri, maxDim = maxDim)
                ?: loadArtworkFromDisk(context, track.sourceUri, maxDim = maxDim)
            if (fromDisk != null) {
                ArtworkMemoryCache.put(cacheKey, fromDisk)
                return@withContext fromDisk
            }
            if (allowExtract) extractTrackMetadata(context, track.sourceUri, track.fileName).artwork else null
        }
        if (loaded != null && art == null) art = loaded
    }
    return art
}

private fun artworkFileFor(context: Context, uri: Uri, persistent: Boolean = false): File {
    val digest = MessageDigest.getInstance("MD5").digest(uri.toString().toByteArray())
    val name = digest.joinToString("") { "%02x".format(it) }
    val baseDir = if (persistent) context.filesDir else context.cacheDir
    val dir = File(baseDir, if (persistent) "artwork_overrides" else "artwork").apply { mkdirs() }
    return File(dir, "$name.jpg")
}

private fun saveArtworkToDisk(
    context: Context,
    uri: Uri,
    bitmap: ImageBitmap,
    overwrite: Boolean = false,
    persistent: Boolean = false
): Boolean {
    try {
        val file = artworkFileFor(context, uri, persistent)
        if (file.exists() && !overwrite) return true
        FileOutputStream(file).use { out ->
            if (!bitmap.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 85, out)) {
                throw java.io.IOException("No se pudo codificar la carátula.")
            }
        }
        return true
    } catch (error: Exception) {
        android.util.Log.w("AuraArtwork", "No se pudo guardar la carátula local de $uri", error)
        return false
    }
}

private fun hasWritePermission(context: Context, treeUri: Uri): Boolean =
    try {
        context.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri.toString() == treeUri.toString() && permission.isWritePermission
        }
    } catch (error: Exception) {
        android.util.Log.w("AuraMetadata", "No se pudo verificar el permiso de escritura", error)
        false
    }

private fun copyFileToUri(context: Context, source: File, target: Uri) {
    val output = context.contentResolver.openOutputStream(target, "wt")
        ?: throw java.io.IOException("El proveedor SAF no abrió el archivo para escritura.")
    output.use { destination ->
        source.inputStream().use { input ->
            input.copyTo(destination)
        }
    }
}

private enum class MetadataSourceWrite {
    WRITTEN,
    FALLBACK,
    RESTORE_FAILED
}

private fun tryWriteMetadataToSource(
    context: Context,
    track: LibraryTrack,
    metadata: TrackMetadataOverride,
    artworkBytes: ByteArray?
): MetadataSourceWrite {
    if (track.uri != track.sourceUri || !hasWritePermission(context, track.folderUri)) {
        return MetadataSourceWrite.FALLBACK
    }
    if (!AudioBridge.isNativeLibraryLoaded()) return MetadataSourceWrite.FALLBACK

    val editableFile = prepareAudioFileForRust(context, track.sourceUri, track.fileName)
    if (editableFile == null) {
        android.util.Log.w("AuraMetadata", "No se pudo copiar ${track.fileName} para editar etiquetas")
        return MetadataSourceWrite.FALLBACK
    }
    val backupFile = try {
        File.createTempFile("aura_metadata_backup_", ".audio", context.cacheDir).also {
            editableFile.copyTo(it, overwrite = true)
        }
    } catch (error: Exception) {
        android.util.Log.w("AuraMetadata", "No se pudo respaldar ${track.fileName} antes de editar", error)
        editableFile.delete()
        return MetadataSourceWrite.FALLBACK
    }
    var artworkFile: File? = null
    try {
        val artworkPath = artworkBytes?.let { bytes ->
            File.createTempFile("aura_metadata_cover_", ".img", context.cacheDir).also { file ->
                artworkFile = file
                file.writeBytes(bytes)
            }.absolutePath
        }.orEmpty()
        if (!AudioBridge.nativeEditMetadata(
                editableFile.absolutePath,
                metadata.title,
                metadata.artist,
                metadata.album,
                metadata.year,
                artworkPath
            )
        ) {
            android.util.Log.w("AuraMetadata", "El formato de ${track.fileName} no permitió escribir etiquetas")
            return MetadataSourceWrite.FALLBACK
        }
        try {
            copyFileToUri(context, editableFile, track.sourceUri)
            return MetadataSourceWrite.WRITTEN
        } catch (error: Exception) {
            android.util.Log.w(
                "AuraMetadata",
                "No se pudo reemplazar ${track.fileName}; se intentará restaurar el original",
                error
            )
            try {
                copyFileToUri(context, backupFile, track.sourceUri)
            } catch (restoreError: Exception) {
                android.util.Log.e(
                    "AuraMetadata",
                    "No se pudo restaurar ${track.fileName} después de un fallo de escritura SAF",
                    restoreError
                )
                return MetadataSourceWrite.RESTORE_FAILED
            }
            return MetadataSourceWrite.FALLBACK
        }
    } catch (error: Exception) {
        android.util.Log.w("AuraMetadata", "Falló la edición de ${track.fileName}", error)
        return MetadataSourceWrite.FALLBACK
    } finally {
        editableFile.delete()
        backupFile.delete()
        artworkFile?.delete()
    }
}

private data class MetadataEditResult(
    val sourceWrite: MetadataSourceWrite,
    val artwork: ImageBitmap?
)

private fun persistTrackMetadataEdit(
    context: Context,
    track: LibraryTrack,
    metadata: TrackMetadataOverride,
    artworkBytes: ByteArray?
): MetadataEditResult {
    val artwork = artworkBytes?.let { bytes ->
        decodeScaledBitmap(bytes, maxDim = 1024)
            ?: throw java.io.IOException("La imagen seleccionada no es válida.")
    }
    if (artwork != null && !saveArtworkToDisk(
            context,
            track.uri,
            artwork,
            overwrite = true,
            persistent = true
        )
    ) {
        throw java.io.IOException("No se pudo guardar la carátula local.")
    }
    if (!saveTrackMetadataOverride(context, track.uri, metadata)) {
        throw java.io.IOException("No se pudieron guardar los metadatos locales.")
    }
    val sourceWrite = tryWriteMetadataToSource(context, track, metadata, artworkBytes)
    return MetadataEditResult(sourceWrite, artwork)
}

private fun loadArtworkFromDisk(context: Context, uri: Uri, maxDim: Int = 512): ImageBitmap? {
    return try {
        val file = artworkFileFor(context, uri, persistent = true)
            .takeIf { it.exists() }
            ?: artworkFileFor(context, uri)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var inSampleSize = 1
        while (bounds.outWidth / (inSampleSize * 2) >= maxDim && bounds.outHeight / (inSampleSize * 2) >= maxDim) {
            inSampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
        BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
    } catch (_: Exception) {
        null
    }
}

private fun decodeScaledBitmap(bytes: ByteArray, maxDim: Int = 512): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var inSampleSize = 1
    while (bounds.outWidth / (inSampleSize * 2) >= maxDim && bounds.outHeight / (inSampleSize * 2) >= maxDim) {
        inSampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}

private fun readBoundedImageBytes(context: Context, uri: Uri): ByteArray {
    val input = context.contentResolver.openInputStream(uri)
        ?: throw java.io.IOException("No se pudo abrir la imagen seleccionada.")
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var totalBytes = 0
    input.use { stream ->
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            totalBytes += count
            if (totalBytes > 15 * 1024 * 1024) {
                throw java.io.IOException("La imagen supera el límite de 15 MB.")
            }
            output.write(buffer, 0, count)
        }
    }
    return output.toByteArray()
}

private fun detectAudioFormat(context: Context, uri: Uri, fileName: String): String {
    val fromName = fileName
        .substringAfterLast('.', missingDelimiterValue = "")
        .uppercase(Locale.US)
        .takeIf { it.isNotBlank() && it.length in 2..5 }
    if (fromName != null) {
        return when (fromName) {
            "M4A" -> "ALAC / AAC"
            else -> fromName
        }
    }
    val mimeSubtype = runCatching { context.contentResolver.getType(uri) }
        .getOrNull()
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

private fun inspectAudioFile(context: Context, uri: Uri, fileName: String): AudioInspection {
    if (!AudioBridge.isNativeLibraryLoaded()) {
        return AudioInspection(unavailable = true)
    }
    val tempFile = prepareAudioFileForRust(context, uri, fileName)
        ?: return AudioInspection(unavailable = true)
    return try {
        val fields = AudioBridge.nativeInspectFile(tempFile.absolutePath).split('\t')
        if (fields.size != 6) {
            return AudioInspection(unavailable = true)
        }
        val codec = fields[0].takeIf { it != "UNKNOWN" }.orEmpty()
        val sampleRate = fields[1].toIntOrNull() ?: 0
        val bitDepth = fields[2].toIntOrNull() ?: 0
        AudioInspection(
            codecName = codec,
            sampleRateHz = sampleRate,
            bitDepth = bitDepth,
            isDamaged = fields[3].toBoolean(),
            suspiciousHiRes = fields[4].toBoolean() || fields[5].toBoolean(),
            unavailable = codec.isBlank() || sampleRate <= 0
        )
    } finally {
        tempFile.delete()
    }
}

private fun prepareAudioFileForRust(
    context: Context,
    uri: Uri,
    preferredExtension: String? = null
): File? {
    var tempFile: File? = null
    return try {
        val requestedExt = preferredExtension
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.lowercase(Locale.US)
            ?.takeIf { it.matches(Regex("[a-z0-9._-]{1,20}")) }
        val mimeExt = runCatching { context.contentResolver.getType(uri) }
            .getOrNull()
            ?.substringAfterLast('/')
            ?.lowercase(Locale.US)
            ?.takeIf { it.matches(Regex("[a-z0-9._-]{1,20}")) && it != "octet-stream" }
        val ext = requestedExt ?: mimeExt ?: "audio"
        val outputFile = File.createTempFile("aura_track_", ".$ext", context.cacheDir)
        tempFile = outputFile
        val input = context.contentResolver.openInputStream(uri) ?: run {
            outputFile.delete()
            return null
        }
        input.use {
            outputFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        outputFile
    } catch (_: Exception) {
        tempFile?.delete()
        null
    }
}

private fun preloadNextTrack(
    context: Context,
    tracks: List<LibraryTrack>,
    currentIndex: Int,
    repeatMode: Int,
    shuffle: Boolean,
    requestGeneration: Long = preloadRequestGeneration.incrementAndGet()
): Boolean {
    if (!AudioBridge.isNativeLibraryLoaded()) return false
    if (requestGeneration != preloadRequestGeneration.get()) return false
    val nextIndex = nextQueueIndex(tracks.size, currentIndex, repeatMode, shuffle)
    if (nextIndex == null) {
        clearPreloadedIfCurrent(requestGeneration)
        return false
    }
    if (requestGeneration != preloadRequestGeneration.get()) return false
    val nextTrack = tracks[nextIndex]
    val tempFile = prepareAudioFileForRust(context, nextTrack.sourceUri, nextTrack.fileName)
        ?: run {
            clearPreloadedIfCurrent(requestGeneration)
            return false
        }
    return try {
        synchronized(preloadOperationLock) {
            if (requestGeneration != preloadRequestGeneration.get()) {
                false
            } else {
                AudioBridge.nativePreloadNext(
                    tempFile.absolutePath,
                    nextIndex,
                    crossfadeAllowed = !isContinuousAlbumPair(tracks[currentIndex], nextTrack),
                    cueStartSeconds = nextTrack.cueStartSeconds,
                    cueEndSeconds = nextTrack.cueEndSeconds ?: -1.0
                )
            }
        }
    } finally {
        tempFile.delete()
    }
}

private fun preloadNextTrackAsync(
    context: Context,
    tracks: List<LibraryTrack>,
    currentIndex: Int,
    repeatMode: Int,
    shuffle: Boolean
) {
    val requestGeneration = preloadRequestGeneration.incrementAndGet()
    Thread {
        preloadNextTrack(context, tracks, currentIndex, repeatMode, shuffle, requestGeneration)
    }.start()
}

private fun invalidatePreloadedTrack() {
    if (!AudioBridge.isNativeLibraryLoaded()) return
    synchronized(preloadOperationLock) {
        preloadRequestGeneration.incrementAndGet()
        AudioBridge.nativeClearPreloaded()
    }
}

private fun preloadNextFromPlaybackState(
    context: Context,
    requestGeneration: Long = preloadRequestGeneration.incrementAndGet()
): Boolean {
    val stateQueue = PlaybackStateHolder.queueUris
    val tracksByUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
    val tracks = stateQueue.mapNotNull { tracksByUri[it] }
    if (tracks.size != stateQueue.size) {
        clearPreloadedIfCurrent(requestGeneration)
        return false
    }
    return preloadNextTrack(
        context,
        tracks,
        PlaybackStateHolder.index,
        PlaybackStateHolder.repeatMode,
        PlaybackStateHolder.shuffle,
        requestGeneration
    )
}

private fun clearPreloadedIfCurrent(requestGeneration: Long) {
    if (!AudioBridge.isNativeLibraryLoaded()) return
    synchronized(preloadOperationLock) {
        if (requestGeneration == preloadRequestGeneration.get()) {
            AudioBridge.nativeClearPreloaded()
        }
    }
}

private fun loadTrackInRust(context: Context, track: LibraryTrack): Boolean =
    synchronized(preloadOperationLock) {
        preloadRequestGeneration.incrementAndGet()
        if (!AudioBridge.isNativeLibraryLoaded() || !AudioBridge.nativeInit()) {
            return@synchronized false
        }
        AudioBridge.nativeClearPreloaded()
        val tempFile = prepareAudioFileForRust(context, track.sourceUri, track.fileName)
            ?: return@synchronized false
        try {
            configureUsbBitPerfectMixer(context, track)
            val loaded = AudioBridge.nativeLoadFile(
                tempFile.absolutePath,
                track.cueStartSeconds,
                track.cueEndSeconds ?: -1.0
            )
            if (loaded) {
                verifyPreferredMixerOutput(context)
            } else {
                clearPreferredMixerAttributes(context)
            }
            loaded
        } finally {
            tempFile.delete()
        }
    }

private data class PlaybackMetadata(
    val title: String,
    val artist: String,
    val durationMs: Long
)

private data class NotifAssets(
    val title: String,
    val artist: String,
    val artwork: Bitmap?,
    val blurred: Bitmap?
)

private fun nextQueueIndex(
    queueSize: Int,
    currentIndex: Int,
    repeatMode: Int,
    shuffle: Boolean
): Int? {
    if (queueSize == 0 || currentIndex !in 0 until queueSize) return null
    if (repeatMode == 2) return currentIndex
    if (shuffle && queueSize > 1) {
        var next = (0 until queueSize).random()
        if (next == currentIndex) next = (currentIndex + 1) % queueSize
        return next
    }
    if (currentIndex < queueSize - 1) return currentIndex + 1
    return if (repeatMode == 1) 0 else null
}

private object PlaybackCommandBus {
    @Volatile
    var onPlay: (() -> Unit)? = null

    @Volatile
    var onPause: (() -> Unit)? = null

    @Volatile
    var onNext: (() -> Unit)? = null

    @Volatile
    var onPrevious: (() -> Unit)? = null

    @Volatile
    var onNativeTrackChanged: ((Int) -> Unit)? = null

    @Volatile
    var onPlaybackStatsChanged: ((PlaybackLibraryStats) -> Unit)? = null

    @Volatile
    var isPlayingProvider: (() -> Boolean)? = null

    @Volatile
    var metadataProvider: (() -> PlaybackMetadata?)? = null

    @Volatile
    var onExternalQueueChanged: ((List<LibraryTrack>) -> Unit)? = null
}

class AuraPlaybackService : MediaBrowserServiceCompat() {

    private var mediaSession: MediaSessionCompat? = null
    private val libraryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var libraryUpdatesJob: Job? = null
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var headsetTapCount = 0
    private var headsetTapRunnable: Runnable? = null
    private var focusRampRunnable: Runnable? = null
    private var lastStateSaveMs = 0L
    private var lastAdvanceMs = 0L
    @Volatile
    private var advanceInProgress = false
    private var lastKnownUri: String? = null
    private var lastNotifKey: String? = null
    private var isForeground: Boolean = false
    private var lastProgressPostMs = 0L
    private var cachedArtworkUri: String? = null
    private var cachedArtwork: Bitmap? = null
    private var cachedRoundedUri: String? = null
    private var cachedRounded: Bitmap? = null
    private var cachedBlurUri: String? = null
    private var cachedBlur: Bitmap? = null
    private val handler = Handler(Looper.getMainLooper())
    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isCurrentlyPlaying()) {
                handlePauseCommand()
            }
        }
    }
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshActiveOutputMixerPreference(applicationContext)
            refreshNotification()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refreshActiveOutputMixerPreference(applicationContext)
            refreshNotification()
        }
    }
    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        handleAudioFocusChange(change)
    }
    private val notificationManager by lazy {
        getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            try {
                pollPlayback()
            } catch (t: Throwable) {
                recordServiceError(applicationContext, t)
            }
            handler.postDelayed(this, 500L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        serviceInstance = this
        AuraPlaybackService.isRunning = true
        BackgroundLibraryManager.loadCacheNow(applicationContext)
        BackgroundLibraryManager.ensureLoaded(
            applicationContext,
            loadSavedFolderUris(applicationContext),
            loadAllowExternalStorage(applicationContext)
        )
        libraryUpdatesJob = libraryScope.launch {
            BackgroundLibraryManager.tracks.collect {
                notifyBrowserChildren()
            }
        }
        if (AudioBridge.isNativeLibraryLoaded()) {
            AudioBridge.nativeSetCrossfadeSeconds(loadCrossfadeSeconds(applicationContext).toDouble())
            AudioBridge.nativeSetReplayGainMode(loadReplayGainMode(applicationContext))
        }
        ContextCompat.registerReceiver(
            this,
            becomingNoisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_EXPORTED
        )
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, handler)
        createChannel()
        audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(audioFocusListener, handler)
            .build()
        mediaSession = MediaSessionCompat(this, "AuraPlayback").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    @Suppress("DEPRECATION")
                    val event = mediaButtonIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                        ?: return super.onMediaButtonEvent(mediaButtonIntent)
                    if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return true
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_NEXT -> handleNextCommand()
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> handlePreviousCommand()
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_HEADSETHOOK -> queueHeadsetTap()
                        KeyEvent.KEYCODE_MEDIA_PLAY -> handlePlayCommand()
                        KeyEvent.KEYCODE_MEDIA_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_STOP -> handlePauseCommand()
                        else -> return super.onMediaButtonEvent(mediaButtonIntent)
                    }
                    return true
                }

                override fun onPlay() {
                    try {
                        handlePlayCommand()
                    } catch (_: Exception) {
                    }
                }

                override fun onPause() {
                    try {
                        handlePauseCommand()
                    } catch (_: Exception) {
                    }
                }

                override fun onSkipToNext() {
                    try {
                        handleNextCommand()
                    } catch (_: Exception) {
                    }
                }

                override fun onSkipToPrevious() {
                    try {
                        handlePreviousCommand()
                    } catch (_: Exception) {
                    }
                }

                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
                    if (mediaId.isNullOrBlank()) return
                    ContextCompat.startForegroundService(
                        applicationContext,
                        Intent(applicationContext, AuraPlaybackService::class.java).apply {
                            action = ACTION_BROWSER_PLAY
                            putExtra(EXTRA_BROWSER_MEDIA_ID, mediaId)
                        }
                    )
                }
            })
            isActive = true
        }
        setSessionToken(mediaSession!!.sessionToken)
        handler.post(pollRunnable)
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot = BrowserRoot(BROWSER_ROOT_ID, null)

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        try {
            result.sendResult(loadBrowserChildren(parentId).toMutableList())
        } catch (error: Exception) {
            android.util.Log.e("AuraAuto", "No se pudo cargar el contenido multimedia: $parentId", error)
            result.sendError(Bundle().apply { putString("error", error.message ?: "Error de biblioteca") })
        }
    }

    private fun loadBrowserChildren(parentId: String): List<MediaBrowserCompat.MediaItem> {
        val tracks = BackgroundLibraryManager.tracks.value
        val tracksByUri = tracks.associateBy { it.uri.toString() }
        return when {
            parentId == BROWSER_ROOT_ID -> listOf(
                browsableItem(BROWSER_SONGS_ID, "Todas las canciones", "Biblioteca completa"),
                browsableItem(BROWSER_ALBUMS_ID, "Álbumes", "Álbumes de la biblioteca"),
                browsableItem(BROWSER_PLAYLISTS_ID, "Playlists", "Tus listas de reproducción"),
                browsableItem(BROWSER_FAVORITES_ID, "Favoritos", "Canciones favoritas")
            )
            parentId == BROWSER_SONGS_ID -> tracks.map(::playableTrackItem)
            parentId == BROWSER_ALBUMS_ID -> tracks
                .groupBy { it.album.ifBlank { "Álbum desconocido" } }
                .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                .map { (album, albumTracks) ->
                    browsableItem(
                        albumBrowserId(album),
                        album,
                        "${albumTracks.size} canciones",
                        albumTracks.firstOrNull()?.artwork
                    )
                }
            parentId == BROWSER_PLAYLISTS_ID -> loadUserPlaylists(applicationContext)
                .map { playlist ->
                    browsableItem(
                        playlistBrowserId(playlist.id),
                        playlist.name,
                        "${playlist.trackUris.size} canciones"
                    )
                }
            parentId == BROWSER_FAVORITES_ID -> {
                val favorites = loadFavoriteUris(applicationContext)
                tracks.filter { it.uri.toString() in favorites }.map(::playableTrackItem)
            }
            parentId.startsWith(BROWSER_ALBUM_PREFIX) -> {
                val album = Uri.decode(parentId.removePrefix(BROWSER_ALBUM_PREFIX))
                tracks.filter {
                    it.album.ifBlank { "Álbum desconocido" }.equals(album, ignoreCase = true)
                }.map(::playableTrackItem)
            }
            parentId.startsWith(BROWSER_PLAYLIST_PREFIX) -> {
                val playlistId = Uri.decode(parentId.removePrefix(BROWSER_PLAYLIST_PREFIX))
                val playlist = loadUserPlaylists(applicationContext).firstOrNull { it.id == playlistId }
                playlist?.trackUris.orEmpty().mapNotNull(tracksByUri::get).map(::playableTrackItem)
            }
            else -> emptyList()
        }
    }

    private fun browsableItem(
        mediaId: String,
        title: String,
        subtitle: String,
        artwork: ImageBitmap? = null
    ): MediaBrowserCompat.MediaItem {
        val description = MediaDescriptionCompat.Builder()
            .setMediaId(mediaId)
            .setTitle(title)
            .setSubtitle(subtitle)
            .apply { artwork?.let { setIconBitmap(it.asAndroidBitmap()) } }
            .build()
        return MediaBrowserCompat.MediaItem(
            description,
            MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        )
    }

    private fun playableTrackItem(track: LibraryTrack): MediaBrowserCompat.MediaItem {
        val subtitle = listOf(track.artist, track.album)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        val description = MediaDescriptionCompat.Builder()
            .setMediaId(trackBrowserId(track.uri.toString()))
            .setTitle(track.title.ifBlank { track.fileName })
            .setSubtitle(subtitle)
            .apply { track.artwork?.let { setIconBitmap(it.asAndroidBitmap()) } }
            .build()
        return MediaBrowserCompat.MediaItem(
            description,
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
    }

    private fun playFromBrowser(mediaId: String?) {
        if (mediaId.isNullOrBlank()) return
        val tracks = BackgroundLibraryManager.tracks.value
        val byUri = tracks.associateBy { it.uri.toString() }
        val selected = when {
            mediaId == BROWSER_SONGS_ID -> tracks
            mediaId == BROWSER_FAVORITES_ID -> {
                val favorites = loadFavoriteUris(applicationContext)
                tracks.filter { it.uri.toString() in favorites }
            }
            mediaId.startsWith(BROWSER_ALBUM_PREFIX) -> {
                val album = Uri.decode(mediaId.removePrefix(BROWSER_ALBUM_PREFIX))
                tracks.filter {
                    it.album.ifBlank { "Álbum desconocido" }.equals(album, ignoreCase = true)
                }
            }
            mediaId.startsWith(BROWSER_PLAYLIST_PREFIX) -> {
                val playlistId = Uri.decode(mediaId.removePrefix(BROWSER_PLAYLIST_PREFIX))
                val playlist = loadUserPlaylists(applicationContext).firstOrNull { it.id == playlistId }
                playlist?.trackUris.orEmpty().mapNotNull(byUri::get)
            }
            mediaId.startsWith(BROWSER_TRACK_PREFIX) -> {
                val uri = Uri.decode(mediaId.removePrefix(BROWSER_TRACK_PREFIX))
                listOfNotNull(byUri[uri])
            }
            else -> emptyList()
        }
        if (selected.isEmpty()) {
            android.util.Log.w("AuraAuto", "No hay pistas disponibles para reproducir: $mediaId")
            return
        }
        PlaybackStateHolder.queueUris = selected.map { it.uri.toString() }
        PlaybackStateHolder.index = -1
        PlaybackStateHolder.repeatMode = 0
        PlaybackStateHolder.shuffle = false
        savePlaybackState(applicationContext)
        lastAdvanceMs = 0L
        advanceTrack(1, requestedIndex = 0)
    }

    private fun notifyBrowserChildren() {
        notifyChildrenChanged(BROWSER_ROOT_ID)
        notifyChildrenChanged(BROWSER_SONGS_ID)
        notifyChildrenChanged(BROWSER_ALBUMS_ID)
        notifyChildrenChanged(BROWSER_PLAYLISTS_ID)
        notifyChildrenChanged(BROWSER_FAVORITES_ID)
        BackgroundLibraryManager.tracks.value
            .map { it.album.ifBlank { "Álbum desconocido" } }
            .distinct()
            .forEach { notifyChildrenChanged(albumBrowserId(it)) }
        loadUserPlaylists(applicationContext)
            .forEach { notifyChildrenChanged(playlistBrowserId(it.id)) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (intent?.action == ACTION_REFRESH) {
                cachedArtworkUri = null
                cachedArtwork = null
                cachedRoundedUri = null
                cachedRounded = null
                cachedBlurUri = null
                cachedBlur = null
                lastNotifKey = null
            }
            when (intent?.action) {
                ACTION_TOGGLE -> handleToggleCommand()
                ACTION_NEXT -> handleNextCommand()
                ACTION_PREVIOUS -> handlePreviousCommand()
                ACTION_SEEK -> handleSeekCommand(intent?.getFloatExtra(EXTRA_SEEK_FRACTION, -1f) ?: -1f)
                ACTION_BROWSER_PLAY -> playFromBrowser(intent?.getStringExtra(EXTRA_BROWSER_MEDIA_ID))
                else -> Unit
            }
            if (PlaybackStateHolder.wasPlaying) requestPlaybackAudioFocus()
            if (isForeground) {
                refreshNotification()
            } else {
                startForegroundCompat()
            }
        } catch (t: Throwable) {
            recordServiceError(applicationContext, t)
            try {
                createChannel()
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    minimalNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } catch (_: Throwable) {
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(pollRunnable)
        headsetTapRunnable?.let(handler::removeCallbacks)
        focusRampRunnable?.let(handler::removeCallbacks)
        libraryUpdatesJob?.cancel()
        libraryScope.cancel()
        unregisterReceiver(becomingNoisyReceiver)
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        audioFocusRequest = null
        hasAudioFocus = false
        isForeground = false
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        if (serviceInstance === this) serviceInstance = null
        AuraPlaybackService.isRunning = false
        super.onDestroy()
    }

    private fun isCurrentlyPlaying(): Boolean =
        PlaybackCommandBus.isPlayingProvider?.invoke() ?: PlaybackStateHolder.wasPlaying

    private fun requestPlaybackAudioFocus() {
        val request = audioFocusRequest ?: return
        hasAudioFocus = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (hasAudioFocus) {
            PlaybackStateHolder.focusDuckMultiplier = 1f
            applyPlaybackOutputGain()
        }
    }

    private fun abandonPlaybackAudioFocus() {
        val request = audioFocusRequest ?: return
        if (hasAudioFocus) audioManager.abandonAudioFocusRequest(request)
        hasAudioFocus = false
    }

    private fun handleAudioFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                rampFocusDuck(1f)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> rampFocusDuck(0.20f)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> rampFocusDuck(0.12f)
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                rampFocusDuck(0f, pauseWhenComplete = true)
            }
        }
    }

    private fun rampFocusDuck(target: Float, pauseWhenComplete: Boolean = false) {
        focusRampRunnable?.let(handler::removeCallbacks)
        val start = PlaybackStateHolder.focusDuckMultiplier
        val steps = 8
        var step = 0
        val ramp = object : Runnable {
            override fun run() {
                step += 1
                val fraction = step.toFloat() / steps
                PlaybackStateHolder.focusDuckMultiplier = start + (target - start) * fraction
                applyPlaybackOutputGain()
                if (step < steps) {
                    handler.postDelayed(this, 25L)
                } else {
                    focusRampRunnable = null
                    if (pauseWhenComplete) handlePauseCommand()
                }
            }
        }
        focusRampRunnable = ramp
        handler.post(ramp)
    }

    private fun queueHeadsetTap() {
        headsetTapCount += 1
        headsetTapRunnable?.let(handler::removeCallbacks)
        val pending = Runnable {
            when (headsetTapCount) {
                1 -> handleToggleCommand()
                2 -> handleNextCommand()
                else -> handlePreviousCommand()
            }
            headsetTapCount = 0
            headsetTapRunnable = null
        }
        headsetTapRunnable = pending
        handler.postDelayed(pending, HEADSET_MULTI_TAP_TIMEOUT_MS)
    }

    private fun recordPlayedTrack(uri: String) {
        val updated = recordTrackPlay(applicationContext, uri)
        if (updated == null) {
            android.util.Log.e("AuraPlaybackStats", "No se pudo registrar la reproducción de $uri")
            return
        }
        handler.post { PlaybackCommandBus.onPlaybackStatsChanged?.invoke(updated) }
    }

    private fun nativePositionSeconds(): Double = try {
        AudioBridge.nativeGetPositionSeconds()
    } catch (_: Throwable) {
        0.0
    }

    private fun nativeDurationSeconds(): Double = try {
        AudioBridge.nativeGetDurationSeconds()
    } catch (_: Throwable) {
        0.0
    }

    private fun handleToggleCommand() {
        if (isCurrentlyPlaying()) handlePauseCommand() else handlePlayCommand()
    }

    private fun handleSeekCommand(fraction: Float) {
        if (fraction < 0f) return
        val dur = nativeDurationSeconds()
        if (dur <= 0.0) return
        val target = (fraction.toDouble() * dur)
            .coerceIn(0.0, (dur - 0.05).coerceAtLeast(0.0))
        try {
            AudioBridge.nativeSeekToSeconds(target)
        } catch (_: Throwable) {
        }
        PlaybackStateHolder.elapsed = target
        postProgressNotification()
    }

    private fun postProgressNotification() {
        Thread {
            try {
                val assets = currentNotificationInfo()
                refreshCompactWidget(assets, isCurrentlyPlaying())
                notificationManager.notify(
                    NOTIF_ID,
                    buildNotification(
                        assets.title,
                        assets.artist,
                        isCurrentlyPlaying(),
                        assets.artwork,
                        assets.blurred,
                        (nativePositionSeconds() * 1000).toLong(),
                        (nativeDurationSeconds() * 1000).toLong()
                    )
                )
            } catch (t: Throwable) {
                recordServiceError(applicationContext, t)
            }
        }.start()
    }

    private fun handlePlayCommand() {
        requestPlaybackAudioFocus()
        val bus = PlaybackCommandBus
        if (bus.onPlay != null) {
            bus.onPlay?.invoke()
        } else {
            PlaybackStateHolder.wasPlaying = true
            try {
                AudioBridge.nativePlay()
            } catch (_: Throwable) {
            }
            savePlaybackState(applicationContext)
        }
        refreshNotification()
    }

    private fun handlePauseCommand() {
        val bus = PlaybackCommandBus
        if (bus.onPause != null) {
            bus.onPause?.invoke()
        } else {
            PlaybackStateHolder.wasPlaying = false
            try {
                AudioBridge.nativePause()
            } catch (_: Throwable) {
            }
            savePlaybackState(applicationContext)
        }
        refreshNotification()
    }

    private fun handleNextCommand() {
        val next = PlaybackCommandBus.onNext
        if (next != null) next() else advanceTrack(1)
        refreshNotification()
    }

    private fun handlePreviousCommand() {
        val previous = PlaybackCommandBus.onPrevious
        if (previous != null) {
            previous()
        } else if (PlaybackStateHolder.elapsed > 3.0) {
            try {
                AudioBridge.nativeSeekToSeconds(0.0)
            } catch (_: Throwable) {
            }
            PlaybackStateHolder.elapsed = 0.0
        } else {
            advanceTrack(-1)
        }
        refreshNotification()
    }

    private fun advanceTrack(delta: Int, requestedIndex: Int? = null) {
        if (advanceInProgress || System.currentTimeMillis() - lastAdvanceMs < 1500L) return
        lastAdvanceMs = System.currentTimeMillis()
        val uris = PlaybackStateHolder.queueUris
        if (uris.isEmpty()) return
        advanceInProgress = true
        var idx = requestedIndex ?: PlaybackStateHolder.index + delta
        if (idx !in uris.indices) idx = 0
        val appContext = applicationContext
        Thread {
            try {
            val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
            val track = uris.getOrNull(idx)?.let { byUri[it] }
            var loaded = false
            if (track != null) {
                loaded = loadTrackInRust(appContext, track)
            }
            if (loaded) {
                PlaybackStateHolder.index = idx
                PlaybackStateHolder.elapsed = 0.0
                PlaybackStateHolder.wasPlaying = true
                track?.uri?.toString()?.let(::recordPlayedTrack)
                PlaybackStateHolder.handledTrackGeneration = AudioBridge.nativeGetTrackGeneration()
                AudioBridge.nativeSetCurrentQueueIndex(idx)
                applyPlaybackOutputGain()
                preloadNextFromPlaybackState(appContext)
                try {
                    AudioBridge.nativePlay()
                } catch (_: Throwable) {
                }
                val queueTracks = uris.mapNotNull(byUri::get)
                handler.post {
                    PlaybackCommandBus.onExternalQueueChanged?.invoke(queueTracks)
                }
            } else {
                PlaybackStateHolder.wasPlaying = false
                try {
                    AudioBridge.nativePause()
                } catch (_: Throwable) {
                }
                val detail = try {
                    AudioBridge.nativeGetLastError().takeIf { it.isNotBlank() }
                } catch (_: Throwable) {
                    null
                } ?: "No se pudo abrir o decodificar la siguiente pista."
                handler.post {
                    PlaybackCommandBus.onPause?.invoke()
                    android.widget.Toast.makeText(
                        applicationContext,
                        "No se pudo cambiar de pista: ${detail.take(180)}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
            savePlaybackState(appContext)
            handler.post { refreshNotification() }
        } catch (t: Throwable) {
            recordServiceError(appContext, t)
        } finally {
            advanceInProgress = false
        }
        }.start()
    }

    private fun pollPlayback() {
        val playing = isCurrentlyPlaying()
        if (playing && !hasAudioFocus) {
            requestPlaybackAudioFocus()
        } else if (!playing && hasAudioFocus) {
            abandonPlaybackAudioFocus()
        }
        val generation = AudioBridge.nativeGetTrackGeneration()
        val timerExpired = PlaybackStateHolder.sleepTimerDeadlineMs > 0L &&
            System.currentTimeMillis() >= PlaybackStateHolder.sleepTimerDeadlineMs
        val endOfTrackReached = PlaybackStateHolder.sleepTimerEndOfTrack &&
            (generation > PlaybackStateHolder.sleepTimerTrackGeneration ||
                (playing && AudioBridge.nativeIsTrackFinished()))
        if (timerExpired || endOfTrackReached) {
            beginSleepTimerFade(applicationContext)
        }
        val changedIndex = consumeNativeTrackChange(
            generation,
            AudioBridge.nativeGetCurrentQueueIndex()
        )
        if (changedIndex != null) {
            PlaybackStateHolder.elapsed = 0.0
            PlaybackStateHolder.duration = nativeDurationSeconds()
            val onTrackChanged = PlaybackCommandBus.onNativeTrackChanged
            if (onTrackChanged != null) {
                onTrackChanged(changedIndex)
            } else {
                PlaybackStateHolder.queueUris.getOrNull(changedIndex)?.let(::recordPlayedTrack)
                val requestGeneration = preloadRequestGeneration.incrementAndGet()
                Thread {
                    preloadNextFromPlaybackState(applicationContext, requestGeneration)
                }.start()
                savePlaybackState(applicationContext)
            }
            refreshNotification()
        }
        refreshActiveOutputMixerPreference(applicationContext)
        val pos = nativePositionSeconds()
        val dur = nativeDurationSeconds()
        PlaybackStateHolder.elapsed = pos
        PlaybackStateHolder.duration = dur
        if (
            playing &&
            AudioBridge.nativeIsTrackFinished() &&
            !PlaybackStateHolder.sleepTimerFading &&
            PlaybackCommandBus.onNext == null
        ) {
            val decodeError = AudioBridge.nativeGetLastError()
            if (decodeError.isNotBlank()) {
                PlaybackStateHolder.wasPlaying = false
                AudioBridge.nativePause()
                android.widget.Toast.makeText(
                    applicationContext,
                    "Error de reproducción: ${decodeError.take(180)}",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                refreshNotification()
            } else if (PlaybackStateHolder.queueUris.isNotEmpty()) {
                val nextIndex = nextQueueIndex(
                    PlaybackStateHolder.queueUris.size,
                    PlaybackStateHolder.index,
                    PlaybackStateHolder.repeatMode,
                    PlaybackStateHolder.shuffle
                )
                if (nextIndex != null) {
                    advanceTrack(1, nextIndex)
                } else {
                    PlaybackStateHolder.wasPlaying = false
                    AudioBridge.nativePause()
                    refreshNotification()
                }
            } else {
                PlaybackStateHolder.wasPlaying = false
                AudioBridge.nativePause()
                refreshNotification()
            }
        }
        val uri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index)
        if (uri != lastKnownUri) {
            lastKnownUri = uri
            refreshNotification()
        }
        val now = System.currentTimeMillis()
        if (playing && now - lastStateSaveMs >= 5000L) {
            lastStateSaveMs = now
            savePlaybackState(applicationContext)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && playing && now - lastProgressPostMs >= 1000L) {
            lastProgressPostMs = now
            postProgressNotification()
        }
        updateSessionState(playing, pos, dur)
    }

    private fun updateSessionState(playing: Boolean, positionSeconds: Double, durationSeconds: Double) {
        val session = mediaSession ?: return
        val state = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_SEEK_TO or
                    PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or
                    PlaybackStateCompat.ACTION_PREPARE_FROM_MEDIA_ID
            )
            .setState(
                if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                (positionSeconds * 1000).toLong(),
                if (playing) 1f else 0f
            )
            .build()
        session.setPlaybackState(state)
    }

    private fun currentTrack(): LibraryTrack? {
        val uri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index) ?: return null
        return BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }[uri]
    }

    private fun currentNotificationInfo(): NotifAssets {
        val track = currentTrack()
        val busMeta = PlaybackCommandBus.metadataProvider?.invoke()
        val title = busMeta?.title?.takeIf { it.isNotBlank() } ?: track?.title ?: "Aura Ultra Player"
        val artist = busMeta?.artist ?: track?.artist ?: ""
        val uri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index)
        val artwork = if (uri != null && uri == cachedArtworkUri) {
            cachedArtwork
        } else {
            val bmp = track?.let {
                (loadArtworkFromDisk(applicationContext, it.uri, 512)
                    ?: loadArtworkFromDisk(applicationContext, it.sourceUri, 512))
                    ?.asAndroidBitmap()
            }
            cachedArtworkUri = uri
            cachedArtwork = bmp
            cachedRoundedUri = null
            cachedRounded = null
            bmp
        }
        val rounded = if (uri != null && uri == cachedRoundedUri) {
            cachedRounded
        } else {
            val bmp = artwork?.let { src ->
                roundedBitmap(scaleForNotification(src, 256), 71f)
            }
            cachedRoundedUri = uri
            cachedRounded = bmp
            bmp
        }
        val blurred = if (uri != null && uri == cachedBlurUri) {
            cachedBlur
        } else {
            val bmp = artwork?.let { src -> blurredDarkBitmap(src) }
            cachedBlurUri = uri
            cachedBlur = bmp
            bmp
        }
        return NotifAssets(title, artist, rounded, blurred)
    }

    private fun refreshCompactWidget(assets: NotifAssets, playing: Boolean) {
        AuraCompactPlayerWidgetProvider.refresh(
            this,
            compactPlayerWidgetViews(this, assets.title, assets.artist, assets.artwork, playing)
        )
    }

    private fun blurredDarkBitmap(src: Bitmap): Bitmap = try {
        val tiny = Bitmap.createScaledBitmap(src, 16, 16, true)
        val up = Bitmap.createScaledBitmap(tiny, 224, 224, true)
        val out = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(up, 0f, 0f, null)
        canvas.drawColor(0xD90A0B0E.toInt())
        roundedBitmap(out, 24f)
    } catch (_: Exception) {
        src
    }

    private fun scaleForNotification(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (w * scale).toInt().coerceAtLeast(1),
            (h * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun roundedBitmap(src: Bitmap, radiusPx: Float): Bitmap = try {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawRoundRect(
            RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()),
            radiusPx,
            radiusPx,
            paint
        )
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, 0f, 0f, paint)
        out
    } catch (_: Exception) {
        src
    }

    private fun dominantColor(bitmap: Bitmap): Int? = try {
        val small = Bitmap.createScaledBitmap(bitmap, 10, 10, true)
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0L
        for (y in 0 until 10) {
            for (x in 0 until 10) {
                val c = small.getPixel(x, y)
                val cr = c shr 16 and 0xFF
                val cg = c shr 8 and 0xFF
                val cb = c and 0xFF
                val mx = maxOf(cr, cg, cb)
                val mn = minOf(cr, cg, cb)
                if (mx - mn > 24 && mx > 60) {
                    r += cr
                    g += cg
                    b += cb
                    n++
                }
            }
        }
        if (n > 0) {
            android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        } else null
    } catch (_: Exception) {
        null
    }

    private fun lighten(color: Int, fraction: Float = 0.45f): Int = android.graphics.Color.rgb(
        (android.graphics.Color.red(color) * (1f - fraction) + 255f * fraction).toInt(),
        (android.graphics.Color.green(color) * (1f - fraction) + 255f * fraction).toInt(),
        (android.graphics.Color.blue(color) * (1f - fraction) + 255f * fraction).toInt()
    )

    private fun formatTime(ms: Long): String {
        if (ms <= 0) return "0:00"
        val totalSeconds = ms / 1000
        return String.format(Locale.US, "%d:%02d", totalSeconds / 60, totalSeconds % 60)
    }

    private fun refreshNotification() {
        Thread {
            try {
                refreshNotificationBlocking()
            } catch (t: Throwable) {
                recordServiceError(applicationContext, t)
            }
        }.start()
    }

    private fun refreshNotificationBlocking() {
        val session = mediaSession ?: return
        try {
        val playing = isCurrentlyPlaying()
        val pos = nativePositionSeconds()
        val dur = nativeDurationSeconds()
        updateSessionState(playing, pos, dur)
        val assets = currentNotificationInfo()
        refreshCompactWidget(assets, playing)
        val uri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index)
        val busMeta = PlaybackCommandBus.metadataProvider?.invoke()
        val key = "${uri ?: "-"}|$playing|${assets.title}|${assets.artist}"
        if (key == lastNotifKey) return
        lastNotifKey = key
        val durationMs = busMeta?.durationMs?.takeIf { it > 0 } ?: (dur * 1000).toLong()
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, uri.orEmpty())
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, assets.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, assets.artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, currentTrack()?.album.orEmpty())
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
                .apply {
                    assets.artwork?.let {
                        putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
                        putBitmap(MediaMetadataCompat.METADATA_KEY_ART, it)
                    }
                }
                .build()
        )
        try {
            notificationManager.notify(
                NOTIF_ID,
                buildNotification(
                    assets.title,
                    assets.artist,
                    playing,
                    assets.artwork,
                    assets.blurred,
                    (pos * 1000).toLong(),
                    durationMs
                )
            )
        } catch (_: Throwable) {
        }
        } catch (t: Throwable) {
            recordServiceError(applicationContext, t)
        }
    }

    private fun buildNotification(
        title: String,
        artist: String,
        playing: Boolean,
        artwork: Bitmap?,
        blurred: Bitmap?,
        positionMs: Long = 0L,
        durationMs: Long = 0L
    ): Notification {
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentPi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            pendingFlags
        )
        val prevPi = PendingIntent.getService(
            this,
            1,
            Intent(this, AuraPlaybackService::class.java).apply { action = ACTION_PREVIOUS },
            pendingFlags
        )
        val togglePi = PendingIntent.getService(
            this,
            2,
            Intent(this, AuraPlaybackService::class.java).apply { action = ACTION_TOGGLE },
            pendingFlags
        )
        val nextPi = PendingIntent.getService(
            this,
            3,
            Intent(this, AuraPlaybackService::class.java).apply { action = ACTION_NEXT },
            pendingFlags
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(artist)
            .setContentIntent(contentPi)
            .setOnlyAlertOnce(true)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.addAction(android.R.drawable.ic_media_previous, "Previous", prevPi)
            builder.addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play",
                togglePi
            )
            builder.addAction(android.R.drawable.ic_media_next, "Next", nextPi)
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(
                        mediaSession?.sessionToken?.token as? android.media.session.MediaSession.Token
                    )
                    .setShowActionsInCompactView(0, 1, 2)
            )
        } else {
            val rv = RemoteViews(packageName, R.layout.notification_media)
            rv.setTextViewText(R.id.notif_title, title)
            rv.setTextViewText(R.id.notif_artist, artist)
            rv.setTextColor(R.id.notif_title, 0xFFF3F5F8.toInt())
            rv.setTextColor(R.id.notif_artist, artwork?.let { lighten(dominantColor(it) ?: 0xFF98A0B0.toInt()) } ?: 0xFF98A0B0.toInt())
            rv.setTextColor(R.id.notif_time_elapsed, 0xFF98A0B0.toInt())
            rv.setTextColor(R.id.notif_time_total, 0xFF98A0B0.toInt())
            if (blurred != null) {
                rv.setViewVisibility(R.id.notif_bg, View.VISIBLE)
                rv.setImageViewBitmap(R.id.notif_bg, blurred)
            } else {
                rv.setViewVisibility(R.id.notif_bg, View.GONE)
            }
            if (artwork != null) {
                rv.setImageViewBitmap(R.id.notif_artwork, artwork)
            } else {
                rv.setImageViewResource(R.id.notif_artwork, android.R.drawable.sym_def_app_icon)
            }
            rv.setImageViewResource(
                R.id.notif_toggle,
                if (playing) R.drawable.notif_ic_pause else R.drawable.notif_ic_play
            )
            rv.setInt(R.id.notif_toggle, "setColorFilter", 0xFFFFD54A.toInt())
            rv.setProgressBar(
                R.id.notif_progress,
                1000,
                if (durationMs > 0) {
                    ((positionMs * 1000L / durationMs).toInt()).coerceIn(0, 1000)
                } else 0,
                false
            )
            rv.setTextViewText(R.id.notif_time_elapsed, formatTime(positionMs))
            rv.setTextViewText(R.id.notif_time_total, formatTime(durationMs))
            rv.setOnClickPendingIntent(R.id.notif_prev, prevPi)
            rv.setOnClickPendingIntent(R.id.notif_toggle, togglePi)
            rv.setOnClickPendingIntent(R.id.notif_next, nextPi)
            for (i in seekZoneIds.indices) {
                rv.setOnClickPendingIntent(seekZoneIds[i], seekPendingIntents[i])
            }
            builder.setCustomContentView(rv)
            builder.setCustomBigContentView(rv)
        }
        artwork?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun startForegroundCompat() {
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            minimalNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        isForeground = true
        lastNotifKey = null
        refreshNotification()
    }

    private fun minimalNotification(): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Aura Ultra Player")
            .setOnlyAlertOnce(true)
            .setOngoing(isCurrentlyPlaying())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Reproducción",
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        notificationManager.createNotificationChannel(channel)
    }

    private val seekPendingIntents: List<PendingIntent> by lazy {
        (0 until 20).map { i ->
            PendingIntent.getService(
                this,
                100 + i,
                Intent(this, AuraPlaybackService::class.java).apply {
                    action = ACTION_SEEK
                    putExtra(EXTRA_SEEK_FRACTION, (i + 0.5f) / 20f)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    companion object {
        @Volatile
        private var serviceInstance: AuraPlaybackService? = null

        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "aura_playback"
        private const val NOTIF_ID = 1001
        private const val ACTION_BROWSER_PLAY = "com.aura.ultraplayer.action.BROWSER_PLAY"
        private const val EXTRA_BROWSER_MEDIA_ID = "browser_media_id"
        private const val BROWSER_ROOT_ID = "root"
        private const val BROWSER_SONGS_ID = "songs"
        private const val BROWSER_ALBUMS_ID = "albums"
        private const val BROWSER_PLAYLISTS_ID = "playlists"
        private const val BROWSER_FAVORITES_ID = "favorites"
        private const val BROWSER_ALBUM_PREFIX = "album:"
        private const val BROWSER_PLAYLIST_PREFIX = "playlist:"
        private const val BROWSER_TRACK_PREFIX = "track:"
        const val ACTION_TOGGLE = "com.aura.ultraplayer.action.TOGGLE"
        const val ACTION_NEXT = "com.aura.ultraplayer.action.NEXT"
        private const val ACTION_PREVIOUS = "com.aura.ultraplayer.action.PREVIOUS"
        private const val ACTION_SEEK = "com.aura.ultraplayer.action.SEEK"
        private const val ACTION_REFRESH = "com.aura.ultraplayer.action.REFRESH"
        private const val EXTRA_SEEK_FRACTION = "seek_fraction"
        private const val HEADSET_MULTI_TAP_TIMEOUT_MS = 380L

        private fun albumBrowserId(album: String) = "$BROWSER_ALBUM_PREFIX${Uri.encode(album)}"
        private fun playlistBrowserId(id: String) = "$BROWSER_PLAYLIST_PREFIX${Uri.encode(id)}"
        private fun trackBrowserId(uri: String) = "$BROWSER_TRACK_PREFIX${Uri.encode(uri)}"

        fun notifyBrowserLibraryChanged() {
            serviceInstance?.let { service ->
                service.handler.post { service.notifyBrowserChildren() }
            }
        }

        private val seekZoneIds = intArrayOf(
            R.id.seek_zone_0,
            R.id.seek_zone_1,
            R.id.seek_zone_2,
            R.id.seek_zone_3,
            R.id.seek_zone_4,
            R.id.seek_zone_5,
            R.id.seek_zone_6,
            R.id.seek_zone_7,
            R.id.seek_zone_8,
            R.id.seek_zone_9,
            R.id.seek_zone_10,
            R.id.seek_zone_11,
            R.id.seek_zone_12,
            R.id.seek_zone_13,
            R.id.seek_zone_14,
            R.id.seek_zone_15,
            R.id.seek_zone_16,
            R.id.seek_zone_17,
            R.id.seek_zone_18,
            R.id.seek_zone_19
        )

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, AuraPlaybackService::class.java))
        }

        fun refreshFromState(context: Context) {
            if (!isRunning) return
            try {
                context.startService(
                    Intent(context, AuraPlaybackService::class.java).apply { action = ACTION_REFRESH }
                )
            } catch (_: Throwable) {
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AuraPlaybackService::class.java))
        }
    }
}
