/*
 * JNI surface of libjamesdsp. Derived from RootlessJamesDSP (Tim Schneeberger) and TarnDSP, GPL-3.0.
 * The package and class names are part of the native symbol names.
 */
package me.timschneeberger.rootlessjamesdsp.interop

import java.nio.ByteBuffer

typealias JamesDspHandle = Long

object JamesDspWrapper {
    external fun alloc(callbacks: JamesDspCallbacks): JamesDspHandle
    external fun free(self: JamesDspHandle)

    external fun tryProcessFloatDirect(self: JamesDspHandle, input: ByteBuffer, output: ByteBuffer, frames: Int): Boolean
    external fun getPreLimiterPeaks(self: JamesDspHandle, out: FloatArray)
    external fun getLimiterGainReductionDb(self: JamesDspHandle): Float

    external fun setSamplingRate(self: JamesDspHandle, sampleRate: Float, forceRefresh: Boolean)
    external fun setLimiter(self: JamesDspHandle, threshold: Float, release: Float): Boolean
    external fun setLimiterTruePeak(self: JamesDspHandle, enable: Boolean): Boolean
    external fun setPostGain(self: JamesDspHandle, postGain: Float): Boolean
    external fun setGraphicEq(self: JamesDspHandle, enable: Boolean, graphicEq: String): Boolean
    external fun setConvolver(self: JamesDspHandle, enable: Boolean, impulseResponse: FloatArray, irChannels: Int, irFrames: Int): Boolean
    external fun loadHrtfBlobs(shortFlac: ByteArray, longFlac: ByteArray): Boolean
    external fun setCrossfeed(self: JamesDspHandle, enable: Boolean, mode: Int, customFcut: Int, customFeed: Int): Boolean
    external fun setReverb(self: JamesDspHandle, enable: Boolean, preset: Int): Boolean
    external fun setStereoEnhancement(self: JamesDspHandle, enable: Boolean, level: Float): Boolean
    external fun setVdc(self: JamesDspHandle, enable: Boolean, vdcContents: String): Boolean
    /** [bands] holds seven frequencies followed by seven gains. */
    external fun setCompander(self: JamesDspHandle, enable: Boolean, timeConstant: Float, granularity: Int, tfResolution: Int, bands: DoubleArray): Boolean
    external fun setVacuumTube(self: JamesDspHandle, enable: Boolean, level: Float): Boolean
    external fun setVirtualBass(self: JamesDspHandle, enable: Boolean, strength: Float, cutoffHz: Float): Boolean
    external fun setDynamicLoudness(self: JamesDspHandle, enable: Boolean, referenceSpl: Double, strength: Double): Boolean
    external fun setDynamicLoudnessVolumeAttenuation(self: JamesDspHandle, attenuationDb: Double)
    external fun setEarSafety(self: JamesDspHandle, enable: Boolean, autoGuard: Boolean, spikeGuard: Boolean, maxSplDb: Double, ceilingDba: Double): Boolean
    external fun setEarSafetyVolume(self: JamesDspHandle, volumeDb: Double)
    external fun setEarSafetySpeakerPaused(self: JamesDspHandle, paused: Boolean)
    external fun getEarSafetyEstimatedDba(self: JamesDspHandle): Float
    external fun getEarSafetyReductionDb(self: JamesDspHandle): Float
    /** [slot] 0 is Depth surround, 1 to 3 the user's stack; they run in that order. */
    external fun setLiveprog(self: JamesDspHandle, slot: Int, enable: Boolean, id: String, script: String): Boolean
    external fun takeLiveprogInvalid(self: JamesDspHandle, slot: Int): Boolean

    /** Looked up by name from native code. */
    interface JamesDspCallbacks {
        fun onLiveprogOutput(message: String)
        fun onLiveprogExec(id: String)
        fun onLiveprogResult(resultCode: Int, id: String, errorMessage: String?)
        fun onVdcParseError()
    }

    init {
        System.loadLibrary("jamesdsp-wrapper")
    }
}
