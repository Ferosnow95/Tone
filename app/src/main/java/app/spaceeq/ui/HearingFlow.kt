package app.spaceeq.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.spaceeq.capture.HearingTonePlayer
import app.spaceeq.core.DeviceClass
import app.spaceeq.core.Engine
import app.spaceeq.core.FxRepo
import app.spaceeq.core.Hearing
import app.spaceeq.core.HearingResult
import app.spaceeq.core.HearingStaircase
import kotlinx.coroutines.delay

/** How long a tone plays before silence counts as "not heard": three pulses. */
private const val ANSWER_MS = 2200L

private enum class Step { INTRO, TEST, RESULT }

/** Holds other players and Tone's own effects off while the test runs. */
@Composable
private fun QuietOthers() {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .build()
        audio.requestAudioFocus(request)
        Engine.setCompare(true)
        onDispose { Engine.setCompare(false); audio.abandonAudioFocusRequest(request) }
    }
}

/**
 * The guided test: advice, then ten tones ear by ear with one big button, then the result, saved for this output.
 * [preview] starts at a given step for screen renders.
 */
@Composable
fun HearingFlow(onClose: () -> Unit, preview: Int = 0) {
    val a = LocalAccent.current
    val route by Engine.route.collectAsState()
    val owner = LocalLifecycleOwner.current
    // the output the test started on; a change ends it
    val key = remember { route.key }
    val name = remember { route.name }
    var step by remember { mutableStateOf(Step.entries[preview]) }
    var test by remember { mutableStateOf(HearingStaircase()) }
    var turn by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<HearingResult?>(null) }
    var trouble by remember { mutableStateOf<String?>(null) }
    val player = remember { HearingTonePlayer() }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    BackHandler(onBack = onClose)

    fun stop(why: String) { player.stop(); trouble = why; step = Step.INTRO }
    if (step == Step.TEST && route.key != key) stop("The output changed, so the test was stopped.")

    fun answer(heard: Boolean, skip: Boolean = false) {
        if (skip) test.skip() else test.answer(heard)
        turn++
        if (test.done) { player.stop(); result = test.result().copy(deviceName = name); step = Step.RESULT }
    }

    if (step == Step.TEST) {
        QuietOthers()
        LaunchedEffect(turn) {
            owner.lifecycle.currentStateFlow.collect { state ->
                if (!state.isAtLeast(Lifecycle.State.RESUMED)) stop("The test stopped when you left the app.")
            }
        }
        LaunchedEffect(turn) {
            if (!player.show(test)) { stop("The test tone could not be played."); return@LaunchedEffect }
            delay(ANSWER_MS)
            answer(false)
        }
    }

    val focus = remember { FocusRequester() }
    val pad = padInUse()
    LaunchedEffect(pad, step) { if (pad) runCatching { focus.requestFocus() } }
    val back = remember { FocusRequester() }

    BoxWithConstraints(Modifier.fillMaxSize().background(a.bg).statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing).clickable(enabled = false) {}) {
        val low = maxHeight < 500.dp
        Column(Modifier.fillMaxSize()) {
            ScreenBar("Hearing match", back, onClose)
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (low) 8.dp else 16.dp),
            ) {
                @Composable fun say(text: String) = Text(text, color = a.text, fontSize = 16.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 480.dp))
                @Composable fun big(text: String, onClick: () -> Unit) {
                    Box(
                        Modifier.focusRequester(focus).widthIn(min = 200.dp).heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(a.primary)
                            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(text, color = a.onPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                }
                when (step) {
                    Step.INTRO -> {
                        trouble?.let { Text(it, color = Accents.WARNING.primary, fontSize = 14.sp, textAlign = TextAlign.Center) }
                        say("Find a quiet room and put on $name.")
                        say("Set the volume where you normally listen and leave it there.")
                        say("You will hear faint pulsing tones, first on the left and then on the right. Press the button every time you hear one, however faint. If you hear nothing, just wait.")
                        Text(Hearing.DISCLAIMER, color = a.muted, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 480.dp))
                        if (route.cls == DeviceClass.HEADPHONES) big("Start") { test = HearingStaircase(); turn = 0; trouble = null; step = Step.TEST }
                        else say("Connect headphones to run the test.")
                    }
                    Step.TEST -> {
                        turn // read so the labels follow the test
                        val n = test.index.coerceAtMost(test.total - 1)
                        Text("${if (test.rightEar) "Right" else "Left"} ear · ${hz(test.freq)}", color = a.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        Text("Tone ${n + 1} of ${test.total}", color = a.muted, fontSize = 14.sp)
                        LinearProgressIndicator({ test.index / test.total.toFloat() }, Modifier.widthIn(max = 420.dp).fillMaxWidth().height(8.dp), color = a.primary, trackColor = a.surfaceHigh)
                        Box(
                            Modifier.focusRequester(focus).size(if (low) 132.dp else 220.dp).clip(CircleShape).background(a.primary).clickable(role = Role.Button) { answer(true) },
                            contentAlignment = Alignment.Center,
                        ) { Text("I hear it", color = a.onPrimary, fontSize = if (low) 20.sp else 26.sp, fontWeight = FontWeight.Bold) }
                        ChipFlowCentered {
                            PresetChip("Skip this tone", false) { answer(false, skip = true) }
                            PresetChip("Stop", false, onClose)
                        }
                    }
                    Step.RESULT -> {
                        val r = result
                        if (r != null) {
                            say("What Tone would add for each ear on $name. Higher means that pitch needed more level.")
                            HearingGraph(r, Modifier.widthIn(max = 480.dp))
                            big("Save and switch on") {
                                FxRepo.saveHearing(key, r)
                                setEffects { it.copy(hearing = it.hearing.copy(on = true)) }
                                onClose()
                            }
                        }
                        ChipFlowCentered {
                            PresetChip("Retake", false) { test = HearingStaircase(); turn = 0; step = Step.TEST }
                            PresetChip("Discard", false, onClose)
                        }
                        Text(Hearing.DISCLAIMER, color = a.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 480.dp))
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ChipFlowCentered(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
