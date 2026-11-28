package app.openradio.data.remote

import app.openradio.domain.FeedLoadException
import app.openradio.domain.FeedUrlNormalizer
import app.openradio.domain.PodcastEpisode
import app.openradio.domain.PodcastFeed
import app.openradio.domain.PodcastShow
import java.io.StringReader
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/**
 * Pure-JVM & Android SAX parser for podcast RSS 2.0 (and basic Atom) feeds.
 * Extracts show metadata, `<itunes:new-feed-url>` redirects, and episode audio enclosures.
 */
object RssFeedParser {
    private val INLINE_TAG_REGEX = Regex("</?(b|i|em|strong|u|s|a|span|code|small)(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val AUDIO_EXT_REGEX = Regex("\\.(mp3|m4a|aac|ogg|oga|opus|wav|flac|mp4)(\\?.*)?$", RegexOption.IGNORE_CASE)

    fun parse(
        xml: String,
        requestedUrl: String,
        canonicalFeedUrl: String = requestedUrl,
        nowMs: Long = System.currentTimeMillis(),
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

        val handler = FeedSaxHandler(canonicalFeedUrl)
        try {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            factory.newSAXParser().parse(InputSource(StringReader(trimmed)), handler)
        } catch (e: FeedLoadException) {
            throw e
        } catch (e: Exception) {
            throw FeedLoadException.MalformedFeed("Could not parse RSS XML: ${e.message ?: "invalid XML"}", e)
        }

        if (!handler.sawFeedRoot) {
            throw FeedLoadException.MalformedFeed("XML document is not a valid RSS or Atom podcast feed.")
        }

        val showTitle = handler.showTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw FeedLoadException.MalformedFeed("Podcast feed is missing a show title.")
        val showArt = handler.showArtwork?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
        val newFeed = handler.newFeedUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }

        val show = PodcastShow(
            feedUrl = canonicalFeedUrl,
            title = showTitle,
            author = handler.showAuthor?.trim()?.takeIf { it.isNotEmpty() },
            description = cleanText(handler.showDescription),
            artworkUrl = showArt,
            websiteUrl = handler.showLink?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) },
            lastRefreshedAt = nowMs,
        )

        val episodes = handler.items.mapNotNull { raw ->
            val audioUrl = raw.audioUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) } ?: return@mapNotNull null
            val epTitle = raw.title?.trim()?.takeIf { it.isNotEmpty() } ?: "Untitled episode"
            val epId = raw.guid?.trim()?.takeIf { it.isNotEmpty() } ?: audioUrl
            PodcastEpisode(
                feedUrl = canonicalFeedUrl,
                episodeId = epId,
                title = epTitle,
                description = cleanText(raw.description),
                audioUrl = audioUrl,
                mimeType = raw.mimeType?.trim()?.takeIf { it.isNotEmpty() },
                durationMs = parseDurationMs(raw.duration),
                publishedAtMs = parseDateMs(raw.pubDate),
                artworkUrl = raw.artworkUrl?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) } ?: showArt,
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

    internal fun parseDurationMs(raw: String?): Long {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        // Raw seconds (possibly decimal, e.g. "3600" or "1234.5")
        clean.toDoubleOrNull()?.let { secs ->
            return if (secs > 0.0) (secs * 1_000.0).toLong() else 0L
        }
        val parts = clean.split(':').map { it.trim().toDoubleOrNull() ?: return 0L }
        val totalSeconds = when (parts.size) {
            2 -> parts[0] * 60.0 + parts[1]
            3 -> parts[0] * 3600.0 + parts[1] * 60.0 + parts[2]
            else -> return 0L
        }
        return if (totalSeconds > 0.0) (totalSeconds * 1_000.0).toLong() else 0L
    }

    internal fun parseDateMs(raw: String?): Long {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        runCatching { return ZonedDateTime.parse(clean, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(clean).toEpochMilli() }
        runCatching { return ZonedDateTime.parse(clean, DateTimeFormatter.ISO_DATE_TIME).toInstant().toEpochMilli() }
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, d MMM yyyy HH:mm:ss zzz",
            "dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd",
        )
        for (pattern in patterns) {
            runCatching {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                val parsed = fmt.parse(clean)
                if (parsed != null) return parsed.time
            }
        }
        return 0L
    }

    internal fun cleanText(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val stripped = raw
            .replace(INLINE_TAG_REGEX, "")
            .replace(HTML_TAG_REGEX, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        return stripped.takeIf { it.isNotEmpty() }
    }

    private fun isAudioCandidate(url: String, mime: String?): Boolean {
        if (!FeedUrlNormalizer.isValidHttpUrl(url)) return false
        val m = mime?.lowercase().orEmpty()
        if (m.startsWith("audio/")) return true
        if (m.startsWith("image/") || m.startsWith("text/")) return false
        return AUDIO_EXT_REGEX.containsMatchIn(url) || m.isEmpty() || m == "application/octet-stream"
    }

    private class RawItem {
        var title: String? = null
        var guid: String? = null
        var description: String? = null
        var audioUrl: String? = null
        var mimeType: String? = null
        var audioPriority: Int = -1
        var duration: String? = null
        var pubDate: String? = null
        var artworkUrl: String? = null

        fun considerEnclosure(url: String?, mime: String?) {
            val clean = url?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) } ?: return
            val m = mime?.trim()?.lowercase()
            val priority = when {
                m?.startsWith("audio/") == true -> 3
                AUDIO_EXT_REGEX.containsMatchIn(clean) && (m == null || !m.startsWith("video/")) -> 2
                isAudioCandidate(clean, m) -> 1
                else -> 0
            }
            if (priority > 0 && priority > audioPriority) {
                audioUrl = clean
                mimeType = mime?.trim()
                audioPriority = priority
            }
        }
    }

    private class FeedSaxHandler(private val canonicalFeedUrl: String) : DefaultHandler() {
        var sawFeedRoot = false
        var showTitle: String? = null
        var showAuthor: String? = null
        var showDescription: String? = null
        var showArtwork: String? = null
        var showLink: String? = null
        var newFeedUrl: String? = null
        val items = mutableListOf<RawItem>()

        private var inChannel = false
        private var inAtomFeed = false
        private var inChannelImage = false
        private var currentItem: RawItem? = null
        private val text = StringBuilder()

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            text.setLength(0)
            val q = (qName ?: localName).orEmpty().lowercase(Locale.US)
            val local = (localName?.takeIf { it.isNotEmpty() } ?: q.substringAfter(':')).lowercase(Locale.US)

            when {
                local == "rss" || local == "rdf" -> sawFeedRoot = true
                local == "channel" -> {
                    sawFeedRoot = true
                    inChannel = true
                }
                local == "feed" -> {
                    sawFeedRoot = true
                    inAtomFeed = true
                }
                (inChannel && local == "item") || (inAtomFeed && local == "entry") -> {
                    currentItem = RawItem()
                }
                currentItem != null -> {
                    val item = currentItem!!
                    when {
                        local == "enclosure" -> {
                            item.considerEnclosure(attributes.getValue("url"), attributes.getValue("type"))
                        }
                        q == "media:content" || (local == "content" && uri?.contains("mrss", true) == true) -> {
                            item.considerEnclosure(attributes.getValue("url"), attributes.getValue("type"))
                        }
                        local == "link" && inAtomFeed -> {
                            val rel = attributes.getValue("rel")?.lowercase(Locale.US)
                            if (rel == "enclosure") {
                                item.considerEnclosure(attributes.getValue("href"), attributes.getValue("type"))
                            }
                        }
                        q == "itunes:image" || q == "media:thumbnail" -> {
                            val href = attributes.getValue("href") ?: attributes.getValue("url")
                            if (!href.isNullOrBlank() && item.artworkUrl.isNullOrBlank()) {
                                item.artworkUrl = href
                            }
                        }
                    }
                }
                inChannel || inAtomFeed -> {
                    when {
                        q == "itunes:image" -> {
                            val href = attributes.getValue("href")
                            if (!href.isNullOrBlank()) showArtwork = href
                        }
                        local == "image" -> inChannelImage = true
                        local == "link" && inAtomFeed -> {
                            val rel = attributes.getValue("rel")?.lowercase(Locale.US)
                            val href = attributes.getValue("href")
                            if ((rel == null || rel == "alternate") && !href.isNullOrBlank() && showLink.isNullOrBlank()) {
                                showLink = href
                            }
                        }
                    }
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val q = (qName ?: localName).orEmpty().lowercase(Locale.US)
            val local = (localName?.takeIf { it.isNotEmpty() } ?: q.substringAfter(':')).lowercase(Locale.US)
            val value = text.toString().trim()

            val item = currentItem
            if (item != null) {
                when {
                    (inChannel && local == "item") || (inAtomFeed && local == "entry") -> {
                        items += item
                        currentItem = null
                    }
                    local == "title" && item.title.isNullOrBlank() -> item.title = value
                    (local == "guid" || (inAtomFeed && local == "id")) && item.guid.isNullOrBlank() -> item.guid = value
                    q == "itunes:duration" && item.duration.isNullOrBlank() -> item.duration = value
                    (local == "pubdate" || local == "published" || local == "updated") && item.pubDate.isNullOrBlank() -> {
                        item.pubDate = value
                    }
                    q == "itunes:summary" && value.isNotEmpty() -> {
                        if (item.description.isNullOrBlank()) item.description = value
                    }
                    (local == "description" || local == "summary" || q == "content:encoded") && value.isNotEmpty() -> {
                        if (item.description.isNullOrBlank()) item.description = value
                    }
                }
            } else if (inChannelImage) {
                when (local) {
                    "url" -> if (showArtwork.isNullOrBlank() && value.isNotEmpty()) showArtwork = value
                    "image" -> inChannelImage = false
                }
            } else if (inChannel || inAtomFeed) {
                when {
                    local == "channel" -> inChannel = false
                    local == "feed" -> inAtomFeed = false
                    local == "title" && showTitle.isNullOrBlank() -> showTitle = value
                    q == "itunes:author" && value.isNotEmpty() -> showAuthor = value
                    (local == "managingeditor" || q == "dc:creator" || (inAtomFeed && local == "name")) && showAuthor.isNullOrBlank() -> {
                        showAuthor = value
                    }
                    q == "itunes:summary" && value.isNotEmpty() -> {
                        if (showDescription.isNullOrBlank()) showDescription = value
                    }
                    (local == "description" || local == "subtitle") && showDescription.isNullOrBlank() -> {
                        showDescription = value
                    }
                    local == "link" && showLink.isNullOrBlank() && value.isNotEmpty() -> showLink = value
                    q == "itunes:new-feed-url" && value.isNotEmpty() -> newFeedUrl = value
                }
            }
            text.setLength(0)
        }
    }
}
