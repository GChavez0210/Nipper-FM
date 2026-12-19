package app.openradio.ui.theme

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.get
import app.openradio.ui.components.decodeEmbeddedArtwork
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Extracts a rich, muted ambient tint color from an artwork bitmap (off the main thread) by
 * sampling a compact grid and preferring moderately saturated, mid-luminance hues so the
 * resulting gradient backdrop feels warm and atmospheric without washing out text legibility.
 */
internal fun extractAmbientColor(bitmap: Bitmap): Color? {
    if (bitmap.isRecycled) return null
    var softwareCopy: Bitmap? = null
    val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
        softwareCopy = runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        softwareCopy ?: return null
    } else {
        bitmap
    }
    return try {
        val w = readable.width
        val h = readable.height
        if (w <= 0 || h <= 0) return null
        val stepX = (w / 14).coerceAtLeast(1)
        val stepY = (h / 14).coerceAtLeast(1)
        val hsv = FloatArray(3)
        var bestScore = -1f
        var bestHue = 0f
        var bestSat = 0f
        var bestVal = 0f
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0

        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val px = readable[x, y]
                if (AndroidColor.alpha(px) >= 180) {
                    val r = AndroidColor.red(px)
                    val g = AndroidColor.green(px)
                    val b = AndroidColor.blue(px)
                    rSum += r
                    gSum += g
                    bSum += b
                    count++
                    AndroidColor.RGBToHSV(r, g, b, hsv)
                    val sat = hsv[1]
                    val value = hsv[2]
                    // Prefer colorful, non-black, non-blown-out pixels for the ambient wash.
                    if (sat > 0.16f && value in 0.18f..0.92f) {
                        val valueWeight = 1f - kotlin.math.abs(value - 0.56f)
                        val score = sat * 1.4f + valueWeight
                        if (score > bestScore) {
                            bestScore = score
                            bestHue = hsv[0]
                            bestSat = sat
                            bestVal = value
                        }
                    }
                }
                x += stepX
            }
            y += stepY
        }
        if (count == 0) return null
        val outHsv = if (bestScore > 0f) {
            floatArrayOf(bestHue, bestSat.coerceIn(0.28f, 0.68f), bestVal.coerceIn(0.32f, 0.56f))
        } else {
            val avgR = (rSum / count).toInt()
            val avgG = (gSum / count).toInt()
            val avgB = (bSum / count).toInt()
            AndroidColor.RGBToHSV(avgR, avgG, avgB, hsv)
            floatArrayOf(hsv[0], hsv[1].coerceAtMost(0.35f), hsv[2].coerceIn(0.24f, 0.44f))
        }
        Color(AndroidColor.HSVToColor(outHsv))
    } finally {
        softwareCopy?.recycle()
    }
}

/**
 * Resolves an ambient tint color from embedded [artworkBytes] or remote [artworkUrl], falling
 * back cleanly to [fallback] when unavailable.
 */
@Composable
fun rememberArtworkAmbientColor(
    artworkUrl: String?,
    artworkBytes: ByteArray?,
    fallback: Color,
): Color {
    val context = LocalContext.current
    val extracted by produceState<Color?>(initialValue = null, artworkUrl, artworkBytes) {
        value = withContext(Dispatchers.Default) {
            if (artworkBytes != null && artworkBytes.isNotEmpty()) {
                val bmp = decodeEmbeddedArtwork(artworkBytes, maxPx = 128)
                val color = if (bmp != null) {
                    try {
                        extractAmbientColor(bmp)
                    } finally {
                        bmp.recycle()
                    }
                } else {
                    null
                }
                if (color != null) return@withContext color
            }
            if (!artworkUrl.isNullOrBlank()) {
                try {
                    val loader = SingletonImageLoader.get(context)
                    val req = ImageRequest.Builder(context)
                        .data(artworkUrl)
                        .size(96, 96)
                        .allowHardware(enable = false)
                        .build()
                    val result = loader.execute(req)
                    if (result is SuccessResult) {
                        extractAmbientColor(result.image.toBitmap())
                    } else {
                        null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
        }
    }
    return extracted ?: fallback
}
