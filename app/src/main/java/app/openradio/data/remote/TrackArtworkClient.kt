package app.openradio.data.remote

import app.openradio.domain.ArtworkCandidate
import app.openradio.domain.ArtworkMatcher
import app.openradio.domain.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface ArtworkLookup {
    data class Found(val url: String) : ArtworkLookup
    data class NoMatch(val reason: String) : ArtworkLookup
    data class Failed(val reason: String) : ArtworkLookup
}

/**
 * Looks up cover art for a track through the iTunes Search API, which needs no key. Results,
 * including misses, are cached in memory so a song repeated on air costs one request.
 */
class TrackArtworkClient(
    private val http: OkHttpClient,
    private val baseUrl: String = "https://itunes.apple.com/search",
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val cache = object : LinkedHashMap<String, ArtworkLookup>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArtworkLookup>?) = size > CACHE_SIZE
    }

    /** Returns a 600 px artwork URL, or null when the search finds no matching song. */
    suspend fun artworkFor(track: TrackInfo, country: String? = null): String? =
        (lookup(track, country) as? ArtworkLookup.Found)?.url

    /**
     * Looks up artwork for [track], distinguishing misses from network/HTTP errors.
     * When [country] is a valid 2-letter ISO code other than `US` and yields no match, retries
     * once against the `US` storefront. Final matches and misses are cached; errors are not.
     */
    suspend fun lookup(track: TrackInfo, country: String? = null): ArtworkLookup {
        if (!track.isSong) return ArtworkLookup.NoMatch("not_a_song")
        val storefront = normalizeCountry(country)
        val key = "${storefront ?: "auto"}|${track.display.lowercase(java.util.Locale.US)}"
        mutex.withLock { cache[key] }?.let { return it }

        val first = runSearch(track, storefront)
        val finalResult = when {
            first is ArtworkLookup.Failed -> return first
            first is ArtworkLookup.NoMatch && storefront != null && storefront != FALLBACK_COUNTRY -> {
                val fallback = runSearch(track, FALLBACK_COUNTRY)
                if (fallback is ArtworkLookup.Failed) return fallback
                fallback
            }
            else -> first
        }
        mutex.withLock { cache[key] = finalResult }
        return finalResult
    }

    private suspend fun runSearch(track: TrackInfo, country: String?): ArtworkLookup = try {
        search(track, country)
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        val reason = t.message?.trim()?.takeIf { it.isNotEmpty() } ?: t.javaClass.simpleName
        ArtworkLookup.Failed(reason.take(80))
    }

    private suspend fun search(track: TrackInfo, country: String?): ArtworkLookup = withContext(Dispatchers.IO) {
        val url = buildSearchUrl(track, country)
        val request = Request.Builder().url(url).header("User-Agent", RadioBrowserClient.USER_AGENT).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
            val body = response.body.string()
            val results = json.decodeFromString(SearchResponse.serializer(), body).results
            if (results.isEmpty()) return@withContext ArtworkLookup.NoMatch("empty_results")
            val candidates = results.mapNotNull { r ->
                val art = r.artworkUrl100 ?: return@mapNotNull null
                ArtworkCandidate(r.artistName.orEmpty(), r.trackName.orEmpty(), art)
            }
            val match = ArtworkMatcher.pick(track, candidates)
                ?: return@withContext ArtworkLookup.NoMatch("no_exact_match")
            ArtworkLookup.Found(ArtworkMatcher.upscale(match.artworkUrl))
        }
    }

    internal fun buildSearchUrl(track: TrackInfo, country: String?): okhttp3.HttpUrl =
        baseUrl.toHttpUrl().newBuilder().apply {
            addQueryParameter("term", "${track.artist} ${track.title}")
            addQueryParameter("media", "music")
            addQueryParameter("entity", "song")
            addQueryParameter("limit", "10")
            if (country != null) addQueryParameter("country", country)
        }.build()

    @Serializable
    private data class SearchResponse(val results: List<Result> = emptyList())

    @Serializable
    private data class Result(
        val artistName: String? = null,
        val trackName: String? = null,
        val artworkUrl100: String? = null,
    )

    companion object {
        private const val CACHE_SIZE = 200
        private const val FALLBACK_COUNTRY = "US"

        internal fun normalizeCountry(raw: String?): String? =
            raw?.trim()?.uppercase(java.util.Locale.US)?.takeIf {
                it.length == 2 && it[0] in 'A'..'Z' && it[1] in 'A'..'Z'
            }
    }
}
