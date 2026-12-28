package app.spaceeq

import android.view.KeyEvent
import app.spaceeq.capture.Convolvers
import app.spaceeq.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Menus032Test {
    private val depth = LiveProgConfig.DEPTH

    @Test fun depthAndScriptsShareOneSlotWithoutLosingTheChoice() {
        val mine = LiveProgConfig().pick("builtin:stereowide.eel")
        assertTrue(mine.scriptsOn); assertFalse(mine.depthOn)
        val d = mine.depth(true)
        assertTrue(d.depthOn); assertFalse(d.scriptsOn); assertEquals("builtin:stereowide.eel", d.picked)
        val back = d.scripts(true)
        assertTrue(back.scriptsOn); assertFalse(back.depthOn); assertEquals("builtin:stereowide.eel", back.script)
        // switching the idle card off leaves the running one alone
        assertTrue(back.depth(false).scriptsOn)
        assertTrue(d.scripts(false).depthOn)
        assertEquals(d, FxJson.fromJson(FxJson.toJson(EffectsConfig(liveProg = d))).liveProg)
    }

    @Test fun stylesKeepTheNewEffects() {
        val fx = EffectsConfig(tube = TubeConfig(true, 4f), reverb = ReverbEngineConfig(19, true), liveProg = LiveProgConfig().depth(true),
            parametric = ParametricConfig(true, listOf(PeqBand())))
        for (st in EFFECT_STYLES) assertEquals(st.id, fx, st.apply(Profile(fx = fx)).fx)
    }

    @Test fun parametricTakesThePlaceOfTheSliders() {
        val p = Profile().let { it.copy(tone = it.tone.copy(gains = List(10) { 6f }, bass = 0, loudness = 0)) }
        fun sum(q: Profile) = EqLayers.compute(q, null).sum
        assertTrue(sum(p).any { it > 3f })
        assertTrue(sum(p.copy(fx = EffectsConfig(parametric = ParametricConfig(true)))).all { it == 0f })
        // the EQ switch holds off both modes
        val off = p.copy(switches = p.switches.copy(eq = false), fx = EffectsConfig(parametric = ParametricConfig(true, listOf(PeqBand(gainDb = 6f)))))
        assertTrue(sum(off).all { it == 0f })
    }

    private fun names(p: Profile, captured: Boolean) = PipelineStages.build(p, true, captured, true, null, true, false).map { it.name }

    @Test fun pipelineFollowsProcessingOrder() {
        val c = names(Profile(), true)
        val order = listOf("Balance", "AutoEQ", "Param EQ", "Hearing", "Tube", "Compander", "V. bass", "DDC", "EQ", "Convolver", "Script", "Crossfeed", "Widen", "Studio",
            "Vol. loud", "Ear safety", "Limit", "Dynamics", "Reverb", "Virtual")
        assertEquals(order, c.filter { it in order })
        val s = names(Profile(), false)
        for (n in listOf("Tube", "Compander", "Script", "Ear safety", "Convolver")) assertFalse(n, n in s)
        assertTrue("Depth" in names(Profile(fx = EffectsConfig(liveProg = LiveProgConfig().depth(true))), true))
    }

    @Test fun parametricGamepad() {
        fun k(code: Int) = GamepadKeys.parametric(true, code)
        assertEquals(GraphKey.FREQ_DOWN, k(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(GraphKey.GAIN_UP, k(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(GraphKey.WIDER, k(KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals(GraphKey.NEXT_POINT, k(KeyEvent.KEYCODE_BUTTON_Y))
        assertEquals(GraphKey.LEAVE, k(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(GraphKey.PASS, GamepadKeys.parametric(false, KeyEvent.KEYCODE_DPAD_LEFT))
    }

    @Test fun dockChoiceIsKept() {
        assertTrue(UiSettings.fromJson("{}").dockOpen)
        assertFalse(UiSettings.fromJson(UiSettings(dockOpen = false).toJson()).dockOpen)
    }

    @Test fun bundledResponsesHaveNames() {
        assertEquals("Surround, wide", Convolvers.label("builtin:CorredHRTF_Surround2.wav"))
        assertEquals("Church", Convolvers.label("builtin:Church.flac"))
        assertEquals("my room", Convolvers.label("user:my room.wav"))
    }
}
