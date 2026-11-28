package app.openradio.playback

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.cast.DefaultMediaItemConverter
import androidx.media3.cast.MediaItemConverter
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import app.openradio.domain.CastStreamSupport
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaQueueItem
import org.json.JSONObject

/**
 * Wraps Media3's [DefaultMediaItemConverter] so Nipper FM live radio streams and podcast episodes
 * load reliably on the Google Cast Default Media Receiver and round-trip all station/episode
 * metadata intact back into [MediaItem]:
 *
 * 1. Always populates a valid MIME type (`application/x-mpegURL`, `audio/mpeg`, `audio/aac`, etc.).
 * 2. Marks radio stations with a live configuration so Cast sets `MediaInfo.STREAM_TYPE_LIVE` and
 *    fills a visible receiver title (station name) since local playable items leave `title` unset
 *    for ICY metadata.
 * 3. Strips `content://` and `file://` artwork URIs before sending to Cast, sending only public
 *    `http://` or `https://` artwork URLs the receiver can actually fetch.
 * 4. Preserves Nipper FM's `mediaMetadata.extras`, `mediaType`, `station`, and local artwork URI
 *    across Cast timeline refreshes so [MediaItem.toStation] and [MediaItem.toPodcastEpisode]
 *    keep working identically during remote playback and handback.
 */
@OptIn(UnstableApi::class)
internal class RadioCastMediaItemConverter(
    private val delegate: MediaItemConverter = DefaultMediaItemConverter(),
) : MediaItemConverter {

    /** Bounded in-memory cache of original local MediaItems keyed by mediaId. */
    private val itemCache = object : LinkedHashMap<String, MediaItem>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MediaItem>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    override fun toMediaQueueItem(mediaItem: MediaItem): MediaQueueItem {
        val local = requireNotNull(mediaItem.localConfiguration) {
            "MediaItem must have a localConfiguration to cast: ${mediaItem.mediaId}"
        }
        synchronized(itemCache) {
            itemCache[mediaItem.mediaId] = mediaItem
        }

        val url = local.uri.toString()
        val podcast = mediaItem.toPodcastEpisode()
        val station = if (podcast == null) mediaItem.toStation() else null
        val isRadio = station != null || MediaIds.stationId(mediaItem.mediaId) != null

        val mimeType = CastStreamSupport.inferMimeType(
            url = url,
            explicitMime = local.mimeType,
            codec = station?.codec,
            isHls = station?.isHls == true,
        )

        val publicArtworkUri: Uri? = when {
            podcast != null -> podcast.artworkUrl?.takeIf(CastStreamSupport::isPublicHttpUrl)?.toUri()
            station != null -> listOf(station.customLogoUrl, station.faviconUrl)
                .firstOrNull(CastStreamSupport::isPublicHttpUrl)
                ?.toUri()
            else -> mediaItem.mediaMetadata.artworkUri
                ?.toString()
                ?.takeIf(CastStreamSupport::isPublicHttpUrl)
                ?.toUri()
        }

        val castMetadataBuilder = mediaItem.mediaMetadata.buildUpon()
            .setArtworkUri(publicArtworkUri)
            .setArtworkData(null, null)

        if (isRadio) {
            val stationName = station?.name
                ?: mediaItem.mediaMetadata.station?.toString()
                ?: mediaItem.mediaMetadata.displayTitle?.toString()
            if (mediaItem.mediaMetadata.title.isNullOrBlank() && !stationName.isNullOrBlank()) {
                castMetadataBuilder.setTitle(stationName)
            }
            if (mediaItem.mediaMetadata.subtitle.isNullOrBlank() && !station?.location.isNullOrBlank()) {
                castMetadataBuilder.setSubtitle(station?.location)
            }
            castMetadataBuilder.setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
        } else if (podcast != null) {
            castMetadataBuilder
                .setTitle(podcast.title)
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
        val nipperMeta = serializeNipperMeta(mediaItem)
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
        val metaBuilder = base.mediaMetadata.buildUpon()
        if (json.has("mediaType")) metaBuilder.setMediaType(json.getInt("mediaType"))
        if (json.has("station")) metaBuilder.setStation(json.getString("station"))
        if (json.has("displayTitle")) metaBuilder.setDisplayTitle(json.getString("displayTitle"))
        if (json.has("localArtworkUri")) {
            val raw = json.getString("localArtworkUri")
            if (raw.isNotBlank()) metaBuilder.setArtworkUri(raw.toUri())
        }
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
