package app.openradio.data.remote

import app.openradio.domain.FeedUrlNormalizer
import app.openradio.domain.PodcastSummary
import app.openradio.domain.PodcastTag
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
private data class AppleChartResponseDto(
    val feed: AppleChartFeedDto? = null,
)

@Serializable
private data class AppleChartFeedDto(
    val results: List<AppleChartResultDto> = emptyList(),
)

@Serializable
private data class AppleChartResultDto(
    val id: String = "",
    val name: String = "",
    val artistName: String? = null,
    val artworkUrl100: String? = null,
    val url: String? = null,
)

@Serializable
private data class ItunesLookupResponseDto(
    val resultCount: Int = 0,
    val results: List<ItunesLookupItemDto> = emptyList(),
)

@Serializable
private data class ItunesLookupItemDto(
    val collectionId: Long? = null,
    val trackId: Long? = null,
    val collectionName: String? = null,
    val trackName: String? = null,
    val artistName: String? = null,
    val feedUrl: String? = null,
    val artworkUrl600: String? = null,
    val artworkUrl100: String? = null,
    val artworkUrl60: String? = null,
    val collectionViewUrl: String? = null,
    val primaryGenreName: String? = null,
)

private val appleJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/**
 * Discovery client powered by Apple Podcasts public charts and batched iTunes Lookup.
 *
 * Each Top 50 or Browse genre load takes at most 2 HTTP calls (1 chart request + 1 single batched
 * `/lookup?id=...` call for all show IDs) to resolve active HTTPS publisher RSS feed URLs and
 * 600x600 artwork while staying well within Apple's ~20 calls/min rate limit.
 */
