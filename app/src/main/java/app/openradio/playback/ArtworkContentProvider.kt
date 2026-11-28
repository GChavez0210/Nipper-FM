package app.openradio.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

/**
 * Read-only [ContentProvider] exposing two safe artwork endpoints to Android Auto, SystemUI
 * media notifications, and the lock screen:
 *
 * - `content://<pkg>.artwork/default` → bundled `R.drawable.nipper_fm_logo` fallback
 * - `content://<pkg>.artwork/logo/<fileName>` → user-picked custom station logo inside
 *   `filesDir/station_logos` (path-validated, read-only)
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

    private fun ensureDefaultLogoFile(ctx: Context): File {
        val file = File(ctx.cacheDir, DEFAULT_LOGO_CACHE_FILE)
        if (file.isFile && file.length() > 0L) return file
        synchronized(DEFAULT_FILE_LOCK) {
            if (file.isFile && file.length() > 0L) return file
            val tmp = File(ctx.cacheDir, "$DEFAULT_LOGO_CACHE_FILE.tmp")
            val bmp = BitmapFactory.decodeResource(ctx.resources, R.drawable.nipper_fm_logo)
                ?: throw FileNotFoundException("Bundled logo resource unavailable")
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
        private const val LOGOS_DIR_NAME = "station_logos"
        private const val DEFAULT_LOGO_CACHE_FILE = "nipper_fm_logo_artwork.png"
        private val SAFE_FILE_NAME = Regex("^[A-Za-z0-9._-]+$")
        private val DEFAULT_FILE_LOCK = Any()

        @Volatile
        var authority: String = "app.nipperfm.artwork"

        fun defaultLogoUri(auth: String = authority): Uri =
            "content://$auth/$PATH_DEFAULT".toUri()

        fun localLogoUri(fileName: String, auth: String = authority): Uri =
            "content://$auth/$PATH_LOGO/$fileName".toUri()

        fun isDefaultLogoUri(uriString: String?): Boolean {
            val s = uriString?.trim() ?: return false
            return s.startsWith("content://") && s.endsWith(".artwork/$PATH_DEFAULT")
        }

        /**
         * Converts a station or podcast artwork URL into a URI readable by external Media3 clients
         * (notification, lock screen, Android Auto):
         * - HTTP(S) and `content://` URLs pass through unchanged.
         * - Local `file://` logos stored inside `station_logos/` become `content://<pkg>.artwork/logo/<name>`.
         * - Missing/blank URLs fall back to `content://<pkg>.artwork/default` (the Nipper logo).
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
    }
}

/**
 * Media3 [BitmapLoader] decorator that falls back to the Nipper FM logo whenever metadata has no
 * artwork or a remote/embedded artwork image fails to load or decode.
 */
@OptIn(UnstableApi::class)
class FallbackArtworkBitmapLoader(
    context: Context,
    private val delegate: BitmapLoader,
) : BitmapLoader {
    private val appContext = context.applicationContext
    private val fallbackBitmap: Bitmap by lazy {
        BitmapFactory.decodeResource(appContext.resources, R.drawable.nipper_fm_logo)
            ?: createBitmap(1, 1)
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
