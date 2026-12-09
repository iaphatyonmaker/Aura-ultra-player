package com.aura.ultraplayer

object AudioBridge {
    @Volatile
    private var libraryLoaded: Boolean = false

    @Volatile
    var loadError: String? = null
        private set

    init {
        libraryLoaded = try {
            System.loadLibrary("aura_audio_core")
            true
        } catch (t: Throwable) {
            loadError = "${t.javaClass.simpleName}: ${t.message ?: "(sin mensaje)"}"
            false
        }
    }

    fun isNativeLibraryLoaded(): Boolean = libraryLoaded

    @JvmStatic
    external fun nativeInit(): Boolean

    @JvmStatic
    external fun nativeGetPrecisionBits(): Int

    @JvmStatic
    external fun nativeGetLastError(): String

    @JvmStatic
    external fun nativeLoadFile(
        path: String,
        cueStartSeconds: Double,
        cueEndSeconds: Double
    ): Boolean

    @JvmStatic
    external fun nativePreloadNext(
        path: String,
        queueIndex: Int,
        crossfadeAllowed: Boolean,
        cueStartSeconds: Double,
        cueEndSeconds: Double
    ): Boolean

    @JvmStatic
    external fun nativeClearPreloaded()

    @JvmStatic
    external fun nativeGetTrackGeneration(): Long

    @JvmStatic
    external fun nativeSetCurrentQueueIndex(queueIndex: Int)

    @JvmStatic
    external fun nativeGetCurrentQueueIndex(): Int

    @JvmStatic
    external fun nativeGetPreloadedQueueIndex(): Int

    @JvmStatic
    external fun nativeInspectFile(path: String): String

    @JvmStatic
    external fun nativeExtractLyrics(path: String): String

    @JvmStatic
    external fun nativeEditMetadata(
        path: String,
        title: String,
        artist: String,
        album: String,
        year: String,
        artworkPath: String
    ): Boolean

    @JvmStatic
    external fun nativePlay()

    @JvmStatic
    external fun nativePause()

    @JvmStatic
    external fun nativeSeekToSeconds(seconds: Double)

    @JvmStatic
    external fun nativeSetPlaybackSpeed(speed: Double)

    @JvmStatic
    external fun nativeSetPitchPreservation(enabled: Boolean)

    @JvmStatic
    external fun nativeSetLoopPoints(startSeconds: Double, endSeconds: Double): Boolean

    @JvmStatic
    external fun nativeClearLoopPoints()

    @JvmStatic
    external fun nativeGetPositionSeconds(): Double

    @JvmStatic
    external fun nativeGetSpectrumLevels(): FloatArray

    @JvmStatic
    external fun nativeGetDurationSeconds(): Double

    @JvmStatic
    external fun nativeIsTrackFinished(): Boolean

    @JvmStatic
    external fun nativeGetSampleRate(): Int

    @JvmStatic
    external fun nativeGetOutputSampleRate(): Int

    @JvmStatic
    external fun nativeGetOutputDeviceId(): Int

    @JvmStatic
    external fun nativeGetBitDepth(): Int

    @JvmStatic
    external fun nativeGetCodecName(): String

    @JvmStatic
    external fun nativeSetGain(gain: Double)

    @JvmStatic
    external fun nativeSetStereoBalance(balance: Double)

    @JvmStatic
    external fun nativeSetReplayGainMode(mode: Int)

    @JvmStatic
    external fun nativeSetCrossfadeSeconds(seconds: Double)

    @JvmStatic
    external fun nativeSetEqBand(band: Int, gainDb: Double)

    @JvmStatic
    external fun nativeResetEq()
}
