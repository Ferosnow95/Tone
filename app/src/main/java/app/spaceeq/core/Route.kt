package app.spaceeq.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager

data class RouteInfo(val cls: DeviceClass, val kind: String, val name: String, val address: String = "") {
    /** Stable id of the output: the Bluetooth address when there is one, else the name. */
    val key get() = "$kind:${address.ifBlank { name }}"
    companion object { val UNKNOWN = RouteInfo(DeviceClass.SPEAKER, "speaker", "Speaker") }
}

object Route {
    private val BT = setOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_BLE_BROADCAST, AudioDeviceInfo.TYPE_HEARING_AID,
    )
    private val WIRED = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_LINE_ANALOG,
    )

    fun current(ctx: Context): RouteInfo {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val devs = runCatching { am.getAudioDevicesForAttributes(attrs) }.getOrDefault(emptyList())
        devs.firstOrNull { it.type in BT }?.let { return RouteInfo(DeviceClass.HEADPHONES, "Bluetooth", it.productName?.toString()?.ifBlank { null } ?: "Bluetooth", it.address) }
        devs.firstOrNull { it.type in WIRED }?.let { return RouteInfo(DeviceClass.HEADPHONES, "Wired", it.productName?.toString()?.ifBlank { null } ?: "Wired headphones", it.address) }
        devs.firstOrNull { it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC || it.type == AudioDeviceInfo.TYPE_HDMI_EARC }
            ?.let { return RouteInfo(DeviceClass.SPEAKER, "HDMI", "HDMI") }
        return RouteInfo(DeviceClass.SPEAKER, "speaker", "Speaker")
    }
}
