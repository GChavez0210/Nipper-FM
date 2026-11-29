package app.openradio.data.remote

import app.openradio.domain.ExternalNowPlayingEndpoint
import app.openradio.domain.ExternalNowPlayingParser
import app.openradio.domain.IcecastParseResult
import app.openradio.domain.NowPlayingResult
import app.openradio.domain.Station
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Fetches out-of-band now-playing data for stations that do not send in-stream ICY or ID3 track
 * metadata (Radio Deejay, StreamTheWorld / Triton Digital, and Icecast `status-json.xsl`).
 */
class NowPlayingClient(
    private val http: OkHttpClient,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val radioDeejayUrl: String = ExternalNowPlayingEndpoint.DEFAULT_RADIO_DEEJAY_URL,
    private val tritonBaseUrl: String = ExternalNowPlayingEndpoint.DEFAULT_TRITON_NOWPLAYING_BASE,
    val initialDelayOverrideMs: Long? = null,
    val pollIntervalOverrideMs: Long? = null,
) {
    sealed interface FetchOutcome {
        data class Available(val result: NowPlayingResult) : FetchOutcome
        data object TransientError : FetchOutcome
        data object Unsupported : FetchOutcome
    }

    private val unsupportedUrls = LinkedHashSet<String>()

    fun resolveEndpoint(station: Station): ExternalNowPlayingEndpoint? {
        val endpoint = ExternalNowPlayingParser.resolveEndpoint(
            station = station,
            radioDeejayUrl = radioDeejayUrl,
            tritonBaseUrl = tritonBaseUrl,
        ) ?: return null
        val key = endpointKey(endpoint)
        synchronized(unsupportedUrls) {
            if (key in unsupportedUrls) return null
        }
        return endpoint
    }

    suspend fun fetch(
        endpoint: ExternalNowPlayingEndpoint,
        stationName: String?,
    ): FetchOutcome = withContext(Dispatchers.IO) {
        val url = endpointKey(endpoint)
        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", RadioBrowserClient.USER_AGENT)
                .header("Accept", "application/json, application/xml, text/xml, */*")
                .build()
            val response = fetchResponse(request)
            with(response) {
                val code = response.code
                if (code == 404 || code == 403 || code == 405 || code == 410) {
                    markUnsupported(url)
                    return@withContext FetchOutcome.Unsupported
                }
                val body = response.body ?: return@withContext FetchOutcome.TransientError
                when (endpoint) {
                    is ExternalNowPlayingEndpoint.RadioDeejay -> {
                        val parsed = ExternalNowPlayingParser.parseRadioDeejayJson(body, stationName)
                        if (parsed != null) FetchOutcome.Available(parsed) else FetchOutcome.TransientError
                    }
                    is ExternalNowPlayingEndpoint.StreamTheWorld -> {
                        val parsed = ExternalNowPlayingParser.parseStreamTheWorldXml(body, stationName, clockMs())
                        if (parsed != null) FetchOutcome.Available(parsed) else FetchOutcome.TransientError
                    }
                    is ExternalNowPlayingEndpoint.IcecastStatus -> {
                        when (val parsed = ExternalNowPlayingParser.parseIcecastStatusJson(body, endpoint.mountPath, stationName)) {
                            is IcecastParseResult.Parsed -> FetchOutcome.Available(parsed.result)
                            IcecastParseResult.NotIcecast -> {
                                markUnsupported(url)
                                FetchOutcome.Unsupported
                            }
                            IcecastParseResult.MountNotFound -> FetchOutcome.TransientError
                        }
                    }
                }
            }
        } catch (_: IOException) {
            FetchOutcome.TransientError
        } catch (_: IllegalArgumentException) {
            markUnsupported(url)
            FetchOutcome.Unsupported
        }
    }

    private data class PollResponse(val code: Int, val body: String?)

    private suspend fun fetchResponse(request: Request): PollResponse =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            val body = if (it.isSuccessful) {
                                val sample = it.peekBody(MAX_BODY_BYTES + 1)
                                sample.takeIf { it.contentLength() <= MAX_BODY_BYTES }?.string()
                            } else {
                                null
                            }
                            PollResponse(it.code, body)
                        }
                        continuation.resume(result)
                    } catch (e: IOException) {
                        continuation.resumeWithException(e)
                    }
                }
            })
        }

    private fun markUnsupported(url: String) {
        synchronized(unsupportedUrls) {
            if (!unsupportedUrls.add(url)) return
            if (unsupportedUrls.size > MAX_UNSUPPORTED_CACHE) {
                unsupportedUrls.iterator().let { if (it.hasNext()) { it.next(); it.remove() } }
            }
        }
    }

    private fun endpointKey(endpoint: ExternalNowPlayingEndpoint): String = when (endpoint) {
        is ExternalNowPlayingEndpoint.RadioDeejay -> endpoint.url
        is ExternalNowPlayingEndpoint.StreamTheWorld -> endpoint.url
        is ExternalNowPlayingEndpoint.IcecastStatus -> endpoint.statusUrl
    }

    private companion object {
        const val MAX_UNSUPPORTED_CACHE = 128
        const val MAX_BODY_BYTES = 512L * 1024
    }
}
