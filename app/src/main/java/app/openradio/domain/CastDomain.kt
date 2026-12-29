package app.openradio.domain

import java.util.Locale

/**
 * Pure capability flags derived from the current playback output (phone audio vs. remote Cast)
 * and content type (live radio vs. podcast). Used to gate phone-only controls such as equalizer,
 * live FFT spectrum, per-station volume trim, sleep fade-out, and on-device live rewind.
 */
data class OutputCapabilities(
    val isCastingRemote: Boolean = false,
    val isPodcast: Boolean = false,
    val seekableLive: Boolean = false,
    val timeShiftActive: Boolean = false,
) {
    val canUseEqualizer: Boolean get() = !isCastingRemote
    val canUseSpectrum: Boolean get() = !isCastingRemote
    val canUseVolumeTrim: Boolean get() = !isCastingRemote
    val canTimeShiftLive: Boolean get() = !isPodcast && !isCastingRemote && (seekableLive || timeShiftActive)
    val supportsSleepFadeOut: Boolean get() = !isCastingRemote
}

enum class CastErrorReason {
    SessionStartFailed,
    HlsBlocked,
    PlainHttpBlocked,
    FormatNotSupported,
    Unreachable,
    Generic,
}

/**
 * Actionable Cast error surfaced in Now Playing when a Cast receiver rejects a stream or fails
 * during transfer.
 */
data class CastErrorDetail(
    val title: String,
    val message: String,
    val canPlayOnPhone: Boolean,
    val canTryAlternateFeed: Boolean,
    val reason: CastErrorReason? = null,
    val targetName: String? = null,
    val codecNote: String? = null,
    val isPodcast: Boolean = false,
    val restoredToPhone: Boolean = false,
)

/**
 * Stream inspection and MIME inference rules for the Google Cast Default Media Receiver.
 *
 * The receiver fetches stream URLs directly on the Cast device's network:
 * - HLS playlists are fetched via XHR/Fetch and require HTTPS plus CORS headers.
 * - Progressive Icecast/Shoutcast MP3 and AAC streams use the receiver's media pipeline, which
 *   prefers HTTPS (plain HTTP may be blocked as mixed content depending on receiver firmware) and
 *   needs an explicit MIME type.
 * - Non-HTTP(S) artwork URIs (`content://`, `file://`) are unreachable from the receiver and must
 *   never be sent as Cast WebImage URLs.
 */
object CastStreamSupport {
    const val MIME_HLS = "application/x-mpegURL"
    const val MIME_MP3 = "audio/mpeg"
    const val MIME_AAC = "audio/aac"
    const val MIME_MP4_AUDIO = "audio/mp4"
    const val MIME_OGG = "audio/ogg"
    const val MIME_FLAC = "audio/flac"
    const val MIME_WAV = "audio/wav"

    /**
     * Maximum queue items transferred in a single Cast LOAD payload so customData stays safely
     * beneath the Cast media namespace 64 KB message limit.
     */
    const val MAX_CAST_QUEUE_ITEMS = 10

    fun isPublicHttpUrl(url: String?): Boolean {
        val clean = url?.trim() ?: return false
        return clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true)
    }

    fun isPlainHttp(url: String?): Boolean =
        url?.trim()?.startsWith("http://", ignoreCase = true) == true

    fun isHlsStream(url: String?, isHlsFlag: Boolean = false, mimeType: String? = null): Boolean {
        if (isHlsFlag) return true
        if (mimeType != null && (mimeType.equals(MIME_HLS, ignoreCase = true) ||
                mimeType.equals("application/vnd.apple.mpegurl", ignoreCase = true))
        ) return true
        val path = url?.substringBefore('?')?.substringBefore('#')?.lowercase(Locale.ROOT).orEmpty()
        return path.endsWith(".m3u8") || path.contains(".m3u8/")
    }

    /**
     * Infers a valid MIME type for Cast `MediaInfo.contentType` from explicit metadata, directory
     * codec tags, and stream URL extensions. Always returns a non-blank MIME type because Cast
     * receivers require `contentType` for progressive and HLS audio streams.
     */
    fun inferMimeType(
        url: String,
        explicitMime: String? = null,
        codec: String? = null,
        isHls: Boolean = false,
    ): String {
        val cleanExplicit = explicitMime?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanExplicit != null) return cleanExplicit
        if (isHlsStream(url, isHls)) return MIME_HLS

        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val normCodec = codec?.trim()?.uppercase(Locale.ROOT).orEmpty()

        return when {
            path.endsWith(".m4a") || path.endsWith(".mp4") || normCodec == "MP4" || normCodec == "M4A" -> MIME_MP4_AUDIO
            path.endsWith(".aac") || path.endsWith(".aacp") ||
                normCodec.contains("AAC") || normCodec.contains("MP4A") -> MIME_AAC
            path.endsWith(".flac") || normCodec == "FLAC" -> MIME_FLAC
            path.endsWith(".ogg") || path.endsWith(".oga") || path.endsWith(".opus") ||
                normCodec == "OGG" || normCodec == "VORBIS" || normCodec == "OPUS" -> MIME_OGG
            path.endsWith(".wav") || normCodec == "WAV" -> MIME_WAV
            path.endsWith(".mp3") || normCodec == "MP3" || normCodec.contains("MPEG") -> MIME_MP3
            else -> MIME_MP3
        }
    }

    /**
     * Slices a playback queue around [currentIndex] to at most [maxItems] so Cast queue loads stay
     * well within the Cast 64 KB message payload limit while keeping prev/next working.
     */
    fun <T> sliceQueueForCast(
        items: List<T>,
        currentIndex: Int,
        maxItems: Int = MAX_CAST_QUEUE_ITEMS,
    ): Pair<List<T>, Int> {
        if (items.isEmpty()) return emptyList<T>() to 0
        val safeIndex = currentIndex.coerceIn(0, items.lastIndex)
        if (items.size <= maxItems) return items to safeIndex
        val half = maxItems / 2
        val start = (safeIndex - half).coerceIn(0, items.size - maxItems)
        val end = (start + maxItems).coerceAtMost(items.size)
        return items.subList(start, end) to (safeIndex - start)
    }
}

