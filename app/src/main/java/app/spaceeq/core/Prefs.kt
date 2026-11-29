package app.spaceeq.core

import android.content.Context
import org.json.JSONObject

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("space_eq", Context.MODE_PRIVATE)
    var enabled: Boolean get() = sp.getBoolean("enabled", true); set(v) { sp.edit().putBoolean("enabled", v).apply() }
    var autostart: Boolean get() = sp.getBoolean("autostart", true); set(v) { sp.edit().putBoolean("autostart", v).apply() }
    var verbose: Boolean get() = sp.getBoolean("verbose", false); set(v) { sp.edit().putBoolean("verbose", v).apply() }
    var caps: String? get() = sp.getString("caps", null); set(v) { sp.edit().putString("caps", v).apply() }
    var setupDone: Boolean get() = sp.getBoolean("setupDone", false); set(v) { sp.edit().putBoolean("setupDone", v).apply() }

    fun loadProfiles(): Map<DeviceClass, Profile> = DeviceClass.entries.associateWith { c ->
        runCatching { ProfileJson.fromJson(JSONObject(sp.getString("profile_${c.name}", null) ?: error("none"))) }
            .getOrElse { if (c == DeviceClass.SPEAKER) defaultSpeaker() else Profile() }
    }

    fun saveProfile(c: DeviceClass, p: Profile) { sp.edit().putString("profile_${c.name}", ProfileJson.toJson(p).toString()).apply() }

    companion object {
        fun defaultSpeaker() = Profile(
            SpaceConfig(virtMode = VirtMode.SPEAKER, virtStrength = .6f, amount = 50, presetId = null, room = RoomPreset.STUDIO, controls = RoomPreset.STUDIO.controls),
            ToneConfig(),
        )
    }
}
