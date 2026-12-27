package app.spaceeq.ui

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** The colours of the UI; swapped per app being processed and animated on change. */
@Immutable
data class Accent(
    val primary: Color, val onPrimary: Color, val container: Color, val bg: Color,
    val surface: Color, val surfaceHigh: Color, val text: Color, val muted: Color, val outline: Color,
) {
    /** Warning colour for levels over full scale; amber when the accent is itself red, so the two stay distinct. */
    val hot: Color get() {
        val reddish = primary.red > primary.green * 1.3f && primary.red > primary.blue * 1.15f
        return if (reddish) Color(0xFFFFC24D) else Color(0xFFFF7A66)
    }
    val onHot: Color get() = Color(0xFF1A0A06)
}

object Accents {
    val SPOTIFY = Accent(Color(0xFF6FE09A), Color(0xFF00391B), Color(0xFF1B4A2E), Color(0xFF0C110E), Color(0xFF18201B), Color(0xFF232C26), Color(0xFFE2E8E2), Color(0xFFB4BFB6), Color(0xFF454B46))
    val YOUTUBE = Accent(Color(0xFFFF6B5E), Color(0xFF3D0603), Color(0xFF5E1712), Color(0xFF0A0A0A), Color(0xFF191919), Color(0xFF242424), Color(0xFFEDEDED), Color(0xFFBDBDBD), Color(0xFF454545))
    val NEUTRAL = Accent(Color(0xFFB9C6D6), Color(0xFF1B2530), Color(0xFF2C3846), Color(0xFF0D0F12), Color(0xFF161A1F), Color(0xFF1F252C), Color(0xFFE3E6EA), Color(0xFFAAB2BC), Color(0xFF3F464E))
    val WARNING = Accent(Color(0xFFFFB454), Color(0xFF442900), Color(0xFF5A3A00), Color(0xFF110D08), Color(0xFF1C1710), Color(0xFF282017), Color(0xFFEDE6DC), Color(0xFFC2B8A8), Color(0xFF4F4639))

    private val MAP = mapOf(
        "com.spotify.music" to SPOTIFY, "com.spotify.lite" to SPOTIFY,
        "com.google.android.youtube" to YOUTUBE, "app.morphe.android.youtube" to YOUTUBE,
        "com.google.android.apps.youtube.music" to YOUTUBE, "app.revanced.android.youtube" to YOUTUBE,
    )
    private val cache = ConcurrentHashMap<String, Accent>()

    /** Purple and magenta hues are pushed to blue or rose so the UI never turns purple. */
    fun remapHue(h: Float): Float = when {
        h in 255f..290f -> 215f
        h in 290f..325f -> 345f
        else -> h
    }

    fun hsl(h: Float, s: Float, l: Float): Color {
        val c = (1f - abs(2f * l - 1f)) * s
        val hp = ((h % 360f) + 360f) % 360f / 60f
        val x = c * (1f - abs(hp % 2f - 1f))
        val (r1, g1, b1) = when (hp.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
        val m = l - c / 2f
        return Color(r1 + m, g1 + m, b1 + m)
    }

    fun fromHue(hue: Float): Accent {
        val h = remapHue(hue)
        return Accent(hsl(h, .72f, .68f), hsl(h, .8f, .12f), hsl(h, .5f, .2f), hsl(h, .18f, .055f), hsl(h, .14f, .1f), hsl(h, .12f, .14f), hsl(h, .1f, .9f), hsl(h, .08f, .72f), hsl(h, .08f, .3f))
    }

    private fun fromHueRaw(h: Float, sat: Float = 1f): Accent = Accent(
        hsl(h, .72f * sat, .68f), hsl(h, .8f * sat, .12f), hsl(h, .5f * sat, .2f), hsl(h, .18f * sat, .055f), hsl(h, .14f * sat, .1f),
        hsl(h, .12f * sat, .14f), hsl(h, .1f * sat, .9f), hsl(h, .08f * sat, .72f), hsl(h, .08f * sat, .3f),
    )

    val THEME_NAMES = mapOf("graphite" to "Graphite", "ocean" to "Ocean", "ember" to "Ember", "forest" to "Forest", "violet" to "Violet", "mono" to "Mono", "system" to "System")

    /** Fixed palettes for the theme picker; "system" is resolved from Material You colours by [systemAccent]. */
    fun theme(id: String): Accent = when (id) {
        "ocean" -> fromHueRaw(205f)
        "ember" -> fromHueRaw(18f)
        "forest" -> fromHueRaw(140f)
        "violet" -> fromHueRaw(268f)
        "mono" -> fromHueRaw(0f, 0f)
        else -> NEUTRAL
    }

    fun systemAccent(ctx: Context): Accent? {
        if (android.os.Build.VERSION.SDK_INT < 31) return null
        val c = androidx.compose.material3.dynamicDarkColorScheme(ctx)
        return Accent(c.primary, c.onPrimary, c.primaryContainer, c.background, c.surfaceContainer, c.surfaceContainerHigh, c.onSurface, c.onSurfaceVariant, c.outline)
    }

    /** True when [a] is the neutral "no colour found" result, so the theme should be used instead. */
    fun isNeutral(a: Accent) = a === NEUTRAL

    fun forPackage(ctx: Context, pkg: String?): Accent {
        if (pkg == null) return NEUTRAL
        MAP[pkg]?.let { return it }
        return cache.getOrPut(pkg) {
            runCatching {
                val bmp = ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96)
                val sw = Palette.from(bmp).generate().let { it.vibrantSwatch ?: it.dominantSwatch }
                val hsl = sw?.hsl
                if (hsl == null || hsl[1] < .15f) NEUTRAL else fromHue(hsl[0])
            }.getOrDefault(NEUTRAL)
        }
    }
}

@Composable
fun animateAccent(target: Accent): Accent {
    val spec = tween<Color>(650)
    return Accent(
        animateColorAsState(target.primary, spec, label = "primary").value,
        animateColorAsState(target.onPrimary, spec, label = "onPrimary").value,
        animateColorAsState(target.container, spec, label = "container").value,
        animateColorAsState(target.bg, spec, label = "bg").value,
        animateColorAsState(target.surface, spec, label = "surface").value,
        animateColorAsState(target.surfaceHigh, spec, label = "surfaceHigh").value,
        animateColorAsState(target.text, spec, label = "text").value,
        animateColorAsState(target.muted, spec, label = "muted").value,
        animateColorAsState(target.outline, spec, label = "outline").value,
    )
}
