package app.spaceeq.core

import java.util.Locale

/*
 * LiveProg (.eel) script metadata. The parameter syntax and parsing follow RootlessJamesDSP's liveprog package
 * (Tim Schneeberger, GPL-3.0): "name:default<min,max,step>Label" and "name:default<min,max,step{a,b}>Label",
 * with the current value taken from the "name = value;" assignment in the script.
 */

data class EelParam(
    val key: String, val label: String, val default: Float?, val value: Float, val min: Float, val max: Float, val step: Float,
    /** Names of the values 0, 1, 2... for a choice; empty for a number. */
    val options: List<String> = emptyList(),
) {
    val isInt get() = options.isNotEmpty() || step == Math.floor(step.toDouble()).toFloat()
    fun clamp(v: Float): Float {
        val x = v.fin(default ?: value).coerceIn(min, max)
        return if (isInt) Math.round(x).toFloat().coerceIn(min, max) else x
    }
    fun format(v: Float): String = if (isInt) Math.round(v).toString() else String.format(Locale.ROOT, "%.2f", v)
}

data class EelScript(val description: String, val params: List<EelParam>)

object EelParser {
    private const val NUM = """-?\d+\.?\d*"""
    private val RANGE = Regex("""(\w+):($NUM)?<($NUM),($NUM),?($NUM)?>([^\n]+)""")
    private val LIST = Regex("""(\w+):($NUM)?<($NUM),($NUM),?($NUM)?\{([^}]*)\}>([^\n]*)""")
    private val DESC = Regex("""(?m)^desc:([^\n]+)""")

    private fun assignment(key: String) = Regex("""(?<![\w.])${Regex.escape(key)}\s*=\s*($NUM)\s*;""")

    fun parse(text: String): EelScript {
        val params = LinkedHashMap<String, EelParam>()
        for (line in text.lineSequence()) {
            val p = number(line, text) ?: list(line, text) ?: continue
            params.getOrPut(p.key) { p }
        }
        return EelScript(DESC.find(text)?.groupValues?.get(1)?.trim().orEmpty(), params.values.toList())
    }

    private fun current(key: String, text: String): Float? = assignment(key).find(text)?.groupValues?.get(1)?.toFloatOrNull()

    private fun number(line: String, text: String): EelParam? {
        val g = RANGE.find(line)?.groupValues ?: return null
        val min = g[3].toFloatOrNull() ?: return null; val max = g[4].toFloatOrNull() ?: return null
        val cur = current(g[1], text) ?: return null
        if (min >= max) return null
        return EelParam(g[1], g[6].trim(), g[2].toFloatOrNull(), cur.coerceIn(min, max), min, max, g[5].toFloatOrNull() ?: 0.1f)
    }

    private fun list(line: String, text: String): EelParam? {
        val g = LIST.find(line)?.groupValues ?: return null
        val min = g[3].toFloatOrNull() ?: return null; val max = g[4].toFloatOrNull() ?: return null
        val cur = current(g[1], text) ?: return null
        if (min != 0f || max <= min) return null
        return EelParam(g[1], g[7].trim(), g[2].toFloatOrNull(), cur.coerceIn(min, max), min, max, 1f, g[6].split(',').map(String::trim))
    }

    /** The script with each known parameter in [values] written into its assignment. */
    fun apply(text: String, values: Map<String, Float>): String {
        if (values.isEmpty()) return text
        var out = text
        for (p in parse(text).params) {
            val v = values[p.key] ?: continue
            val m = assignment(p.key).find(out) ?: continue
            out = out.replaceRange(m.groups[1]!!.range, p.format(p.clamp(v)))
        }
        return out
    }
}

/** A bundled script as shown to the user, under [group] in the picker. Hidden ones are developer demos. */
data class BuiltinScript(val file: String, val name: String, val blurb: String, val hidden: Boolean = false, val group: String = "") {
    val id get() = "builtin:$file"
}

object EelCatalog {
    private fun show(f: String, n: String, b: String) = BuiltinScript("$f.eel", n, b)
    private fun demo(f: String, n: String) = BuiltinScript("$f.eel", n, "Developer example", true)
    private fun group(name: String, vararg scripts: BuiltinScript) = scripts.map { it.copy(group = name) }

