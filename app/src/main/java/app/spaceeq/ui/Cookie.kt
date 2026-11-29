package app.spaceeq.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.graphics.shapes.Cubic
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.circle
import androidx.graphics.shapes.star
import kotlin.math.cos
import kotlin.math.sin

/** Geometry of the 9-lobe cookie, shared by the home screen and the notification icon. */
object CookieShape {
    const val LOBES = 9
    /** depth 0..1 is how far the valleys cut in; sharp 0..1 makes the lobes pointier. */
    fun polygon(depth: Float, sharp: Float): RoundedPolygon = RoundedPolygon.star(
        numVerticesPerRadius = LOBES, radius = 1f, innerRadius = (1f - depth).coerceIn(.55f, .98f),
        rounding = CornerRounding(radius = 0.5f - 0.2f * sharp.coerceIn(0f, 1f)),
        innerRounding = CornerRounding(radius = 0.5f - 0.15f * sharp.coerceIn(0f, 1f)),
    )

    val circle: RoundedPolygon by lazy { RoundedPolygon.circle(numVertices = 9) }

    fun cubicsToPath(cubics: List<Cubic>, cx: Float, cy: Float, scale: Float, rotDeg: Float, into: Path = Path()): Path {
        val r = Math.toRadians(rotDeg.toDouble()); val co = cos(r).toFloat(); val si = sin(r).toFloat()
        fun px(x: Float, y: Float) = cx + (x * co - y * si) * scale
        fun py(x: Float, y: Float) = cy + (x * si + y * co) * scale
        into.reset()
        cubics.forEachIndexed { i, c ->
            if (i == 0) into.moveTo(px(c.anchor0X, c.anchor0Y), py(c.anchor0X, c.anchor0Y))
            into.cubicTo(px(c.control0X, c.control0Y), py(c.control0X, c.control0Y), px(c.control1X, c.control1Y), py(c.control1X, c.control1Y), px(c.anchor1X, c.anchor1Y), py(c.anchor1X, c.anchor1Y))
        }
        into.close()
        return into
    }

    /** progress 0 = cookie, 1 = circle. */
    fun morphed(poly: RoundedPolygon, progress: Float): List<Cubic> =
        if (progress <= 0.002f) poly.cubics else Morph(poly, circle).asCubics(progress.coerceIn(0f, 1f))

    /** Large icon for the notification: the cookie sized by the current level, or a circle when paused. */
    fun bitmap(px: Int, color: Int, level: Float, paused: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val path = if (paused) cubicsToPath(circle.cubics, px / 2f, px / 2f, px * .46f, 0f)
        else cubicsToPath(polygon(.12f + .2f * level, level).cubics, px / 2f, px / 2f, px * .46f, level * 40f)
        cv.drawPath(path.asAndroidPath(), paint)
        return bmp
    }
}
