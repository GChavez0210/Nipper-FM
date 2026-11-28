package app.openradio.data.remote

import app.openradio.domain.FeedLoadException
import app.openradio.domain.FeedUrlNormalizer
import app.openradio.domain.PodcastEpisode
import app.openradio.domain.PodcastFeed
import app.openradio.domain.PodcastShow
import app.openradio.domain.PodcastSummary
import app.openradio.domain.PodcastTag
import com.prof18.rssparser.RssParser
import com.prof18.rssparser.RssParserBuilder
import com.prof18.rssparser.model.RssChannel
import com.prof18.rssparser.model.RssItem
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.Charset
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
private data class GPodderTagDto(
    val tag: String = "",
    val title: String = "",
    val usage: Int = 0,
)

@Serializable
private data class GPodderPodcastDto(
    val url: String = "",
    val title: String = "",
    val author: String? = null,
    val description: String? = null,
    val subscribers: Int = 0,
    @SerialName("logo_url") val logoUrl: String? = null,
    @SerialName("scaled_logo_url") val scaledLogoUrl: String? = null,
    val website: String? = null,
)

@Serializable
private data class PodcastIndexSearchResponseDto(
    val resultCount: Int = 0,
    val results: List<PodcastIndexSearchItemDto> = emptyList(),
)

