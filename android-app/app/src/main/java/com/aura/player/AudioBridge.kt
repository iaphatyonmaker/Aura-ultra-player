package com.aura.ultraplayer

object AudioBridge {
    init {
        System.loadLibrary("aura_audio_core")
    }

    external fun nativeInit(): Boolean
    external fun nativeGetPrecisionBits(): Int
    external fun nativeTestDspGain(sample: Double, gain: Double): Double
    external fun nativeLoadFile(path: String): Boolean
    external fun nativePlay()
    external fun nativePause()
    external fun nativeSetGain(gain: Double)
    external fun nativeSetEqBand(band: Int, gainDb: Double)
    external fun nativeResetEq()
    external fun nativeGetSampleRate(): Int
    external fun nativeGetPositionSeconds(): Double
    external fun nativeGetDurationSeconds(): Double
    external fun nativeSeekToSeconds(seconds: Double)
}
