package app.openradio.domain

import java.io.StringReader
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.w3c.dom.Element
import org.xml.sax.InputSource

/**
 * Normalized now-playing state extracted from HLS ID3 `TXXX`/`PRIV`, HLS `#EXTINF`, or an
 * out-of-band station endpoint. A null [track] explicitly clears any stale song (for example
 * during ads or unlabelled talk segments).
 */
data class NowPlayingResult(
    val track: TrackInfo?,
    val artworkUrl: String? = null,
    val isProgramme: Boolean = false,
    val source: String,
)

/** Minimal representation of an ID3 `TXXX` or `PRIV` frame for pure-Kotlin parsing. */
sealed interface RawId3Frame {
    data class Txxx(val description: String?, val values: List<String>) : RawId3Frame
    data class Priv(val owner: String, val data: ByteArray) : RawId3Frame {
        override fun equals(other: Any?): Boolean =
            other is Priv && owner == other.owner && data.contentEquals(other.data)

        override fun hashCode(): Int = 31 * owner.hashCode() + data.contentHashCode()
    }
}

sealed interface ExtInfOutcome {
    data class Resolved(val result: NowPlayingResult) : ExtInfOutcome
    data object Empty : ExtInfOutcome
    data object Ignored : ExtInfOutcome
}

sealed interface ExternalNowPlayingEndpoint {
    val label: String

    data class RadioDeejay(
        val url: String = DEFAULT_RADIO_DEEJAY_URL,
    ) : ExternalNowPlayingEndpoint {
        override val label: String get() = "Radio Deejay API"
    }

    data class StreamTheWorld(
        val mountName: String,
        val url: String,
    ) : ExternalNowPlayingEndpoint {
        override val label: String get() = "StreamTheWorld ($mountName)"
    }

    data class IcecastStatus(
        val statusUrl: String,
        val mountPath: String,
    ) : ExternalNowPlayingEndpoint {
        override val label: String get() = "Icecast status-json.xsl"
    }

    companion object {
        const val DEFAULT_RADIO_DEEJAY_URL = "https://www.deejay.it/api/broadcast_airplay/?get=now"
        const val DEFAULT_TRITON_NOWPLAYING_BASE = "https://np.tritondigital.com/public/nowplaying"
    }
}

sealed interface IcecastParseResult {
    data class Parsed(val result: NowPlayingResult) : IcecastParseResult
    data object NotIcecast : IcecastParseResult
    data object MountNotFound : IcecastParseResult
}

internal object NowPlayingJson {
    val lenient = Json { ignoreUnknownKeys = true; isLenient = true }
}

private val AD_OR_BREAK_TYPES = setOf(
    "ad", "ads", "advert", "advertisement", "commercial", "spot", "break",
    "sweeper", "jingle", "promo", "bumper", "liner", "id", "station_id", "stationid",
)

private val TALK_OR_SHOW_TYPES = setOf(
    "speech", "talk", "show", "program", "programme", "news", "weather",
    "traffic", "sports", "dj", "host", "live", "podcast", "interview",
)

private val IMAGE_URL_REGEX = Regex("\\.(jpe?g|png|webp)(\\?.*)?$", RegexOption.IGNORE_CASE)

internal fun isHttpImageUrl(url: String?): Boolean {
    val trimmed = url?.trim() ?: return false
    if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
        return false
    }
    return IMAGE_URL_REGEX.containsMatchIn(trimmed) ||
        trimmed.contains("/covers/", ignoreCase = true) ||
        trimmed.contains("/artwork/", ignoreCase = true) ||
        trimmed.contains("mzstatic.com/image/", ignoreCase = true)
}

internal fun safeTrim(value: String?): String? =
    value?.replace('\u0000', ' ')?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Parses HLS timed ID3 `TXXX` and `PRIV` frames as well as HLS `#EXTINF` segment title strings.
 */
