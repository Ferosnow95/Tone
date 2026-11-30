package app.spaceeq.core

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Virtualizer
import java.util.UUID

/** Reflection access to the hidden AudioEffect constructor and raw setParameter. */
object EffectIo {
    val TYPE_ENV_REVERB: UUID = UUID.fromString("c2e5d5f0-94bd-4763-9cac-4e234d06839e")
    /** The insert (not auxiliary) EnvironmentalReverb implementation. */
    val UUID_ENV_REVERB_INSERT: UUID = UUID.fromString("c7a511a0-a3bb-11df-860e-0002a5d5c51b")
    val TYPE_LOUDNESS: UUID = UUID.fromString("fe3199be-aed0-413f-87bb-11260eb63cf1")

    private val ctor by lazy {
        AudioEffect::class.java.getDeclaredConstructor(UUID::class.java, UUID::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .also { it.isAccessible = true }
    }
    private val setParamMethod by lazy {
        runCatching { AudioEffect::class.java.getDeclaredMethod("setParameter", ByteArray::class.java, ByteArray::class.java).also { it.isAccessible = true } }.getOrNull()
    }

    private fun unwrap(e: Throwable): Throwable = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e

    fun createGeneric(type: UUID, impl: UUID, priority: Int, session: Int): AudioEffect =
        try { ctor.newInstance(type, impl, priority, session) } catch (e: Throwable) { throw unwrap(e) }

    fun createReverb(session: Int): AudioEffect = createGeneric(TYPE_ENV_REVERB, UUID_ENV_REVERB_INSERT, Int.MAX_VALUE, session)

    /** Finds the insert implementation of an effect type from the effect factory. */
    fun createLoudness(session: Int): AudioEffect {
        val d = runCatching { AudioEffect.queryEffects()?.firstOrNull { it.type == TYPE_LOUDNESS } }.getOrNull()
            ?: error("LoudnessEnhancer not available")
        return createGeneric(TYPE_LOUDNESS, d.uuid, Int.MAX_VALUE, session)
    }

    fun createVirtualizer(session: Int) = Virtualizer(Int.MAX_VALUE, session)

    fun createDynamics(session: Int): DynamicsProcessing {
        val cfg = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, Grid.N, true, MbcMath.CUTOFFS.size, true, Grid.N, true).build()
        return DynamicsProcessing(Int.MAX_VALUE, session, cfg)
    }

    private val getParamMethod by lazy {
        runCatching { AudioEffect::class.java.getDeclaredMethod("getParameter", ByteArray::class.java, ByteArray::class.java).also { it.isAccessible = true } }.getOrNull()
    }

    /** Raw getParameter; returns the byte count, or a negative status. */
    fun getParam(fx: AudioEffect, p: ByteArray, v: ByteArray): Int = try {
        (getParamMethod?.invoke(fx, p, v) as? Int) ?: -998
    } catch (t: Throwable) { -999 }

    fun i32(v: Int): ByteArray = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.nativeOrder()).putInt(v).array()
    fun i16(v: Int): ByteArray = java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.nativeOrder()).putShort(v.toShort()).array()

    fun readInt(fx: AudioEffect, id: Int, size: Int): Int? = try {
        val v = ByteArray(size)
        if (getParam(fx, i32(id), v) < 0) null else java.nio.ByteBuffer.wrap(v).order(java.nio.ByteOrder.nativeOrder()).let { if (size == 2) it.short.toInt() else it.int }
    } catch (t: Throwable) { null }

    fun setParam(fx: AudioEffect, p: ByteArray, v: ByteArray): Int = try {
        (setParamMethod?.invoke(fx, p, v) as? Int) ?: -998
    } catch (t: Throwable) { -999 }
}
