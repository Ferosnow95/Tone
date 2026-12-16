package app.spaceeq.core

/** Tolerant text parsers for dumpsys / getprop output. Pure Kotlin, unit tested. */
data class AfTrack(val session: Int, val active: Boolean, val line: String, val pid: Int? = null, val uid: Int? = null)

data class SessionRef(val session: Int, val count: Int, val pid: Int, val uid: Int, val pkg: String)

data class AfClient(val pid: Int, val priority: Long, val control: Boolean)

data class AfEffect(
    val id: Int?, val session: Int?, val type: String?, val uuid: String?, val name: String?,
    val state: Int?, val registered: Boolean?, val enabled: Boolean?, val suspended: Boolean?,
    val thread: String?,
    val clients: List<AfClient> = emptyList(),
) {
    val stateName: String get() = STATE_NAMES.getOrNull(state ?: -1) ?: "?"
    val isActive: Boolean get() = state == 3
    companion object { val STATE_NAMES = listOf("IDLE", "RESTART", "STARTING", "ACTIVE", "STOPPING", "STOPPED", "DESTROYED") }
}

data class AfThread(
    val header: String, val name: String?, val handle: Int?, val typeName: String?,
    val flags: Set<String>, val device: String?, val sampleRate: Int?,
    val tracks: MutableList<AfTrack> = ArrayList(),
) {
    val offload get() = typeName?.contains("OFFLOAD", true) == true || flags.any { it.contains("OFFLOAD") }
    val deepBuffer get() = flags.any { it.contains("DEEP_BUFFER") } || name?.contains("deep", true) == true
    val direct get() = typeName?.equals("DIRECT", true) == true || flags.any { it.endsWith("_DIRECT") || it.contains("DIRECT_PCM") }
    val mmap get() = typeName?.contains("MMAP", true) == true || flags.any { it.contains("MMAP") }
    val fast get() = flags.any { it.endsWith("_FAST") }
    fun flagSummary(): String = buildList {
        if (offload) add("offload"); if (deepBuffer) add("deep"); if (direct) add("direct")
        if (mmap) add("mmap"); if (fast) add("fast")
    }.ifEmpty { listOf("normal-mixer") }.joinToString(",")
}

data class AfDump(val threads: List<AfThread>, val effects: List<AfEffect>, val sessionRefs: List<SessionRef>) {
    fun pkgForPid(pid: Int): String? = sessionRefs.firstOrNull { it.pid == pid }?.pkg
    fun effectsOn(session: Int) = effects.filter { it.session == session }
    fun threadForSession(session: Int): AfThread? = threads.firstOrNull { t -> t.tracks.any { it.session == session } }
}

data class PlaybackCfg(
    val piid: Int?, val uid: Int, val pid: Int, val state: String, val usage: String, val content: String,
    val flags: Int, val session: Int?, val deviceIds: List<Int>, val type: String?, val raw: String,
) {
    val started get() = state.equals("started", true)
    /** Derived from AudioAttributes flags: FLAG_NO_MEDIA_PROJECTION=0x400, FLAG_NO_SYSTEM_CAPTURE=0x1000. */
    val capturePolicy: String get() = when {
        flags and 0x400 != 0 && flags and 0x1000 != 0 -> "ALLOW_CAPTURE_BY_NONE"
        flags and 0x400 != 0 -> "ALLOW_CAPTURE_BY_SYSTEM"
        else -> "ALLOW_CAPTURE_BY_ALL"
    }
    /** Playback capture only covers USAGE_MEDIA, USAGE_GAME and USAGE_UNKNOWN, and not apps that opted out. */
    val capturable: Boolean get() = capturePolicy == "ALLOW_CAPTURE_BY_ALL" && usage in setOf("USAGE_MEDIA", "USAGE_GAME", "USAGE_UNKNOWN")
}

object Parsers {
    private val usageNames = mapOf(
        0 to "USAGE_UNKNOWN", 1 to "USAGE_MEDIA", 2 to "USAGE_VOICE_COMMUNICATION", 3 to "USAGE_VOICE_COMMUNICATION_SIGNALLING",
        4 to "USAGE_ALARM", 5 to "USAGE_NOTIFICATION", 6 to "USAGE_NOTIFICATION_RINGTONE", 11 to "USAGE_ASSISTANCE_ACCESSIBILITY",
        12 to "USAGE_ASSISTANCE_NAVIGATION_GUIDANCE", 13 to "USAGE_ASSISTANCE_SONIFICATION", 14 to "USAGE_GAME", 16 to "USAGE_ASSISTANT",
    )

