package app.openradio.playback

import android.content.res.Resources
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import app.openradio.domain.CastErrorDetail
import app.openradio.domain.CastErrorReason
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.Station
import app.openradio.ui.localizedEpisodeTitle
import app.openradio.ui.localizedStationLocation
import app.openradio.ui.localizedStationName
import java.util.Base64

/** Stable media IDs shared by the phone UI, the media session and Android Auto. */
object MediaIds {
    const val ROOT = "root"
    const val PRESETS = "presets"
    const val RECENTS = "recents"
    const val RECENT_ROOT = "recent_root"
    const val COUNTRIES = "countries"
    const val GENRES = "genres"
    const val PLAYLISTS = "playlists"
    const val PODCASTS = "podcasts"
    const val BROWSE = "browse"
    const val ALL_FAVORITES = "playlist_all"
    const val SURPRISE_ME = "action:surprise"
    private const val STATION_PREFIX = "station:"
    private const val PODCAST_PREFIX = "podcast:"
    private const val PODCAST_SHOW_PREFIX = "podcast_show:"
    private const val PLAYLIST_PREFIX = "playlist:"
    private const val SOURCE_SEPARATOR = '|'
    private const val COUNTRY_PREFIX = "country:"
    private const val GENRE_PREFIX = "genre:"

    fun station(uuid: String) = STATION_PREFIX + uuid
    fun stationId(mediaId: String): String? =
        mediaId.takeIf { it.startsWith(STATION_PREFIX) }?.removePrefix(STATION_PREFIX)?.substringBefore(SOURCE_SEPARATOR)

    /** A station browsed inside [folderId]; playing it queues that folder's stations. */
    fun stationIn(uuid: String, folderId: String) = station(uuid) + SOURCE_SEPARATOR + folderId
    fun sourceFolder(mediaId: String): String? =
        mediaId.takeIf { it.startsWith(STATION_PREFIX) }?.substringAfter(SOURCE_SEPARATOR, "")?.takeIf { it.isNotEmpty() }

    fun isPodcast(mediaId: String?): Boolean = mediaId?.startsWith(PODCAST_PREFIX) == true
    fun isSurpriseMe(mediaId: String?): Boolean = mediaId == SURPRISE_ME

    fun podcastEpisode(feedUrl: String, episodeId: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val f = enc.encodeToString(feedUrl.toByteArray(Charsets.UTF_8))
        val e = enc.encodeToString(episodeId.toByteArray(Charsets.UTF_8))
        return "$PODCAST_PREFIX$f.$e"
    }

