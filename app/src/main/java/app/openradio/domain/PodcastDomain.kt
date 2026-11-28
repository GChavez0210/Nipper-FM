package app.openradio.domain

import java.net.URI
import kotlinx.serialization.Serializable

/** A discovery tag returned by gPodder.net. */
@Serializable
data class PodcastTag(
    val tag: String,
    val title: String,
    val usage: Int = 0,
)

/** A podcast listing from gPodder.net (Browse / Top 50) or Podcast Index keyless search. */
@Serializable
data class PodcastSummary(
    val feedUrl: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val artworkUrl: String? = null,
    val websiteUrl: String? = null,
    val subscribers: Int = 0,
    val rank: Int? = null,
)

/** A followed or loaded podcast show (keyed by its canonical RSS [feedUrl]). */
@Serializable
data class PodcastShow(
    val feedUrl: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val artworkUrl: String? = null,
    val websiteUrl: String? = null,
    val followedAt: Long? = null,
    val lastRefreshedAt: Long? = null,
)

/** A single podcast episode parsed from a publisher RSS feed. */
@Serializable
data class PodcastEpisode(
    val feedUrl: String,
    val episodeId: String,
    val title: String,
    val description: String? = null,
    val audioUrl: String,
    val mimeType: String? = null,
    val durationMs: Long = 0L,
    val publishedAtMs: Long = 0L,
    val artworkUrl: String? = null,
)

/** Stored listening progress for a podcast episode (independent of directory rankings). */
data class EpisodeProgress(
    val feedUrl: String,
    val episodeId: String,
    val title: String,
    val showTitle: String,
    val audioUrl: String,
    val artworkUrl: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false,
    val lastPlayedAt: Long = 0L,
) {
    val effectiveDurationMs: Long get() = durationMs.coerceAtLeast(positionMs)

    val progressFraction: Float
        get() = when {
            completed -> 1f
            durationMs > 0L -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

/** Result of parsing a publisher RSS feed. */
@Serializable
data class PodcastFeed(
    val requestedUrl: String,
    val canonicalFeedUrl: String,
    val show: PodcastShow,
    val episodes: List<PodcastEpisode>,
    val newFeedUrl: String? = null,
)

/** Metadata carried through Media3 for an actively playing podcast episode. */
data class PodcastEpisodePlayback(
    val feedUrl: String,
    val episodeId: String,
    val title: String,
    val showTitle: String,
    val author: String? = null,
    val audioUrl: String,
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
)

/** Typed failures when fetching or parsing a publisher RSS feed. */
sealed class FeedLoadException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class InvalidUrl(url: String) : FeedLoadException("Enter a valid http:// or https:// RSS feed URL: $url")
    class HttpError(val code: Int, message: String) : FeedLoadException("Feed server returned HTTP $code ($message)")
    class NetworkError(message: String, cause: Throwable? = null) : FeedLoadException(message, cause)
    class MalformedFeed(message: String, cause: Throwable? = null) : FeedLoadException(message, cause)
}

/**
 * Normalizes RSS feed URLs for duplicate-follow checks and alias lookup without breaking query
 * parameters (some publisher feeds like NPR use `?id=...`).
 */
object FeedUrlNormalizer {
    fun isValidHttpUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val host = uri.host ?: return false
        return host.contains('.') || host.equals("localhost", ignoreCase = true) || host.all { it.isDigit() || it == '.' }
    }

    /**
     * Canonical comparison key: lowercases scheme & host, strips default ports (`:80` / `:443`),
     * removes trailing slashes on non-root paths (and empty root slash), drops `#fragment`.
     */
    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed.trimEnd('/')
        val scheme = uri.scheme?.lowercase() ?: return trimmed.trimEnd('/')
        val host = uri.host?.lowercase() ?: return trimmed.trimEnd('/')
        val port = when {
            uri.port == -1 -> ""
            scheme == "http" && uri.port == 80 -> ""
            scheme == "https" && uri.port == 443 -> ""
            else -> ":${uri.port}"
        }
        val path = (uri.rawPath ?: "").trimEnd('/')
        val query = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: ""
        return "$scheme://$host$port$path$query"
    }

    /** Comparison key that ignores `http` vs `https` so scheme upgrades don't create duplicates. */
    fun schemeAgnosticKey(raw: String): String =
        normalize(raw).removePrefix("https://").removePrefix("http://")
}