@Serializable
private data class PodcastIndexSearchItemDto(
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

private val podcastJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/** Public directory client for gPodder.net tags, shows-by-tag, and Top 50 chart. */
class GPodderClient(
    private val http: OkHttpClient,
    private val baseUrl: String = "https://gpodder.net",
) {
    suspend fun popularTags(count: Int = 30): List<PodcastTag> = withContext(Dispatchers.IO) {
        val body = get("$baseUrl/api/2/tags/${count.coerceIn(1, 100)}.json")
        val raw = podcastJson.decodeFromString<List<GPodderTagDto>>(body)
        raw.asSequence()
            .filter { it.tag.isNotBlank() }
            .filterNot { isExcludedTag(it.tag, it.title) }
            .map { dto ->
                PodcastTag(
                    tag = dto.tag.trim(),
                    title = cleanTagTitle(dto.title, dto.tag),
                    usage = dto.usage,
                )
            }
            .sortedByDescending { it.usage }
            .distinctBy { it.tag.lowercase(Locale.US) }
            .distinctBy { it.title.lowercase(Locale.US) }
            .toList()
    }

    suspend fun showsByTag(tag: String, count: Int = 40): List<PodcastSummary> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(tag.trim(), "UTF-8").replace("+", "%20")
        val body = get("$baseUrl/api/2/tag/$encoded/${count.coerceIn(1, 100)}.json")
        parsePodcastList(body, ranked = false)
    }

    /** Probes whether gPodder.net currently returns at least one valid show for [tag]. */
    suspend fun tagHasShows(tag: String): Boolean = showsByTag(tag, count = 1).isNotEmpty()

    suspend fun top50(): List<PodcastSummary> = withContext(Dispatchers.IO) {
        val body = get("$baseUrl/toplist/50.json")
        parsePodcastList(body, ranked = true)
    }

    private fun parsePodcastList(body: String, ranked: Boolean): List<PodcastSummary> {
        val raw = podcastJson.decodeFromString<List<GPodderPodcastDto>>(body)
        return raw.mapIndexedNotNull { index, dto ->
            val feedUrl = dto.url.trim()
            if (!FeedUrlNormalizer.isValidHttpUrl(feedUrl)) return@mapIndexedNotNull null
            val title = dto.title.trim().ifEmpty { feedUrl }
            val art = dto.logoUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                ?: dto.scaledLogoUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
            PodcastSummary(
                feedUrl = feedUrl,
                title = title,
                author = dto.author?.trim()?.takeIf { it.isNotEmpty() },
                description = RssFeedParser.cleanText(dto.description),
                artworkUrl = art,
                websiteUrl = dto.website?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) },
                subscribers = dto.subscribers,
                rank = if (ranked) index + 1 else null,
            )
        }
    }

    private fun get(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", RadioBrowserClient.USER_AGENT)
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("gPodder HTTP ${resp.code}")
            return resp.body.string().ifBlank { throw IOException("Empty response from gPodder") }
        }
    }

    companion object {
        private val EXCLUDED_TAGS = setOf("russian", "русский")

        private val ENGLISH_SLUG_TITLES = mapOf(
            "businessbusiness-news" to "Business News",
            "ces" to "CES",
            "education" to "Education",
            "literatur" to "Literature",
            "literature" to "Literature",
            "music" to "Music",
            "politica" to "Politics",
            "reportagen" to "Reports",
            "sceptic" to "Skeptic",
            "svensk" to "Swedish",
            "technology" to "Technology",
            "tv" to "TV",
            "wbur-fm" to "WBUR FM",
        )

        private val ACRONYMS = setOf("tv", "ces", "fm", "am", "bbc", "npr", "diy", "ai", "it", "uk", "us", "usa")

        internal fun isExcludedTag(slug: String, rawTitle: String): Boolean {
            val s = slug.trim().lowercase(Locale.US)
            val t = rawTitle.trim().lowercase(Locale.US)
            return s in EXCLUDED_TAGS || t in EXCLUDED_TAGS
        }

        internal fun cleanTagTitle(rawTitle: String, fallbackTag: String): String {
            val slugKey = fallbackTag.trim().lowercase(Locale.US)
            ENGLISH_SLUG_TITLES[slugKey]?.let { return it }

            var cleaned = rawTitle.trim().trim('"', '\'', ',', ';', '=', '.', ':', '/', '-', ' ')
            // Strip diacritics (e.g. "éducation" -> "education").
            cleaned = Normalizer.normalize(cleaned, Normalizer.Form.NFD)
                .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")

            // Extract Latin/English portion when mixed with non-Latin scripts (e.g. "科技新聞、Technology", "シェアMUSIC").
            if (cleaned.any { it.code > 127 }) {
                val latinOnly = cleaned.replace(Regex("[^A-Za-z0-9&/+'\\-\\s]+"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                cleaned = if (latinOnly.any { it in 'A'..'Z' || it in 'a'..'z' }) {
                    latinOnly
                } else {
                    fallbackTag.replace('-', ' ')
                }
            }
            if (cleaned.isBlank()) {
                cleaned = fallbackTag.replace('-', ' ')
            }
            cleaned = cleaned.replace(Regex("\\s+"), " ").trim()
            ENGLISH_SLUG_TITLES[cleaned.lowercase(Locale.US)]?.let { return it }

            return cleaned.split(" ").joinToString(" ") { word ->
                val lower = word.lowercase(Locale.US)
                when {
                    lower in ACRONYMS -> lower.uppercase(Locale.US)
                    word == "&" -> "&"
                    // Fix ALL-CAPS or odd mixed-case tokens (e.g. "BUSINESS", "INFO", "ARts").
                    word.all { !it.isLetter() || it.isUpperCase() } ||
                        (word.length >= 3 && word[0].isUpperCase() && word[1].isUpperCase() && word.any { it.isLowerCase() }) ->
                        lower.replaceFirstChar { it.titlecase(Locale.US) }
                    else -> word.replaceFirstChar { it.titlecase(Locale.US) }
                }
            }
        }
    }
}

/** Keyless podcast search backed by Podcast Index's public Apple-compatible `/search` endpoint. */
class PodcastIndexSearchClient(
    private val http: OkHttpClient,
    private val baseUrl: String = "https://api.podcastindex.org",
) {
    suspend fun search(query: String): List<PodcastSummary> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val req = Request.Builder()
            .url("$baseUrl/search?term=$encoded")
            .header("User-Agent", RadioBrowserClient.USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val body = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Podcast Index HTTP ${resp.code}")
            resp.body.string().ifBlank { throw IOException("Empty response from Podcast Index") }
        }
        val parsed = podcastJson.decodeFromString<PodcastIndexSearchResponseDto>(body)
        parsed.results.mapNotNull { item ->
            val feedUrl = item.feedUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                ?: return@mapNotNull null
            val title = item.collectionName?.trim()?.takeIf { it.isNotEmpty() }
                ?: item.trackName?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val art = item.artworkUrl600?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                ?: item.artworkUrl100?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                ?: item.artworkUrl60?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
            PodcastSummary(
                feedUrl = feedUrl,
                title = title,
                author = item.artistName?.trim()?.takeIf { it.isNotEmpty() },
                description = item.primaryGenreName?.trim()?.takeIf { it.isNotEmpty() },
                artworkUrl = art,
                websiteUrl = item.collectionViewUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) },
            )
        }.distinctBy { FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) }
    }
}

