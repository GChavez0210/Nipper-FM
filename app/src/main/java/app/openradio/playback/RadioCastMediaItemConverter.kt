package app.openradio.playback

import android.net.Uri
import android.content.res.Resources
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.cast.DefaultMediaItemConverter
import androidx.media3.cast.MediaItemConverter
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import app.openradio.domain.CastStreamSupport
import app.openradio.domain.TrackInfo
import app.openradio.domain.TrackInfoParser
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaQueueItem
import org.json.JSONObject

/**
 * Wraps Media3's [DefaultMediaItemConverter] so Nipper FM live radio streams and podcast episodes
 * load reliably on the Google Cast Styled Media Receiver and round-trip all station/episode
 * metadata intact back into [MediaItem]:
 *
 * 1. Always populates a valid MIME type (`application/x-mpegURL`, `audio/mpeg`, `audio/aac`, etc.).
 * 2. Marks radio stations with a live configuration so Cast sets `MediaInfo.STREAM_TYPE_LIVE` and
 *    applies the same hierarchy as Now Playing on `MEDIA_TYPE_MUSIC_TRACK`:
 *    - When a track is playing: `KEY_TITLE` = song title, `KEY_ARTIST` (+ `KEY_ALBUM_ARTIST`) =
 *      artist (or station name for title-only programmes), `KEY_ALBUM_TITLE` = station name.
 *    - When no track is playing: `KEY_TITLE` = station name, `KEY_ARTIST` = station location.
 * 3. Strips `content://` and `file://` artwork URIs before sending to Cast, sending only public
 *    `http://` or `https://` artwork URLs the receiver can actually fetch (preferring track cover
 *    art when available, else the station logo).
 * 4. Preserves Nipper FM's clean station `mediaMetadata.extras`, `mediaType`, `station`, and local
 *    artwork URI across Cast timeline refreshes so [MediaItem.toStation] and
 *    [MediaItem.toPodcastEpisode] keep working identically during remote playback and handback.
 */
