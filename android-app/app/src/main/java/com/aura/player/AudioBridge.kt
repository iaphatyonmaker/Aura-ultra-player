package com.aura.ultraplayer

object AudioBridge {
    init {
        System.loadLibrary("aura_audio_core")
    }

    external fun nativeInit(): Boolean
    external fun nativeGetPrecisionBits(): Int
    external fun nativeTestDspGain(sample: Double, gain: Double): Double
    external fun nativeLoadFile(path: String): Boolean
}
