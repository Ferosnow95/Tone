package app.spaceeq

import app.spaceeq.capture.CaptureDiag
import app.spaceeq.core.EffectIo
import app.spaceeq.core.Nav
import app.spaceeq.core.ReverbFallback
import app.spaceeq.core.UiSettings
import app.spaceeq.ui.SelectItem
import app.spaceeq.ui.SelectRules
import app.spaceeq.ui.cardExpanded
import app.spaceeq.ui.convolverGroup
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Ui032Test {
    @Test fun homeMapsToToneWhileWideAndComesBack() {
        assertEquals(listOf(Nav.HOME, Nav.TONE, Nav.SPACE, Nav.DYNAMICS), Nav.order(false))
        assertEquals(listOf(Nav.TONE, Nav.SPACE, Nav.DYNAMICS), Nav.order(true))
        assertEquals(Nav.TONE, Nav.shown(Nav.HOME, true))
        assertEquals(Nav.HOME, Nav.shown(Nav.HOME, false))
        assertEquals(Nav.DYNAMICS, Nav.shown(Nav.DYNAMICS, true))
        assertEquals(Nav.HOME, Nav.shown(Nav.PIPELINE, false))
    }

    @Test fun cardsKeepTheChoiceOnlyWhileOn() {
        assertTrue(cardExpanded(on = true, saved = null, peeked = false))
        assertFalse(cardExpanded(on = true, saved = false, peeked = true))
        assertFalse(cardExpanded(on = false, saved = true, peeked = false))
        assertTrue(cardExpanded(on = false, saved = null, peeked = true))
    }

    @Test fun cardStateSurvivesSavingAndOldSettingsStillLoad() {
        val ui = UiSettings(theme = "ember", cards = mapOf("eq" to false, "reverb" to true))
        assertEquals(ui, UiSettings.fromJson(ui.toJson()))
        val old = """{"theme":"ocean","hero":2,"spec":1}"""
        assertEquals(UiSettings(theme = "ocean", hero = 2, spectrumStyle = 1), UiSettings.fromJson(old))
    }

    @Test fun longOrGroupedListsOpenASheet() {
        fun items(n: Int) = List(n) { SelectItem("$it", "Item $it") }
        assertFalse(SelectRules.usesSheet(items(8), false))
        assertTrue(SelectRules.usesSheet(items(9), false))
        assertTrue(SelectRules.usesSheet(items(3), true))
        assertTrue(SelectRules.usesSheet(listOf(SelectItem("a", "A", group = "G")), false))
    }

    @Test fun searchMatchesLabelsAndGroups() {
        val items = listOf(SelectItem("1", "Church", "Rooms"), SelectItem("2", "SwapChannels", "Utility"))
        assertEquals(listOf("1"), SelectRules.filter(items, "room").map { it.key })
        assertEquals(listOf("2"), SelectRules.filter(items, " swap ").map { it.key })
        assertEquals(2, SelectRules.filter(items, "").size)
    }

    @Test fun convolverFilesAreGrouped() {
        assertEquals("Rooms", convolverGroup("builtin:Church.flac"))
        assertEquals("Surround", convolverGroup("builtin:CorredHRTF_Crossfeed.wav"))
        assertEquals("Utility", convolverGroup("builtin:SwapChannels.wav"))
        assertEquals("My files", convolverGroup("user:Church.wav"))
    }

    @Test fun theWayThatWorkedIsTriedFirst() {
        assertEquals(listOf(0, 1, 2), CaptureDiag.attemptOrder(-1, 3))
        assertEquals(listOf(2, 0, 1), CaptureDiag.attemptOrder(2, 3))
        assertEquals(listOf(0, 1, 2), CaptureDiag.attemptOrder(7, 3))
    }

    @Test fun onlyTheLastAudioLogLinesAreKept() {
        val noise = "12-28 10:00:00.000  100  100 I ActivityManager: AudioRecord mentioned in passing"
        val audio = listOf("AudioRecord", "AudioFlinger", "APM_AudioPolicyManager", "APM::Devices", "AudioPolicyIntefaceImpl", "ServiceUtilities")
            .map { "12-28 10:00:00.000  100  100 E $it: refused" }
        assertEquals(audio, CaptureDiag.pickLines(listOf(noise) + audio))
        val many = List(30) { "12-28 10:00:00.000  100  100 W AudioFlinger: $it" }
        assertEquals(many.takeLast(12), CaptureDiag.pickLines(many))
    }

    @Test fun otherInsertReverbsAreTriedBeforeThePresetOne() {
        fun d(name: String, type: UUID, uuid: UUID, mode: String) = ReverbFallback.Desc(name, type, uuid, mode)
        val other = UUID.randomUUID(); val preset = UUID.randomUUID()
        val found = ReverbFallback.candidates(listOf(
            d("preset insert", ReverbFallback.TYPE_PRESET_REVERB, preset, "Insert"),
            d("preset aux", ReverbFallback.TYPE_PRESET_REVERB, UUID.randomUUID(), "Auxiliary"),
            d("default insert", EffectIo.TYPE_ENV_REVERB, EffectIo.UUID_ENV_REVERB_INSERT, "Insert"),
            d("vendor insert", EffectIo.TYPE_ENV_REVERB, other, "Insert"),
        ))
        assertEquals(listOf(other, preset), found.map { it.uuid })
        assertEquals(listOf(false, true), found.map { it.preset })
    }

    @Test fun nearestPresetFollowsTheDecay() {
        assertEquals(listOf(1, 2, 3, 4, 5), listOf(400, 900, 1500, 2200, 5000).map { ReverbFallback.insertPreset(it, false) })
        assertEquals(6, ReverbFallback.insertPreset(400, true))
        assertEquals(listOf(7, 3, 15), listOf(ReverbFallback.nativePreset(400, false), ReverbFallback.nativePreset(2200, false), ReverbFallback.nativePreset(900, true)))
    }
}
