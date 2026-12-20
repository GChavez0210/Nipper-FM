package app.openradio.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import app.openradio.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.io.File
import java.io.FileNotFoundException
import java.net.URI
import kotlin.math.abs

/**
 * Read-only [ContentProvider] exposing safe artwork endpoints to Android Auto, SystemUI
 * media notifications, and the lock screen:
 *
 * - `content://<pkg>.artwork/default` → obsidian-framed Nipper FM logo card fallback
 * - `content://<pkg>.artwork/logo/<fileName>` → user-picked custom station logo inside
 *   `filesDir/station_logos` (path-validated, read-only)
 * - `content://<pkg>.artwork/icon/<name>` → crisp monochrome vector-rendered tab icons for Android Auto
 * - `content://<pkg>.artwork/tile/<kind>/<key>` → disk-cached Hi-Fi gradient artwork cards for
 *   moods, genres, playlists, countries, and Surprise Me
 */
class ArtworkContentProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        authority = "${ctx.packageName}.artwork"
        return true
    }

    override fun getType(uri: Uri): String? {
        val segments = uri.pathSegments
        return when {
            segments.size == 1 && segments[0] == PATH_DEFAULT -> "image/png"
            segments.size == 2 && segments[0] == PATH_LOGO && SAFE_FILE_NAME.matches(segments[1]) -> {
                when (segments[1].substringAfterLast('.', "").lowercase()) {
                    "png" -> "image/png"
                    "webp" -> "image/webp"
                    "jpg", "jpeg" -> "image/jpeg"
                    else -> null
                }
            }
            segments.size == 2 && segments[0] == PATH_ICON && SAFE_KEY.matches(segments[1]) -> "image/png"
            segments.size == 3 && segments[0] == PATH_TILE &&
                segments[1] in ALLOWED_TILE_KINDS && SAFE_KEY.matches(segments[2]) -> "image/png"
            else -> null
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("ArtworkContentProvider is read-only")
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val segments = uri.pathSegments
        val target = when {
            segments.size == 1 && segments[0] == PATH_DEFAULT -> ensureDefaultLogoFile(ctx)
            segments.size == 2 && segments[0] == PATH_LOGO -> resolveLocalLogoFile(ctx, segments[1])
            segments.size == 2 && segments[0] == PATH_ICON && SAFE_KEY.matches(segments[1]) ->
                ensureCachedGeneratedPng(ctx, "icon_${segments[1]}.png") { renderTabIcon(segments[1]) }
            segments.size == 3 && segments[0] == PATH_TILE &&
                segments[1] in ALLOWED_TILE_KINDS && SAFE_KEY.matches(segments[2]) ->
                ensureCachedGeneratedPng(ctx, "tile_${segments[1]}_${segments[2]}.png") {
                    renderCarTile(segments[1], segments[2])
                }
            else -> throw FileNotFoundException("Unknown artwork URI: $uri")
        }
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri =
        throw UnsupportedOperationException("Read-only provider")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read-only provider")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Read-only provider")

    private fun ensureDefaultLogoFile(ctx: Context): File =
        ensureCachedGeneratedPng(ctx, DEFAULT_LOGO_CACHE_FILE) { renderDefaultLogoTile(ctx) }

    private fun ensureCachedGeneratedPng(
        ctx: Context,
        fileName: String,
        render: () -> Bitmap,
    ): File {
        val dir = File(ctx.cacheDir, GENERATED_CACHE_DIR).apply { mkdirs() }
        val file = File(dir, fileName)
        if (file.isFile && file.length() > 0L) return file
        synchronized(GENERATED_FILE_LOCK) {
            if (file.isFile && file.length() > 0L) return file
            val tmp = File(dir, "$fileName.tmp")
            val bmp = render()
            try {
                tmp.outputStream().use { output ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            } finally {
                bmp.recycle()
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            return file
        }
    }

    private fun resolveLocalLogoFile(ctx: Context, fileName: String): File {
        if (!SAFE_FILE_NAME.matches(fileName)) {
            throw FileNotFoundException("Invalid logo file name")
        }
        val logosDir = File(ctx.filesDir, LOGOS_DIR_NAME).canonicalFile
        val candidate = File(logosDir, fileName).canonicalFile
        if (candidate.parentFile != logosDir || !candidate.isFile) {
            throw FileNotFoundException("Station logo not found: $fileName")
        }
        return candidate
    }

    companion object {
        private const val PATH_DEFAULT = "default"
        private const val PATH_LOGO = "logo"
        private const val PATH_ICON = "icon"
        private const val PATH_TILE = "tile"
        private const val LOGOS_DIR_NAME = "station_logos"
        private const val GENERATED_CACHE_DIR = "car_art_v2"
        private const val DEFAULT_LOGO_CACHE_FILE = "nipper_fm_default_card.png"
        private const val TILE_SIZE = 512
        private const val ICON_SIZE = 128
        private val SAFE_FILE_NAME = Regex("^[A-Za-z0-9._-]+$")
        private val SAFE_KEY = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val ALLOWED_TILE_KINDS = setOf("mood", "genre", "playlist", "country", "action")
        private val GENERATED_FILE_LOCK = Any()

        @Volatile
        var authority: String = "app.nipperfm.artwork"

        fun defaultLogoUri(auth: String = authority): Uri =
            "content://$auth/$PATH_DEFAULT".toUri()

        fun localLogoUri(fileName: String, auth: String = authority): Uri =
            "content://$auth/$PATH_LOGO/$fileName".toUri()

        fun tabIconUri(name: String, auth: String = authority): Uri =
            "content://$auth/$PATH_ICON/${sanitizeKey(name)}".toUri()

        fun moodTileUri(tag: String, auth: String = authority): Uri =
            "content://$auth/$PATH_TILE/mood/${sanitizeKey(tag)}".toUri()

        fun genreTileUri(tag: String, auth: String = authority): Uri =
            "content://$auth/$PATH_TILE/genre/${sanitizeKey(tag)}".toUri()

        fun playlistTileUri(name: String, auth: String = authority): Uri =
            "content://$auth/$PATH_TILE/playlist/${sanitizeKey(name)}".toUri()

        fun countryTileUri(code: String, auth: String = authority): Uri =
            "content://$auth/$PATH_TILE/country/${sanitizeKey(code.uppercase())}".toUri()

        fun actionTileUri(action: String, auth: String = authority): Uri =
            "content://$auth/$PATH_TILE/action/${sanitizeKey(action)}".toUri()

        fun isDefaultLogoUri(uriString: String?): Boolean {
            val s = uriString?.trim() ?: return false
            return s.startsWith("content://") && s.endsWith(".artwork/$PATH_DEFAULT")
        }

        private fun sanitizeKey(raw: String): String {
            val clean = raw.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_')
            return clean.ifEmpty { "item" }.take(64)
        }

        /**
         * Converts a station or podcast artwork URL into a URI readable by external Media3 clients
         * (notification, lock screen, Android Auto):
         * - HTTP(S) and `content://` URLs pass through unchanged.
         * - Local `file://` logos stored inside `station_logos/` become `content://<pkg>.artwork/logo/<name>`.
         * - Missing/blank URLs fall back to `content://<pkg>.artwork/default` (obsidian Nipper card).
         */
        fun toExternalArtworkUri(rawUrl: String?, auth: String = authority): Uri {
            val clean = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return defaultLogoUri(auth)
            if (
                clean.startsWith("http://", ignoreCase = true) ||
                clean.startsWith("https://", ignoreCase = true) ||
                clean.startsWith("content://", ignoreCase = true)
            ) {
                return clean.toUri()
            }
            if (clean.startsWith("file:", ignoreCase = true)) {
                val file = runCatching { File(URI(clean)) }.getOrNull()
                val fileName = file?.name
                if (
                    file != null &&
                    file.parentFile?.name == LOGOS_DIR_NAME &&
                    fileName != null &&
                    SAFE_FILE_NAME.matches(fileName)
                ) {
                    return localLogoUri(fileName, auth)
                }
            }
            return defaultLogoUri(auth)
        }

        /** Renders the obsidian-framed Nipper FM fallback card shared by provider and bitmap loader. */
        internal fun renderDefaultLogoTile(ctx: Context): Bitmap {
            val bmp = createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, TILE_SIZE.toFloat(), TILE_SIZE.toFloat(),
                    0xFF1D2130.toInt(), 0xFF101219.toInt(),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, TILE_SIZE.toFloat(), TILE_SIZE.toFloat(), bgPaint)
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    TILE_SIZE / 2f, TILE_SIZE / 2f, TILE_SIZE * 0.44f,
                    0x3AA480FF, 0x00A480FF,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(TILE_SIZE / 2f, TILE_SIZE / 2f, TILE_SIZE * 0.44f, glowPaint)
            val logo = BitmapFactory.decodeResource(ctx.resources, R.drawable.nipper_fm_logo)
            if (logo != null) {
                try {
                    val pad = (TILE_SIZE * 0.16f).toInt()
                    val dst = Rect(pad, pad, TILE_SIZE - pad, TILE_SIZE - pad)
                    val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    canvas.drawBitmap(logo, null, dst, logoPaint)
                } finally {
                    logo.recycle()
                }
            }
            return bmp
        }

        /** Renders a clean monochrome white vector-style icon for Android Auto root tabs. */
        internal fun renderTabIcon(name: String): Bitmap {
            val bmp = createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 7.5f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            val cx = ICON_SIZE / 2f
            val cy = ICON_SIZE / 2f
            when (name) {
                "home" -> {
                    val roof = Path().apply {
                        moveTo(26f, 60f)
                        lineTo(cx, 26f)
                        lineTo(102f, 60f)
                    }
                    c.drawPath(roof, stroke)
                    val house = Path().apply {
                        moveTo(36f, 54f)
                        lineTo(36f, 98f)
                        lineTo(92f, 98f)
                        lineTo(92f, 54f)
                    }
                    c.drawPath(house, stroke)
                    c.drawLine(56f, 98f, 56f, 74f, stroke)
                    c.drawLine(72f, 98f, 72f, 74f, stroke)
                    c.drawLine(56f, 74f, 72f, 74f, stroke)
                }
                "library" -> {
                    val heart = Path().apply {
                        moveTo(cx, 96f)
                        cubicTo(24f, 72f, 24f, 44f, 42f, 34f)
                        cubicTo(52f, 28f, 61f, 34f, cx, 44f)
                        cubicTo(67f, 34f, 76f, 28f, 86f, 34f)
                        cubicTo(104f, 44f, 104f, 72f, cx, 96f)
                        close()
                    }
                    c.drawPath(heart, stroke)
                }
                "podcasts" -> {
                    c.drawCircle(cx, 54f, 9f, fill)
                    c.drawArc(RectF(42f, 32f, 86f, 76f), 140f, 260f, false, stroke)
                    c.drawArc(RectF(26f, 16f, 102f, 92f), 145f, 250f, false, stroke)
                    c.drawLine(cx, 66f, cx, 100f, stroke)
                    c.drawLine(52f, 100f, 76f, 100f, stroke)
                }
                "explore" -> {
                    c.drawCircle(cx, cy, 38f, stroke)
                    val needle = Path().apply {
                        moveTo(78f, 50f)
                        lineTo(68f, 68f)
                        lineTo(50f, 78f)
                        lineTo(60f, 60f)
                        close()
                    }
                    c.drawPath(needle, fill)
                }
                else -> {
                    c.drawCircle(cx, cy, 34f, stroke)
                    c.drawCircle(cx, cy, 10f, fill)
                }
            }
            return bmp
        }

        /** Renders a crisp 512x512 Hi-Fi gradient artwork tile for Android Auto browse grids. */
        internal fun renderCarTile(kind: String, key: String): Bitmap {
            val bmp = createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val (topColor, bottomColor, accentColor) = tilePalette(kind, key)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, TILE_SIZE.toFloat(), TILE_SIZE.toFloat(),
                    topColor, bottomColor,
                    Shader.TileMode.CLAMP,
                )
            }
            c.drawRect(0f, 0f, TILE_SIZE.toFloat(), TILE_SIZE.toFloat(), bgPaint)

            // Soft top-center ambient glow
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    TILE_SIZE * 0.5f, TILE_SIZE * 0.36f, TILE_SIZE * 0.48f,
                    (accentColor and 0x00FFFFFF) or 0x44000000,
                    accentColor and 0x00FFFFFF,
                    Shader.TileMode.CLAMP,
                )
            }
            c.drawCircle(TILE_SIZE * 0.5f, TILE_SIZE * 0.36f, TILE_SIZE * 0.48f, glowPaint)

            val emblemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                style = Paint.Style.STROKE
                strokeWidth = 18f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                style = Paint.Style.FILL
            }
            val cx = TILE_SIZE / 2f
            val cy = TILE_SIZE / 2f

            when (kind) {
                "country" -> {
                    // Subtle concentric radio arcs + crisp bold ISO code
                    val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = (accentColor and 0x00FFFFFF) or 0x33000000
                        style = Paint.Style.STROKE
                        strokeWidth = 10f
                        strokeCap = Paint.Cap.ROUND
                    }
                    c.drawArc(RectF(86f, 86f, 426f, 426f), -45f, 90f, false, arcPaint)
                    c.drawArc(RectF(86f, 86f, 426f, 426f), 135f, 90f, false, arcPaint)
                    val code = key.uppercase().take(3)
                    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = 0xFFF5F7FB.toInt()
                        textSize = 148f
                        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                        textAlign = Paint.Align.CENTER
                    }
                    val fm = textPaint.fontMetrics
                    c.drawText(code, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
                }
                "action" -> {
                    if (key == "surprise") {
                        // Crisp shuffle arrows
                        val p1 = Path().apply {
                            moveTo(156f, 204f)
                            lineTo(222f, 204f)
                            lineTo(294f, 308f)
                            lineTo(354f, 308f)
                        }
                        val p2 = Path().apply {
                            moveTo(156f, 308f)
                            lineTo(222f, 308f)
                            lineTo(294f, 204f)
                            lineTo(354f, 204f)
                        }
                        c.drawPath(p1, emblemPaint)
                        c.drawPath(p2, emblemPaint)
                        // Arrowheads
                        c.drawLine(328f, 178f, 356f, 204f, emblemPaint)
                        c.drawLine(328f, 230f, 356f, 204f, emblemPaint)
                        c.drawLine(328f, 282f, 356f, 308f, emblemPaint)
                        c.drawLine(328f, 334f, 356f, 308f, emblemPaint)
                    } else {
                        drawRadioEmblem(c, cx, cy, emblemPaint, fillPaint)
                    }
                }
                "playlist" -> {
                    if (key == "all_favorites") {
                        val heart = Path().apply {
                            moveTo(cx, 356f)
                            cubicTo(126f, 276f, 126f, 186f, 186f, 152f)
                            cubicTo(220f, 134f, 248f, 154f, cx, 188f)
                            cubicTo(264f, 154f, 292f, 134f, 326f, 152f)
                            cubicTo(386f, 186f, 386f, 276f, cx, 356f)
                            close()
                        }
                        c.drawPath(heart, fillPaint)
                    } else {
                        // Sleek folder / collection emblem
                        val folder = Path().apply {
                            moveTo(142f, 186f)
                            lineTo(222f, 186f)
                            lineTo(250f, 214f)
                            lineTo(370f, 214f)
                            lineTo(370f, 344f)
                            lineTo(142f, 344f)
                            close()
                        }
                        c.drawPath(folder, emblemPaint)
                    }
                }
                else -> drawMoodEmblem(c, key, cx, cy, emblemPaint, fillPaint)
            }
            return bmp
        }

        private fun drawMoodEmblem(
            c: Canvas,
            key: String,
            cx: Float,
            cy: Float,
            stroke: Paint,
            fill: Paint,
        ) {
            when (key) {
                "downtempo", "night" -> {
                    // Crescent moon
                    val moon = Path().apply {
                        addArc(RectF(170f, 166f, 342f, 338f), 45f, 250f)
                        arcTo(RectF(214f, 156f, 366f, 308f), 265f, -190f, false)
                        close()
                    }
                    c.drawPath(moon, stroke)
                }
                "lofi", "ambient", "chill" -> {
                    // Soft 5-bar hi-fi equalizer waveform
                    val heights = floatArrayOf(64f, 124f, 176f, 114f, 70f)
                    val spacing = 44f
                    val startX = cx - spacing * 2
                    heights.forEachIndexed { i, h ->
                        val x = startX + i * spacing
                        c.drawLine(x, cy - h / 2f, x, cy + h / 2f, stroke)
                    }
                }
                "jazz", "classical", "soul", "pop" -> {
                    // Musical eighth-note pair
                    c.drawCircle(198f, 322f, 24f, fill)
                    c.drawCircle(310f, 302f, 24f, fill)
                    c.drawLine(218f, 318f, 218f, 186f, stroke)
                    c.drawLine(330f, 298f, 330f, 166f, stroke)
                    c.drawLine(218f, 186f, 330f, 166f, stroke)
                }
                "electronic", "dance", "house", "techno" -> {
                    // Lightning bolt
                    val bolt = Path().apply {
                        moveTo(274f, 146f)
                        lineTo(188f, 268f)
                        lineTo(256f, 268f)
                        lineTo(238f, 366f)
                        lineTo(324f, 244f)
                        lineTo(256f, 244f)
                        close()
                    }
                    c.drawPath(bolt, stroke)
                }
                "news", "talk", "sports" -> {
                    // Broadcast tower waves
                    drawRadioEmblem(c, cx, cy, stroke, fill)
                }
                else -> {
                    // Headphones emblem
                    c.drawArc(RectF(166f, 166f, 346f, 346f), 180f, 180f, false, stroke)
                    c.drawRoundRect(RectF(152f, 256f, 196f, 342f), 20f, 20f, fill)
                    c.drawRoundRect(RectF(316f, 256f, 360f, 342f), 20f, 20f, fill)
                }
            }
        }

        private fun drawRadioEmblem(c: Canvas, cx: Float, cy: Float, stroke: Paint, fill: Paint) {
            c.drawCircle(cx, cy, 22f, fill)
            c.drawArc(RectF(cx - 72f, cy - 72f, cx + 72f, cy + 72f), -42f, 84f, false, stroke)
            c.drawArc(RectF(cx - 72f, cy - 72f, cx + 72f, cy + 72f), 138f, 84f, false, stroke)
            c.drawArc(RectF(cx - 122f, cy - 122f, cx + 122f, cy + 122f), -44f, 88f, false, stroke)
            c.drawArc(RectF(cx - 122f, cy - 122f, cx + 122f, cy + 122f), 136f, 88f, false, stroke)
        }

        private fun tilePalette(kind: String, key: String): Triple<Int, Int, Int> {
            if (kind == "action") return Triple(0xFF2F2458.toInt(), 0xFF171528.toInt(), 0xFFB89EFF.toInt())
            if (kind == "country") return Triple(0xFF222A3D.toInt(), 0xFF121622.toInt(), 0xFF8FB8FF.toInt())
            if (kind == "playlist") {
                if (key == "all_favorites") return Triple(0xFF3E2252.toInt(), 0xFF191326.toInt(), 0xFFC59BFF.toInt())
                val palettes = listOf(
                    Triple(0xFF262A4C.toInt(), 0xFF141729.toInt(), 0xFFA480FF.toInt()),
                    Triple(0xFF193945.toInt(), 0xFF102029.toInt(), 0xFF6CD6DF.toInt()),
                    Triple(0xFF422820.toInt(), 0xFF201412.toInt(), 0xFFFFB273.toInt()),
                    Triple(0xFF203830.toInt(), 0xFF11201C.toInt(), 0xFF62DCA8.toInt()),
                )
                return palettes[abs(key.hashCode()) % palettes.size]
            }
            return when (key) {
                "downtempo" -> Triple(0xFF2B2152.toInt(), 0xFF16152D.toInt(), 0xFFC0A2FF.toInt())
                "lofi" -> Triple(0xFF1A3D4A.toInt(), 0xFF11212B.toInt(), 0xFF70DCE6.toInt())
                "ambient" -> Triple(0xFF1F304D.toInt(), 0xFF121A2B.toInt(), 0xFF8BB8FF.toInt())
                "jazz" -> Triple(0xFF4D2E1E.toInt(), 0xFF231612.toInt(), 0xFFFFB370.toInt())
                "classical" -> Triple(0xFF3B2B4B.toInt(), 0xFF1B1526.toInt(), 0xFFD2A6FF.toInt())
                "indie", "rock" -> Triple(0xFF4F2234.toInt(), 0xFF23131C.toInt(), 0xFFFF8AA8.toInt())
                "electronic", "dance" -> Triple(0xFF193A46.toInt(), 0xFF181B36.toInt(), 0xFF6CE6F5.toInt())
                "news", "talk" -> Triple(0xFF293342.toInt(), 0xFF161B24.toInt(), 0xFFA8B9D4.toInt())
                else -> {
                    val fallback = listOf(
                        Triple(0xFF28244A.toInt(), 0xFF151428.toInt(), 0xFFA480FF.toInt()),
                        Triple(0xFF1B3844.toInt(), 0xFF112029.toInt(), 0xFF66D5E3.toInt()),
                        Triple(0xFF452A22.toInt(), 0xFF211513.toInt(), 0xFFFFAD73.toInt()),
                        Triple(0xFF243A32.toInt(), 0xFF13211D.toInt(), 0xFF63D9A4.toInt()),
                    )
                    fallback[abs(key.hashCode()) % fallback.size]
                }
            }
        }
    }
}

/**
 * Media3 [BitmapLoader] decorator that falls back to the obsidian Nipper FM card whenever metadata
 * has no artwork or a remote/embedded artwork image fails to load or decode.
 */
@OptIn(UnstableApi::class)
class FallbackArtworkBitmapLoader(
    context: Context,
    private val delegate: BitmapLoader,
) : BitmapLoader {
    private val appContext = context.applicationContext
    private val fallbackBitmap: Bitmap by lazy {
        ArtworkContentProvider.renderDefaultLogoTile(appContext)
    }

    override fun supportsMimeType(mimeType: String): Boolean = delegate.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        Futures.catching(
            delegate.decodeBitmap(data),
            Exception::class.java,
            { fallbackBitmap },
            MoreExecutors.directExecutor(),
        )

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        if (ArtworkContentProvider.isDefaultLogoUri(uri.toString())) {
            return Futures.immediateFuture(fallbackBitmap)
        }
        return Futures.catching(
            delegate.loadBitmap(uri),
            Exception::class.java,
            { fallbackBitmap },
            MoreExecutors.directExecutor(),
        )
    }

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> =
        super.loadBitmapFromMetadata(metadata) ?: Futures.immediateFuture(fallbackBitmap)
}
