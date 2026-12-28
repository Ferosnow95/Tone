package app.spaceeq.capture

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** Impulse responses: the bundled ones and files the user imported into app storage. */
object Convolvers {
    private const val ASSET_DIR = "Convolver"
    private val EXTENSIONS = setOf("wav", "flac", "irs")

    private fun userDir(ctx: Context) = File(ctx.filesDir, "convolver").also { it.mkdirs() }

    fun list(ctx: Context): List<String> =
        (ctx.assets.list(ASSET_DIR)?.sorted().orEmpty().map { "builtin:$it" }) +
            (userDir(ctx).list()?.sorted().orEmpty().map { "user:$it" })

    /** Readable names and a line on each for the bundled files. */
    private val BUILTIN = mapOf(
        "Church.flac" to ("Church" to "A large, long room"),
        "CorredHRTF_Crossfeed.wav" to ("Headphone crossfeed" to "Some of each side in the other ear, like speakers"),
        "CorredHRTF_Surround1.wav" to ("Surround, medium" to "Virtual speakers around you, gentle"),
        "CorredHRTF_Surround2.wav" to ("Surround, wide" to "Virtual speakers spread further apart"),
        "SwapChannels.wav" to ("Swap left and right" to "Exchanges the two sides"),
    )

    private fun builtin(id: String) = if (id.startsWith("builtin:")) BUILTIN[id.removePrefix("builtin:")] else null
    fun label(id: String) = builtin(id)?.first ?: id.substringAfter(':').substringBeforeLast('.')
    fun blurb(id: String): String? = builtin(id)?.second ?: if (id.startsWith("user:")) "Imported file" else null

    /** A readable file for [id], or null when it no longer exists. */
    fun file(ctx: Context, id: String): File? {
        val name = File(id.substringAfter(':')).name
        if (name.isEmpty()) return null
        if (id.startsWith("user:")) return File(userDir(ctx), name).takeIf { it.isFile }
        val out = File(File(ctx.cacheDir, "convolver").also { it.mkdirs() }, name)
        return runCatching {
            ctx.assets.open("$ASSET_DIR/$name").use { i -> out.outputStream().use { i.copyTo(it) } }
            out
        }.getOrNull()
    }

    /** Removes an imported file; the bundled ones stay. */
    fun delete(ctx: Context, id: String) {
        if (id.startsWith("user:")) File(userDir(ctx), File(id.substringAfter(':')).name).delete()
    }

    /** Copies the picked document; returns its id, or null when it is not a wav, flac or irs file. */
    fun import(ctx: Context, uri: Uri): String? = runCatching {
        val shown = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        val name = File(shown ?: uri.lastPathSegment.orEmpty()).name
        if (name.substringAfterLast('.', "").lowercase() !in EXTENSIONS) return null
        ctx.contentResolver.openInputStream(uri)!!.use { i -> File(userDir(ctx), name).outputStream().use { i.copyTo(it) } }
        "user:$name"
    }.getOrNull()
}