    /** The picker's groups, in the order shown. */
    val GROUPS = listOf("Fix", "Space", "Movement", "Colour", "Utility")

    val all: List<BuiltinScript> = group(
        "Fix",
        show("deesser", "De-esser", "Softens harsh S sounds and cymbals, only while they stick out."),
        show("stftDenoise", "Noise reduction", "Reduces steady hiss."),
        show("timeAdjustment", "Channel delay", "Delays left or right to line them up."),
        show("stereoPhaseInvert", "Polarity", "Inverts the polarity of either channel."),
    ) + group(
        "Space",
        show("depthsurround", "Depth surround", "Adds depth and width with short cross-delays."),
        show("stereowide", "Stereo width", "Widens or narrows the stereo image."),
        show("autoWideness", "Auto width", "Creates width, also for near-mono material."),
        show("stereoFieldManipulator", "Stereo field", "Adjusts centre, sides and balance separately."),
        show("msCentreBoost", "Centre and sides", "Separate level for the centre and the sides."),
        show("stftCentreBoost", "Vocal focus", "Brings the centre of the mix forward."),
        show("hadamVerb", "Diffuse reverb", "A dense modulated delay reverb."),
        show("metallic-reverb", "Metallic echo", "A short resonant delay."),
    ) + group(
        "Movement",
        show("rotate8d", "8D rotation", "Circles the whole mix around your head. Best on headphones."),
        show("tremolo", "Tremolo and auto-pan", "Pulses the volume or sways the sound from side to side."),
        show("delayChorus", "Delay and chorus", "Echoes with optional chorus movement."),
        show("phaseshifter", "Phaser", "A slow sweeping phase effect."),
    ) + group(
        "Colour",
        show("transient", "Punch", "Sharpens or softens hits, and shortens or lengthens their tails."),
        show("tape", "Tape", "Warm saturation, a fuller low end, softer highs and a slight waver."),
        show("vinyl", "Vinyl", "Quiet crackle and rumble, a slight waver and narrower bass."),
        show("air", "Air", "Adds a little sparkle above the top of the mix."),
        show("viper_dynamicbass_preset", "Dynamic bass presets", "Level-dependent bass tuned by headphone type."),
        show("viper_dynamicbass", "Dynamic bass (manual)", "Level-dependent bass with every control."),
        show("lofiDistortionMangler", "Lo-fi", "Crushed, noisy, degraded sound."),
        show("pitchDownshift", "Pitch down", "Lowers the pitch of everything."),
    ) + group(
        "Utility",
        show("bassMono", "Mono bass", "Puts the low bass in the middle and leaves the rest in stereo."),
        show("stftCentreCut", "Centre remove", "Takes out the centre, often the lead vocal."),
        show("lowpass", "Low-pass filter", "Keeps only the lows."),
        show("highpass", "High-pass filter", "Removes the lows."),
        show("gainControl", "Gain", "A plain level control."),
        show("swapChannels", "Swap channels", "Exchanges or mixes left and right."),
        show("downmixer", "Mono", "Mixes both channels to mono."),
    ) + listOf(
        demo("3bandSplitting", "3-band splitting"), demo("8bandSplitting", "8-band splitting"),
        demo("audioGlitchGenerator", "Glitch generator"), demo("autopeakfilter", "Peak-following filter"),
        demo("butterworth3Band", "Butterworth 3 bands"), demo("butterworth8Band", "Butterworth 8 bands"), demo("dc_remove", "DC filter"),
        demo("decimate", "Decimate"), demo("fftConvolution2x4x2", "FFT convolution"), demo("fftConvolutionHRTF", "HRTF convolution"),
        demo("firFilter", "FIR filtering"), demo("firlsProc", "FIR design"), demo("fractionalDelayline", "Fractional delay"),
        demo("polyphaseFilterbank", "Polyphase filterbank"), demo("polyphaseFilterbankEqualization", "Polyphase equaliser"), demo("stftFilter", "STFT filter"),
    )
}
