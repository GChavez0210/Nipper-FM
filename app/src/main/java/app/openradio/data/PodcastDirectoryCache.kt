package app.openradio.data

import app.openradio.domain.PodcastFeed
import app.openradio.domain.PodcastSummary
import app.openradio.domain.PodcastTag
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CachedSnapshot<T>(
    val updatedAtMs: Long,
    val data: T,
)

/**
 * On-device JSON cache for Browse tags, Browse tag show lists, Top 50, and parsed RSS feeds.
 * Each source is stored in its own file so an outage in one source preserves every other source's
 * last successful results.
 */
class PodcastDirectoryCache(
    rootDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val staleAfterMs: Long = DEFAULT_STALE_MS,
    private val searchTtlMs: Long = DEFAULT_SEARCH_TTL_MS,
) {
    private val dir = File(rootDir, "podcast_cache")
    private val json = Json { ignoreUnknownKeys = true }

    fun isStale(updatedAtMs: Long): Boolean = (clock() - updatedAtMs) >= staleAfterMs
    fun isSearchFresh(updatedAtMs: Long): Boolean = (clock() - updatedAtMs) < searchTtlMs

    fun readTags(): CachedSnapshot<List<PodcastTag>>? = readFile(File(dir, TAGS_CACHE_FILE))
    fun writeTags(tags: List<PodcastTag>): CachedSnapshot<List<PodcastTag>> =
        writeFile(File(dir, TAGS_CACHE_FILE), tags)

    fun readTop50(): CachedSnapshot<List<PodcastSummary>>? = readFile(File(dir, TOP50_CACHE_FILE))
    fun writeTop50(shows: List<PodcastSummary>): CachedSnapshot<List<PodcastSummary>> =
        writeFile(File(dir, TOP50_CACHE_FILE), shows)

    fun readTagShows(tag: String): CachedSnapshot<List<PodcastSummary>>? =
        readFile(File(dir, "tag_${hash(tag.lowercase())}.json"))

    fun writeTagShows(tag: String, shows: List<PodcastSummary>): CachedSnapshot<List<PodcastSummary>> =
        writeFile(File(dir, "tag_${hash(tag.lowercase())}.json"), shows)

    /** Lists tag keys that have previously been cached (for background refresh). */
    fun readCachedTagKeys(): List<String> =
        readFile<List<String>>(File(dir, "cached_tag_keys.json"))?.data.orEmpty()

    @Synchronized
    fun rememberCachedTagKey(tag: String) {
        val existing = readCachedTagKeys()
        val updated = (listOf(tag) + existing).distinctBy { it.lowercase() }.take(MAX_REMEMBERED_TAGS)
        writeFile(File(dir, "cached_tag_keys.json"), updated)
    }

    fun readSearch(query: String): CachedSnapshot<List<PodcastSummary>>? {
        val key = normalizeSearchKey(query)
        if (key.isEmpty()) return null
        return readFile(File(dir, "search_${hash(key)}.json"))
    }

    fun writeSearch(query: String, results: List<PodcastSummary>): CachedSnapshot<List<PodcastSummary>> {
        val key = normalizeSearchKey(query)
        if (key.isEmpty()) return CachedSnapshot(clock(), results)
        return writeFile(File(dir, "search_${hash(key)}.json"), results)
    }

    fun readFeed(canonicalFeedUrl: String): CachedSnapshot<PodcastFeed>? =
        readFile(File(dir, "feed_${hash(canonicalFeedUrl)}.json"))

    fun writeFeed(feed: PodcastFeed): CachedSnapshot<PodcastFeed> =
        writeFile(File(dir, "feed_${hash(feed.canonicalFeedUrl)}.json"), feed)

    private inline fun <reified T> readFile(file: File): CachedSnapshot<T>? = runCatching {
        if (!file.isFile) return null
        json.decodeFromString<CachedSnapshot<T>>(file.readText())
    }.getOrNull()

    private inline fun <reified T> writeFile(file: File, data: T): CachedSnapshot<T> {
        val snap = CachedSnapshot(updatedAtMs = clock(), data = data)
        runCatching {
            Files.createDirectories(dir.toPath())
            val tmp = Files.createTempFile(dir.toPath(), file.name, ".tmp")
            try {
                Files.write(tmp, json.encodeToString(snap).toByteArray(Charsets.UTF_8))
                Files.move(tmp, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(tmp)
            }
        }
        return snap
    }

    private fun normalizeSearchKey(query: String): String =
        query.trim().lowercase().replace(Regex("\\s+"), " ")

    private fun hash(key: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)

    companion object {
        const val DEFAULT_STALE_MS = 12L * 60 * 60 * 1000 // 12 hours
        const val DEFAULT_SEARCH_TTL_MS = 20L * 60 * 1000 // 20 minutes
        private const val TAGS_CACHE_FILE = "tags_apple_v4.json"
        private const val TOP50_CACHE_FILE = "top50_v2.json"
        private const val MAX_REMEMBERED_TAGS = 6
    }
}
