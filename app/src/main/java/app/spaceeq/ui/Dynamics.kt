package app.spaceeq.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine
import app.spaceeq.core.Toggle
import app.spaceeq.core.ToneConfig
import kotlin.math.roundToInt

private const val HELD = "Held off by the Tone switch"

@Composable
fun DynamicsScreen(chip: String?, scroll: ScrollState = rememberScrollState(), header: Boolean = true) {
    val a = LocalAccent.current
    val profile by Engine.profile.collectAsState()
    val t = profile.tone
    val sw = profile.switches
    val pre = profile.capture
    fun setTone(f: (ToneConfig) -> ToneConfig) = Engine.updateProfile { p -> p.copy(tone = f(p.tone)) }
    fun line(text: String) = if (sw.tone) text else HELD

    val blocked = captureBlocked()
    val capture = blocked == null
    Column(Modifier.verticalScroll(scroll).padding(bottom = navClearance())) {
        if (header) {
            ScreenHeader("Dynamics", "Level, punch and protection", chip)
            FailureLine(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
        } else Spacer(Modifier.height(topGap()))
        Panes(left = {
            EffectCard("preamp", "Preamp", (if (pre.trim < 0f) "Lowered to ${Fmt.db1(pre.trim)}" else "Off") + if (capture) "" else " · only for apps on capture",
                pre.trimOn, { on -> Engine.updateProfile { it.copy(capture = it.capture.copy(trimOn = on)) } }, dimmed = !pre.trimOn || !capture, idle = pre.trimDb == 0f) {
                LabeledSlider("Level", pre.trimDb, Fmt.db1(pre.trimDb), { v -> Engine.updateProfile { it.copy(capture = it.capture.withTrim((v * 2).roundToInt() / 2f)) } }, range = -30f..0f)
                Text("Turns the sound down before the effects, so that boosts do not clip. \u201cLower preamp\u201d under the graph sets this for you.", color = a.muted, fontSize = 13.sp)
            }
            EffectCard("comp", "Compressor", line(listOfNotNull(if (t.dynamics == 0) null else "${t.dynamics}% compression", if (t.night) "night mode" else null).joinToString(", ").ifEmpty { "Off" }.replaceFirstChar { it.uppercase() }),
                sw.comp, { Engine.setToggle(Toggle.COMP, it) }, dimmed = !sw.compOn, idle = t.dynamics == 0 && !t.night) {
                LabeledSlider("Compression", t.dynamics / 100f, if (t.dynamics == 0) "Off" else "${t.dynamics}%", { v -> setTone { it.copy(dynamics = (v * 100).roundToInt()) } })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Night mode", color = a.text, fontSize = 16.sp)
                        Text("Strong compression with makeup gain and a tighter limiter: quiet parts come up, peaks stay down", color = a.muted, fontSize = 13.sp)
                    }
                    FxSwitch(t.night, { on -> setTone { it.copy(night = on) } }, "Night mode")
                }
                if (profile.fx.compander.on && profile.fx.compander.gains.any { it != 0f }) Hint("The multiband compander is also on; together they can sound flat.")
            }
            if (capture) CompanderCard(true)
            EffectCard("limiter", "Limiter", line(if (t.limiter) "On" else "Off"),
                t.limiter, { Engine.setToggle(Toggle.LIMITER, it) }, dimmed = !sw.tone || !t.limiter) {
                Text("The limiter stops boosted curves from clipping.", color = a.muted, fontSize = 13.sp)
            }
            if (capture) TubeCard(true)
        }, right = {
            EffectCard("dynbass", "Dynamic bass", line(if (t.dynBass == 0) "Off" else "Up to ${Fmt.db1(t.dynBass / 10f)} when quiet"),
                sw.dynBass, { Engine.setToggle(Toggle.DYNBASS, it) }, dimmed = !sw.dynBassOn, idle = t.dynBass == 0) {
                LabeledSlider("Amount", t.dynBass / 100f, if (t.dynBass == 0) "Off" else "up to ${Fmt.db1(t.dynBass / 10f)}", { v -> setTone { it.copy(dynBass = (v * 100).roundToInt()) } })
                Text("Lifts bass at low levels and backs off as it gets loud", color = a.muted, fontSize = 12.sp)
                if (profile.fx.virtualBass.on && profile.fx.virtualBass.strength > 0) Hint("Virtual bass is also on; the two add up.")
            }
            EffectCard("warmth", "Analog warmth", line(if (t.warmth == 0) "Off" else "${t.warmth}%"),
                sw.warmth, { Engine.setToggle(Toggle.WARMTH, it) }, dimmed = !sw.warmthOn, idle = t.warmth == 0) {
                LabeledSlider("Warmth", t.warmth / 100f, if (t.warmth == 0) "Off" else "${t.warmth}%", { v -> setTone { it.copy(warmth = (v * 100).roundToInt()) } })
                Text("Low-mid lift, a touch less top end and a soft compressor", color = a.muted, fontSize = 12.sp)
            }
            if (capture) { EarSafetyCard(true); ScriptsCard(true) }
            else {
                NeedsCapture(blocked!!)
                CompanderCard(false); TubeCard(false); EarSafetyCard(false); ScriptsCard(false)
            }
        })
    }
}
