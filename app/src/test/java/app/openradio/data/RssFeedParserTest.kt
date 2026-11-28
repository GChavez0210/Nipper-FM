package app.openradio.data

import app.openradio.data.remote.RssFeedParser
import app.openradio.domain.FeedLoadException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RssFeedParserTest {

    @Test fun parsesStandardRss20WithItunesTagsAndEnclosures() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:media="http://search.yahoo.com/mrss/">
              <channel>
                <title>Tech &amp; Science Daily</title>
                <link>https://tech.example.com</link>
                <description><![CDATA[<p>Daily deep dives into <b>engineering</b>.</p>]]></description>
                <itunes:author>Jane Doe</itunes:author>
                <itunes:image href="https://cdn.example.com/show.jpg" />
                <itunes:new-feed-url>https://feeds.example.com/tech-v2.xml</itunes:new-feed-url>
                <item>
                  <guid>ep-102</guid>
                  <title>Episode 102: Audio Pipelines</title>
                  <description>How live rewind works.</description>
                  <pubDate>Tue, 18 Nov 2025 14:30:00 +0000</pubDate>
                  <itunes:duration>1:02:05</itunes:duration>
                  <itunes:image href="https://cdn.example.com/ep102.jpg" />
                  <enclosure url="https://audio.example.com/ep102.mp3" type="audio/mpeg" length="42000000" />
                </item>
                <item>
                  <guid>ep-101</guid>
                  <title>Episode 101: Media Content Fallback</title>
                  <pubDate>Mon, 17 Nov 2025 10:00:00 GMT</pubDate>
                  <itunes:duration>45:10</itunes:duration>
                  <media:content url="https://audio.example.com/ep101.m4a" type="audio/mp4" />
                </item>
                <item>
                  <guid>ep-text-only</guid>
                  <title>Announcement without audio</title>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val feed = RssFeedParser.parse(
            xml = xml,
            requestedUrl = "https://old.example.com/feed.xml",
            canonicalFeedUrl = "https://old.example.com/feed.xml",
            nowMs = 1_700_000_000_000L,
        )

        assertEquals("Tech & Science Daily", feed.show.title)
        assertEquals("Jane Doe", feed.show.author)
        assertEquals("Daily deep dives into engineering.", feed.show.description)
        assertEquals("https://cdn.example.com/show.jpg", feed.show.artworkUrl)
        assertEquals("https://feeds.example.com/tech-v2.xml", feed.newFeedUrl)
        assertEquals(2, feed.episodes.size)

        val ep102 = feed.episodes[0]
        assertEquals("ep-102", ep102.episodeId)
        assertEquals("https://audio.example.com/ep102.mp3", ep102.audioUrl)
        assertEquals("https://cdn.example.com/ep102.jpg", ep102.artworkUrl)
        assertEquals(((1 * 3600 + 2 * 60 + 5) * 1000L), ep102.durationMs)
        assertTrue(ep102.publishedAtMs > 0L)

        val ep101 = feed.episodes[1]
        assertEquals("ep-101", ep101.episodeId)
        assertEquals("https://audio.example.com/ep101.m4a", ep101.audioUrl)
        assertEquals(((45 * 60 + 10) * 1000L), ep101.durationMs)
    }

    @Test fun parsesAtomFeedWithAudioEnclosureLink() {
        val atom = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom Cast</title>
              <subtitle>Clean Atom podcast feed</subtitle>
              <author><name>Alex</name></author>
              <entry>
                <id>tag:atom.example,2025:1</id>
                <title>First Atom Episode</title>
                <updated>2025-11-10T08:00:00Z</updated>
                <link rel="enclosure" type="audio/mpeg" href="https://atom.example/ep1.mp3" />
                <summary>Summary text</summary>
              </entry>
            </feed>
        """.trimIndent()

        val feed = RssFeedParser.parse(atom, "https://atom.example/feed.atom", "https://atom.example/feed.atom")
        assertEquals("Atom Cast", feed.show.title)
        assertEquals("Alex", feed.show.author)
        assertEquals(1, feed.episodes.size)
        assertEquals("https://atom.example/ep1.mp3", feed.episodes.single().audioUrl)
        assertTrue(feed.episodes.single().publishedAtMs > 0L)
    }

    @Test fun rejectsMalformedXmlHtmlAndEmptyFeedsAndHandlesTextOnlyFeed() {
        val malformedCases = listOf(
            "",
            "   ",
            "<html><body><h1>Not a podcast</h1></body></html>",
            "<rss><channel><title>Broken</title><item><title>Unclosed",
        )
        for (input in malformedCases) {
            var caught: FeedLoadException.MalformedFeed? = null
            try {
                RssFeedParser.parse(input, "https://bad.example/rss", "https://bad.example/rss")
            } catch (e: FeedLoadException.MalformedFeed) {
                caught = e
            }
            assertNotNull("Expected MalformedFeed for input: $input", caught)
        }
        val validWithoutAudio = RssFeedParser.parse(
            "<rss version=\"2.0\"><channel><title>No Audio</title><item><title>Only text</title></item></channel></rss>",
            "https://noaudio.example/rss",
            "https://noaudio.example/rss",
        )
        assertEquals("No Audio", validWithoutAudio.show.title)
        assertTrue(validWithoutAudio.episodes.isEmpty())
    }

    @Test fun parsesDurationFormats() {
        assertEquals(90_000L, RssFeedParser.parseDurationMs("90"))
        assertEquals(150_000L, RssFeedParser.parseDurationMs("02:30"))
        assertEquals(3_661_000L, RssFeedParser.parseDurationMs("1:01:01"))
        assertEquals(0L, RssFeedParser.parseDurationMs("unknown"))
    }
}
