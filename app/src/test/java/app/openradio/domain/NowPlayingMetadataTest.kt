package app.openradio.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingMetadataTest {

    // ---- HLS ID3 TXXX / PRIV parsing --------------------------------------------------------

    @Test
    fun parsesTritonStwCueTxxxTrackFrames() {
        val frames = listOf(
            RawId3Frame.Txxx("cue_type", listOf("track")),
            RawId3Frame.Txxx("cue_title", listOf("Sex on fire")),
            RawId3Frame.Txxx("track_artist_name", listOf("KINGS OF LEON")),
            RawId3Frame.Txxx("track_artwork_url", listOf("https://cdn.example.com/cover.jpg")),
        )

        val result = HlsMetadataParser.parseId3Frames(frames, "Radio Deejay")

        assertNotNull(result)
        assertEquals(TrackInfo("Sex on fire", "KINGS OF LEON"), result!!.track)
        assertEquals("https://cdn.example.com/cover.jpg", result.artworkUrl)
        assertFalse(result.isProgramme)
    }

    @Test
    fun adAndSweeperTxxxCuesClearStaleSong() {
        val adFrames = listOf(
            RawId3Frame.Txxx("cue_type", listOf("ad")),
            RawId3Frame.Txxx("cue_title", listOf("Summer Sale")),
        )
        val result = HlsMetadataParser.parseId3Frames(adFrames, "Radio Deejay")

        assertNotNull(result)
        assertNull(result!!.track)
        assertNull(result.artworkUrl)
    }

    @Test
    fun speechCueShowsProgrammeNameWithoutStaleArtist() {
        val talkFrames = listOf(
            RawId3Frame.Txxx("cue_type", listOf("speech")),
            RawId3Frame.Txxx("program_name", listOf("Deejay Chiama Italia")),
            RawId3Frame.Txxx("track_artist_name", listOf("Stale Artist")),
        )
        val result = HlsMetadataParser.parseId3Frames(talkFrames, "Radio Deejay")

        assertNotNull(result)
        assertEquals(TrackInfo("Deejay Chiama Italia", null), result!!.track)
        assertTrue(result.isProgramme)
        assertNull(result.artworkUrl)
    }

    @Test
    fun privJsonAndIcyKeyValuesParseWhileApplePtsIsIgnored() {
        val applePts = RawId3Frame.Priv(
            HlsMetadataParser.APPLE_PTS_PRIV_OWNER,
            byteArrayOf(0, 0, 0, 0, 0, 1, 0x5f, 0x90.toByte()),
        )
        assertNull(HlsMetadataParser.parseId3Frames(listOf(applePts), "Radio Deejay"))

        val jsonPriv = RawId3Frame.Priv(
            "com.tritondigital.metadata",
            """{"name":"track","properties":{"cue_title":"Volare","track_artist_name":"Domenico Modugno"}}""".toByteArray(),
        )
        val jsonResult = HlsMetadataParser.parseId3Frames(listOf(applePts, jsonPriv), "Radio Italia")
        assertEquals(TrackInfo("Volare", "Domenico Modugno"), jsonResult?.track)

        val icyPriv = RawId3Frame.Priv(
            "com.example.icy",
            "StreamTitle='Pink Floyd - Time';StreamUrl='https://cdn.example.com/dsotm.png';".toByteArray(),
        )
        val icyResult = HlsMetadataParser.parseId3Frames(listOf(icyPriv), "Classic Rock")
        assertEquals(TrackInfo("Time", "Pink Floyd"), icyResult?.track)
        assertEquals("https://cdn.example.com/dsotm.png", icyResult?.artworkUrl)
    }

    @Test
    fun privXmlCueParsesTrackAndClearsOnBreak() {
        val xmlTrack = RawId3Frame.Priv(
            "com.tritondigital.cue",
            """<nowplaying-info type="track"><property name="cue_title">Blinding Lights</property><property name="track_artist_name">The Weeknd</property></nowplaying-info>""".toByteArray(),
        )
        val trackResult = HlsMetadataParser.parseId3Frames(listOf(xmlTrack), "Hit FM")
        assertEquals(TrackInfo("Blinding Lights", "The Weeknd"), trackResult?.track)

        val xmlAd = RawId3Frame.Priv(
            "com.tritondigital.cue",
            """<nowplaying-info type="ad"><property name="ad_type">endbreak</property></nowplaying-info>""".toByteArray(),
        )
        val adResult = HlsMetadataParser.parseId3Frames(listOf(xmlAd), "Hit FM")
        assertNotNull(adResult)
        assertNull(adResult?.track)
    }

    // ---- HLS #EXTINF parsing ----------------------------------------------------------------

    @Test
    fun extInfAttributesJsonPlainTextEmptyAndJunk() {
        val attrOutcome = HlsMetadataParser.parseExtInf(
            """title="La città vecchia",artist="Fabrizio De André",artwork="https://cdn.example.com/art.jpg"""",
            "Radio Test",
        )
        assertTrue(attrOutcome is ExtInfOutcome.Resolved)
        val resolved = (attrOutcome as ExtInfOutcome.Resolved).result
        assertEquals(TrackInfo("La città vecchia", "Fabrizio De André"), resolved.track)
        assertEquals("https://cdn.example.com/art.jpg", resolved.artworkUrl)

        val jsonOutcome = HlsMetadataParser.parseExtInf(
            """{"type":"track","title":"Heroes","artist":"David Bowie"}""",
            "Radio Test",
        )
        assertEquals(
            TrackInfo("Heroes", "David Bowie"),
            (jsonOutcome as ExtInfOutcome.Resolved).result.track,
        )

        val plainOutcome = HlsMetadataParser.parseExtInf("Miles Davis - So What", "Jazz FM")
        assertEquals(
            TrackInfo("So What", "Miles Davis"),
            (plainOutcome as ExtInfOutcome.Resolved).result.track,
        )

        val adOutcome = HlsMetadataParser.parseExtInf("""type="ad",title="Promo"""", "Jazz FM")
        assertNull((adOutcome as ExtInfOutcome.Resolved).result.track)

        assertEquals(ExtInfOutcome.Empty, HlsMetadataParser.parseExtInf("", "Jazz FM"))
        assertEquals(ExtInfOutcome.Empty, HlsMetadataParser.parseExtInf("   ", "Jazz FM"))
        assertEquals(ExtInfOutcome.Ignored, HlsMetadataParser.parseExtInf("no desc", "Jazz FM"))
        assertEquals(ExtInfOutcome.Ignored, HlsMetadataParser.parseExtInf("segment_0042.ts", "Jazz FM"))
        assertEquals(ExtInfOutcome.Ignored, HlsMetadataParser.parseExtInf("live", "Jazz FM"))
    }

    // ---- External endpoint resolution -------------------------------------------------------

    @Test
    fun resolvesRadioDeejayStreamTheWorldAndIcecastEndpoints() {
        val deejay = Station(
            id = "dj",
            name = "Radio Deejay",
            streamUrl = "https://4c4b867c89244861ac216426883d1ad0.msvdn.net/radiodeejay/radiodeejay/master_ma.m3u8",
            country = "Italy",
            countryCode = "IT",
            isHls = true,
        )
        assertTrue(ExternalNowPlayingParser.resolveEndpoint(deejay) is ExternalNowPlayingEndpoint.RadioDeejay)

        val triton = Station(
            id = "stw",
            name = "KEXP-like",
            streamUrl = "https://playerservices.streamtheworld.com/api/livestream-redirect/WRTI_JAZZAAC.aac",
        )
        val tritonEndpoint = ExternalNowPlayingParser.resolveEndpoint(triton)
        assertTrue(tritonEndpoint is ExternalNowPlayingEndpoint.StreamTheWorld)
        assertEquals("WRTI_JAZZAAC", (tritonEndpoint as ExternalNowPlayingEndpoint.StreamTheWorld).mountName)

        val icecast = Station(
            id = "ice",
            name = "FIP",
            streamUrl = "https://icecast.example.org:8000/fip-midfi.mp3",
        )
        val iceEndpoint = ExternalNowPlayingParser.resolveEndpoint(icecast)
        assertEquals(
            ExternalNowPlayingEndpoint.IcecastStatus(
                statusUrl = "https://icecast.example.org:8000/status-json.xsl",
                mountPath = "/fip-midfi.mp3",
            ),
            iceEndpoint,
        )

        val genericHls = Station(
            id = "hls",
            name = "Generic HLS",
            streamUrl = "https://cdn.example.org/live/master.m3u8",
            isHls = true,
        )
        assertNull(ExternalNowPlayingParser.resolveEndpoint(genericHls))
    }

    // ---- Radio Deejay JSON parsing ----------------------------------------------------------

    @Test
    fun radioDeejayFreshSongReturnsSongAndCover() {
        val json = """
            {
              "success": true,
              "time": "2026-11-29 18:41:10",
              "result": {
                "programName": "Umberto e Damiano",
                "datePlay": "2026-11-29 18:39:44",
                "artist": "KINGS OF LEON",
                "title": "Sex on fire",
                "coverUrl": "https://www.deejay.it/api/pub/covers/12345.jpg"
              }
            }
        """.trimIndent()

        val result = ExternalNowPlayingParser.parseRadioDeejayJson(json, "Radio Deejay")

        assertNotNull(result)
        assertEquals(TrackInfo("Sex on fire", "KINGS OF LEON"), result!!.track)
        assertEquals("https://www.deejay.it/api/pub/covers/12345.jpg", result.artworkUrl)
        assertFalse(result.isProgramme)
    }

    @Test
    fun radioDeejayStaleSongDuringTalkFallsBackToProgrammeName() {
        val json = """
            {
              "success": true,
              "time": "2026-11-29 18:46:46",
              "result": {
                "programName": "Umberto e Damiano - Live",
                "datePlay": "2026-11-29 18:39:44",
                "artist": "KINGS OF LEON",
                "title": "Sex on fire",
                "coverUrl": "https://www.deejay.it/api/pub/covers/12345.jpg"
              }
            }
        """.trimIndent()

        val result = ExternalNowPlayingParser.parseRadioDeejayJson(json, "Radio Deejay")

        assertNotNull(result)
        assertEquals(TrackInfo("Umberto e Damiano - Live", null), result!!.track)
        assertNull(result.artworkUrl)
        assertTrue(result.isProgramme)
    }

    @Test
    fun radioDeejayTalkWithStationNameAsProgramClearsToNull() {
        val json = """
            {
              "success": true,
              "time": "2026-11-29 18:46:46",
              "result": {
                "programName": "Radio Deejay",
                "datePlay": "2026-11-29 18:39:44",
                "artist": "",
                "title": ""
              }
            }
        """.trimIndent()

        val result = ExternalNowPlayingParser.parseRadioDeejayJson(json, "Radio Deejay")

        assertNotNull(result)
        assertNull(result!!.track)
        assertFalse(result.isProgramme)
    }

    @Test
    fun radioDeejayMalformedSuccessFieldIsRejected() {
        assertNull(ExternalNowPlayingParser.parseRadioDeejayJson("""{"success":{},"result":{}}""", null))
    }

    // ---- StreamTheWorld XML parsing ---------------------------------------------------------

    @Test
    fun streamTheWorldXmlParsesFreshTrackAdAndExpiredFallback() {
        val nowMs = 1_700_000_100_000L
        val trackXml = """
            <nowplaying-info-list>
              <nowplaying-info mountName="TESTAAC" timestamp="1700000000" type="track">
                <property name="cue_title">Take Five</property>
                <property name="track_artist_name">Dave Brubeck</property>
                <property name="cue_time_duration">324000</property>
                <property name="track_artwork_url">https://cdn.example.com/brubeck.jpg</property>
              </nowplaying-info>
            </nowplaying-info-list>
        """.trimIndent()

        val fresh = ExternalNowPlayingParser.parseStreamTheWorldXml(trackXml, "Jazz 24", nowMs)
        assertEquals(TrackInfo("Take Five", "Dave Brubeck"), fresh?.track)
        assertEquals("https://cdn.example.com/brubeck.jpg", fresh?.artworkUrl)

        val expired = ExternalNowPlayingParser.parseStreamTheWorldXml(
            trackXml,
            "Jazz 24",
            nowMs = 1_700_000_500_000L, // 500s later > 324s + 45s grace
        )
        assertNotNull(expired)
        assertNull(expired!!.track)

        val adXml = """
            <nowplaying-info-list>
              <nowplaying-info mountName="TESTAAC" timestamp="1700000090" type="ad">
                <property name="cue_title">Commercial Break</property>
              </nowplaying-info>
            </nowplaying-info-list>
        """.trimIndent()
        val ad = ExternalNowPlayingParser.parseStreamTheWorldXml(adXml, "Jazz 24", nowMs)
        assertNotNull(ad)
        assertNull(ad!!.track)
    }

    // ---- Icecast status-json.xsl parsing ----------------------------------------------------

    @Test
    fun icecastStatusJsonHandlesSingleObjectArrayAndNonIcecast() {
        val singleJson = """
            {
              "icestats": {
                "source": {
                  "listenurl": "http://radio.example.org:8000/live.mp3",
                  "server_name": "Radio Example",
                  "title": "Daft Punk - Digital Love"
                }
              }
            }
        """.trimIndent()
        val single = ExternalNowPlayingParser.parseIcecastStatusJson(singleJson, "/live.mp3", "Radio Example")
        assertTrue(single is IcecastParseResult.Parsed)
        assertEquals(
            TrackInfo("Digital Love", "Daft Punk"),
            (single as IcecastParseResult.Parsed).result.track,
        )

        val arrayJson = """
            {
              "icestats": {
                "source": [
                  {"listenurl": "http://radio.example.org/rock.mp3", "title": "Queen - Don't Stop Me Now"},
                  {"listenurl": "http://radio.example.org/jazz.mp3", "artist": "Bill Evans", "title": "Peace Piece"}
                ]
              }
            }
        """.trimIndent()
        val multi = ExternalNowPlayingParser.parseIcecastStatusJson(arrayJson, "/jazz.mp3", "Jazz")
        assertEquals(
            TrackInfo("Peace Piece", "Bill Evans"),
            (multi as IcecastParseResult.Parsed).result.track,
        )

        assertEquals(
            IcecastParseResult.NotIcecast,
            ExternalNowPlayingParser.parseIcecastStatusJson("""{"hello":"world"}""", "/live.mp3", "Test"),
        )
    }

    // ---- TimedMetadataSummary ---------------------------------------------------------------

    @Test
    fun timedMetadataSummarySkipsApplePtsAndTruncatesLongValues() {
        assertNull(
            TimedMetadataSummary.formatPriv(
                HlsMetadataParser.APPLE_PTS_PRIV_OWNER,
                ByteArray(8),
            ),
        )
        assertEquals(
            "PRIV(com.example.meta)=hello world",
            TimedMetadataSummary.formatPriv("com.example.meta", "hello\u0000world".toByteArray()),
        )
        val longEntry = "TXXX=" + "a".repeat(200)
        val formatted = TimedMetadataSummary.format(listOf(longEntry))!!
        assertEquals(120, formatted.length)
        assertTrue(formatted.endsWith("…"))
    }

    // ---- isHttpImageUrl ---------------------------------------------------------------------

    @Test
    fun isHttpImageUrlAcceptsExtensionsAndKnownArtworkPaths() {
        assertTrue(isHttpImageUrl("https://cdn.example/artwork/12345"))
        assertTrue(isHttpImageUrl("https://cdn.example/covers/abc?size=600"))
        assertTrue(isHttpImageUrl("http://img.example/photo.JPG"))
        assertTrue(isHttpImageUrl("https://img.example/cover.webp?v=2"))
        assertTrue(isHttpImageUrl("https://is1-ssl.mzstatic.com/image/thumb/x/600x600bb.jpg"))
        assertTrue(isHttpImageUrl("https://is1-ssl.mzstatic.com/image/thumb/x/600x600bb"))
        assertTrue(isHttpImageUrl("  https://cdn.example/artwork/trimmed  "))
    }

    @Test
    fun isHttpImageUrlRejectsNonHttpBlankAndUnknownPaths() {
        assertFalse(isHttpImageUrl(null))
        assertFalse(isHttpImageUrl(""))
        assertFalse(isHttpImageUrl("   "))
        assertFalse(isHttpImageUrl("ftp://cdn.example/cover.jpg"))
        assertFalse(isHttpImageUrl("javascript:alert(1)"))
        assertFalse(isHttpImageUrl("file:///sdcard/cover.jpg"))
        assertFalse(isHttpImageUrl("https://example.com/logo"))
        assertFalse(isHttpImageUrl("https://example.com/stream.mp3"))
    }
}
