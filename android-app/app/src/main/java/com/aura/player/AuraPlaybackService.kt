package com.aura.ultraplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

class AuraArtworkContentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("Contexto no disponible")
        val trackUriStr = uri.getQueryParameter("uri")
            ?.takeIf { it.isNotBlank() }
            ?: throw FileNotFoundException("Falta el parámetro uri")
        val trackUri = Uri.parse(trackUriStr)
        findArtworkFile(ctx, trackUri)?.let { file ->
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val track = BackgroundLibraryManager.tracks.value
            .firstOrNull { it.uri.toString() == trackUriStr }
        if (track != null) {
            findArtworkFile(ctx, track.sourceUri)?.let { file ->
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            extractTrackMetadata(ctx, track.sourceUri, track.fileName)
            findArtworkFile(ctx, track.sourceUri)?.let { file ->
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }
        throw FileNotFoundException("Sin carátula disponible para $trackUriStr")
    }

    private fun findArtworkFile(context: Context, trackUri: Uri): File? =
        artworkFileFor(context, trackUri, persistent = true)
            .takeIf { it.exists() && it.length() > 0L }
            ?: artworkFileFor(context, trackUri, persistent = false)
                .takeIf { it.exists() && it.length() > 0L }
}

@OptIn(UnstableApi::class)
class AuraPlaybackService : MediaLibraryService() {

    private var mediaLibrarySession: MediaLibrarySession? = null
    private lateinit var auraPlayer: AuraSimplePlayer
    private val libraryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var libraryUpdatesJob: Job? = null
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var focusRampRunnable: Runnable? = null
    private var lastStateSaveMs = 0L
    private var lastAdvanceMs = 0L

    @Volatile
    private var advanceInProgress = false
    private var lastKnownUri: String? = null
    private var lastWidgetKey: String? = null
    private var foregroundStarted = false
    private var cachedArtworkUri: String? = null
    private var cachedArtwork: Bitmap? = null
    private var cachedArtworkBytesUri: String? = null
    private var cachedArtworkBytes: ByteArray? = null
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
            syncPlayerAndWidget()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refreshActiveOutputMixerPreference(applicationContext)
            syncPlayerAndWidget()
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
        isRunning = true

        BackgroundLibraryManager.loadCacheNow(applicationContext)
        BackgroundLibraryManager.ensureLoaded(
            applicationContext,
            loadSavedFolderUris(applicationContext),
            loadAllowExternalStorage(applicationContext)
        )
        restoreSavedQueueIfEmpty()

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
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setNotificationId(NOTIF_ID)
            .setChannelId(CHANNEL_ID)
            .build()
            .apply {
                setSmallIcon(android.R.drawable.ic_media_play)
            }
        setMediaNotificationProvider(notificationProvider)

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

        auraPlayer = AuraSimplePlayer(Looper.getMainLooper())
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaLibrarySession = MediaLibrarySession.Builder(this, auraPlayer, AuraLibraryCallback())
            .setSessionActivity(sessionActivity)
            .build()

        libraryUpdatesJob = libraryScope.launch {
            BackgroundLibraryManager.tracks.collect {
                notifyBrowserChildren()
                auraPlayer.notifyStateChanged()
                refreshWidgetAsync()
            }
        }

        handler.post(pollRunnable)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (!foregroundStarted && intent?.action == null) {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    minimalNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
                foregroundStarted = true
            }
            if (intent?.action == ACTION_REFRESH) {
                cachedArtworkUri = null
                cachedArtwork = null
                cachedArtworkBytesUri = null
                cachedArtworkBytes = null
                lastWidgetKey = null
            }
            when (intent?.action) {
                ACTION_TOGGLE -> handleToggleCommand()
                ACTION_NEXT -> handleNextCommand()
                ACTION_PREVIOUS -> handlePreviousCommand()
                ACTION_SEEK -> handleSeekCommand(intent.getFloatExtra(EXTRA_SEEK_FRACTION, -1f))
                ACTION_REFRESH -> syncPlayerAndWidget()
                else -> syncPlayerAndWidget()
            }
            if (PlaybackStateHolder.wasPlaying) requestPlaybackAudioFocus()
        } catch (t: Throwable) {
            recordServiceError(applicationContext, t)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        handler.removeCallbacks(pollRunnable)
        focusRampRunnable?.let(handler::removeCallbacks)
        libraryUpdatesJob?.cancel()
        libraryScope.cancel()
        try {
            unregisterReceiver(becomingNoisyReceiver)
        } catch (_: Exception) {
        }
        try {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (_: Exception) {
        }
        audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        audioFocusRequest = null
        hasAudioFocus = false
        foregroundStarted = false
        mediaLibrarySession?.run {
            player.release()
            release()
        }
        mediaLibrarySession = null
        if (serviceInstance === this) serviceInstance = null
        isRunning = false
        super.onDestroy()
    }

    private fun restoreSavedQueueIfEmpty() {
        if (PlaybackStateHolder.queueUris.isNotEmpty()) return
        val saved = loadPlaybackState(applicationContext) ?: return
        if (saved.queueUris.isEmpty()) return
        PlaybackStateHolder.queueUris = saved.queueUris
        PlaybackStateHolder.index = saved.index.coerceIn(0, saved.queueUris.lastIndex)
        PlaybackStateHolder.elapsed = saved.elapsed.coerceAtLeast(0.0)
        PlaybackStateHolder.duration = saved.duration.coerceAtLeast(0.0)
    }

    private fun isCurrentlyPlaying(): Boolean =
        PlaybackCommandBus.isPlayingProvider?.invoke() ?: PlaybackStateHolder.wasPlaying

    private fun nativePositionSeconds(): Double = try {
        AudioBridge.nativeGetPositionSeconds()
    } catch (_: Throwable) {
        PlaybackStateHolder.elapsed
    }

    private fun nativeDurationSeconds(): Double = try {
        AudioBridge.nativeGetDurationSeconds()
    } catch (_: Throwable) {
        PlaybackStateHolder.duration
    }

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

    private fun recordPlayedTrack(uri: String) {
        val updated = recordTrackPlay(applicationContext, uri) ?: return
        handler.post { PlaybackCommandBus.onPlaybackStatsChanged?.invoke(updated) }
    }

    private fun handleToggleCommand() {
        if (isCurrentlyPlaying()) handlePauseCommand() else handlePlayCommand()
    }

    private fun handleSeekCommand(fraction: Float) {
        if (fraction < 0f) return
        val dur = nativeDurationSeconds()
        if (dur <= 0.0) return
        val target = (fraction.toDouble() * dur).coerceIn(0.0, (dur - 0.05).coerceAtLeast(0.0))
        seekToSeconds(target)
    }

    private fun seekToSeconds(targetSeconds: Double) {
        val dur = nativeDurationSeconds()
        val clamped = if (dur > 0.0) {
            targetSeconds.coerceIn(0.0, (dur - 0.05).coerceAtLeast(0.0))
        } else {
            targetSeconds.coerceAtLeast(0.0)
        }
        try {
            AudioBridge.nativeSeekToSeconds(clamped)
        } catch (_: Throwable) {
        }
        PlaybackStateHolder.elapsed = clamped
        handler.post { PlaybackCommandBus.onExternalSeekCompleted?.invoke(clamped) }
        syncPlayerAndWidget()
    }

    private fun handlePlayCommand() {
        if (PlaybackStateHolder.queueUris.isEmpty()) {
            restoreSavedQueueIfEmpty()
        }
        if (PlaybackStateHolder.queueUris.isEmpty()) {
            val allTracks = BackgroundLibraryManager.tracks.value
            if (allTracks.isNotEmpty()) {
                PlaybackStateHolder.queueUris = allTracks.map { it.uri.toString() }
                PlaybackStateHolder.index = -1
                lastAdvanceMs = 0L
                advanceTrack(1, requestedIndex = 0)
                return
            }
        }
        requestPlaybackAudioFocus()
        val bus = PlaybackCommandBus
        val currentTrackUri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index)
        if (bus.onPlay != null && nativeDurationSeconds() > 0.0) {
            bus.onPlay?.invoke()
        } else if (currentTrackUri != null && nativeDurationSeconds() <= 0.0) {
            // Engine not loaded yet (e.g. cold resume from Android Auto)
            val savedIdx = PlaybackStateHolder.index.coerceAtLeast(0)
            val resumeMs = (PlaybackStateHolder.elapsed * 1000.0).toLong().coerceAtLeast(0L)
            PlaybackStateHolder.index = -1
            lastAdvanceMs = 0L
            advanceTrack(1, requestedIndex = savedIdx, initialPositionMs = resumeMs)
            return
        } else {
            PlaybackStateHolder.wasPlaying = true
            try {
                AudioBridge.nativePlay()
            } catch (_: Throwable) {
            }
            savePlaybackState(applicationContext)
        }
        syncPlayerAndWidget()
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
        syncPlayerAndWidget()
    }

    private fun handleNextCommand() {
        val next = PlaybackCommandBus.onNext
        if (next != null) {
            next()
        } else {
            advanceTrack(1)
        }
        syncPlayerAndWidget()
    }

    private fun handlePreviousCommand() {
        val previous = PlaybackCommandBus.onPrevious
        if (previous != null) {
            previous()
        } else if (PlaybackStateHolder.elapsed > 3.0) {
            seekToSeconds(0.0)
            return
        } else {
            advanceTrack(-1)
        }
        syncPlayerAndWidget()
    }

    private fun advanceTrack(
        delta: Int,
        requestedIndex: Int? = null,
        initialPositionMs: Long = 0L
    ) {
        if (advanceInProgress) return
        val now = System.currentTimeMillis()
        if (requestedIndex == null && now - lastAdvanceMs < 800L) return
        lastAdvanceMs = now
        val uris = PlaybackStateHolder.queueUris
        if (uris.isEmpty()) return
        advanceInProgress = true
        var idx = requestedIndex ?: (PlaybackStateHolder.index + delta)
        if (idx !in uris.indices) {
            idx = if (delta < 0) uris.lastIndex else 0
        }
        val appContext = applicationContext
        Thread {
            try {
                val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
                val track = uris.getOrNull(idx)?.let { byUri[it] }
                val loaded = if (track != null) loadTrackInRust(appContext, track) else false
                if (loaded && track != null) {
                    PlaybackStateHolder.index = idx
                    if (initialPositionMs > 0L) {
                        val targetSec = initialPositionMs / 1000.0
                        try {
                            AudioBridge.nativeSeekToSeconds(targetSec)
                        } catch (_: Throwable) {
                        }
                        PlaybackStateHolder.elapsed = targetSec
                    } else {
                        PlaybackStateHolder.elapsed = 0.0
                    }
                    PlaybackStateHolder.duration = nativeDurationSeconds()
                    PlaybackStateHolder.wasPlaying = true
                    recordPlayedTrack(track.uri.toString())
                    PlaybackStateHolder.handledTrackGeneration = AudioBridge.nativeGetTrackGeneration()
                    AudioBridge.nativeSetCurrentQueueIndex(idx)
                    applyPlaybackOutputGain()
                    preloadNextFromPlaybackState(appContext)
                    requestPlaybackAudioFocus()
                    try {
                        AudioBridge.nativePlay()
                    } catch (_: Throwable) {
                    }
                    val queueTracks = uris.mapNotNull(byUri::get)
                    handler.post {
                        PlaybackCommandBus.onExternalQueueChanged?.invoke(queueTracks)
                        syncPlayerAndWidget()
                    }
                } else {
                    PlaybackStateHolder.wasPlaying = false
                    try {
                        AudioBridge.nativePause()
                    } catch (_: Throwable) {
                    }
                    handler.post {
                        PlaybackCommandBus.onPause?.invoke()
                        syncPlayerAndWidget()
                    }
                }
                savePlaybackState(appContext)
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
            syncPlayerAndWidget()
        }
        refreshActiveOutputMixerPreference(applicationContext)
        val pos = nativePositionSeconds()
        val dur = nativeDurationSeconds()
        PlaybackStateHolder.elapsed = pos
        if (dur > 0.0) PlaybackStateHolder.duration = dur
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
                syncPlayerAndWidget()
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
                    syncPlayerAndWidget()
                }
            } else {
                PlaybackStateHolder.wasPlaying = false
                AudioBridge.nativePause()
                syncPlayerAndWidget()
            }
        }
        val uri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index)
        if (uri != lastKnownUri) {
            lastKnownUri = uri
            syncPlayerAndWidget()
        }
        val now = System.currentTimeMillis()
        if (playing && now - lastStateSaveMs >= 5000L) {
            lastStateSaveMs = now
            savePlaybackState(applicationContext)
        }
    }

    private fun syncPlayerAndWidget() {
        if (::auraPlayer.isInitialized) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                auraPlayer.notifyStateChanged()
            } else {
                handler.post { auraPlayer.notifyStateChanged() }
            }
        }
        refreshWidgetAsync()
    }

    private fun refreshWidgetAsync() {
        Thread {
            try {
                val track = currentTrack()
                val busMeta = PlaybackCommandBus.metadataProvider?.invoke()
                val title = busMeta?.title?.takeIf { it.isNotBlank() }
                    ?: track?.title?.ifBlank { track.fileName }
                    ?: "Aura Ultra Player"
                val artist = busMeta?.artist ?: track?.artist.orEmpty()
                val playing = isCurrentlyPlaying()
                val uri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index)
                val key = "${uri ?: "-"}|$playing|$title|$artist"
                if (key == lastWidgetKey) return@Thread
                lastWidgetKey = key
                val bmp = loadCachedTrackBitmap(track)
                AuraCompactPlayerWidgetProvider.refresh(
                    this,
                    compactPlayerWidgetViews(this, title, artist, bmp, playing)
                )
            } catch (t: Throwable) {
                recordServiceError(applicationContext, t)
            }
        }.start()
    }

    private fun loadCachedTrackBitmap(track: LibraryTrack?): Bitmap? {
        if (track == null) return null
        val key = track.uri.toString()
        if (key == cachedArtworkUri) return cachedArtwork
        val bmp = (loadArtworkFromDisk(applicationContext, track.uri, 256)
            ?: loadArtworkFromDisk(applicationContext, track.sourceUri, 256))
            ?.asAndroidBitmap()
        cachedArtworkUri = key
        cachedArtwork = bmp
        return bmp
    }

    private fun loadScaledArtworkBytes(track: LibraryTrack): ByteArray? {
        val key = track.uri.toString()
        if (key == cachedArtworkBytesUri) return cachedArtworkBytes
        val bmp = loadCachedTrackBitmap(track) ?: run {
            cachedArtworkBytesUri = key
            cachedArtworkBytes = null
            return null
        }
        val bytes = try {
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        }
        cachedArtworkBytesUri = key
        cachedArtworkBytes = bytes
        return bytes
    }

    private fun currentTrack(): LibraryTrack? {
        val uri = PlaybackStateHolder.queueUris.getOrNull(PlaybackStateHolder.index) ?: return null
        return BackgroundLibraryManager.tracks.value.firstOrNull { it.uri.toString() == uri }
    }

    private fun artworkContentUri(trackUri: Uri): Uri =
        Uri.Builder()
            .scheme("content")
            .authority(ARTWORK_AUTHORITY)
            .appendPath("track")
            .appendQueryParameter("uri", trackUri.toString())
            .build()

    private fun buildTrackMediaItem(
        track: LibraryTrack,
        mediaId: String = trackBrowserId(track.uri.toString()),
        includeEmbeddedArtBytes: Boolean = false
    ): MediaItem {
        val artBytes = if (includeEmbeddedArtBytes) loadScaledArtworkBytes(track) else null
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title.ifBlank { track.fileName })
            .setArtist(track.artist.ifBlank { "Artista desconocido" })
            .setAlbumTitle(track.album.ifBlank { "Álbum desconocido" })
            .setGenre(track.genre.takeIf { it.isNotBlank() })
            .setReleaseYear(track.year.toIntOrNull())
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setArtworkUri(artworkContentUri(track.uri))
            .apply {
                if (artBytes != null) {
                    setArtworkData(artBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }
            }
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(track.uri)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun buildBrowsableMediaItem(
        mediaId: String,
        title: String,
        subtitle: String,
        mediaType: @MediaMetadata.MediaType Int,
        coverTrack: LibraryTrack? = null
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .apply {
                coverTrack?.let { setArtworkUri(artworkContentUri(it.uri)) }
            }
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(metadata)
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

    private fun minimalNotification(): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Aura Ultra Player")
            .setOnlyAlertOnce(true)
            .setOngoing(isCurrentlyPlaying())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()

    private fun notifyBrowserChildren() {
        val session = mediaLibrarySession ?: return
        session.notifyChildrenChanged(BROWSER_ROOT_ID, 4, null)
        session.notifyChildrenChanged(BROWSER_SONGS_ID, 0, null)
        session.notifyChildrenChanged(BROWSER_ALBUMS_ID, 0, null)
        session.notifyChildrenChanged(BROWSER_ARTISTS_ID, 0, null)
        session.notifyChildrenChanged(BROWSER_PLAYLISTS_ID, 0, null)
        session.notifyChildrenChanged(BROWSER_FAVORITES_ID, 0, null)
        val tracks = BackgroundLibraryManager.tracks.value
        tracks.map { it.album.ifBlank { "Álbum desconocido" } }
            .distinct()
            .forEach { session.notifyChildrenChanged(albumBrowserId(it), 0, null) }
        tracks.map { it.artist.ifBlank { "Artista desconocido" } }
            .distinct()
            .forEach { session.notifyChildrenChanged(artistBrowserId(it), 0, null) }
        loadUserPlaylists(applicationContext)
            .forEach { session.notifyChildrenChanged(playlistBrowserId(it.id), 0, null) }
    }

    private fun extractTrackUriString(item: MediaItem): String? {
        val id = item.mediaId
        return when {
            id.startsWith(BROWSER_CTX_PREFIX) -> {
                val encodedTrack = id.substringAfter('|', missingDelimiterValue = "")
                encodedTrack.takeIf { it.isNotBlank() }?.let(Uri::decode)
            }
            id.startsWith(BROWSER_TRACK_PREFIX) -> {
                Uri.decode(id.removePrefix(BROWSER_TRACK_PREFIX)).takeIf { it.isNotBlank() }
            }
            else -> item.localConfiguration?.uri?.toString()
        }
    }

    private fun sortedAllTracks(): List<LibraryTrack> =
        BackgroundLibraryManager.tracks.value.sortedBy {
            it.title.ifBlank { it.fileName }.lowercase(Locale.getDefault())
        }

    private fun tracksForAlbum(album: String): List<LibraryTrack> =
        BackgroundLibraryManager.tracks.value.filter {
            it.album.ifBlank { "Álbum desconocido" }.equals(album, ignoreCase = true)
        }

    private fun tracksForArtist(artist: String): List<LibraryTrack> =
        BackgroundLibraryManager.tracks.value
            .filter { it.artist.ifBlank { "Artista desconocido" }.equals(artist, ignoreCase = true) }
            .sortedWith(
                compareBy<LibraryTrack>(
                    { it.album.ifBlank { "Álbum desconocido" }.lowercase(Locale.getDefault()) },
                    { it.title.ifBlank { it.fileName }.lowercase(Locale.getDefault()) }
                )
            )

    private fun tracksForFavorites(): List<LibraryTrack> {
        val favorites = loadFavoriteUris(applicationContext)
        return sortedAllTracks().filter { it.uri.toString() in favorites }
    }

    private fun tracksForPlaylist(playlistId: String): List<LibraryTrack> {
        val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
        val playlist = loadUserPlaylists(applicationContext).firstOrNull { it.id == playlistId }
        return playlist?.trackUris.orEmpty().mapNotNull(byUri::get)
    }

    private fun loadChildrenItems(parentId: String): List<MediaItem> {
        val tracks = sortedAllTracks()
        return when {
            parentId == BROWSER_ROOT_ID -> {
                val albums = tracks.groupBy { it.album.ifBlank { "Álbum desconocido" } }
                val artists = tracks.groupBy { it.artist.ifBlank { "Artista desconocido" } }
                val playlists = loadUserPlaylists(applicationContext)
                listOf(
                    buildBrowsableMediaItem(
                        mediaId = BROWSER_SONGS_ID,
                        title = "Canciones",
                        subtitle = "${tracks.size} canciones",
                        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
                        coverTrack = tracks.firstOrNull()
                    ),
                    buildBrowsableMediaItem(
                        mediaId = BROWSER_ALBUMS_ID,
                        title = "Álbumes",
                        subtitle = "${albums.size} álbumes",
                        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
                        coverTrack = albums.values.firstOrNull()?.firstOrNull()
                    ),
                    buildBrowsableMediaItem(
                        mediaId = BROWSER_ARTISTS_ID,
                        title = "Artistas",
                        subtitle = "${artists.size} artistas",
                        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS,
                        coverTrack = artists.values.firstOrNull()?.firstOrNull()
                    ),
                    buildBrowsableMediaItem(
                        mediaId = BROWSER_PLAYLISTS_ID,
                        title = "Playlists",
                        subtitle = "${playlists.size + 1} listas",
                        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                        coverTrack = tracksForFavorites().firstOrNull() ?: tracks.firstOrNull()
                    )
                )
            }
            parentId == BROWSER_SONGS_ID -> tracks.map { track ->
                buildTrackMediaItem(track, ctxTrackId("songs", track.uri.toString()))
            }
            parentId == BROWSER_ALBUMS_ID -> tracks
                .groupBy { it.album.ifBlank { "Álbum desconocido" } }
                .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                .map { (album, albumTracks) ->
                    buildBrowsableMediaItem(
                        mediaId = albumBrowserId(album),
                        title = album,
                        subtitle = "${albumTracks.size} canciones",
                        mediaType = MediaMetadata.MEDIA_TYPE_ALBUM,
                        coverTrack = albumTracks.firstOrNull()
                    )
                }
            parentId == BROWSER_ARTISTS_ID -> tracks
                .groupBy { it.artist.ifBlank { "Artista desconocido" } }
                .toSortedMap(String.CASE_INSENSITIVE_ORDER)
                .map { (artist, artistTracks) ->
                    buildBrowsableMediaItem(
                        mediaId = artistBrowserId(artist),
                        title = artist,
                        subtitle = "${artistTracks.size} canciones",
                        mediaType = MediaMetadata.MEDIA_TYPE_ARTIST,
                        coverTrack = artistTracks.firstOrNull()
                    )
                }
            parentId == BROWSER_PLAYLISTS_ID -> {
                val byUri = tracks.associateBy { it.uri.toString() }
                val favTracks = tracksForFavorites()
                val favEntry = buildBrowsableMediaItem(
                    mediaId = BROWSER_FAVORITES_ID,
                    title = "Favoritas",
                    subtitle = "${favTracks.size} canciones",
                    mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                    coverTrack = favTracks.firstOrNull()
                )
                val userEntries = loadUserPlaylists(applicationContext).map { playlist ->
                    val resolved = playlist.trackUris.mapNotNull(byUri::get)
                    buildBrowsableMediaItem(
                        mediaId = playlistBrowserId(playlist.id),
                        title = playlist.name,
                        subtitle = "${resolved.size} canciones",
                        mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                        coverTrack = resolved.firstOrNull()
                    )
                }
                listOf(favEntry) + userEntries
            }
            parentId == BROWSER_FAVORITES_ID -> tracksForFavorites().map { track ->
                buildTrackMediaItem(track, ctxTrackId("favorites", track.uri.toString()))
            }
            parentId.startsWith(BROWSER_ALBUM_PREFIX) -> {
                val album = Uri.decode(parentId.removePrefix(BROWSER_ALBUM_PREFIX))
                tracksForAlbum(album).map { track ->
                    buildTrackMediaItem(track, ctxTrackId("album:${Uri.encode(album)}", track.uri.toString()))
                }
            }
            parentId.startsWith(BROWSER_ARTIST_PREFIX) -> {
                val artist = Uri.decode(parentId.removePrefix(BROWSER_ARTIST_PREFIX))
                tracksForArtist(artist).map { track ->
                    buildTrackMediaItem(track, ctxTrackId("artist:${Uri.encode(artist)}", track.uri.toString()))
                }
            }
            parentId.startsWith(BROWSER_PLAYLIST_PREFIX) -> {
                val playlistId = Uri.decode(parentId.removePrefix(BROWSER_PLAYLIST_PREFIX))
                tracksForPlaylist(playlistId).map { track ->
                    buildTrackMediaItem(track, ctxTrackId("playlist:${Uri.encode(playlistId)}", track.uri.toString()))
                }
            }
            else -> emptyList()
        }
    }

    private fun resolveItemByMediaId(mediaId: String): MediaItem? {
        if (mediaId == BROWSER_ROOT_ID) {
            return buildBrowsableMediaItem(
                mediaId = BROWSER_ROOT_ID,
                title = "Aura Ultra Player",
                subtitle = "Biblioteca de música",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
            )
        }
        val tracks = sortedAllTracks()
        val byUri = tracks.associateBy { it.uri.toString() }
        return when {
            mediaId == BROWSER_SONGS_ID -> buildBrowsableMediaItem(
                BROWSER_SONGS_ID, "Canciones", "${tracks.size} canciones",
                MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, tracks.firstOrNull()
            )
            mediaId == BROWSER_ALBUMS_ID -> buildBrowsableMediaItem(
                BROWSER_ALBUMS_ID, "Álbumes", "Explorar por álbum",
                MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS
            )
            mediaId == BROWSER_ARTISTS_ID -> buildBrowsableMediaItem(
                BROWSER_ARTISTS_ID, "Artistas", "Explorar por artista",
                MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS
            )
            mediaId == BROWSER_PLAYLISTS_ID -> buildBrowsableMediaItem(
                BROWSER_PLAYLISTS_ID, "Playlists", "Tus listas de reproducción",
                MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS
            )
            mediaId == BROWSER_FAVORITES_ID -> {
                val favs = tracksForFavorites()
                buildBrowsableMediaItem(
                    BROWSER_FAVORITES_ID, "Favoritas", "${favs.size} canciones",
                    MediaMetadata.MEDIA_TYPE_PLAYLIST, favs.firstOrNull()
                )
            }
            mediaId.startsWith(BROWSER_ALBUM_PREFIX) -> {
                val album = Uri.decode(mediaId.removePrefix(BROWSER_ALBUM_PREFIX))
                val albumTracks = tracksForAlbum(album)
                buildBrowsableMediaItem(
                    mediaId, album, "${albumTracks.size} canciones",
                    MediaMetadata.MEDIA_TYPE_ALBUM, albumTracks.firstOrNull()
                )
            }
            mediaId.startsWith(BROWSER_ARTIST_PREFIX) -> {
                val artist = Uri.decode(mediaId.removePrefix(BROWSER_ARTIST_PREFIX))
                val artistTracks = tracksForArtist(artist)
                buildBrowsableMediaItem(
                    mediaId, artist, "${artistTracks.size} canciones",
                    MediaMetadata.MEDIA_TYPE_ARTIST, artistTracks.firstOrNull()
                )
            }
            mediaId.startsWith(BROWSER_PLAYLIST_PREFIX) -> {
                val playlistId = Uri.decode(mediaId.removePrefix(BROWSER_PLAYLIST_PREFIX))
                val playlist = loadUserPlaylists(applicationContext).firstOrNull { it.id == playlistId }
                    ?: return null
                val resolved = playlist.trackUris.mapNotNull(byUri::get)
                buildBrowsableMediaItem(
                    mediaId, playlist.name, "${resolved.size} canciones",
                    MediaMetadata.MEDIA_TYPE_PLAYLIST, resolved.firstOrNull()
                )
            }
            mediaId.startsWith(BROWSER_CTX_PREFIX) -> {
                val uri = Uri.decode(mediaId.substringAfter('|', missingDelimiterValue = ""))
                byUri[uri]?.let { buildTrackMediaItem(it, mediaId) }
            }
            mediaId.startsWith(BROWSER_TRACK_PREFIX) -> {
                val uri = Uri.decode(mediaId.removePrefix(BROWSER_TRACK_PREFIX))
                byUri[uri]?.let { buildTrackMediaItem(it, mediaId) }
            }
            else -> byUri[mediaId]?.let { buildTrackMediaItem(it) }
        }
    }

    private fun searchTracks(query: String): List<MediaItem> {
        val clean = query.trim().lowercase(Locale.getDefault())
        if (clean.isBlank()) return emptyList()
        return sortedAllTracks().filter { track ->
            track.title.lowercase(Locale.getDefault()).contains(clean) ||
                track.artist.lowercase(Locale.getDefault()).contains(clean) ||
                track.album.lowercase(Locale.getDefault()).contains(clean)
        }.map { buildTrackMediaItem(it, ctxTrackId("songs", it.uri.toString())) }
    }

    private fun paginate(items: List<MediaItem>, page: Int, pageSize: Int): ImmutableList<MediaItem> {
        if (items.isEmpty() || page < 0 || pageSize <= 0) return ImmutableList.of()
        val startLong = page.toLong() * pageSize.toLong()
        if (startLong >= items.size) return ImmutableList.of()
        val start = startLong.toInt()
        val end = minOf(items.size.toLong(), startLong + pageSize.toLong()).toInt()
        return ImmutableList.copyOf(items.subList(start, end))
    }

    private inner class AuraLibraryCallback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = buildBrowsableMediaItem(
                mediaId = BROWSER_ROOT_ID,
                title = "Aura Ultra Player",
                subtitle = "Biblioteca de música",
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
            )
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = resolveItemByMediaId(mediaId)
            return if (item != null) {
                Futures.immediateFuture(LibraryResult.ofItem(item, null))
            } else {
                Futures.immediateFuture(
                    LibraryResult.ofError(SessionError(SessionError.ERROR_BAD_VALUE, "Elemento no encontrado"))
                )
            }
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children = paginate(loadChildrenItems(parentId), page, pageSize)
            return Futures.immediateFuture(LibraryResult.ofItemList(children, params))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            val matches = searchTracks(query)
            session.notifySearchResultChanged(browser, query, matches.size, params)
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val paged = paginate(searchTracks(query), page, pageSize)
            return Futures.immediateFuture(LibraryResult.ofItemList(paged, params))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
            val resolved = mediaItems.mapNotNull { item ->
                val uriStr = extractTrackUriString(item) ?: return@mapNotNull null
                byUri[uriStr]?.let { buildTrackMediaItem(it, item.mediaId) }
            }
            return Futures.immediateFuture(resolved)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
            if (mediaItems.size == 1) {
                val id = mediaItems[0].mediaId
                val expandedContextTracks: Pair<List<LibraryTrack>, String?>? = when {
                    id.startsWith(BROWSER_CTX_PREFIX) -> {
                        val payload = id.removePrefix(BROWSER_CTX_PREFIX)
                        val scope = payload.substringBefore('|', "")
                        val targetUri = Uri.decode(payload.substringAfter('|', ""))
                        val list = when {
                            scope == "songs" -> sortedAllTracks()
                            scope == "favorites" -> tracksForFavorites()
                            scope.startsWith("album:") -> tracksForAlbum(Uri.decode(scope.removePrefix("album:")))
                            scope.startsWith("artist:") -> tracksForArtist(Uri.decode(scope.removePrefix("artist:")))
                            scope.startsWith("playlist:") -> tracksForPlaylist(Uri.decode(scope.removePrefix("playlist:")))
                            else -> listOfNotNull(byUri[targetUri])
                        }
                        list to targetUri
                    }
                    id == BROWSER_SONGS_ID -> sortedAllTracks() to null
                    id == BROWSER_FAVORITES_ID -> tracksForFavorites() to null
                    id.startsWith(BROWSER_ALBUM_PREFIX) -> tracksForAlbum(Uri.decode(id.removePrefix(BROWSER_ALBUM_PREFIX))) to null
                    id.startsWith(BROWSER_ARTIST_PREFIX) -> tracksForArtist(Uri.decode(id.removePrefix(BROWSER_ARTIST_PREFIX))) to null
                    id.startsWith(BROWSER_PLAYLIST_PREFIX) -> tracksForPlaylist(Uri.decode(id.removePrefix(BROWSER_PLAYLIST_PREFIX))) to null
                    else -> null
                }
                if (expandedContextTracks != null && expandedContextTracks.first.isNotEmpty()) {
                    val (tracks, targetUri) = expandedContextTracks
                    val resolvedIndex = if (targetUri != null) {
                        tracks.indexOfFirst { it.uri.toString() == targetUri }.coerceAtLeast(0)
                    } else {
                        0
                    }
                    val resolvedItems = tracks.map { buildTrackMediaItem(it) }
                    return Futures.immediateFuture(
                        MediaSession.MediaItemsWithStartPosition(
                            resolvedItems,
                            resolvedIndex,
                            startPositionMs
                        )
                    )
                }
            }
            val resolved = mediaItems.mapNotNull { item ->
                val uriStr = extractTrackUriString(item) ?: return@mapNotNull null
                byUri[uriStr]?.let { buildTrackMediaItem(it, item.mediaId) }
            }
            val safeStart = if (resolved.isEmpty()) 0 else startIndex.coerceIn(0, resolved.lastIndex)
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(resolved, safeStart, startPositionMs)
            )
        }
    }

    private inner class AuraSimplePlayer(looper: Looper) : SimpleBasePlayer(looper) {
        fun notifyStateChanged() = invalidateState()
        override fun getState(): State {
            val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
            
            val queueUris = PlaybackStateHolder.queueUris
            val resolvedQueue = queueUris.mapIndexedNotNull { idx, uri ->
                byUri[uri]?.let { idx to it }
            }
            val safeIndex = if (resolvedQueue.isEmpty()) {
                C.INDEX_UNSET
            } else {
                val targetUri = queueUris.getOrNull(PlaybackStateHolder.index)
                resolvedQueue.indexOfFirst { it.second.uri.toString() == targetUri }
                    .takeIf { it >= 0 }
                    ?: PlaybackStateHolder.index.coerceIn(0, resolvedQueue.lastIndex)
            }
            val playlist = resolvedQueue.mapIndexed { listIndex, (origIndex, track) ->
                val isCurrent = listIndex == safeIndex
                val durationUs = if (isCurrent && PlaybackStateHolder.duration > 0.0) {
                    (PlaybackStateHolder.duration * 1_000_000.0).toLong()
                } else {
                    C.TIME_UNSET
                }
                MediaItemData.Builder("${origIndex}_${track.uri}")
                    .setMediaItem(buildTrackMediaItem(track, includeEmbeddedArtBytes = isCurrent))
                    .setDurationUs(durationUs)
                    .setIsSeekable(true)
                    .build()
            }
            val commands = Player.Commands.Builder()
                .addAll(
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_PREPARE,
                    Player.COMMAND_STOP,
                    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
                    Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SET_SHUFFLE_MODE,
                    Player.COMMAND_SET_REPEAT_MODE,
                    Player.COMMAND_SET_MEDIA_ITEM,
                    Player.COMMAND_CHANGE_MEDIA_ITEMS,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_GET_TIMELINE,
                    Player.COMMAND_GET_METADATA,
                    Player.COMMAND_GET_AUDIO_ATTRIBUTES
                )
                .build()
            val media3AudioAttributes = androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()
            val media3Repeat = when (PlaybackStateHolder.repeatMode) {
                1 -> Player.REPEAT_MODE_ALL
                2 -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            val builder = State.Builder()
                .setAvailableCommands(commands)
                .setAudioAttributes(media3AudioAttributes)
                .setRepeatMode(media3Repeat)
                .setShuffleModeEnabled(PlaybackStateHolder.shuffle)

            if (playlist.isEmpty()) {
                builder
                    .setPlaybackState(Player.STATE_IDLE)
                    .setPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            } else {
                val playing = isCurrentlyPlaying()
                builder
                    .setPlaylist(playlist)
                    .setCurrentMediaItemIndex(safeIndex)
                    .setPlaybackState(Player.STATE_READY)
                    .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    .setContentPositionMs(
                        PositionSupplier {
                            val sec = if (isCurrentlyPlaying()) nativePositionSeconds() else PlaybackStateHolder.elapsed
                            (sec * 1000.0).toLong().coerceAtLeast(0L)
                        }
                    )
            }
            return builder.build()
        }

        override fun handlePrepare(): ListenableFuture<*> {
            restoreSavedQueueIfEmpty()
            invalidateState()
            return Futures.immediateVoidFuture()
        }

        override fun handleStop(): ListenableFuture<*> {
            handlePauseCommand()
            return Futures.immediateVoidFuture()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            if (playWhenReady) handlePlayCommand() else handlePauseCommand()
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(
            mediaItemIndex: Int,
            positionMs: Long,
            seekCommand: Int
        ): ListenableFuture<*> {
            when (seekCommand) {
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> handleNextCommand()
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> handlePreviousCommand()
                Player.COMMAND_SEEK_TO_MEDIA_ITEM -> {
                    val uris = PlaybackStateHolder.queueUris
                    if (mediaItemIndex in uris.indices) {
                        val posMs = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
                        PlaybackStateHolder.index = -1
                        lastAdvanceMs = 0L
                        advanceTrack(1, requestedIndex = mediaItemIndex, initialPositionMs = posMs)
                    }
                }
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_DEFAULT_POSITION -> {
                    val posMs = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
                    seekToSeconds(posMs / 1000.0)
                }
            }
            invalidateState()
            return Futures.immediateVoidFuture()
        }

        override fun handleSetMediaItems(
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<*> {
            val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
            val resolvedTracks = mediaItems.mapNotNull { item ->
                extractTrackUriString(item)?.let(byUri::get)
            }
            if (resolvedTracks.isNotEmpty()) {
                val targetIdx = if (startIndex == C.INDEX_UNSET) {
                    0
                } else {
                    startIndex.coerceIn(0, resolvedTracks.lastIndex)
                }
                val posMs = if (startPositionMs == C.TIME_UNSET) 0L else startPositionMs.coerceAtLeast(0L)
                PlaybackStateHolder.queueUris = resolvedTracks.map { it.uri.toString() }
                PlaybackStateHolder.index = -1
                savePlaybackState(applicationContext)
                lastAdvanceMs = 0L
                advanceTrack(1, requestedIndex = targetIdx, initialPositionMs = posMs)
            }
            invalidateState()
            return Futures.immediateVoidFuture()
        }

        override fun handleAddMediaItems(
            index: Int,
            mediaItems: List<MediaItem>
        ): ListenableFuture<*> {
            val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
            val added = mediaItems.mapNotNull { extractTrackUriString(it)?.let(byUri::get) }
            if (added.isNotEmpty()) {
                val updated = PlaybackStateHolder.queueUris.toMutableList()
                val insertAt = index.coerceIn(0, updated.size)
                updated.addAll(insertAt, added.map { it.uri.toString() })
                if (PlaybackStateHolder.index >= insertAt && PlaybackStateHolder.index >= 0) {
                    PlaybackStateHolder.index += added.size
                }
                PlaybackStateHolder.queueUris = updated
                val queueTracks = updated.mapNotNull(byUri::get)
                PlaybackCommandBus.onExternalQueueChanged?.invoke(queueTracks)
                savePlaybackState(applicationContext)
                invalidateState()
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
            val current = PlaybackStateHolder.queueUris.toMutableList()
            if (fromIndex in current.indices && toIndex > fromIndex) {
                val end = toIndex.coerceAtMost(current.size)
                val count = end - fromIndex
                current.subList(fromIndex, end).clear()
                PlaybackStateHolder.queueUris = current
                if (current.isEmpty()) {
                    PlaybackStateHolder.index = -1
                    handlePauseCommand()
                } else if (PlaybackStateHolder.index >= end) {
                    PlaybackStateHolder.index -= count
                } else if (PlaybackStateHolder.index in fromIndex until end) {
                    val nextIdx = fromIndex.coerceAtMost(current.lastIndex)
                    PlaybackStateHolder.index = -1
                    advanceTrack(1, requestedIndex = nextIdx)
                }
                val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
                PlaybackCommandBus.onExternalQueueChanged?.invoke(current.mapNotNull(byUri::get))
                savePlaybackState(applicationContext)
                invalidateState()
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleMoveMediaItems(
            fromIndex: Int,
            toIndex: Int,
            newIndex: Int
        ): ListenableFuture<*> {
            val current = PlaybackStateHolder.queueUris.toMutableList()
            val end = toIndex.coerceAtMost(current.size)
            if (fromIndex in current.indices && end > fromIndex) {
                val activeUri = current.getOrNull(PlaybackStateHolder.index)
                val moved = current.subList(fromIndex, end).toList()
                current.subList(fromIndex, end).clear()
                val target = newIndex.coerceIn(0, current.size)
                current.addAll(target, moved)
                PlaybackStateHolder.queueUris = current
                if (activeUri != null) {
                    val updatedIdx = current.indexOf(activeUri)
                    if (updatedIdx >= 0) {
                        PlaybackStateHolder.index = updatedIdx
                        AudioBridge.nativeSetCurrentQueueIndex(updatedIdx)
                    }
                }
                val byUri = BackgroundLibraryManager.tracks.value.associateBy { it.uri.toString() }
                PlaybackCommandBus.onExternalQueueChanged?.invoke(current.mapNotNull(byUri::get))
                savePlaybackState(applicationContext)
                invalidateState()
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
            val mapped = when (repeatMode) {
                Player.REPEAT_MODE_ALL -> 1
                Player.REPEAT_MODE_ONE -> 2
                else -> 0
            }
            PlaybackStateHolder.repeatMode = mapped
            PlaybackCommandBus.onExternalRepeatModeChanged?.invoke(mapped)
            Thread { preloadNextFromPlaybackState(applicationContext) }.start()
            invalidateState()
            return Futures.immediateVoidFuture()
        }

        override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
            PlaybackStateHolder.shuffle = shuffleModeEnabled
            PlaybackCommandBus.onExternalShuffleChanged?.invoke(shuffleModeEnabled)
            Thread { preloadNextFromPlaybackState(applicationContext) }.start()
            invalidateState()
            return Futures.immediateVoidFuture()
        }
    }

    companion object {
        @Volatile
        private var serviceInstance: AuraPlaybackService? = null

        @Volatile
        var isRunning: Boolean = false
            private set

        private const val ARTWORK_AUTHORITY = "com.aura.ultraplayer.artwork"
        private const val CHANNEL_ID = "aura_playback"
        private const val NOTIF_ID = 1001
        private const val BROWSER_ROOT_ID = "root"
        private const val BROWSER_SONGS_ID = "songs"
        private const val BROWSER_ALBUMS_ID = "albums"
        private const val BROWSER_ARTISTS_ID = "artists"
        private const val BROWSER_PLAYLISTS_ID = "playlists"
        private const val BROWSER_FAVORITES_ID = "favorites"
        private const val BROWSER_ALBUM_PREFIX = "album:"
        private const val BROWSER_ARTIST_PREFIX = "artist:"
        private const val BROWSER_PLAYLIST_PREFIX = "playlist:"
        private const val BROWSER_TRACK_PREFIX = "track:"
        private const val BROWSER_CTX_PREFIX = "ctx:"
        const val ACTION_TOGGLE = "com.aura.ultraplayer.action.TOGGLE"
        const val ACTION_NEXT = "com.aura.ultraplayer.action.NEXT"
        private const val ACTION_PREVIOUS = "com.aura.ultraplayer.action.PREVIOUS"
        private const val ACTION_SEEK = "com.aura.ultraplayer.action.SEEK"
        private const val ACTION_REFRESH = "com.aura.ultraplayer.action.REFRESH"
        private const val EXTRA_SEEK_FRACTION = "seek_fraction"

        private fun albumBrowserId(album: String) = "$BROWSER_ALBUM_PREFIX${Uri.encode(album)}"
        private fun artistBrowserId(artist: String) = "$BROWSER_ARTIST_PREFIX${Uri.encode(artist)}"
        private fun playlistBrowserId(id: String) = "$BROWSER_PLAYLIST_PREFIX${Uri.encode(id)}"
        private fun trackBrowserId(uri: String) = "$BROWSER_TRACK_PREFIX${Uri.encode(uri)}"
        private fun ctxTrackId(scope: String, uri: String) =
            "$BROWSER_CTX_PREFIX$scope|${Uri.encode(uri)}"

        fun notifyBrowserLibraryChanged() {
            serviceInstance?.let { service ->
                service.handler.post { service.notifyBrowserChildren() }
            }
        }

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AuraPlaybackService::class.java)
            )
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
