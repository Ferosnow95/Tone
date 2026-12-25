/* Derived from RootlessJamesDSP (Tim Schneeberger) and TarnDSP, GPL-3.0. */
package me.timschneeberger.rootlessjamesdsp.interop

object JdspImpResToolbox {
    external fun ReadImpulseResponseToFloat(
        path: String?,
        targetSampleRate: Int,
        audioInfo: IntArray?,
        convMode: Int,
        advParam: IntArray?,
    ): FloatArray?

    init {
        System.loadLibrary("jdspimprestoolbox")
    }
}