/**
 * Classifies Cast receiver load/playback errors into clear, actionable explanations.
 *
 * Cast detailed error code reference:
 * - 100..199: media / decode / source / manifest errors (102=network, 103=decode, 104=src not supported,
 *   110=generic load error)
 * - 200..299: media format / codec / demux errors
 * - 300..399: HLS / DASH / manifest & segment HTTP/CORS load failures
 */
object CastFailureClassifier {
    fun describe(
        deviceName: String?,
        streamUrl: String?,
        isHls: Boolean,
        codec: String?,
        isPodcast: Boolean,
        detailedErrorCode: Int?,
        reason: String?,
        restoredToPhone: Boolean,
    ): CastErrorDetail {
        val target = deviceName?.takeIf { it.isNotBlank() } ?: "Cast device"
        val plainHttp = CastStreamSupport.isPlainHttp(streamUrl)
        val hls = CastStreamSupport.isHlsStream(streamUrl, isHls)
        val normCodec = codec?.trim()?.uppercase(Locale.ROOT)
        val code = detailedErrorCode ?: 0
        val suffix = if (restoredToPhone) " Playback resumed on this phone." else ""

        var errorReason = CastErrorReason.Generic
        var codecNoteValue: String? = null
        val (title, body) = when {
            reason.equals("SESSION_START_FAILED", ignoreCase = true) -> {
                errorReason = CastErrorReason.SessionStartFailed
                "Couldn't connect to $target" to
                    "Make sure your phone and $target are on the same Wi-Fi network, then try again.$suffix"
            }
            hls && (code in 300..399 || code == 102 || code == 104 || code == 110 || code == 0) -> {
                errorReason = CastErrorReason.HlsBlocked
                "Cast couldn't load this HLS stream" to
                    "$target couldn't fetch this HLS feed directly—many broadcasters restrict Cast access with CORS headers or plain HTTP.$suffix"
            }
            plainHttp -> {
                errorReason = CastErrorReason.PlainHttpBlocked
                "Cast blocked this plain HTTP stream" to
                    "$target couldn't load this unencrypted http:// stream directly. Try an HTTPS alternate feed or listen on your phone.$suffix"
            }
            code == 103 || code == 104 || code in 200..299 ||
                reason.equals("NOT_SUPPORTED", ignoreCase = true) -> {
                errorReason = CastErrorReason.FormatNotSupported
                val cleanCodec = normCodec?.takeIf { it.isNotEmpty() && it != "UNKNOWN" }
                codecNoteValue = cleanCodec
                val codecNote = cleanCodec?.let { " ($it)" } ?: ""
                "Stream format not supported on Cast" to
                    "$target couldn't decode this audio stream$codecNote. Some Shoutcast v1, Opus, Ogg, or FLAC feeds only play directly on the phone.$suffix"
            }
            code == 102 || code in 300..399 -> {
                errorReason = CastErrorReason.Unreachable
                "Cast device couldn't reach stream" to
                    "$target couldn't connect to the ${if (isPodcast) "episode" else "broadcaster's"} server. Check the server or try again.$suffix"
            }
            else -> {
                errorReason = CastErrorReason.Generic
                "Couldn't cast to $target" to
                    "$target failed to load this ${if (isPodcast) "episode" else "station"}. The stream may require redirects, headers, or a codec the Cast receiver doesn't support.$suffix"
            }
        }

        return CastErrorDetail(
            title = title,
            message = body,
            canPlayOnPhone = !restoredToPhone,
            canTryAlternateFeed = !isPodcast,
            reason = errorReason,
            targetName = deviceName?.takeIf { it.isNotBlank() },
            codecNote = codecNoteValue,
            isPodcast = isPodcast,
            restoredToPhone = restoredToPhone,
        )
    }
}