    fun podcastEpisodeKey(mediaId: String): Pair<String, String>? {
        if (!mediaId.startsWith(PODCAST_PREFIX)) return null
        val body = mediaId.removePrefix(PODCAST_PREFIX)
        val dot = body.indexOf('.')
        if (dot <= 0 || dot >= body.lastIndex) return null
        val feedUrl = runCatching {
            String(Base64.getUrlDecoder().decode(body.substring(0, dot)), Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val episodeId = runCatching {
            String(Base64.getUrlDecoder().decode(body.substring(dot + 1)), Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return feedUrl to episodeId
    }

    fun podcastShow(feedUrl: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        return PODCAST_SHOW_PREFIX + enc.encodeToString(feedUrl.toByteArray(Charsets.UTF_8))
    }

    fun podcastShowFeedUrl(mediaId: String): String? {
        if (!mediaId.startsWith(PODCAST_SHOW_PREFIX)) return null
        val raw = mediaId.removePrefix(PODCAST_SHOW_PREFIX)
        return runCatching {
            String(Base64.getUrlDecoder().decode(raw), Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun country(code: String) = COUNTRY_PREFIX + code.uppercase()
    fun countryCode(mediaId: String): String? = mediaId.takeIf { it.startsWith(COUNTRY_PREFIX) }?.removePrefix(COUNTRY_PREFIX)

    fun genre(tag: String) = GENRE_PREFIX + tag
    fun genreTag(mediaId: String): String? = mediaId.takeIf { it.startsWith(GENRE_PREFIX) }?.removePrefix(GENRE_PREFIX)

    /** A Collection shown as an Android Auto playlist. */
    fun playlist(name: String) = PLAYLIST_PREFIX + name
    fun playlistName(mediaId: String): String? = mediaId.takeIf { it.startsWith(PLAYLIST_PREFIX) }?.removePrefix(PLAYLIST_PREFIX)
}

/** Keys for session extras (service -> controllers) and custom commands (controllers -> service). */
object SessionKeys {
    const val CMD_PLAY_ROUTINE = "app.openradio.PLAY_ROUTINE"
    const val CMD_SLEEP = "app.openradio.SLEEP_TIMER"
    const val CMD_SLEEP_ADD = "app.openradio.SLEEP_ADD_MINUTES"
    const val CMD_MOBILE_OVERRIDE = "app.openradio.MOBILE_DATA_OVERRIDE"
    const val CMD_SELECT_FEED = "app.openradio.SELECT_STREAM_FEED"
    /** Toggles favorite for the current station (notification, lock screen, Android Auto). */
    const val CMD_TOGGLE_FAVORITE = "app.openradio.TOGGLE_FAVORITE"
    const val CMD_OPEN_SLEEP_TIMER = "app.openradio.OPEN_SLEEP_TIMER"
    const val CMD_SLEEP_END_OF_TRACK = "app.openradio.SLEEP_END_OF_TRACK"
    const val CMD_SET_VOLUME_TRIM = "app.openradio.SET_VOLUME_TRIM"
    const val CMD_UPDATE_STATION_LOGO = "app.openradio.UPDATE_STATION_LOGO"
    const val CMD_TIMESHIFT_SEEK_BACK = "app.openradio.TIMESHIFT_SEEK_BACK"
    const val CMD_TIMESHIFT_SEEK_FORWARD = "app.openradio.TIMESHIFT_SEEK_FORWARD"
    const val CMD_TIMESHIFT_SEEK_FRACTION = "app.openradio.TIMESHIFT_SEEK_FRACTION"
    const val CMD_TIMESHIFT_GO_LIVE = "app.openradio.TIMESHIFT_GO_LIVE"
    const val CMD_SURPRISE_ME = "app.openradio.SURPRISE_ME"
    const val CMD_CYCLE_PODCAST_SPEED = "app.openradio.CYCLE_PODCAST_SPEED"
    const val CMD_DISCONNECT_CAST = "app.openradio.DISCONNECT_CAST"
    const val CMD_PLAY_ON_PHONE = "app.openradio.PLAY_ON_PHONE"
    const val CMD_CLEAR_CAST_ERROR = "app.openradio.CLEAR_CAST_ERROR"
    const val CMD_PREPARE_SONG_IDENTIFY = "app.openradio.PREPARE_SONG_IDENTIFY"
    const val CMD_FINISH_SONG_IDENTIFY = "app.openradio.FINISH_SONG_IDENTIFY"
    const val ARG_TRIM_DB = "trim_db"
    const val ARG_MINUTES = "minutes"
    const val ARG_FEED_URL = "feed_url"
    const val ARG_FEED_CODEC = "feed_codec"
    const val ARG_FEED_BITRATE = "feed_bitrate"
    const val ARG_FEED_HLS = "feed_hls"
    const val ARG_STATION_ID = "station_id"
    const val ARG_CUSTOM_LOGO_URL = "custom_logo_url"
    const val ARG_DELTA_MS = "delta_ms"
    const val ARG_FRACTION = "fraction"

    const val EXTRA_RECOVERY = "recovery"          // RecoveryPhase name
    const val EXTRA_ATTEMPT = "attempt"
    const val EXTRA_MAX_ATTEMPTS = "max_attempts"
    const val EXTRA_MESSAGE = "message"
    const val EXTRA_SLEEP_ENDS_AT = "sleep_ends_at" // wall-clock millis, 0 = none
    const val EXTRA_FAILURE_KIND = "failure_kind"   // FailureKind name
    const val EXTRA_HTTP_STATUS_CODE = "http_status_code" // HTTP code (0 = none)
    const val EXTRA_DEVICE_ONLINE = "device_online"
    const val EXTRA_WIFI_BLOCKED = "wifi_blocked"
    const val EXTRA_AUDIO_SESSION_ID = "audio_session_id"
    const val EXTRA_SLEEP_END_OF_TRACK = "sleep_end_of_track"
    const val EXTRA_VOLUME_TRIM_DB = "volume_trim_db"
    /** Network bytes streamed since the current station started. */
    const val EXTRA_SESSION_BYTES = "session_bytes"
    const val EXTRA_TIMESHIFT_ACTIVE = "timeshift_active"
    const val EXTRA_TIMESHIFT_BUFFERED_MS = "timeshift_buffered_ms"
    const val EXTRA_TIMESHIFT_BEHIND_MS = "timeshift_behind_ms"
    const val EXTRA_TIMESHIFT_CAPACITY_MS = "timeshift_capacity_ms"
    const val EXTRA_CAST_SUPPORTED = "cast_supported"
    const val EXTRA_CAST_REMOTE = "cast_remote"
    const val EXTRA_CAST_DEVICE_NAME = "cast_device_name"
    const val EXTRA_CAST_ERROR_TITLE = "cast_error_title"
    const val EXTRA_CAST_ERROR_MESSAGE = "cast_error_message"
    const val EXTRA_CAST_ERROR_CAN_PLAY_LOCAL = "cast_error_can_play_local"
    const val EXTRA_CAST_ERROR_CAN_TRY_ALT = "cast_error_can_try_alt"
    const val EXTRA_CAST_ERROR_REASON = "cast_error_reason"
    const val EXTRA_CAST_ERROR_TARGET_NAME = "cast_error_target_name"
    const val EXTRA_CAST_ERROR_CODEC_NOTE = "cast_error_codec_note"
    const val EXTRA_CAST_ERROR_IS_PODCAST = "cast_error_is_podcast"
    const val EXTRA_CAST_ERROR_RESTORED_TO_PHONE = "cast_error_restored_to_phone"
}

/** Writes [error] into a MediaSession extras [Bundle] for controller handoff. */
fun Bundle.putCastError(error: CastErrorDetail) {
    putString(SessionKeys.EXTRA_CAST_ERROR_TITLE, error.title)
    putString(SessionKeys.EXTRA_CAST_ERROR_MESSAGE, error.message)
    putBoolean(SessionKeys.EXTRA_CAST_ERROR_CAN_PLAY_LOCAL, error.canPlayOnPhone)
    putBoolean(SessionKeys.EXTRA_CAST_ERROR_CAN_TRY_ALT, error.canTryAlternateFeed)
    error.reason?.let { putString(SessionKeys.EXTRA_CAST_ERROR_REASON, it.name) }
    error.targetName?.let { putString(SessionKeys.EXTRA_CAST_ERROR_TARGET_NAME, it) }
    error.codecNote?.let { putString(SessionKeys.EXTRA_CAST_ERROR_CODEC_NOTE, it) }
    putBoolean(SessionKeys.EXTRA_CAST_ERROR_IS_PODCAST, error.isPodcast)
    putBoolean(SessionKeys.EXTRA_CAST_ERROR_RESTORED_TO_PHONE, error.restoredToPhone)
}

/** Reads a [CastErrorDetail] from MediaSession extras, falling back safely on unknown/missing fields. */
fun Bundle.readCastError(): CastErrorDetail? {
    val title = getString(SessionKeys.EXTRA_CAST_ERROR_TITLE) ?: return null
    val reasonName = getString(SessionKeys.EXTRA_CAST_ERROR_REASON)
    val reason = reasonName?.let { name -> CastErrorReason.entries.firstOrNull { it.name == name } }
    return CastErrorDetail(
        title = title,
        message = getString(SessionKeys.EXTRA_CAST_ERROR_MESSAGE).orEmpty(),
        canPlayOnPhone = getBoolean(SessionKeys.EXTRA_CAST_ERROR_CAN_PLAY_LOCAL, true),
        canTryAlternateFeed = getBoolean(SessionKeys.EXTRA_CAST_ERROR_CAN_TRY_ALT, false),
        reason = reason,
        targetName = getString(SessionKeys.EXTRA_CAST_ERROR_TARGET_NAME)?.takeIf { it.isNotBlank() },
        codecNote = getString(SessionKeys.EXTRA_CAST_ERROR_CODEC_NOTE)?.takeIf { it.isNotBlank() },
        isPodcast = getBoolean(SessionKeys.EXTRA_CAST_ERROR_IS_PODCAST, false),
        restoredToPhone = getBoolean(SessionKeys.EXTRA_CAST_ERROR_RESTORED_TO_PHONE, false),
    )
}

/** Standard Android Auto browse / completion extras (androidx.media.utils.MediaConstants values). */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object CarMediaExtras {
    const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
    const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
    const val CONTENT_STYLE_PLAYABLE_HINT = androidx.media3.session.MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE
    const val CONTENT_STYLE_BROWSABLE_HINT = androidx.media3.session.MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE
    const val CONTENT_STYLE_SINGLE_ITEM_HINT = androidx.media3.session.MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM
    const val CONTENT_STYLE_GROUP_TITLE_HINT = androidx.media3.session.MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE
    const val CONTENT_STYLE_LIST_ITEM = androidx.media3.session.MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
    const val CONTENT_STYLE_GRID_ITEM = androidx.media3.session.MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
    const val CONTENT_STYLE_CATEGORY_GRID_ITEM = androidx.media3.session.MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_GRID_ITEM

    const val COMPLETION_STATUS = androidx.media3.session.MediaConstants.EXTRAS_KEY_COMPLETION_STATUS
    const val COMPLETION_PERCENTAGE = androidx.media3.session.MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE
    const val COMPLETION_NOT_PLAYED = androidx.media3.session.MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED
    const val COMPLETION_PARTIALLY_PLAYED = androidx.media3.session.MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED
    const val COMPLETION_FULLY_PLAYED = androidx.media3.session.MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED
}

private const val X_URL = "x_stream_url"
private const val X_COUNTRY = "x_country"
private const val X_CC = "x_cc"
private const val X_STATE = "x_state"
private const val X_TAGS = "x_tags"
private const val X_CODEC = "x_codec"
private const val X_BITRATE = "x_bitrate"
private const val X_HLS = "x_hls"
private const val X_CUSTOM = "x_custom"
private const val X_LAT = "x_lat"
private const val X_LON = "x_lon"
private const val X_FAVICON = "x_favicon"
private const val X_CUSTOM_LOGO = "x_custom_logo"

private const val X_POD_FEED = "x_pod_feed"
private const val X_POD_EP_ID = "x_pod_ep_id"
private const val X_POD_TITLE = "x_pod_title"
private const val X_POD_SHOW = "x_pod_show"
private const val X_POD_AUTHOR = "x_pod_author"
private const val X_POD_AUDIO = "x_pod_audio"
private const val X_POD_ARTWORK = "x_pod_artwork"
private const val X_POD_DURATION = "x_pod_duration"

/** Builds a media item. [playable] adds the stream URI so a player can load it; browse items omit it. */
fun Station.toMediaItem(
    playable: Boolean,
    sourceFolder: String? = null,
    groupTitle: String? = null,
    resources: Resources? = null,
): MediaItem {
    val extras = Bundle().apply {
        putString(X_URL, streamUrl)
        putString(X_COUNTRY, country)
        putString(X_CC, countryCode)
        putString(X_STATE, state)
        putString(X_TAGS, tags.joinToString(","))
        putString(X_CODEC, codec)
        putInt(X_BITRATE, bitrate)
        putBoolean(X_HLS, isHls)
        putBoolean(X_CUSTOM, isCustom)
        putString(X_FAVICON, faviconUrl)
        putString(X_CUSTOM_LOGO, customLogoUrl)
        latitude?.let { putDouble(X_LAT, it) }
        longitude?.let { putDouble(X_LON, it) }
        if (!groupTitle.isNullOrBlank()) {
            putString(CarMediaExtras.CONTENT_STYLE_GROUP_TITLE_HINT, groupTitle)
        }
    }
    val shownName = displayName(resources)
    val subtitleText = buildList {
        val loc = displayLocation(resources)
        if (loc.isNotEmpty()) add(loc)
        val firstTag = tags.firstOrNull { it.isNotBlank() }
        if (firstTag != null && !loc.equals(firstTag, ignoreCase = true)) {
            add(firstTag.replaceFirstChar { it.uppercase() })
        }
    }.joinToString(" · ").ifEmpty { null }
    val metadata = MediaMetadata.Builder()
        // Playable items leave title unset so in-stream ICY track titles can populate it;
        // displayTitle and station keep the station name for notifications, car and UI. Only
        // displayTitle may be translated; toStation() and track parsing rely on the stored name.
        .apply { if (!playable) setTitle(shownName) }
        .setDisplayTitle(shownName)
        .setSubtitle(subtitleText)
        .setStation(name)
        .setArtworkUri(ArtworkContentProvider.toExternalArtworkUri(effectiveLogoUrl))
        .setIsPlayable(true)
        .setIsBrowsable(false)
        .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
        .setExtras(extras)
        .build()
    val builder = MediaItem.Builder()
        .setMediaId(sourceFolder?.let { MediaIds.stationIn(id, it) } ?: MediaIds.station(id))
        .setMediaMetadata(metadata)
    if (playable) {
        builder.setUri(streamUrl)
        if (isHls || streamUrl.contains(".m3u8", ignoreCase = true)) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
    }
    return builder.build()
}

/** Reconstructs the station carried by a media item (works for items created by [toMediaItem]). */
fun MediaItem.toStation(): Station? {
    val id = MediaIds.stationId(mediaId) ?: return null
    val x: Bundle? = mediaMetadata.extras
    val url = localConfiguration?.uri?.toString() ?: x?.getString(X_URL) ?: return null
    val customLogo = x?.getString(X_CUSTOM_LOGO)?.takeIf { it.isNotBlank() }
    val favicon = if (x?.containsKey(X_FAVICON) == true) {
        x.getString(X_FAVICON)
    } else {
        mediaMetadata.artworkUri?.toString()?.takeUnless(ArtworkContentProvider::isDefaultLogoUri)
    }
    return Station(
        id = id,
        name = mediaMetadata.station?.toString() ?: mediaMetadata.displayTitle?.toString()
            ?: mediaMetadata.title?.toString() ?: "Station",
        streamUrl = url,
        faviconUrl = favicon,
        country = x?.getString(X_COUNTRY),
        countryCode = x?.getString(X_CC),
        state = x?.getString(X_STATE),
        tags = x?.getString(X_TAGS).orEmpty().split(',').filter { it.isNotBlank() },
        codec = x?.getString(X_CODEC),
        bitrate = x?.getInt(X_BITRATE) ?: 0,
        isHls = x?.getBoolean(X_HLS) ?: false,
        latitude = if (x?.containsKey(X_LAT) == true) x.getDouble(X_LAT) else null,
        longitude = if (x?.containsKey(X_LON) == true) x.getDouble(X_LON) else null,
        isCustom = x?.getBoolean(X_CUSTOM) ?: id.startsWith("custom:"),
        customLogoUrl = customLogo,
    )
}

/** Name to show; pass [resources] to translate the stored default name of an unnamed preview. */
internal fun Station.displayName(resources: Resources?): String =
    resources?.let { localizedStationName(it, this) } ?: name

/** Location line to show; pass [resources] to translate the stored "Custom Stream" label. */
internal fun Station.displayLocation(resources: Resources?): String =
    resources?.let { localizedStationLocation(it, this) } ?: location

/** Title to show; pass [resources] to translate the stored "Untitled episode" label. */
internal fun PodcastEpisodePlayback.displayTitle(resources: Resources?): String =
    resources?.let { localizedEpisodeTitle(it, title) } ?: title

/** Builds a Media3 [MediaItem] for streaming, seeking, resuming, or browsing a podcast episode. */
fun PodcastEpisodePlayback.toMediaItem(
    playable: Boolean = true,
    groupTitle: String? = null,
    subtitleOverride: String? = null,
    progressFraction: Float? = null,
    completed: Boolean = false,
    resources: Resources? = null,
): MediaItem {
    val shownTitle = displayTitle(resources)
    val extras = Bundle().apply {
        putString(X_POD_FEED, feedUrl)
        putString(X_POD_EP_ID, episodeId)
        // The shown title may be translated; saved progress must keep the original.
        putString(X_POD_TITLE, title)
        putString(X_POD_SHOW, showTitle)
        putString(X_POD_AUTHOR, author)
        putString(X_POD_AUDIO, audioUrl)
        putString(X_POD_ARTWORK, artworkUrl)
        putLong(X_POD_DURATION, durationMs)
        if (!groupTitle.isNullOrBlank()) {
            putString(CarMediaExtras.CONTENT_STYLE_GROUP_TITLE_HINT, groupTitle)
        }
        when {
            completed -> {
                putInt(CarMediaExtras.COMPLETION_STATUS, CarMediaExtras.COMPLETION_FULLY_PLAYED)
                putDouble(CarMediaExtras.COMPLETION_PERCENTAGE, 1.0)
            }
            progressFraction != null && progressFraction > 0.01f -> {
                putInt(CarMediaExtras.COMPLETION_STATUS, CarMediaExtras.COMPLETION_PARTIALLY_PLAYED)
                putDouble(CarMediaExtras.COMPLETION_PERCENTAGE, progressFraction.toDouble().coerceIn(0.0, 1.0))
            }
            else -> {
                putInt(CarMediaExtras.COMPLETION_STATUS, CarMediaExtras.COMPLETION_NOT_PLAYED)
            }
        }
    }
    val metadata = MediaMetadata.Builder()
        .setTitle(shownTitle)
        .setDisplayTitle(shownTitle)
        .setArtist(author ?: showTitle)
        .setAlbumTitle(showTitle)
        .setSubtitle(subtitleOverride ?: showTitle)
        .setArtworkUri(ArtworkContentProvider.toExternalArtworkUri(artworkUrl))
        .setIsPlayable(true)
        .setIsBrowsable(false)
        .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
        .setExtras(extras)
        .build()
    val builder = MediaItem.Builder()
        .setMediaId(MediaIds.podcastEpisode(feedUrl, episodeId))
        .setMediaMetadata(metadata)
    if (playable) {
        builder.setUri(audioUrl)
        if (audioUrl.contains(".m3u8", ignoreCase = true)) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
    }
    return builder.build()
}

/** Reconstructs the podcast episode carried by a media item created by [toMediaItem]. */
fun MediaItem.toPodcastEpisode(): PodcastEpisodePlayback? {
    if (!MediaIds.isPodcast(mediaId)) return null
    val x = mediaMetadata.extras ?: return null
    val feedUrl = x.getString(X_POD_FEED)?.takeIf { it.isNotBlank() } ?: return null
    val episodeId = x.getString(X_POD_EP_ID)?.takeIf { it.isNotBlank() } ?: return null
    val audioUrl = localConfiguration?.uri?.toString() ?: x.getString(X_POD_AUDIO)?.takeIf { it.isNotBlank() } ?: return null
    val title = x.getString(X_POD_TITLE) ?: mediaMetadata.title?.toString() ?: mediaMetadata.displayTitle?.toString() ?: "Episode"
    val showTitle = x.getString(X_POD_SHOW)?.takeIf { it.isNotBlank() }
        ?: mediaMetadata.albumTitle?.toString()
        ?: mediaMetadata.subtitle?.toString()
        ?: "Podcast"
    val art = if (x.containsKey(X_POD_ARTWORK)) {
        x.getString(X_POD_ARTWORK)
    } else {
        mediaMetadata.artworkUri?.toString()?.takeUnless(ArtworkContentProvider::isDefaultLogoUri)
    }
    return PodcastEpisodePlayback(
        feedUrl = feedUrl,
        episodeId = episodeId,
        title = title,
        showTitle = showTitle,
        author = x.getString(X_POD_AUTHOR),
        audioUrl = audioUrl,
        artworkUrl = art,
        durationMs = x.getLong(X_POD_DURATION, 0L),
    )
}
