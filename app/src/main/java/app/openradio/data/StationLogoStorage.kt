package app.openradio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Stores user-picked custom station logos in app-private storage (`filesDir/station_logos`) and
 * converts between local `file://` URIs and backup-safe base64 data URIs.
 */
class StationLogoStorage(private val rootDir: File) {
    private val logosDir: File get() = File(rootDir, "station_logos").apply { mkdirs() }

    /**
     * Copies and downscales an image picked from [sourceUri] into app-private storage, returning
     * its `file://` URI string.
     */
    suspend fun importFromUri(context: Context, stationId: String, sourceUri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(sourceUri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while (bounds.outWidth / sample > MAX_DIM * 2 || bounds.outHeight / sample > MAX_DIM * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(sourceUri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return@runCatching null

            val scaled = scaleDownIfNeeded(decoded)
            if (scaled !== decoded) decoded.recycle()

            val hasAlpha = scaled.hasAlpha()
            val ext = if (hasAlpha) "png" else "jpg"
            val bytes = ByteArrayOutputStream().use { out ->
                if (hasAlpha) {
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                } else {
                    scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
                }
                out.toByteArray()
            }
            scaled.recycle()

            writeBytes(stationId, ext, bytes)
        }.getOrNull()
    }

    /**
     * Encodes [customLogoUrl] for inclusion in a backup payload.
     * Returns `(remoteUrl, base64DataUri)`: HTTP(S) URLs stay as URLs; local `file://` images
     * are embedded as `data:image/<ext>;base64,...`.
     */
    fun encodeForBackup(customLogoUrl: String?): Pair<String?, String?> {
        val clean = customLogoUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null to null
        if (isRemoteUrl(clean)) return clean to null
        val file = localFileFor(clean) ?: return null to null
        if (!file.isFile || file.length() <= 0L || file.length() > MAX_BACKUP_LOGO_BYTES) return null to null
        val mime = when (file.extension.lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        val b64 = Base64.getEncoder().encodeToString(file.readBytes())
        return null to "data:$mime;base64,$b64"
    }

    /**
     * Restores a custom logo from a backup record: decodes embedded [customLogoData] into
     * app-private storage, or keeps a valid HTTP(S) [customLogoUrl].
     */
    fun restoreFromBackup(stationId: String, customLogoUrl: String?, customLogoData: String?): String? {
        if (!customLogoData.isNullOrBlank()) {
            val parsed = parseDataUri(customLogoData)
            if (parsed != null) {
                val (ext, bytes) = parsed
                if (bytes.isNotEmpty() && bytes.size <= MAX_BACKUP_LOGO_BYTES) {
                    return writeBytes(stationId, ext, bytes)
                }
            }
        }
        val cleanUrl = customLogoUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (isRemoteUrl(cleanUrl)) cleanUrl else null
    }

    /** Deletes a local logo file managed by this storage when the user clears or replaces it. */
    fun deleteIfManaged(customLogoUrl: String?) {
        val file = localFileFor(customLogoUrl) ?: return
        val canonicalDir = runCatching { logosDir.canonicalFile }.getOrNull() ?: return
        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return
        if (canonicalFile.parentFile == canonicalDir) {
            runCatching { canonicalFile.delete() }
        }
    }

    private fun writeBytes(stationId: String, ext: String, bytes: ByteArray): String {
        val hash = sha256(stationId)
        // Remove any previous extension variant for the same station so stale files don't linger.
        listOf("png", "jpg", "webp").forEach { oldExt ->
            if (oldExt != ext) File(logosDir, "$hash.$oldExt").delete()
        }
        val target = File(logosDir, "$hash.$ext")
        target.writeBytes(bytes)
        return target.toURI().toString()
    }

    private fun localFileFor(uriString: String?): File? {
        val s = uriString?.trim() ?: return null
        if (!s.startsWith("file:", ignoreCase = true)) return null
        return runCatching { File(java.net.URI(s)) }.getOrNull()
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= MAX_DIM) return bitmap
        val ratio = MAX_DIM.toFloat() / maxSide.toFloat()
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return bitmap.scale(w, h)
    }

    companion object {
        private const val MAX_DIM = 512
        private const val MAX_BACKUP_LOGO_BYTES = 1024 * 1024 // 1 MB safety cap per logo

        fun isRemoteUrl(url: String): Boolean {
            val trimmed = url.trim()
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return false
            }
            val afterScheme = trimmed.substringAfter("://")
            return afterScheme.contains('.') || afterScheme.startsWith("localhost") || afterScheme.contains(':')
        }

        internal fun parseDataUri(dataUri: String): Pair<String, ByteArray>? {
            val trimmed = dataUri.trim()
            if (!trimmed.startsWith("data:image/", ignoreCase = true)) return null
            val comma = trimmed.indexOf(',')
            if (comma <= 0) return null
            val header = trimmed.substring(5, comma).lowercase()
            if (!header.endsWith(";base64")) return null
            val mime = header.removeSuffix(";base64")
            val ext = when (mime) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/jpeg", "image/jpg" -> "jpg"
                else -> return null
            }
            val payload = trimmed.substring(comma + 1).replace(Regex("\\s+"), "")
            val bytes = runCatching { Base64.getDecoder().decode(payload) }.getOrNull() ?: return null
            return ext to bytes
        }

        private fun sha256(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(32)
    }
}
