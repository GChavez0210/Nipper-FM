package app.openradio.data.remote

import app.openradio.domain.FeedLoadException
import app.openradio.domain.FeedUrlNormalizer
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** A single podcast subscription entry extracted from an OPML outline file. */
data class OpmlEntry(
    val title: String,
    val feedUrl: String,
    val websiteUrl: String? = null,
)

/**
 * Lightweight OPML subscription list parser built on [XmlPullParser] (with a pure-JVM SAX fallback
 * when running host-side unit tests without an Android pull-parser runtime).
 *
 * Extracts nested `<outline xmlUrl="..." text="..." title="..." htmlUrl="..." />` entries and
 * deduplicates by scheme-agnostic feed URL.
 */
object OpmlParser {
    fun parse(xml: String): List<OpmlEntry> {
        val trimmed = xml.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmed.isEmpty()) {
            throw FeedLoadException.MalformedFeed("OPML file is empty.")
        }
        if (trimmed.startsWith("<!DOCTYPE html", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true)
        ) {
            throw FeedLoadException.MalformedFeed("Selected file is HTML, not an OPML subscription list.")
        }

        val parser = runCatching {
            XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = false
            }.newPullParser()
        }.getOrNull()

        val rawEntries = if (parser != null) {
            parseWithPullParser(parser, trimmed)
        } else {
            parseWithSaxFallback(trimmed)
        }

        return rawEntries.distinctBy { FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) }
    }

    private fun parseWithPullParser(parser: XmlPullParser, xml: String): List<OpmlEntry> {
        val entries = mutableListOf<OpmlEntry>()
        var sawOpml = false
        try {
            parser.setInput(StringReader(xml))
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    val name = parser.name.orEmpty().lowercase()
                    if (name == "opml") {
                        sawOpml = true
                    } else if (name == "outline") {
                        val attrs = LinkedHashMap<String, String>(parser.attributeCount)
                        for (i in 0 until parser.attributeCount) {
                            val key = parser.getAttributeName(i)?.lowercase() ?: continue
                            attrs[key] = parser.getAttributeValue(i).orEmpty()
                        }
                        buildEntry(attrs)?.let { entries += it }
                    }
                }
                eventType = parser.next()
            }
        } catch (e: FeedLoadException) {
            throw e
        } catch (e: Exception) {
            throw FeedLoadException.MalformedFeed("Could not parse OPML XML: ${e.message ?: "invalid XML"}", e)
        }
        if (!sawOpml && entries.isEmpty()) {
            throw FeedLoadException.MalformedFeed("Selected file is not a valid OPML document.")
        }
        return entries
    }

    private fun parseWithSaxFallback(xml: String): List<OpmlEntry> {
        val entries = mutableListOf<OpmlEntry>()
        var sawOpml = false
        try {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            factory.newSAXParser().parse(
                InputSource(StringReader(xml)),
                object : DefaultHandler() {
                    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                        val name = (qName ?: localName).orEmpty().lowercase()
                        if (name == "opml") {
                            sawOpml = true
                        } else if (name == "outline") {
                            val attrs = LinkedHashMap<String, String>(attributes.length)
                            for (i in 0 until attributes.length) {
                                val key = attributes.getQName(i)?.lowercase() ?: continue
                                attrs[key] = attributes.getValue(i).orEmpty()
                            }
                            buildEntry(attrs)?.let { entries += it }
                        }
                    }
                },
            )
        } catch (e: FeedLoadException) {
            throw e
        } catch (e: Exception) {
            throw FeedLoadException.MalformedFeed("Could not parse OPML XML: ${e.message ?: "invalid XML"}", e)
        }
        if (!sawOpml && entries.isEmpty()) {
            throw FeedLoadException.MalformedFeed("Selected file is not a valid OPML document.")
        }
        return entries
    }

    private fun buildEntry(attrs: Map<String, String>): OpmlEntry? {
        val feedUrl = attrs["xmlurl"]?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) } ?: return null
        val title = attrs["title"]?.trim()?.takeIf(String::isNotEmpty)
            ?: attrs["text"]?.trim()?.takeIf(String::isNotEmpty)
            ?: feedUrl
        val website = attrs["htmlurl"]?.trim()?.takeIf { FeedUrlNormalizer.isValidHttpUrl(it) }
        return OpmlEntry(title = title, feedUrl = feedUrl, websiteUrl = website)
    }
}