@OptIn(UnstableApi::class)
internal class RadioCastMediaItemConverter(
    private val delegate: MediaItemConverter = DefaultMediaItemConverter(),
    private val resources: Resources? = null,
) : MediaItemConverter {

    /** Bounded in-memory cache of clean local MediaItems keyed by mediaId. */
    private val itemCache = object : LinkedHashMap<String, MediaItem>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MediaItem>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    override fun toMediaQueueItem(mediaItem: MediaItem): MediaQueueItem {
        val local = requireNotNull(mediaItem.localConfiguration) {
            "MediaItem must have a localConfiguration to cast: ${mediaItem.mediaId}"
        }
        val url = local.uri.toString()
        val podcast = mediaItem.toPodcastEpisode()
        val station = if (podcast == null) mediaItem.toStation() else null
        val isRadio = station != null || MediaIds.stationId(mediaItem.mediaId) != null

        // Cache and serialize the clean station MediaItem (title unset, original station artwork)
        // so round-trips and local handback never leak a transient song title or cover art into
        // the MediaItem's static station identity.
        val canonicalItem = if (station != null) {
            station.toMediaItem(
                playable = true,
                sourceFolder = MediaIds.sourceFolder(mediaItem.mediaId),
                resources = resources,
            )
        } else {
            mediaItem
        }
        synchronized(itemCache) {
            itemCache[canonicalItem.mediaId] = canonicalItem
        }

        val mimeType = CastStreamSupport.inferMimeType(
            url = url,
            explicitMime = local.mimeType,
            codec = station?.codec,
            isHls = station?.isHls == true,
        )

        val stationName = station?.name
            ?: mediaItem.mediaMetadata.station?.toString()
            ?: mediaItem.mediaMetadata.displayTitle?.toString()
        // Track parsing must compare against the stored name; only the receiver shows a translation.
        val shownName = station?.displayName(resources) ?: stationName
        val taggedTrack = (local.tag as? CastTrackMetadata)?.let { TrackInfo(it.title, it.artist) }
        val radioTrack = if (isRadio) {
            taggedTrack ?: TrackInfoParser.parse(
                mediaItem.mediaMetadata.title?.toString(),
                mediaItem.mediaMetadata.artist?.toString(),
                stationName,
            )
        } else {
            null
        }

        val publicArtworkUri: Uri? = when {
            podcast != null -> podcast.artworkUrl?.takeIf(CastStreamSupport::isPublicHttpUrl)?.toUri()
            isRadio -> {
                val trackArt = mediaItem.mediaMetadata.artworkUri
                    ?.toString()
                    ?.takeIf { radioTrack != null && CastStreamSupport.isPublicHttpUrl(it) }
                val stationArt = listOf(station?.customLogoUrl, station?.faviconUrl)
                    .firstOrNull(CastStreamSupport::isPublicHttpUrl)
                (trackArt ?: stationArt)?.toUri()
            }
            else -> mediaItem.mediaMetadata.artworkUri
                ?.toString()
                ?.takeIf(CastStreamSupport::isPublicHttpUrl)
                ?.toUri()
        }

        val castMetadataBuilder = mediaItem.mediaMetadata.buildUpon()
            .setArtworkUri(publicArtworkUri)
            .setArtworkData(null, null)

        if (isRadio) {
            // Styled Media Receiver maps MEDIA_TYPE_RADIO_STATION -> MEDIA_TYPE_MUSIC_TRACK, which
            // displays KEY_TITLE (primary), KEY_ARTIST / KEY_ALBUM_ARTIST (secondary), and
            // KEY_ALBUM_TITLE (tertiary). KEY_SUBTITLE is kept for sender-side fallback dialogs.
            if (radioTrack != null) {
                val hasArtist = !radioTrack.artist.isNullOrBlank()
                castMetadataBuilder
                    .setTitle(radioTrack.title)
                    .setArtist(if (hasArtist) radioTrack.artist else shownName)
                    .setAlbumArtist(if (hasArtist) radioTrack.artist else shownName)
                    .setAlbumTitle(if (hasArtist) shownName else null)
                    .setSubtitle(listOfNotNull(radioTrack.artist, shownName).joinToString(" · "))
            } else {
                val location = station?.displayLocation(resources)?.takeIf { it.isNotBlank() }
                    ?: mediaItem.mediaMetadata.subtitle?.toString()?.takeIf { it.isNotBlank() }
                castMetadataBuilder
                    .setTitle(shownName)
                    .setArtist(location)
                    .setAlbumArtist(null)
                    .setAlbumTitle(null)
                    .setSubtitle(location)
            }
            castMetadataBuilder.setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
        } else if (podcast != null) {
            castMetadataBuilder
                .setTitle(podcast.displayTitle(resources))
                .setSubtitle(podcast.showTitle)
                .setArtist(podcast.author ?: podcast.showTitle)
                .setAlbumTitle(podcast.showTitle)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
        }

        val castReadyBuilder = mediaItem.buildUpon()
            .setMimeType(mimeType)
            .setMediaMetadata(castMetadataBuilder.build())

        if (isRadio) {
            castReadyBuilder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(0L)
                    .build(),
            )
        } else {
            castReadyBuilder.setLiveConfiguration(MediaItem.LiveConfiguration.UNSET)
        }

        val queueItem = delegate.toMediaQueueItem(castReadyBuilder.build())
        val mediaInfo = queueItem.media ?: return queueItem
        val nipperMeta = serializeNipperMeta(canonicalItem)
        val mergedCustomData = (mediaInfo.customData?.let { JSONObject(it.toString()) } ?: JSONObject()).apply {
            if (nipperMeta != null) put(KEY_NIPPER_META, nipperMeta)
        }
        val updatedMediaInfo = MediaInfo.Builder(mediaInfo.contentId)
            .setContentUrl(mediaInfo.contentUrl ?: url)
            .setContentType(mimeType)
            .setStreamType(if (isRadio) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .apply {
                mediaInfo.metadata?.let { setMetadata(it) }
                if (podcast != null && podcast.durationMs > 0L) {
                    setStreamDuration(podcast.durationMs)
                } else if (mediaInfo.streamDuration > 0L) {
                    setStreamDuration(mediaInfo.streamDuration)
                }
            }
            .setCustomData(mergedCustomData)
            .build()
        return MediaQueueItem.Builder(updatedMediaInfo)
            .setAutoplay(queueItem.autoplay)
            .build()
    }

    override fun toMediaItem(mediaQueueItem: MediaQueueItem): MediaItem {
        val base = delegate.toMediaItem(mediaQueueItem)
        val cached = synchronized(itemCache) { itemCache[base.mediaId] }
        if (cached != null) {
            // Preserve the local MediaItem's full extras/mediaType/station/artwork while honoring
            // any updated stream URI or MIME type from the receiver.
            val builder = cached.buildUpon()
            base.localConfiguration?.uri?.let { builder.setUri(it) }
            base.localConfiguration?.mimeType?.let { builder.setMimeType(it) }
            return builder.build()
        }

        val metaJson = mediaQueueItem.media?.customData?.optJSONObject(KEY_NIPPER_META)
            ?: return base
        return hydrateFromJson(base, metaJson)
    }

    private fun serializeNipperMeta(item: MediaItem): JSONObject? {
        val extras = item.mediaMetadata.extras ?: return null
        val json = JSONObject()
        item.mediaMetadata.mediaType?.let { json.put("mediaType", it) }
        item.mediaMetadata.station?.toString()?.let { json.put("station", it) }
        item.mediaMetadata.displayTitle?.toString()?.let { json.put("displayTitle", it) }
        item.mediaMetadata.subtitle?.toString()?.let { json.put("subtitle", it) }
        item.mediaMetadata.artworkUri?.toString()?.let { json.put("localArtworkUri", it) }

        val extrasJson = JSONObject()
        for (key in extras.keySet()) {
            @Suppress("DEPRECATION")
            when (val value = extras.get(key)) {
                is String -> extrasJson.put(key, JSONObject().put("t", "s").put("v", value))
                is Int -> extrasJson.put(key, JSONObject().put("t", "i").put("v", value))
                is Long -> extrasJson.put(key, JSONObject().put("t", "l").put("v", value))
                is Boolean -> extrasJson.put(key, JSONObject().put("t", "b").put("v", value))
                is Double -> extrasJson.put(key, JSONObject().put("t", "d").put("v", value))
            }
        }
        json.put("extras", extrasJson)
        return json
    }

    private fun hydrateFromJson(base: MediaItem, json: JSONObject): MediaItem {
        val isRadio = json.optInt("mediaType", -1) == MediaMetadata.MEDIA_TYPE_RADIO_STATION
        val metaBuilder = base.mediaMetadata.buildUpon()
        if (isRadio) {
            // Leave static title/artist/albumTitle unset on hydrated live radio MediaItems so
            // local ExoPlayer can resume live ICY/ID3 updates cleanly after handback.
            metaBuilder.setTitle(null).setArtist(null).setAlbumArtist(null).setAlbumTitle(null)
        }
        if (json.has("mediaType")) metaBuilder.setMediaType(json.getInt("mediaType"))
        if (json.has("station")) metaBuilder.setStation(json.getString("station"))
        if (json.has("displayTitle")) metaBuilder.setDisplayTitle(json.getString("displayTitle"))
        if (json.has("subtitle")) metaBuilder.setSubtitle(json.getString("subtitle"))
        val localArtwork = json.optString("localArtworkUri").takeIf { it.isNotBlank() }?.toUri()
        if (isRadio || localArtwork != null) metaBuilder.setArtworkUri(localArtwork)
        val extrasJson = json.optJSONObject("extras")
        if (extrasJson != null) {
            val bundle = Bundle()
            val keys = extrasJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entry = extrasJson.optJSONObject(key) ?: continue
                when (entry.optString("t")) {
                    "s" -> bundle.putString(key, entry.optString("v"))
                    "i" -> bundle.putInt(key, entry.optInt("v"))
                    "l" -> bundle.putLong(key, entry.optLong("v"))
                    "b" -> bundle.putBoolean(key, entry.optBoolean("v"))
                    "d" -> bundle.putDouble(key, entry.optDouble("v"))
                }
            }
            metaBuilder.setExtras(bundle)
        }
        return base.buildUpon()
            .setMediaMetadata(metaBuilder.build())
            .build()
    }

    companion object {
        private const val KEY_NIPPER_META = "nipperMeta"
        private const val MAX_CACHE_ENTRIES = 64
    }
}