    fun usageName(s: String): String = s.toIntOrNull()?.let { usageNames[it] ?: "USAGE_$it" } ?: s

    fun parseProps(text: String, filter: Regex? = null): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val re = Regex("""^\[(.+?)]: \[(.*)]$""")
        text.lineSequence().forEach { l ->
            re.find(l.trim())?.let { m ->
                val k = m.groupValues[1]
                if (filter == null || filter.containsMatchIn(k) || filter.containsMatchIn(m.groupValues[2])) out[k] = m.groupValues[2]
            }
        }
        return out
    }

    fun parsePlayback(dumpAudio: String): List<PlaybackCfg> {
        val out = ArrayList<PlaybackCfg>()
        val upid = Regex("""u/pid[:=]\s*(\d+)/(\d+)""")
        dumpAudio.lineSequence().forEach { line ->
            val m = upid.find(line) ?: return@forEach
            if (!line.contains("state", true)) return@forEach
            fun g(r: String) = Regex(r).find(line)?.groupValues?.get(1)
            val flagsStr = g("""flags=(0x[0-9a-fA-F]+|\d+)""")
            val flags = flagsStr?.let { if (it.startsWith("0x")) it.drop(2).toLongOrNull(16)?.toInt() else it.toIntOrNull() } ?: 0
            val devs = g("""deviceIds?[:=]\s*\[([^\]]*)]""")?.split(',', ' ')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
            out += PlaybackCfg(
                piid = g("""(?:\bID|piid)[:=]\s*(\d+)""")?.toIntOrNull(),
                uid = m.groupValues[1].toInt(), pid = m.groupValues[2].toInt(),
                state = g("""state[:=]\s*(\w+)""") ?: "?",
                usage = usageName(g("""usage=(\w+)""") ?: "?"),
                content = g("""content=(\w+)""") ?: "?",
                flags = flags,
                session = g("""session(?:Id)?[:= ]\s*(\d+)""")?.toIntOrNull(),
                deviceIds = devs, type = g("""type[:=]\s*([\w.]+)"""), raw = line.trim(),
            )
        }
        return out
    }

    /** The raw dump block for one effect id (from its "Effect ID n:" line to the next effect), for diagnostics. */
    fun effectBlock(text: String, id: Int): String {
        val lines = text.lines()
        val start = lines.indexOfFirst { it.trim() == "Effect ID $id:" }
        if (start < 0) return "(no block for effect $id)"
        var end = start + 1
        while (end < lines.size && !Regex("""^\s*Effect ID \d+:""").containsMatchIn(lines[end])) end++
        return lines.subList(start, end).joinToString("\n")
    }

    fun parseAudioFlinger(text: String): AfDump {
        val threads = ArrayList<AfThread>()
        val effects = ArrayList<AfEffect>()
        val refs = ArrayList<SessionRef>()
        var inRefs = false
        val lines = text.lines()
        var cur: AfThread? = null
        var curName: String? = null
        var section = ""
        var trackSessionIdx = -1
        var effStart = -1
        var eff = EffBuilder()
        fun flushEff() { if (eff.started) effects += eff.build(curName); eff = EffBuilder() }
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            val t = l.trim()
            val indent = l.length - l.trimStart().length
            val isThreadHeader = indent == 0 && Regex("""^(Output|Input|MMAP|Mmap|Playback|Record)\s*(thread|Thread)|^(Output|Input) thread""", RegexOption.IGNORE_CASE).containsMatchIn(t)
            if (isThreadHeader) {
                flushEff()
                // header block: scan following lines for flags/device until Tracks/Effects
                val block = StringBuilder(t)
                var j = i + 1
                while (j < lines.size && j < i + 60 && !(lines[j].isNotEmpty() && !lines[j].startsWith(" ") && !lines[j].startsWith("\t"))) {
                    block.append('\n').append(lines[j]); j++
                }
                val b = block.toString()
                val flags = Regex("""AUDIO_OUTPUT_FLAG_[A-Z_0-9]+""").findAll(b).map { it.value }.toSet()
                val typeName = Regex("""type \d+ \((\w+)\)""").find(t)?.groupValues?.get(1)
                    ?: Regex("""\b(MIXER|DIRECT|OFFLOAD|DUPLICATING|SPATIALIZER|MMAP_PLAYBACK|MMAP_CAPTURE|RECORD)\b""").find(t)?.groupValues?.get(1)
                val nm = Regex("""name (\w+)""").find(t)?.groupValues?.get(1)
                val handle = Regex("""I/O handle:\s*(\d+)""").find(b)?.groupValues?.get(1)?.toIntOrNull()
                val dev = Regex("""Output devices?:\s*(.+)""").find(b)?.groupValues?.get(1)?.trim()
                    ?: Regex("""Devices?:\s*(.+)""").find(b)?.groupValues?.get(1)?.trim()
                val sr = Regex("""Sample rate:\s*(\d+)""").find(b)?.groupValues?.get(1)?.toIntOrNull()
                cur = AfThread(t, nm, handle, typeName, flags, dev, sr).also { threads += it }
                curName = nm ?: t.take(40)
                section = ""
                i++; continue
            }
            if (cur != null) {
                val tr = Regex("""^\s*(?:[A-Za-z]\w*\s+)?(\d+)\s+(yes|no)\s+(\d+)/\s*(\d+)\s+(-?\d+)\s+(\d+)\s+(\w)\s""").find(l)
                if (tr != null) {
                    cur.tracks += AfTrack(tr.groupValues[5].toInt(), tr.groupValues[2] == "yes" && tr.groupValues[7] == "A", t, tr.groupValues[3].toInt(), tr.groupValues[4].toInt())
                    i++; continue
                }
                if (Regex("""^(Tracks|Active tracks|Tracks of|Fast tracks|Stopped/Flushed|Effect Chains|Effect chains|Local\s+tracks)""", RegexOption.IGNORE_CASE).containsMatchIn(t) ||
                    t.matches(Regex("""^\d+ Tracks?.*"""))) {
                    section = t
                    trackSessionIdx = -1
                }
                if (t.contains("Session") && t.contains("Name") && t.contains("Active", true).or(t.contains("Client"))) {
                    trackSessionIdx = t.split(Regex("\\s+")).indexOf("Session")
                    section = section.ifEmpty { "Tracks" }
                } else if (trackSessionIdx >= 0 && t.isNotEmpty() && t[0].isLetterOrDigit()) {
                    val tok = t.split(Regex("\\s+"))
                    val s = tok.getOrNull(trackSessionIdx)?.toIntOrNull()
                    if (s != null && !t.startsWith("Name") && !t.startsWith("Effect")) {
                        val active = section.contains("Active", true) || tok.getOrNull(1).equals("yes", true)
                        cur.tracks += AfTrack(s, active, t)
                    }
                } else if (t.isEmpty()) trackSessionIdx = -1
            }
            // effects can also appear in orphan chains outside threads
            val em = Regex("""^Effect ID (\d+):""").find(t)
            if (Regex("""^Effect ID \d+ HAL dump""").containsMatchIn(t) || (indent == 0 && t.isNotEmpty() && eff.started && em == null)) {
                flushEff()
            } else if (em != null) {
                flushEff(); effStart = i
                eff = EffBuilder().also { it.started = true; it.id = em.groupValues[1].toInt() }
            } else if (eff.started) {
                eff.feed(t)
            }
            if (t.startsWith("Global session refs")) inRefs = true
            else if (inRefs) {
                val gm = Regex("""^(-?\d+)\s+(\d+)\s+(\d+)\s+(\d+)\s+(\S+)$""").find(t)
                if (gm != null) refs += SessionRef(gm.groupValues[1].toInt(), gm.groupValues[2].toInt(), gm.groupValues[3].toInt(), gm.groupValues[4].toInt(), gm.groupValues[5])
                else if (t.isEmpty() || (!t.startsWith("Session") && !t.startsWith("session") && !t.startsWith("-"))) inRefs = false
            }
            i++
        }
        flushEff()
        return AfDump(threads, effects, refs)
    }

    private class EffBuilder {
        var started = false; var id: Int? = null
        var type: String? = null; var uuid: String? = null; var name: String? = null
        var session: Int? = null; var state: Int? = null
        var registered: Boolean? = null; var enabled: Boolean? = null; var suspended: Boolean? = null
        val clients = ArrayList<AfClient>()
        private var inClients = false
        private val rowRe = Regex("""^(\d+)\s+([0-9a-fA-F]+)\s+(y|n|yes|no)\s+(y|n|yes|no)\s+(y|n|yes|no)(?:\s+(y|n|yes|no))?(?:\s+(y|n|yes|no))?\s*$""")
        private val clientRe = Regex("""^(\d+)\s+(\d+)\s+(yes|no|y|n)\s+(yes|no|y|n)""")
        private fun yn(s: String) = s.startsWith("y")
        fun feed(t: String) {
            if (t.startsWith("Clients:") || Regex("""^\d+ Clients:""").containsMatchIn(t)) { inClients = true; return }
            if (t.startsWith("Status Engine") || t.startsWith("Descriptor")) inClients = false
            if (inClients) { clientRe.find(t)?.let { clients += AfClient(it.groupValues[1].toInt(), it.groupValues[2].toLong(), yn(it.groupValues[3])) }; return }
            Regex("""^-?\s*TYPE:\s*([0-9a-fA-F-]{36})""").find(t)?.let { type = it.groupValues[1].lowercase() }
            Regex("""^-?\s*UUID:\s*([0-9a-fA-F-]{36})""").find(t)?.let { if (uuid == null) uuid = it.groupValues[1].lowercase() }
            Regex("""^- name:\s*(.+)$""").find(t)?.let { if (name == null) name = it.groupValues[1].trim() }
            if (state == null) rowRe.find(t)?.let { m ->
                val flags = m.groupValues.drop(3).filter { it.isNotEmpty() }.map { yn(it) }
                session = m.groupValues[1].toInt(); state = m.groupValues[2].toInt(16)
                // Samsung/new: Registered Internal Enabled Suspended; old: Registered Enabled Suspended
                if (flags.size >= 4) { registered = flags[0]; enabled = flags[2]; suspended = flags[3] }
                else if (flags.size == 3) { registered = flags[0]; enabled = flags[1]; suspended = flags[2] }
            }
        }
        fun build(thread: String?) = AfEffect(id, session, type, uuid, name, state, registered, enabled, suspended, thread, clients.toList())
    }

    /** Extracts the Bluetooth codec name from a bluetooth_manager dump, best effort. */
    fun parseBtCodec(text: String): String? {
        val patterns = listOf(
            Regex("""codecName[:=]\s*([A-Za-z0-9_ .+-]+)"""),
            Regex("""Current Codec[^\n]*?[:=]\s*([A-Za-z0-9_ .+-]+)"""),
            Regex("""mCodecConfig[^\n]*?codec(?:Type)?[:=]\s*([A-Za-z0-9_ .+-]+)""", RegexOption.IGNORE_CASE),
            Regex("""codec_type[:=]\s*([A-Za-z0-9_ .+-]+)"""),
            Regex("""\b(SBC|AAC|APTX(?:[ _-]?(?:HD|ADAPTIVE|LL))?|LDAC|LC3|OPUS|SSC|SAMSUNG[A-Z _]*)\b""", RegexOption.IGNORE_CASE),
        )
        for (p in patterns) p.find(text)?.let { return it.groupValues[1].trim() }
        return null
    }

    /** Pulls "key=value" settings whose key matches audio-effect related names. */
    fun filterSettings(text: String, keys: Regex): Map<String, String> =
        text.lineSequence().mapNotNull { l ->
            val i = l.indexOf('=')
            if (i > 0 && keys.containsMatchIn(l.substring(0, i))) l.substring(0, i) to l.substring(i + 1) else null
        }.toMap()
}

/** Samsung audio state as printed by dumpsys media.audio_flinger ("CoreFx Setting Values"). */
data class SamsungState(val dolby: Boolean?, val dolbyProfile: Int?, val upscaler: Int?, val contentProc: Boolean?)

object SamsungParse {
    fun fromFlinger(text: String): SamsungState {
        fun v(k: String) = Regex("""(?m)^\s*$k=(-?\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull()
        return SamsungState(v("mDsEnable")?.let { it != 0 }, v("mDsProfile"), v("mUpscalerSetting"), v("mDlbContentProcEnabled")?.let { it != 0 })
    }
}
