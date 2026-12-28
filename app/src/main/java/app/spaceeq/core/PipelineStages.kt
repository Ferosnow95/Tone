package app.spaceeq.core

/** The tiles of the Pipeline chain, in the order the audio passes through them. */
object PipelineStages {
    data class Stage(val name: String, val on: Boolean)

    /** Depth surround when it runs, then each script in use under its name, else one idle tile. */
    private fun scripts(c: LiveProgConfig, on: Boolean): List<Stage> {
        val running = if (on) c.slots().values.map { if (it == LiveProgConfig.DEPTH) "Depth" else TILE_NAMES[it] ?: scriptName(it) } else emptyList()
        return if (running.isEmpty()) listOf(Stage("Script", false)) else running.map { Stage(it, true) }
    }

    /** Names too long for a tile. */
    private val TILE_NAMES = mapOf("builtin:tremolo.eel" to "Tremolo", "builtin:viper_dynamicbass_preset.eel" to "Bass presets", "builtin:viper_dynamicbass.eel" to "Bass manual")

    fun scriptName(id: String): String = EelCatalog.all.firstOrNull { it.id == id }?.name ?: id.substringAfter(':').removeSuffix(".eel")

    /**
     * [captured]: the current app runs on the capture engine, which alone has the extra effects.
     * [on]: Tone is enabled.
     */
    fun build(p: Profile, on: Boolean, captured: Boolean, autoEq: Boolean, ddc: DdcData?, hearingSaved: Boolean, speaker: Boolean): List<Stage> {
        val sw = p.switches; val t = p.tone; val s = p.space; val x = p.fx; val c = p.capture
        val tone = on && sw.tone
        fun has(t: Toggle) = on && p.isEffective(t)
        val auto = autoEq && has(Toggle.AUTOEQ)
        val ddcOn = ddc != null && has(Toggle.DDC)
        val para = on && sw.eqOn && x.parametric.on && x.parametric.bands.isNotEmpty()
        val target = tone && (t.target != TargetCurve.OFF || t.bassTilt != 0f || t.trebleTilt != 0f)
        val eq = has(Toggle.EQ) && !x.parametric.on
        val bass = has(Toggle.BASS) && t.bass > 0
        val balance = tone && t.balance != 0
        val comp = has(Toggle.COMP) && (t.dynamics > 0 || t.night)
        val night = has(Toggle.COMP) && t.night
        val dynBass = has(Toggle.DYNBASS) && t.dynBass > 0
        val warmth = has(Toggle.WARMTH) && t.warmth > 0
        val limit = has(Toggle.LIMITER) || night
        val reverb = has(Toggle.REVERB) && s.amount > 0 && s.controls.wet > 0f
        val virt = has(Toggle.VIRTUALIZER) && s.virtMode != VirtMode.OFF && s.virtStrength * s.amount > 0f
        val loud = has(Toggle.LOUDNESS) && t.loudness > 0
        fun st(name: String, on: Boolean) = Stage(name, on)

        if (!captured) return listOf(
            st("AutoEQ", auto), st("DDC", ddcOn), st("Target", target), if (x.parametric.on) st("Param EQ", para) else st("EQ", eq), st("Bass", bass),
            st("Loud", loud), st("Balance", balance), st("Dynamics", comp), st("Night", night), st("Dyn bass", dynBass),
            st("Warmth", warmth), st("Limit", limit), st("Reverb", reverb), st("Virtual", virt),
        )
        val nativeDdc = ddc != null && ddc.text.isNotEmpty()
        val studio = x.reverb.useEngine && on && sw.reverbOn && s.amount > 0
        // gain, then the exact filters in Tone, then libjamesdsp's own fixed order, then effects on the output session
        return listOfNotNull(
            st("Balance", balance),
            st("AutoEQ", auto),
            st("Param EQ", para),
            st("Hearing", tone && x.hearing.on && x.hearing.strength > 0 && hearingSaved && !speaker),
            st("Tube", tone && x.tube.on),
            st("Compander", tone && x.compander.on),
            st("V. bass", tone && x.virtualBass.on && x.virtualBass.strength > 0),
            if (!nativeDdc) st("DDC", ddcOn) else null,
            st("Target", target), st("EQ", eq), st("Bass", bass), st("Loud", loud),
            st("Convolver", on && sw.convolverOn && c.convolverFile.isNotEmpty()),
            if (nativeDdc) st("DDC", ddcOn) else null,
            *scripts(x.liveProg, on).toTypedArray(),
            st("Crossfeed", on && sw.crossfeedOn),
            st("Widen", on && sw.widenOn && c.widen > 0),
            st("Studio", studio),
            st("Vol. loud", tone && x.loudness.on && x.loudness.strength > 0),
            st("Ear safety", on && x.earSafety.on && !(speaker && x.earSafety.skipSpeaker)),
            st("Limit", limit),
            st("Dynamics", comp), st("Night", night), st("Dyn bass", dynBass), st("Warmth", warmth),
            st("Reverb", reverb && !studio), st("Virtual", virt),
        )
    }
}
