package app.openradio.ui.sleep

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Square cover art for a sleep sound: the sound's tile gradient with its icon in the center,
 * matching the Sleep sounds grid. Used as the media session artwork, so the notification,
 * lock screen, and system media controls show the sound that is actually playing.
 */
internal object SleepSoundArtwork {
    const val SIZE_PX = 512
    // Small enough to survive the wide center crop of the system media player.
    private const val ICON_FRACTION = 0.34f
    private val cache = ConcurrentHashMap<String, ByteArray>()

    /** JPEG bytes for [soundId], rendered once per process and then cached. */
    fun jpegFor(soundId: String): ByteArray? = cache[soundId] ?: runCatching {
        val bitmap = render(soundId, SIZE_PX)
        try {
            ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()?.also { cache[soundId] = it }

    fun render(soundId: String, sizePx: Int): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val size = sizePx.toFloat()
        // Media surfaces are dark, so always use the dark-theme palette.
        val (top, bottom) = sleepMoodColors(soundId, dark = true)
        canvas.drawRect(
            0f, 0f, size, size,
            Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, size, top.toArgb(), bottom.toArgb(), Shader.TileMode.CLAMP)
            },
        )
        val icon = iconForSound(soundId)
        val iconPx = size * ICON_FRACTION
        canvas.withTranslation((size - iconPx) / 2f, (size - iconPx) / 2f) {
            scale(iconPx / icon.viewportWidth, iconPx / icon.viewportHeight)
            drawNode(this, icon.root, sleepIconTint(soundId, dark = true).toArgb())
        }
        return bitmap
    }

    private fun drawNode(canvas: Canvas, node: VectorNode, tint: Int) {
        when (node) {
            is VectorGroup -> {
                canvas.withSave {
                    translate(node.translationX + node.pivotX, node.translationY + node.pivotY)
                    rotate(node.rotation)
                    scale(node.scaleX, node.scaleY)
                    translate(-node.pivotX, -node.pivotY)
                    node.forEach { drawNode(this, it, tint) }
                }
            }
            is VectorPath -> {
                // Material icons are filled shapes; the tint replaces the fill, as Icon() does.
                if (node.fill == null) return
                val path = PathParser().addPathNodes(node.pathData).toPath().apply {
                    fillType = node.pathFillType
                }.asAndroidPath()
                val alpha = (node.fillAlpha.coerceIn(0f, 1f) * 255).toInt()
                canvas.drawPath(
                    path,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = tint
                        this.alpha = alpha
                        style = Paint.Style.FILL
                    },
                )
            }
        }
    }
}