/**
 * Fetches publisher RSS/Atom feeds directly with [OkHttpClient], tracks HTTP redirects and
 * `<itunes:new-feed-url>` migrations, detects feed character encodings (HTTP header + XML prolog),
 * and parses feeds with `com.prof18.rssparser` (falling back to pure-JVM [RssFeedParser] when
 * running outside the Android XML runtime).
 */
class RssFeedClient(
    private val http: OkHttpClient,
    private val clock: () -> Long = System::currentTimeMillis,
    private val rssParser: RssParser = RssParserBuilder(callFactory = http).build(),
) {
    suspend fun fetch(feedUrl: String): PodcastFeed = withContext(Dispatchers.IO) {
        val clean = feedUrl.trim()
        if (!FeedUrlNormalizer.isValidHttpUrl(clean)) {
            throw FeedLoadException.InvalidUrl(clean)
        }
        val (canonicalUrl, xml) = executeGet(clean)
        val parsed = parseFeedXml(
            xml = xml,
            requestedUrl = clean,
            canonicalFeedUrl = FeedUrlNormalizer.normalize(canonicalUrl),
            nowMs = clock(),
        )
        // Follow `<itunes:new-feed-url>` once when a publisher migrated its RSS feed.
        val migratedUrl = parsed.newFeedUrl?.let(FeedUrlNormalizer::normalize)
        if (migratedUrl != null &&
            FeedUrlNormalizer.schemeAgnosticKey(migratedUrl) != FeedUrlNormalizer.schemeAgnosticKey(parsed.canonicalFeedUrl)
        ) {
            try {
                val (finalUrl, migratedXml) = executeGet(migratedUrl)
                parseFeedXml(
                    xml = migratedXml,
                    requestedUrl = clean,
                    canonicalFeedUrl = FeedUrlNormalizer.normalize(finalUrl),
                    nowMs = clock(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                parsed
            }
        } else {
            parsed
        }
    }

    private suspend fun parseFeedXml(
        xml: String,
        requestedUrl: String,
        canonicalFeedUrl: String,
        nowMs: Long,
    ): PodcastFeed {
        val trimmed = xml.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmed.isEmpty()) {
            throw FeedLoadException.MalformedFeed("Feed response was empty.")
        }
        if (trimmed.startsWith("<!DOCTYPE html", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true)
        ) {
            throw FeedLoadException.MalformedFeed("URL returned a web page instead of an RSS feed.")
        }

        val profParsed = try {
            val channel = rssParser.parse(trimmed)
            mapRssChannel(
                channel = channel,
                requestedUrl = requestedUrl,
                canonicalFeedUrl = canonicalFeedUrl,
                nowMs = nowMs,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (profParsed != null) return profParsed

        return RssFeedParser.parse(
            xml = trimmed,
            requestedUrl = requestedUrl,
            canonicalFeedUrl = canonicalFeedUrl,
            nowMs = nowMs,
        )
    }

    private fun executeGet(url: String): Pair<String, String> {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", RadioBrowserClient.USER_AGENT)
            .header("Accept", "application/rss+xml, application/xml, text/xml;q=0.9, */*;q=0.8")
            .build()
        try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw FeedLoadException.HttpError(resp.code, resp.message.ifBlank { "error" })
                }
                val finalUrl = resp.request.url.toString()
                val body = resp.body
                val bytes = body.bytes()
                if (bytes.isEmpty()) throw FeedLoadException.MalformedFeed("Empty RSS body")
                val charset = detectCharset(bytes, body.contentType()?.charset())
                return finalUrl to String(bytes, charset)
            }
        } catch (e: FeedLoadException) {
            throw e
        } catch (e: IOException) {
            throw FeedLoadException.NetworkError("Couldn't reach feed: ${e.message ?: "network error"}", e)
        }
    }

    companion object {
        private val XML_ENCODING_REGEX = Regex("""<\?xml[^>]*encoding\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val AUDIO_EXT_REGEX = Regex("""\.(mp3|m4a|aac|ogg|oga|opus|wav|flac|mp4)(\?.*)?$""", RegexOption.IGNORE_CASE)

        internal fun detectCharset(bytes: ByteArray, headerCharset: Charset?): Charset {
            if (headerCharset != null) return headerCharset
            // Detect UTF-16 BOMs first.
            if (bytes.size >= 2) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                if (b0 == 0xFE && b1 == 0xFF) return Charsets.UTF_16BE
                if (b0 == 0xFF && b1 == 0xFE) return Charsets.UTF_16LE
            }
            val headLen = minOf(bytes.size, 256)
            val headAscii = String(bytes, 0, headLen, Charsets.ISO_8859_1)
            val declared = XML_ENCODING_REGEX.find(headAscii)?.groupValues?.getOrNull(1)?.trim()
            if (!declared.isNullOrEmpty()) {
                runCatching { return Charset.forName(declared) }
            }
            return Charsets.UTF_8
        }

        internal fun mapRssChannel(
            channel: RssChannel,
            requestedUrl: String,
            canonicalFeedUrl: String,
            nowMs: Long,
        ): PodcastFeed {
            val showTitle = channel.title?.trim()?.takeIf(String::isNotEmpty)
                ?: throw FeedLoadException.MalformedFeed("Podcast feed is missing a show title.")
            val itunes = channel.itunesChannelData
            val showArt = itunes?.image?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                ?: channel.image?.url?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
            val showAuthor = itunes?.author?.trim()?.takeIf(String::isNotEmpty)
                ?: itunes?.owner?.name?.trim()?.takeIf(String::isNotEmpty)
            val showDesc = RssFeedParser.cleanText(
                itunes?.summary?.takeIf(String::isNotBlank)
                    ?: channel.description?.takeIf(String::isNotBlank)
                    ?: itunes?.subtitle,
            )
            val showLink = channel.link?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
            val newFeed = itunes?.newsFeedUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }

            val show = PodcastShow(
                feedUrl = canonicalFeedUrl,
                title = showTitle,
                author = showAuthor,
                description = showDesc,
                artworkUrl = showArt,
                websiteUrl = showLink,
                lastRefreshedAt = nowMs,
            )

            val episodes = channel.items.mapNotNull { item ->
                val (audioUrl, mimeType) = resolveAudio(item) ?: return@mapNotNull null
                val epTitle = item.title?.trim()?.takeIf(String::isNotEmpty) ?: "Untitled episode"
                val epId = item.guid?.trim()?.takeIf(String::isNotEmpty) ?: audioUrl
                val itemItunes = item.itunesItemData
                PodcastEpisode(
                    feedUrl = canonicalFeedUrl,
                    episodeId = epId,
                    title = epTitle,
                    description = RssFeedParser.cleanText(
                        itemItunes?.summary?.takeIf(String::isNotBlank)
                            ?: item.description?.takeIf(String::isNotBlank)
                            ?: item.content?.takeIf(String::isNotBlank)
                            ?: itemItunes?.subtitle,
                    ),
                    audioUrl = audioUrl,
                    mimeType = mimeType,
                    durationMs = RssFeedParser.parseDurationMs(itemItunes?.duration),
                    publishedAtMs = RssFeedParser.parseDateMs(item.pubDate),
                    artworkUrl = itemItunes?.image?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                        ?: item.image?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
                        ?: showArt,
                )
            }.distinctBy { it.episodeId }

            return PodcastFeed(
                requestedUrl = requestedUrl,
                canonicalFeedUrl = canonicalFeedUrl,
                show = show,
                episodes = episodes,
                newFeedUrl = newFeed,
            )
        }

        private fun resolveAudio(item: RssItem): Pair<String, String?>? {
            var bestUrl: String? = null
            var bestMime: String? = null
            var bestPriority = 0

            fun consider(url: String?, mime: String?, medium: String? = null) {
                val clean = url?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) } ?: return
                val m = mime?.trim()?.lowercase(Locale.US)
                if (m != null && (m.startsWith("image/") || m.startsWith("text/"))) return
                val priority = when {
                    m?.startsWith("audio/") == true || medium.equals("audio", ignoreCase = true) -> 3
                    AUDIO_EXT_REGEX.containsMatchIn(clean) && (m == null || !m.startsWith("video/")) -> 2
                    m == null || m == "application/octet-stream" -> 1
                    else -> 0
                }
                if (priority > bestPriority) {
                    bestUrl = clean
                    bestMime = mime?.trim()?.takeIf(String::isNotEmpty)
                    bestPriority = priority
                }
            }

            item.rawEnclosure?.let { consider(it.url, it.type) }
            item.audio?.let { consider(it, "audio/mpeg") }
            item.rawMediaContents.forEach { consider(it.url, it.type, it.medium) }

            return bestUrl?.let { it to bestMime }
        }
    }
}