class ApplePodcastsClient(
    private val http: OkHttpClient,
    private val chartsBaseUrl: String = "https://rss.marketingtools.apple.com",
    private val itunesBaseUrl: String = "https://itunes.apple.com",
) {
    fun genres(): List<PodcastTag> = GENRES

    suspend fun top50(): List<PodcastSummary> = withContext(Dispatchers.IO) {
        val body = get("$chartsBaseUrl/api/v2/us/podcasts/top/50/podcasts.json")
        val chartItems = appleJson.decodeFromString<AppleChartResponseDto>(body).feed?.results.orEmpty()
        val ids = chartItems.mapNotNull { it.id.trim().takeIf(String::isNotEmpty) }
        if (ids.isEmpty()) return@withContext emptyList()
        val lookupById = batchLookup(ids)
        val result = mutableListOf<PodcastSummary>()
        val seenKeys = HashSet<String>()
        var rank = 1
        for (entry in chartItems) {
            val looked = lookupById[entry.id.trim()] ?: continue
            val feedUrl = looked.feedUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) } ?: continue
            val key = FeedUrlNormalizer.schemeAgnosticKey(feedUrl)
            if (!seenKeys.add(key)) continue
            val title = looked.collectionName?.trim()?.takeIf(String::isNotEmpty)
                ?: entry.name.trim().takeIf(String::isNotEmpty)
                ?: continue
            val art = looked.artworkUrl600?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                ?: looked.artworkUrl100?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                ?: entry.artworkUrl100?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
            result += PodcastSummary(
                feedUrl = feedUrl,
                title = title,
                author = looked.artistName?.trim()?.takeIf(String::isNotEmpty)
                    ?: entry.artistName?.trim()?.takeIf(String::isNotEmpty),
                description = looked.primaryGenreName?.trim()?.takeIf(String::isNotEmpty),
                artworkUrl = art,
                websiteUrl = looked.collectionViewUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                    ?: entry.url?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) },
                rank = rank++,
            )
        }
        result
    }

    suspend fun showsByGenre(genreId: String, limit: Int = 30): List<PodcastSummary> = withContext(Dispatchers.IO) {
        val cleanId = genreId.trim()
        require(cleanId.isNotEmpty() && cleanId.all(Char::isDigit)) { "Invalid Apple genre ID: $genreId" }
        val body = get("$itunesBaseUrl/us/rss/toppodcasts/limit=${limit.coerceIn(1, 50)}/genre=$cleanId/json")
        val ids = parseItunesRssIds(body)
        if (ids.isEmpty()) return@withContext emptyList()
        val lookupById = batchLookup(ids)
        val result = mutableListOf<PodcastSummary>()
        val seenKeys = HashSet<String>()
        for (id in ids) {
            val looked = lookupById[id] ?: continue
            val summary = looked.toSummary(rank = null) ?: continue
            if (seenKeys.add(FeedUrlNormalizer.schemeAgnosticKey(summary.feedUrl))) {
                result += summary
            }
        }
        result
    }

    suspend fun search(query: String, limit: Int = 25): List<PodcastSummary> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val body = get("$itunesBaseUrl/search?media=podcast&limit=${limit.coerceIn(1, 50)}&term=$encoded")
        val parsed = appleJson.decodeFromString<ItunesLookupResponseDto>(body)
        parsed.results.mapNotNull { it.toSummary(rank = null) }
            .distinctBy { FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) }
    }

    private fun batchLookup(ids: List<String>): Map<String, ItunesLookupItemDto> {
        val distinctIds = ids.distinct()
        if (distinctIds.isEmpty()) return emptyMap()
        val map = LinkedHashMap<String, ItunesLookupItemDto>(distinctIds.size)
        for (chunk in distinctIds.chunked(LOOKUP_BATCH_SIZE)) {
            val body = get("$itunesBaseUrl/lookup?id=${chunk.joinToString(",")}")
            val parsed = appleJson.decodeFromString<ItunesLookupResponseDto>(body)
            for (item in parsed.results) {
                val id = (item.collectionId ?: item.trackId)?.toString() ?: continue
                map[id] = item
            }
        }
        return map
    }

    private fun parseItunesRssIds(body: String): List<String> {
        val root = appleJson.parseToJsonElement(body).jsonObject
        val feed = root["feed"] as? JsonObject ?: return emptyList()
        val entryElem = feed["entry"] ?: return emptyList()
        val entries: List<JsonElement> = when (entryElem) {
            is JsonArray -> entryElem
            is JsonObject -> listOf(entryElem)
            else -> emptyList()
        }
        return entries.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val idObj = obj["id"] as? JsonObject ?: return@mapNotNull null
            val attrs = idObj["attributes"] as? JsonObject ?: return@mapNotNull null
            attrs["im:id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        }
    }

    private fun ItunesLookupItemDto.toSummary(rank: Int?): PodcastSummary? {
        val feed = feedUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) } ?: return null
        val title = collectionName?.trim()?.takeIf(String::isNotEmpty)
            ?: trackName?.trim()?.takeIf(String::isNotEmpty)
            ?: return null
        val art = artworkUrl600?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
            ?: artworkUrl100?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
            ?: artworkUrl60?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
        return PodcastSummary(
            feedUrl = feed,
            title = title,
            author = artistName?.trim()?.takeIf(String::isNotEmpty),
            description = primaryGenreName?.trim()?.takeIf(String::isNotEmpty),
            artworkUrl = art,
            websiteUrl = collectionViewUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) },
            rank = rank,
        )
    }

    private fun get(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", RadioBrowserClient.USER_AGENT)
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Apple Podcasts HTTP ${resp.code}")
            return resp.body.string().ifBlank { throw IOException("Empty response from Apple Podcasts") }
        }
    }

    companion object {
        const val TAG_PREFIX = "apple:"
        private const val LOOKUP_BATCH_SIZE = 50

        val GENRES: List<PodcastTag> = listOf(
            PodcastTag("${TAG_PREFIX}1489", "News", 15),
            PodcastTag("${TAG_PREFIX}1318", "Technology", 14),
            PodcastTag("${TAG_PREFIX}1303", "Comedy", 13),
            PodcastTag("${TAG_PREFIX}1488", "True Crime", 12),
            PodcastTag("${TAG_PREFIX}1324", "Society & Culture", 11),
            PodcastTag("${TAG_PREFIX}1321", "Business", 10),
            PodcastTag("${TAG_PREFIX}1533", "Science", 9),
            PodcastTag("${TAG_PREFIX}1487", "History", 8),
            PodcastTag("${TAG_PREFIX}1512", "Health & Fitness", 7),
            PodcastTag("${TAG_PREFIX}1545", "Sports", 6),
            PodcastTag("${TAG_PREFIX}1301", "Arts", 5),
            PodcastTag("${TAG_PREFIX}1304", "Education", 4),
            PodcastTag("${TAG_PREFIX}1310", "Music", 3),
            PodcastTag("${TAG_PREFIX}1309", "TV & Film", 2),
            PodcastTag("${TAG_PREFIX}1483", "Fiction", 1),
        )

        fun extractGenreId(tag: String): String? =
            tag.trim()
                .takeIf { it.startsWith(TAG_PREFIX) }
                ?.removePrefix(TAG_PREFIX)
                ?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    }
}
