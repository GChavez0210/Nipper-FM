package app.openradio.data

import app.openradio.data.remote.NowPlayingClient
import app.openradio.domain.ExternalNowPlayingEndpoint
import app.openradio.domain.Station
import app.openradio.domain.TrackInfo
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingClientTest {

    @Test
    fun fetchesRadioDeejaySongAndTalkProgramme() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "success": true,
                      "time": "2026-11-29 18:40:10",
                      "result": {
                        "programName": "Umberto e Damiano",
                        "datePlay": "2026-11-29 18:39:44",
                        "artist": "KINGS OF LEON",
                        "title": "Sex on fire",
                        "coverUrl": "https://www.deejay.it/api/pub/covers/1.jpg"
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "success": true,
                      "time": "2026-11-29 18:47:00",
                      "result": {
                        "programName": "Umberto e Damiano",
                        "datePlay": "2026-11-29 18:39:44",
                        "artist": "KINGS OF LEON",
                        "title": "Sex on fire"
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.start()

            val client = NowPlayingClient(
                http = OkHttpClient(),
                radioDeejayUrl = server.url("/api/broadcast_airplay/?get=now").toString(),
            )
            val station = Station(
                id = "dj",
                name = "Radio Deejay",
                streamUrl = "https://4c4b867c89244861ac216426883d1ad0.msvdn.net/radiodeejay/radiodeejay/master_ma.m3u8",
                countryCode = "IT",
                isHls = true,
            )
            val endpoint = client.resolveEndpoint(station)
            assertTrue(endpoint is ExternalNowPlayingEndpoint.RadioDeejay)

            val first = client.fetch(endpoint!!, station.name) as NowPlayingClient.FetchOutcome.Available
            assertEquals(TrackInfo("Sex on fire", "KINGS OF LEON"), first.result.track)
            assertEquals("https://www.deejay.it/api/pub/covers/1.jpg", first.result.artworkUrl)

            val second = client.fetch(endpoint, station.name) as NowPlayingClient.FetchOutcome.Available
            assertEquals(TrackInfo("Umberto e Damiano", null), second.result.track)
            assertNull(second.result.artworkUrl)
        }
    }

    @Test
    fun fetchesStreamTheWorldXmlAndIcecastStatusJson() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(
                    """
                    <nowplaying-info-list>
                      <nowplaying-info mountName="TESTAAC" timestamp="1700000000" type="track">
                        <property name="cue_title">Blue in Green</property>
                        <property name="track_artist_name">Miles Davis</property>
                        <property name="cue_time_duration">337000</property>
                      </nowplaying-info>
                    </nowplaying-info-list>
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "icestats": {
                        "source": {
                          "listenurl": "http://127.0.0.1:${server.port}/live.mp3",
                          "title": "Radiohead - Reckoner"
                        }
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.start()

            val client = NowPlayingClient(
                http = OkHttpClient(),
                clockMs = { 1_700_000_050_000L },
                tritonBaseUrl = server.url("/public/nowplaying").toString(),
            )

            val stwStation = Station(
                id = "stw",
                name = "Jazz FM",
                streamUrl = "https://playerservices.streamtheworld.com/api/livestream-redirect/TESTAAC.aac",
            )
            val stwEndpoint = client.resolveEndpoint(stwStation)!!
            val stwOutcome = client.fetch(stwEndpoint, stwStation.name) as NowPlayingClient.FetchOutcome.Available
            assertEquals(TrackInfo("Blue in Green", "Miles Davis"), stwOutcome.result.track)

            val iceStation = Station(
                id = "ice",
                name = "Indie FM",
                streamUrl = server.url("/live.mp3").toString(),
            )
            val iceEndpoint = client.resolveEndpoint(iceStation)!!
            val iceOutcome = client.fetch(iceEndpoint, iceStation.name) as NowPlayingClient.FetchOutcome.Available
            assertEquals(TrackInfo("Reckoner", "Radiohead"), iceOutcome.result.track)
        }
    }

    @Test
    fun oversizedResponseIsTransientAndDoesNotPoisonTheEndpoint() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(" ".repeat(600 * 1024)))
            server.enqueue(MockResponse().setBody("""{"result":{"programName":"Jazz Hour"}}"""))
            server.start()

            val client = NowPlayingClient(http = OkHttpClient())
            val endpoint = ExternalNowPlayingEndpoint.RadioDeejay(server.url("/now").toString())
            assertEquals(NowPlayingClient.FetchOutcome.TransientError, client.fetch(endpoint, "Station"))
            val result = client.fetch(endpoint, "Station") as NowPlayingClient.FetchOutcome.Available
            assertEquals(TrackInfo("Jazz Hour"), result.result.track)
        }
    }

    @Test
    fun cachesUnsupported404AndNonIcecastEndpoints() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody("""{"not":"icecast"}"""))
            server.start()

            val client = NowPlayingClient(http = OkHttpClient())

            val station404 = Station(
                id = "s1",
                name = "No Status",
                streamUrl = server.url("/a.mp3").toString(),
            )
            val ep1 = client.resolveEndpoint(station404)
            assertNotNull(ep1)
            assertEquals(NowPlayingClient.FetchOutcome.Unsupported, client.fetch(ep1!!, station404.name))
            // Subsequent resolution skips the cached unsupported host.
            assertNull(client.resolveEndpoint(station404))

            val client2 = NowPlayingClient(http = OkHttpClient())
            val ep2 = client2.resolveEndpoint(station404)!!
            assertEquals(NowPlayingClient.FetchOutcome.Unsupported, client2.fetch(ep2, station404.name))
            assertNull(client2.resolveEndpoint(station404))
        }
    }
}
