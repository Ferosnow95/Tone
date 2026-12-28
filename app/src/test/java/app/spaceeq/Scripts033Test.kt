package app.spaceeq

import app.spaceeq.capture.CapturePlan
import app.spaceeq.capture.FxEnv
import app.spaceeq.core.EelCatalog
import app.spaceeq.core.EelParser
import app.spaceeq.core.EffectPlan
import app.spaceeq.core.EffectsConfig
import app.spaceeq.core.FxJson
import app.spaceeq.core.FxState
import app.spaceeq.core.FxStatus
import app.spaceeq.core.LiveProgConfig
import app.spaceeq.core.PipelineStages
import app.spaceeq.core.Profile
import app.spaceeq.core.ProfileJson
import app.spaceeq.core.ScriptRef
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Scripts033Test {
    private val depth = LiveProgConfig.DEPTH
    private val a = "builtin:tape.eel"
    private val b = "builtin:air.eel"
    private val c = "builtin:vinyl.eel"
    private val d = "builtin:tremolo.eel"
    private val assets = File("src/main/assets/Liveprog")

    @After fun clear() { FxStatus.unblock(); FxStatus.clear() }

    /** A profile's "liveprog" object as 0.3.2 wrote it. */
    private fun old(on: Boolean, script: String, picked: String?) = FxJson.fromJson(JSONObject().put("liveprog", JSONObject().put("on", on).put("script", script)
        .also { if (picked != null) it.put("picked", picked) }.put("values", JSONObject().put(a, JSONObject().put("drive", 80.0))))).liveProg

    @Test fun depthOnKeepsTheChosenScriptOff() {
        val l = old(true, depth, a)
        assertTrue(l.depthOn); assertEquals(listOf(ScriptRef(a, false)), l.stack); assertFalse(l.scriptsOn)
        assertEquals(mapOf(0 to depth), l.slots())
        assertEquals(mapOf("drive" to 80f), l.values[a])
    }

    @Test fun aRunningScriptStaysRunning() {
        for (picked in listOf(a, null)) {
            val l = old(true, a, picked)
            assertFalse(l.depthOn); assertEquals(listOf(ScriptRef(a, true)), l.stack); assertTrue(l.scriptsOn)
            assertEquals(mapOf(1 to a), l.slots())
        }
    }

    @Test fun aChosenScriptThatWasOffStaysOff() {
        for (l in listOf(old(false, a, a), old(false, a, null), old(false, depth, a))) {
            assertFalse(l.depthOn); assertEquals(listOf(ScriptRef(a, false)), l.stack); assertTrue(l.slots().isEmpty())
            // and the card's switch brings it back
            assertEquals(mapOf(1 to a), l.scripts(true).slots())
        }
    }

    @Test fun nothingChosenMigratesToAnEmptyStack() {
        assertEquals(LiveProgConfig(), FxJson.fromJson(JSONObject("""{"liveprog":{"on":false,"script":"","picked":""}}""")).liveProg)
        assertEquals(LiveProgConfig(depthOn = true), FxJson.fromJson(JSONObject("""{"liveprog":{"on":true,"script":"$depth"}}""")).liveProg)
        assertEquals(LiveProgConfig(), FxJson.fromJson(null).liveProg)
    }

    @Test fun theStackHoldsThreeAndNoScriptTwice() {
        val l = LiveProgConfig().add(a).add(b).add(a).add(depth).add("").add(c)
        assertEquals(listOf(a, b, c), l.stack.map { it.id }); assertTrue(l.full)
        assertEquals(l, l.add(d))
        assertEquals(listOf(a, c, d), l.remove(b).add(d).stack.map { it.id })
    }

    @Test fun reorderingAndSwitchingKeepTheValues() {
        val l = LiveProgConfig(values = mapOf(a to mapOf("drive" to 80f), b to mapOf("amount" to 10f))).add(a).add(b).add(c)
        val moved = l.move(c, -1)
        assertEquals(listOf(a, c, b), moved.stack.map { it.id })
        assertEquals(l.values, moved.values)
        assertEquals(mapOf(1 to a, 2 to c, 3 to b), moved.slots())
        assertEquals(l, l.move(a, -1)); assertEquals(l, l.move(c, 1)); assertEquals(l, l.move(d, 1))
        // an entry that is off keeps its place, so the others are not sent again
        assertEquals(mapOf(2 to b, 3 to c), l.enable(a, false).slots())
        // a removed script comes back with its settings
        assertEquals(l.values, l.remove(a).add(a).values)
        // the card's switch leaves each entry's own
        val off = l.enable(b, false).scripts(false)
        assertTrue(off.slots().isEmpty())
        assertEquals(mapOf(1 to a, 3 to c), off.scripts(true).slots())
        assertEquals(mapOf(0 to depth), off.depth(true).slots())
    }

    @Test fun theStackRoundTrips() {
        val l = LiveProgConfig(values = mapOf(a to mapOf("drive" to 80f))).add(a).add(b).enable(a, false).depth(true).scripts(false)
        val p = Profile(fx = EffectsConfig(liveProg = l))
        assertEquals(p, ProfileJson.fromJson(JSONObject(ProfileJson.toJson(p).toString())))
    }

    private fun texts(vararg ids: String) = ids.associateWith { File(assets, it.removePrefix("builtin:")).readText() }
    private fun plan(l: LiveProgConfig, scripts: Map<String, String>): app.spaceeq.capture.FxPlan {
        val p = Profile(fx = EffectsConfig(liveProg = l))
        return CapturePlan.build(p, EffectPlan.build(p), FxEnv(scripts = scripts)).fx
    }

    @Test fun anErrorBelongsToItsScriptAlone() {
        val l = LiveProgConfig(values = mapOf(a to mapOf("drive" to 80f))).add(a).add(b).add(c).depth(true)
        val good = plan(l, texts(depth, a, b, c))
        assertEquals(listOf(0, 1, 2, 3), good.scripts.keys.toList())
        assertTrue("drive = 80;" in good.scripts.getValue(1).text)

        FxStatus.blockScript(b, good.scripts.getValue(2).text.hashCode(), "syntax error")
        val bad = plan(l, texts(depth, a, b, c))
        assertEquals(listOf(0, 1, 3), bad.scripts.keys.toList())
        assertEquals(mapOf(b to FxState.Failed("syntax error")), bad.scriptNotes)
        for (slot in bad.scripts.keys) assertEquals(good.scripts[slot], bad.scripts[slot])

        val unreadable = plan(l, texts(depth, a, b))
        assertEquals(setOf(b, c), unreadable.scriptNotes.keys)
    }

    @Test fun thePipelineNamesTheScriptsInUse() {
        fun names(l: LiveProgConfig) = PipelineStages.build(Profile(fx = EffectsConfig(liveProg = l)), true, true, false, null, false, false)
            .filter { it.name in setOf("Depth", "Script", "Tape", "Air", "mine") }.map { it.name to it.on }
        assertEquals(listOf("Script" to false), names(LiveProgConfig()))
        assertEquals(listOf("Depth" to true, "Tape" to true, "mine" to true), names(LiveProgConfig().add(a).add(b).add("user:mine.eel").enable(b, false).depth(true)))
        assertEquals(listOf("Script" to false), names(LiveProgConfig().add(a).scripts(false)))
    }

    @Test fun theNewScriptsOfferTheirParameters() {
        val wanted = mapOf(
            "deesser" to listOf("amount", "frequency", "sensitivity"), "bassMono" to listOf("cutoff"), "transient" to listOf("attack", "sustain"),
            "tape" to listOf("drive", "wobble", "tone"), "vinyl" to listOf("crackle", "wobble", "wear"), "rotate8d" to listOf("speed", "depth", "direction"),
            "tremolo" to listOf("rate", "depth", "mode", "shape"), "air" to listOf("amount", "frequency"),
        )
        for ((file, keys) in wanted) {
            val text = File(assets, "$file.eel").readText()
            val params = EelParser.parse(text).params
            assertEquals(file, keys, params.map { it.key })
            for (p in params) assertEquals("$file ${p.key}", p.default!!, p.value, 0f)
            assertTrue(file, "author: Ali" in text && "GPL-3.0" in text)
        }
        for (s in EelCatalog.all) assertEquals(s.file, !s.hidden, s.group in EelCatalog.GROUPS)
    }
}