object HlsMetadataParser {
    const val APPLE_PTS_PRIV_OWNER = "com.apple.streaming.transportStreamTimestamp"

    private val EXTINF_ATTR_REGEX = Regex(
        """([A-Za-z0-9_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^,\s]+))""",
    )
    private val EXTINF_JUNK_REGEX = Regex(
        """^(?:no\s*desc(?:ription)?|live|audio|stream|radio|chunk|segment|media|[\d._-]+|.*\.(?:ts|aac|m4s|mp3|mp4|fmp4))$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Extracts now-playing metadata from a batch of ID3 `TXXX` and `PRIV` frames belonging to one
     * timed metadata packet. Returns null when the frames carry no recognizable track/cue data.
     */
    fun parseId3Frames(frames: List<RawId3Frame>, stationName: String?): NowPlayingResult? {
        if (frames.isEmpty()) return null

        var cueType: String? = null
        var adType: String? = null
        var title: String? = null
        var artist: String? = null
        var program: String? = null
        var artwork: String? = null
        var recognized = false

        fun applyKeyValue(rawKey: String?, rawValue: String?) {
            val value = safeTrim(rawValue) ?: return
            val key = rawKey?.trim()?.lowercase(Locale.ROOT).orEmpty()
            when (key) {
                "cue_type", "cuetype", "event_type", "eventtype", "type", "name", "item_type", "content_type" -> {
                    recognized = true
                    cueType = value.lowercase(Locale.ROOT)
                }
                "ad_type", "adtype" -> {
                    recognized = true
                    adType = value.lowercase(Locale.ROOT)
                }
                "cue_title", "title", "song", "song_title", "track_title", "track", "streamtitle", "stream_title" -> {
                    recognized = true
                    if (title == null) title = value
                }
                "track_artist_name", "artist", "artist_name", "track_artist", "performer", "singer" -> {
                    recognized = true
                    if (artist == null) artist = value
                }
                "program_name", "programme_name", "program", "programme", "show", "show_name", "broadcast" -> {
                    recognized = true
                    if (program == null) program = value
                }
                "track_artwork_url", "cue_artwork_url", "artwork_url", "artwork", "cover_url", "cover", "image_url", "image", "streamurl", "stream_url" -> {
                    if (isHttpImageUrl(value)) {
                        recognized = true
                        if (artwork == null) artwork = value
                    }
                }
            }
        }

        fun applyJsonObject(obj: JsonObject) {
            val props = obj["properties"] as? JsonObject
            if (props != null) {
                applyKeyValue("name", obj.stringField("name") ?: obj.stringField("type"))
                for ((k, v) in props) {
                    applyKeyValue(k, (v as? JsonPrimitive)?.contentOrNull)
                }
            } else {
                for ((k, v) in obj) {
                    if (v is JsonPrimitive) applyKeyValue(k, v.contentOrNull)
                }
            }
        }

        fun applyStructuredText(text: String, hintKey: String?) {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                runCatching { NowPlayingJson.lenient.parseToJsonElement(trimmed).jsonObject }
                    .getOrNull()
                    ?.let { applyJsonObject(it); return }
            }
            if (trimmed.startsWith("<") && trimmed.endsWith(">")) {
                parseXmlCueMap(trimmed)?.let { map ->
                    map.forEach { (k, v) -> applyKeyValue(k, v) }
                    return
                }
            }
            // ICY-style key='value'; or key="value" pairs
            if (trimmed.contains("StreamTitle=", ignoreCase = true) ||
                (trimmed.contains("=") && (trimmed.contains(";") || trimmed.contains("\"")))
            ) {
                val pairs = parseKeyValuePairs(trimmed)
                if (pairs.isNotEmpty()) {
                    pairs.forEach { (k, v) -> applyKeyValue(k, v) }
                    return
                }
            }
            if (!hintKey.isNullOrBlank()) {
                applyKeyValue(hintKey, trimmed)
            }
        }

        for (frame in frames) {
            when (frame) {
                is RawId3Frame.Txxx -> {
                    val desc = frame.description?.trim().orEmpty()
                    val value = frame.values.firstOrNull { it.isNotBlank() }?.let(::safeTrim) ?: continue
                    val normDesc = desc.lowercase(Locale.ROOT)
                    if (normDesc.isEmpty() || normDesc in setOf("nowplaying", "now_playing", "metadata", "info", "cue", "stw")) {
                        if (value.startsWith("{") || value.startsWith("<") || value.contains("=")) {
                            applyStructuredText(value, null)
                        } else if (TrackInfoParser.parse(value, null, stationName)?.isSong == true) {
                            recognized = true
                            if (title == null) title = value
                        }
                    } else {
                        applyStructuredText(value, normDesc)
                    }
                }
                is RawId3Frame.Priv -> {
                    if (frame.owner.equals(APPLE_PTS_PRIV_OWNER, ignoreCase = true)) continue
                    val decoded = decodePrintableText(frame.data) ?: continue
                    val ownerLower = frame.owner.lowercase(Locale.ROOT)
                    val hint = when {
                        ownerLower.contains("artist") || ownerLower.contains("performer") -> "artist"
                        ownerLower.contains("program") || ownerLower.contains("show") -> "program"
                        ownerLower.contains("title") || ownerLower.contains("song") ||
                            ownerLower.contains("streamtitle") || ownerLower.contains("track") -> "title"
                        else -> null
                    }
                    if (decoded.startsWith("{") || decoded.startsWith("<") || decoded.contains("=")) {
                        applyStructuredText(decoded, hint)
                    } else if (hint != null) {
                        applyKeyValue(hint, decoded)
                    } else if (ownerLower.contains("nowplaying") || ownerLower.contains("metadata") ||
                        ownerLower.contains("radio") || ownerLower.contains("cue") || ownerLower.contains("icy")
                    ) {
                        if (TrackInfoParser.parse(decoded, null, stationName) != null) {
                            recognized = true
                            if (title == null) title = decoded
                        }
                    }
                }
            }
        }

        if (!recognized) return null
        return resolveCueResult(
            cueType = cueType,
            adType = adType,
            title = title,
            artist = artist,
            program = program,
            artwork = artwork,
            stationName = stationName,
            source = "HLS ID3",
        )
    }

    /**
     * Parses the text after the comma in an HLS `#EXTINF:<duration>,<title>` tag.
     */
    fun parseExtInf(rawTitle: String?, stationName: String?): ExtInfOutcome {
        val text = safeTrim(rawTitle) ?: return ExtInfOutcome.Empty
        if (EXTINF_JUNK_REGEX.matches(text)) return ExtInfOutcome.Ignored

        // 1. JSON payload (Triton STWCue or generic JSON)
        if (text.startsWith("{") && text.endsWith("}")) {
            val obj = runCatching { NowPlayingJson.lenient.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: return ExtInfOutcome.Ignored
            val props = obj["properties"] as? JsonObject ?: obj
            val cueType = (obj.stringField("name") ?: props.stringField("cue_type") ?: props.stringField("type"))
                ?.lowercase(Locale.ROOT)
            val adType = props.stringField("ad_type")?.lowercase(Locale.ROOT)
            val title = props.stringField("cue_title") ?: props.stringField("title") ?: props.stringField("song")
            val artist = props.stringField("track_artist_name") ?: props.stringField("artist")
            val program = props.stringField("program_name") ?: props.stringField("program") ?: props.stringField("show")
            val art = (props.stringField("track_artwork_url") ?: props.stringField("artwork_url")
                ?: props.stringField("cover_url") ?: props.stringField("image_url"))
                ?.takeIf(::isHttpImageUrl)
            val result = resolveCueResult(
                cueType = cueType,
                adType = adType,
                title = title,
                artist = artist,
                program = program,
                artwork = art,
                stationName = stationName,
                source = "HLS #EXTINF",
            ) ?: return ExtInfOutcome.Ignored
            return ExtInfOutcome.Resolved(result)
        }

        // 2. Attribute syntax: title="Song",artist="Artist" or artist="Artist" title="Song"
        if (text.contains('=')) {
            val attrs = HashMap<String, String>()
            for (m in EXTINF_ATTR_REGEX.findAll(text)) {
                val key = m.groupValues[1].lowercase(Locale.ROOT)
                val value = (m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[4] }).trim()
                attrs[key] = value
            }
            if (attrs.keys.any {
                    it in setOf(
                        "title", "song", "cue_title", "artist", "track_artist_name",
                        "program", "programme", "show", "type", "cue_type", "ad_type",
                    )
                }
            ) {
                val art = (attrs["artwork"] ?: attrs["cover"] ?: attrs["image"] ?: attrs["url"])
                    ?.takeIf(::isHttpImageUrl)
                val result = resolveCueResult(
                    cueType = attrs["type"] ?: attrs["cue_type"],
                    adType = attrs["ad_type"],
                    title = attrs["title"] ?: attrs["song"] ?: attrs["cue_title"],
                    artist = attrs["artist"] ?: attrs["track_artist_name"],
                    program = attrs["program"] ?: attrs["programme"] ?: attrs["show"],
                    artwork = art,
                    stationName = stationName,
                    source = "HLS #EXTINF",
                ) ?: NowPlayingResult(track = null, source = "HLS #EXTINF")
                return ExtInfOutcome.Resolved(result)
            }
        }

        // 3. Plain text: "Artist - Title" or programme title; station name clears stale song.
        if (stationName != null && text.equals(stationName.trim(), ignoreCase = true)) {
            return ExtInfOutcome.Resolved(NowPlayingResult(track = null, source = "HLS #EXTINF"))
        }
        val parsed = TrackInfoParser.parse(text, null, stationName)
            ?: return ExtInfOutcome.Resolved(NowPlayingResult(track = null, source = "HLS #EXTINF"))
        return ExtInfOutcome.Resolved(
            NowPlayingResult(
                track = parsed,
                isProgramme = !parsed.isSong,
                source = "HLS #EXTINF",
            ),
        )
    }

    internal fun resolveCueResult(
        cueType: String?,
        adType: String?,
        title: String?,
        artist: String?,
        program: String?,
        artwork: String?,
        stationName: String?,
        source: String,
    ): NowPlayingResult? {
        val normType = cueType?.trim()?.lowercase(Locale.ROOT)
        val normAd = adType?.trim()?.lowercase(Locale.ROOT)
        val progTrack = programmeTrack(program, stationName)

        // Ad / break / jingle: never leave the previous song on screen.
        if (normType in AD_OR_BREAK_TYPES && normAd != "endbreak") {
            return NowPlayingResult(
                track = progTrack,
                artworkUrl = null,
                isProgramme = progTrack != null,
                source = source,
            )
        }
        if (normType == "ad" && normAd == "endbreak") {
            return NowPlayingResult(
                track = progTrack,
                artworkUrl = null,
                isProgramme = progTrack != null,
                source = source,
            )
        }

        // Talk / show / speech segment: show programme name (or station name if none).
        if (normType in TALK_OR_SHOW_TYPES) {
            val showTitle = progTrack ?: programmeTrack(title, stationName)
            return NowPlayingResult(
                track = showTitle,
                artworkUrl = null,
                isProgramme = showTitle != null,
                source = source,
            )
        }

        val track = TrackInfoParser.parse(title, artist, stationName)
        if (track != null) {
            return NowPlayingResult(
                track = track,
                artworkUrl = artwork?.takeIf { track.isSong && isHttpImageUrl(it) },
                isProgramme = !track.isSong,
                source = source,
            )
        }
        if (progTrack != null) {
            return NowPlayingResult(
                track = progTrack,
                artworkUrl = null,
                isProgramme = true,
                source = source,
            )
        }
        return if (title != null || normType != null) {
            NowPlayingResult(track = null, artworkUrl = null, isProgramme = false, source = source)
        } else {
            null
        }
    }

    private fun decodePrintableText(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > 16_384) return null
        val text = bytes.toString(Charsets.UTF_8).trim('\u0000', ' ', '\t', '\r', '\n')
        if (text.isEmpty()) return null
        var printable = 0
        for (ch in text) {
            if (!ch.isISOControl() || ch == '\n' || ch == '\r' || ch == '\t') printable++
        }
        if (printable * 10 < text.length * 8) return null
        return text
    }

    private fun parseKeyValuePairs(input: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val icyRegex = Regex("""([A-Za-z0-9_.-]+)\s*=\s*(?:'([^']*)'|"([^"]*)"|([^;]+))""")
        for (m in icyRegex.findAll(input)) {
            val k = m.groupValues[1].trim()
            val v = m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[4] }.trim()
            if (k.isNotEmpty()) result[k] = v
        }
        return result
    }

    private fun parseXmlCueMap(xml: String): Map<String, String>? = runCatching {
        if (xml.contains("<!DOCTYPE", ignoreCase = true)) return null
        val doc = newSecureDocumentBuilder().parse(InputSource(StringReader(xml)))
        val root = doc.documentElement ?: return null
        val out = LinkedHashMap<String, String>()
        root.getAttribute("type").takeIf { it.isNotBlank() }?.let { out["type"] = it }
        val props = root.getElementsByTagName("property")
        for (i in 0 until props.length) {
            val el = props.item(i) as? Element ?: continue
            val name = el.getAttribute("name").trim()
            val text = el.textContent?.trim().orEmpty()
            if (name.isNotEmpty()) out[name] = text
        }
        if (out.isEmpty()) {
            val children = root.childNodes
            for (i in 0 until children.length) {
                val el = children.item(i) as? Element ?: continue
                val text = el.textContent?.trim().orEmpty()
                if (text.isNotEmpty()) out[el.tagName] = text
            }
        }
        out.takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/**
 * Resolves and parses out-of-band now-playing endpoints (Radio Deejay, StreamTheWorld / Triton
 * Digital, and Icecast `status-json.xsl`).
 */
object ExternalNowPlayingParser {
    private const val RADIO_DEEJAY_STALE_SEC = 330L // 5m 30s; longer means talk/break segment
    private const val TRITON_DEFAULT_TRACK_TTL_MS = 330_000L
    private const val TRITON_LIVE_BUFFER_GRACE_MS = 45_000L

    private val STREAMTHEWORLD_HOSTS = listOf(
        "streamtheworld.com",
        "tritondigital.com",
    )

    private val RADIO_DEEJAY_MAIN_URL_REGEX = Regex(
        """msvdn\.net/radiodeejay/radiodeejay/""",
        RegexOption.IGNORE_CASE,
    )

    fun resolveEndpoint(
        station: Station,
        radioDeejayUrl: String = ExternalNowPlayingEndpoint.DEFAULT_RADIO_DEEJAY_URL,
        tritonBaseUrl: String = ExternalNowPlayingEndpoint.DEFAULT_TRITON_NOWPLAYING_BASE,
    ): ExternalNowPlayingEndpoint? {
        val url = station.streamUrl.trim()
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null

        // 1. Radio Deejay (Italy) main live broadcast
        if (isRadioDeejayMain(station, url)) {
            return ExternalNowPlayingEndpoint.RadioDeejay(radioDeejayUrl)
        }

        // 2. StreamTheWorld / Triton Digital mount
        if (STREAMTHEWORLD_HOSTS.any { host == it || host.endsWith(".$it") }) {
            extractTritonMount(uri)?.let { mount ->
                return ExternalNowPlayingEndpoint.StreamTheWorld(
                    mountName = mount,
                    url = "$tritonBaseUrl?mountName=$mount&numberToFetch=3",
                )
            }
        }

        // 3. Icecast status-json.xsl for non-HLS HTTP/HTTPS streams
        val isHls = station.isHls || url.contains(".m3u8", ignoreCase = true)
        if (!isHls) {
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            val statusUrl = "$scheme://$host$portPart/status-json.xsl"
            val mountPath = uri.rawPath.orEmpty().ifEmpty { "/" }
            return ExternalNowPlayingEndpoint.IcecastStatus(statusUrl, mountPath)
        }
        return null
    }

    private fun isRadioDeejayMain(station: Station, url: String): Boolean {
        if (RADIO_DEEJAY_MAIN_URL_REGEX.containsMatchIn(url)) return true
        if (url.contains("radiodeejay", ignoreCase = true) &&
            !url.contains("webradio", ignoreCase = true) &&
            !url.contains("30songs", ignoreCase = true)
        ) {
            return true
        }
        val nameNorm = station.name.trim().lowercase(Locale.ROOT)
        return (nameNorm == "radio deejay" || nameNorm == "deejay") &&
            (station.countryCode.equals("IT", ignoreCase = true) ||
                station.country.equals("Italy", ignoreCase = true))
    }

    internal fun extractTritonMount(uri: URI): String? {
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null
        val redirectIdx = segments.indexOfFirst { it.equals("livestream-redirect", ignoreCase = true) }
        val raw = when {
            redirectIdx >= 0 && redirectIdx + 1 < segments.size -> segments[redirectIdx + 1]
            else -> segments.firstOrNull { seg ->
                val lower = seg.lowercase(Locale.ROOT)
                lower != "api" && lower != "hls" && lower != "hlsts" &&
                    !lower.startsWith("playlist") && !lower.startsWith("master")
            } ?: return null
        }
        val cleaned = raw
            .replace(Regex("""\.(?:mp3|aac|m3u8|pls|ogg|opus)$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""(?:_SC|_HLS|HLS|HLSTS)$""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (cleaned.length < 3 || !cleaned.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return null
        return cleaned.uppercase(Locale.ROOT)
    }

    /**
     * Parses `https://www.deejay.it/api/broadcast_airplay/?get=now`.
     * During talk segments (when the last played song's `datePlay` is older than ~5.5 minutes or
     * artist/title are empty), returns `programName` as a title-only programme (or null to show
     * the station name) instead of a stale song.
     */
    fun parseRadioDeejayJson(body: String, stationName: String?): NowPlayingResult? {
        val root = runCatching { NowPlayingJson.lenient.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return null
        if (root["success"]?.let { (it as? JsonPrimitive)?.booleanOrNull != true } == true) return null
        val result = root["result"] as? JsonObject ?: return null

        val serverTimeSec = parseServerTimestampSec(root.stringField("time"))
        val playTimeSec = parseServerTimestampSec(result.stringField("datePlay"))
        val programName = safeTrim(result.stringField("programName"))
        val title = safeTrim(result.stringField("title"))
        val artist = safeTrim(result.stringField("artist"))
        val coverUrl = safeTrim(result.stringField("coverUrl"))?.takeIf(::isHttpImageUrl)

        val songIsStale = serverTimeSec != null && playTimeSec != null &&
            (serverTimeSec - playTimeSec) > RADIO_DEEJAY_STALE_SEC

        if (!songIsStale && title != null) {
            val parsed = TrackInfoParser.parse(title, artist, stationName)
            if (parsed != null) {
                return NowPlayingResult(
                    track = parsed,
                    artworkUrl = coverUrl?.takeIf { parsed.isSong },
                    isProgramme = !parsed.isSong,
                    source = "Radio Deejay API",
                )
            }
        }

        val programme = programmeTrack(programName, stationName)
        return NowPlayingResult(
            track = programme,
            artworkUrl = null,
            isProgramme = programme != null,
            source = "Radio Deejay API",
        )
    }

    /**
     * Parses Triton Digital / StreamTheWorld `/public/nowplaying` XML.
     */
    fun parseStreamTheWorldXml(
        body: String,
        stationName: String?,
        nowMs: Long,
    ): NowPlayingResult? {
        if (!body.contains("<nowplaying-info", ignoreCase = true) ||
            body.contains("<!DOCTYPE", ignoreCase = true)
        ) return null
        val doc = runCatching {
            newSecureDocumentBuilder().parse(InputSource(StringReader(body)))
        }.getOrNull() ?: return null

        val nodes = doc.getElementsByTagName("nowplaying-info")
        if (nodes.length == 0) {
            return NowPlayingResult(track = null, source = "StreamTheWorld")
        }

        val latest = nodes.item(0) as? Element ?: return null
        val type = latest.getAttribute("type").trim().lowercase(Locale.ROOT).ifEmpty { null }
        val timestampSec = latest.getAttribute("timestamp").trim().toLongOrNull()

        val props = HashMap<String, String>()
        val propNodes = latest.getElementsByTagName("property")
        for (i in 0 until propNodes.length) {
            val el = propNodes.item(i) as? Element ?: continue
            val key = el.getAttribute("name").trim().lowercase(Locale.ROOT)
            val value = safeTrim(el.textContent)
            if (key.isNotEmpty() && value != null) props[key] = value
        }

        val startMs = props["cue_time_start"]?.toLongOrNull() ?: timestampSec?.times(1_000L)
        val durationMs = parseDurationMs(props["cue_time_duration"])
        val program = props["program_name"] ?: props["show_name"] ?: props["program"]

        val isExpiredTrack = (type == null || type == "track") && startMs != null && run {
            val ttl = if (durationMs != null && durationMs > 0L) {
                durationMs + TRITON_LIVE_BUFFER_GRACE_MS
            } else {
                TRITON_DEFAULT_TRACK_TTL_MS
            }
            nowMs - startMs > ttl
        }

        if (isExpiredTrack) {
            val programme = programmeTrack(program, stationName)
            return NowPlayingResult(
                track = programme,
                artworkUrl = null,
                isProgramme = programme != null,
                source = "StreamTheWorld",
            )
        }

        val artwork = (props["track_artwork_url"] ?: props["cue_artwork_url"] ?: props["artwork_url"])
            ?.takeIf(::isHttpImageUrl)
        return HlsMetadataParser.resolveCueResult(
            cueType = type,
            adType = props["ad_type"],
            title = props["cue_title"] ?: props["title"],
            artist = props["track_artist_name"] ?: props["artist"],
            program = program,
            artwork = artwork,
            stationName = stationName,
            source = "StreamTheWorld",
        ) ?: NowPlayingResult(track = null, source = "StreamTheWorld")
    }

    /**
     * Parses Icecast `/status-json.xsl` JSON. Handles missing, single-object, and array `source`
     * shapes safely and matches the active stream mount via `listenurl`.
     */
    fun parseIcecastStatusJson(
        body: String,
        mountPath: String,
        stationName: String?,
    ): IcecastParseResult {
        val root = runCatching { NowPlayingJson.lenient.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return IcecastParseResult.NotIcecast
        val icestats = root["icestats"] as? JsonObject ?: return IcecastParseResult.NotIcecast
        val rawSource: JsonElement = icestats["source"] ?: return IcecastParseResult.MountNotFound

        val sources: List<JsonObject> = when (rawSource) {
            is JsonArray -> rawSource.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(rawSource)
            else -> emptyList()
        }
        if (sources.isEmpty()) return IcecastParseResult.MountNotFound

        val targetPath = normalizePath(mountPath)
        val matched = sources.firstOrNull { src ->
            val listenUrl = src.stringField("listenurl") ?: return@firstOrNull false
            val srcPath = runCatching { URI(listenUrl).rawPath }.getOrNull()?.let(::normalizePath)
            srcPath != null && srcPath == targetPath
        } ?: sources.firstOrNull { src ->
            val listenUrl = src.stringField("listenurl") ?: return@firstOrNull false
            val srcPath = runCatching { URI(listenUrl).rawPath }.getOrNull()?.let(::normalizePath)
            srcPath != null && srcPath.equals(targetPath, ignoreCase = true)
        } ?: sources.singleOrNull()?.takeIf { it.stringField("listenurl").isNullOrBlank() }

        if (matched == null) return IcecastParseResult.MountNotFound

        val serverName = safeTrim(matched.stringField("server_name"))
        val rawTitle = safeTrim(matched.stringField("title"))
            ?: safeTrim(matched.stringField("yp_currently_playing"))
        val rawArtist = safeTrim(matched.stringField("artist"))

        val effectiveTitle = rawTitle?.takeUnless { t ->
            serverName != null && t.equals(serverName, ignoreCase = true)
        }
        val track = TrackInfoParser.parse(effectiveTitle, rawArtist, stationName)
        return IcecastParseResult.Parsed(
            NowPlayingResult(
                track = track,
                artworkUrl = null,
                isProgramme = track != null && !track.isSong,
                source = "Icecast status-json.xsl",
            ),
        )
    }

    private fun normalizePath(path: String): String =
        if (path.startsWith('/')) path.trimEnd('/').ifEmpty { "/" } else "/${path.trimEnd('/')}"

    private fun parseServerTimestampSec(raw: String?): Long? {
        val text = safeTrim(raw) ?: return null
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
        return runCatching { fmt.parse(text)?.time?.div(1_000L) }.getOrNull()
    }

    internal fun parseDurationMs(raw: String?): Long? {
        val text = safeTrim(raw) ?: return null
        text.toLongOrNull()?.let { num ->
            // Triton sends milliseconds (e.g. 215000); treat small numbers (< 1000) as seconds.
            return if (num < 1_000L) num * 1_000L else num
        }
        val parts = text.split(':').map { it.trim().toLongOrNull() ?: return null }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1_000L
            3 -> (parts[0] * 3_600L + parts[1] * 60L + parts[2]) * 1_000L
            else -> null
        }
    }
}

/**
 * Formats timed metadata packets into concise diagnostic strings for [app.openradio.data.PlaybackErrorLog].
 */
object TimedMetadataSummary {
    private const val MAX_VALUE_LEN = 120

    fun format(entries: List<String>): String? {
        val filtered = entries.filter { it.isNotBlank() }
        if (filtered.isEmpty()) return null
        return filtered.joinToString("; ") { truncate(it) }
    }

    fun formatPriv(owner: String, data: ByteArray): String? {
        if (owner.equals(HlsMetadataParser.APPLE_PTS_PRIV_OWNER, ignoreCase = true)) return null
        val preview = data.toString(Charsets.UTF_8)
            .replace(Regex("[\\u0000-\\u001F]+"), " ")
            .trim()
            .takeIf { it.isNotEmpty() }
            ?: "${data.size}B binary"
        return "PRIV($owner)=$preview"
    }

    private fun truncate(s: String): String =
        if (s.length <= MAX_VALUE_LEN) s else s.take(MAX_VALUE_LEN - 1) + "…"
}

private fun programmeTrack(title: String?, stationName: String?): TrackInfo? =
    safeTrim(title)?.takeUnless { it.equals(stationName?.trim(), ignoreCase = true) }?.let { TrackInfo(it) }

private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun newSecureDocumentBuilder() = DocumentBuilderFactory.newInstance().apply {
    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    isExpandEntityReferences = false
}.newDocumentBuilder()
