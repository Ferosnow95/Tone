package app.spaceeq.core

import android.content.Context
import org.json.JSONObject

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("space_eq", Context.MODE_PRIVATE)
    var enabled: Boolean get() = sp.getBoolean("enabled", true); set(v) { sp.edit().putBoolean("enabled", v).apply() }
    var autostart: Boolean get() = sp.getBoolean("autostart", true); set(v) { sp.edit().putBoolean("autostart", v).apply() }
    var verbose: Boolean get() = sp.getBoolean("verbose", false); set(v) { sp.edit().putBoolean("verbose", v).apply() }
    var caps: String? get() = sp.getString("caps3", null); set(v) { sp.edit().putString("caps3", v).apply() }
    var reverbMissing: String? get() = sp.getString("reverbMissing", null); set(v) { sp.edit().putString("reverbMissing", v).apply() }
    var virtRefused: String? get() = sp.getString("virtRefused", null); set(v) { sp.edit().putString("virtRefused", v).apply() }
    var setupDone: Boolean get() = sp.getBoolean("setupDone", false); set(v) { sp.edit().putBoolean("setupDone", v).apply() }

    var autoEq: String? get() = sp.getString("autoeq_devices", null); set(v) { sp.edit().putString("autoeq_devices", v).apply() }

    var ddcDevices: String? get() = sp.getString("ddc_devices", null); set(v) { sp.edit().putString("ddc_devices", v).apply() }

    var uiSettings: String? get() = sp.getString("ui_settings", null); set(v) { sp.edit().putString("ui_settings", v).apply() }
    var appOverrides: String? get() = sp.getString("app_overrides", null); set(v) { sp.edit().putString("app_overrides", v).apply() }
    var appsSeen: String? get() = sp.getString("apps_seen", null); set(v) { sp.edit().putString("apps_seen", v).apply() }

    fun loadProfiles(): Map<DeviceClass, Profile> = DeviceClass.entries.associateWith { c ->
        runCatching { ProfileJson.fromJson(JSONObject(sp.getString("profile_${c.name}", null) ?: error("none"))) }
            .getOrElse { if (c == DeviceClass.SPEAKER) defaultSpeaker() else Profile() }
    }

    fun saveProfile(c: DeviceClass, p: Profile) { sp.edit().putString("profile_${c.name}", ProfileJson.toJson(p).toString()).apply() }

    companion object {
        fun defaultSpeaker() = Profile(
            SpaceConfig(virtMode = VirtMode.AUTO, virtStrength = .6f, amount = 50, presetId = null, room = RoomPreset.STUDIO, controls = RoomPreset.STUDIO.controls),
            ToneConfig(),
        )
    }
}
