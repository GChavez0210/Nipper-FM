package app.openradio.ui.components

import android.graphics.BitmapFactory
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.openradio.R
import app.openradio.domain.PlaybackStatus
import app.openradio.domain.Station
import app.openradio.ui.localizedStationLocation
import app.openradio.ui.stationDisplayName
import app.openradio.ui.theme.LocalNeumorphicStyle
import app.openradio.ui.theme.neuInset
import app.openradio.ui.theme.neuRaised
import coil3.compose.SubcomposeAsyncImage

/**
 * Unified top-level tab header with optional Nipper FM brand mark, bold editorial title,
 * and calm neutral trailing actions.
 */
@Composable
fun NipperTopBar(
    title: String,
    modifier: Modifier = Modifier,
    showLogo: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showLogo) {
            NipperLogo(
                contentDescription = null,
                modifier = Modifier.size(30.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

/**
 * Unified sub-screen top bar with consistent back navigation and optional trailing actions.
 */
@Composable
fun NipperSubTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backDescription: String = stringResource(R.string.action_back),
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = backDescription,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

/** Subtle 3-bar animated equalizer icon indicating active playback. */
@Composable
fun AnimatedEqualizerBars(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val transition = rememberInfiniteTransition(label = "eq-bars")
    val bar1 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eq-bar-1",
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.90f,
        targetValue = 0.30f,
        animationSpec = infiniteRepeatable(
            animation = tween(560, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eq-bar-2",
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(370, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "eq-bar-3",
    )
    Canvas(modifier.semantics { contentDescription = "" }) {
        val levels = floatArrayOf(bar1, bar2, bar3)
        val count = levels.size
        val gap = size.width / (count * 2f)
        val barWidth = (size.width - gap * (count - 1)) / count
        levels.forEachIndexed { idx, level ->
            val h = size.height * level
            val x = idx * (barWidth + gap)
            drawRoundRect(
                color = color,
                topLeft = Offset(x, size.height - h),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

/**
 * The current song's cover art, preferring embedded APIC [artworkBytes] (decoded off the main
 * thread) over [artworkUrl], and falling back to [StationCover] while loading or on failure.
 */
@Composable
fun TrackCover(
    station: Station,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    artworkBytes: ByteArray? = null,
    cornerRadius: Dp = 12.dp,
) {
    // Tag each decoded bitmap with the bytes it came from so a previous track's cover is never
    // shown, even for a frame, after artworkBytes changes or is cleared.
    val decoded by produceState<Pair<ByteArray, androidx.compose.ui.graphics.ImageBitmap>?>(
        initialValue = null,
        key1 = artworkBytes,
    ) {
        value = if (artworkBytes != null && artworkBytes.isNotEmpty()) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                decodeEmbeddedArtwork(artworkBytes)?.let { artworkBytes to it.asImageBitmap() }
            }
        } else {
            null
        }
    }
    val artworkDesc = stringResource(R.string.album_artwork_desc)
    val embeddedBitmap = decoded?.takeIf { it.first === artworkBytes }?.second
    val shape = RoundedCornerShape(cornerRadius)
    if (embeddedBitmap != null) {
        Box(modifier.aspectRatio(1f).clip(shape), contentAlignment = Alignment.Center) {
            Image(
                bitmap = embeddedBitmap,
                contentDescription = artworkDesc,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }
    if (artworkUrl.isNullOrBlank()) {
        StationCover(station, modifier, cornerRadius = cornerRadius)
        return
    }
    Box(modifier.aspectRatio(1f).clip(shape), contentAlignment = Alignment.Center) {
        SubcomposeAsyncImage(
            model = artworkUrl,
            contentDescription = artworkDesc,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            loading = { StationCover(station, Modifier.fillMaxSize(), cornerRadius = cornerRadius) },
            error = { StationCover(station, Modifier.fillMaxSize(), cornerRadius = cornerRadius) },
        )
    }
}

/** Longest edge, in px, for decoded embedded cover art; enough for a full-width Now Playing cover. */
internal const val EMBEDDED_ARTWORK_MAX_PX = 1024

/**
 * Decodes embedded APIC bytes, downsampling large covers (ID3 art can be 3000 px or more) so a
 * single tag cannot allocate tens of MB. Returns null for malformed data or on decode errors.
 */
internal fun decodeEmbeddedArtwork(bytes: ByteArray, maxPx: Int = EMBEDDED_ARTWORK_MAX_PX): android.graphics.Bitmap? =
    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = embeddedArtworkSampleSize(bounds.outWidth, bounds.outHeight, maxPx)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

/** Largest power-of-two sample size that keeps the longest edge at or above [maxPx]. */
internal fun embeddedArtworkSampleSize(width: Int, height: Int, maxPx: Int): Int {
    var sample = 1
    val longest = maxOf(width, height)
    while (longest / (sample * 2) >= maxPx) sample *= 2
    return sample
}

/**
 * Renders the Nipper FM logo for the active theme: the original white-on-transparent logo in dark
 * mode, and the dedicated light-background logo in light mode.
 */
@Composable
fun NipperLogo(
    modifier: Modifier = Modifier,
    contentDescription: String? = stringResource(R.string.app_name),
) {
    val painter = if (LocalNeumorphicStyle.current.isDark) {
        painterResource(R.drawable.nipper_fm_logo)
    } else {
        val resources = LocalResources.current
        val density = resources.displayMetrics.densityDpi
        remember(resources, density) {
            val badge = resources.getDrawable(R.drawable.nipper_fm_light_badge, null)
            BitmapPainter(badge.toBitmap().asImageBitmap())
        }
    }
    Image(
        painter = painter,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

@Composable
fun StationCover(
    station: Station,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val backing = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(backing),
        contentAlignment = Alignment.Center,
    ) {
        val logo: @Composable () -> Unit = {
            NipperLogo(modifier = Modifier.fillMaxSize(0.76f))
        }
        val imageUrl = station.effectiveLogoUrl
        if (imageUrl.isNullOrBlank()) {
            logo()
        } else {
            SubcomposeAsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                loading = { logo() },
                error = { logo() },
            )
        }
    }
}

@Composable
fun StationArt(
    station: Station,
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
) {
    StationCover(station, modifier.size(size), cornerRadius = cornerRadius)
}

/**
 * Clean, borderless station row sitting directly on the canvas with crisp rounded artwork,
 * animated live equalizer indicator when playing, and unboxed trailing actions.
 */
@Composable
fun StationRow(
    station: Station,
    isFavorite: Boolean,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    failedLastAttempt: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    val accent = MaterialTheme.colorScheme.primary
    val errColor = MaterialTheme.colorScheme.error
    val rowShape = RoundedCornerShape(16.dp)
    val activeBg = if (isCurrent) accent.copy(alpha = 0.09f) else Color.Transparent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(rowShape)
            .background(activeBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StationArt(station, 52.dp, cornerRadius = 12.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stationDisplayName(station),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isCurrent && !failedLastAttempt) accent else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isCurrent && !failedLastAttempt) {
                    Spacer(Modifier.width(8.dp))
                    if (isPlaying) {
                        AnimatedEqualizerBars(color = accent, modifier = Modifier.size(13.dp))
                    } else {
                        Icon(
                            Icons.Filled.Pause,
                            contentDescription = stringResource(R.string.playback_status_paused),
                            tint = accent.copy(alpha = 0.75f),
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
            val resources = LocalResources.current
            val metaParts = buildList {
                val loc = localizedStationLocation(resources, station)
                if (loc.isNotEmpty()) add(loc)
                val firstTag = station.tags.firstOrNull { it.isNotBlank() }
                if (firstTag != null && !loc.equals(firstTag, ignoreCase = true)) {
                    add(firstTag.replaceFirstChar { it.uppercase() })
                }
                if (station.bitrate > 0) add("${station.bitrate}k")
            }
            val sub = metaParts.joinToString(" · ")
            if (sub.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (failedLastAttempt) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = errColor,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(R.string.favorites_failed_last_attempt),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = errColor,
                    )
                }
            }
        }
        trailing()
        FavoriteButton(isFavorite, stationDisplayName(station), onToggle = onToggleFavorite)
    }
}

@Composable
fun FavoriteButton(
    isFavorite: Boolean,
    name: String,
    description: String = stringResource(
        if (isFavorite) R.string.favorite_remove_desc else R.string.favorite_add_desc,
        name,
    ),
    onToggle: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val haptics = LocalHapticFeedback.current
    IconButton(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            onToggle()
        },
        modifier = Modifier.size(42.dp),
    ) {
        Icon(
            if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = description,
            tint = if (isFavorite) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
fun PinButton(pinned: Boolean, name: String, enabled: Boolean = true, onToggle: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    IconButton(
        onClick = onToggle,
        enabled = enabled || pinned,
        modifier = Modifier.size(40.dp),
    ) {
        Icon(
            if (pinned) Icons.Filled.DirectionsCar else Icons.Outlined.DirectionsCar,
            contentDescription = stringResource(
                if (pinned) R.string.pin_remove_desc else R.string.pin_add_desc,
                name,
            ),
            tint = if (pinned) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun PlayPauseButton(
    isPlaying: Boolean,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highContrast: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = LocalNeumorphicStyle.current.isDark
    val haptics = LocalHapticFeedback.current
    val bgColor = if (highContrast) {
        if (isDark) Color(0xFFF6F8FC) else Color(0xFF141923)
    } else {
        colors.primary
    }
    val fgColor = if (highContrast) {
        if (isDark) Color(0xFF0F1116) else Color(0xFFFFFFFF)
    } else {
        colors.onPrimary
    }
    val playPauseDesc = stringResource(if (isPlaying) R.string.action_pause else R.string.action_play)
    Surface(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            onClick()
        },
        shape = CircleShape,
        color = bgColor,
        contentColor = fgColor,
        modifier = modifier.size(size).semantics {
            contentDescription = playPauseDesc
        },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Crossfade(targetState = isPlaying, label = "Playback icon") { playing ->
                Icon(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(size * 0.48f),
                )
            }
        }
    }
}

@Composable
fun StatusChip(
    status: PlaybackStatus,
    attempt: Int,
    max: Int,
    modifier: Modifier = Modifier,
    behindLive: Boolean = false,
    extraDetail: String? = null,
) {
    val (label, icon) = when (status) {
        PlaybackStatus.Live -> stringResource(
            if (behindLive) R.string.status_chip_replaying else R.string.status_chip_live,
        ) to Icons.Outlined.Sensors
        PlaybackStatus.Buffering -> stringResource(R.string.status_chip_buffering) to Icons.Outlined.Sync
        PlaybackStatus.Reconnecting -> (
            if (max > 0) stringResource(R.string.status_chip_reconnecting_progress, attempt, max)
            else stringResource(R.string.status_chip_reconnecting)
        ) to Icons.Outlined.Sync
        PlaybackStatus.Paused -> stringResource(R.string.status_chip_paused) to Icons.Filled.Pause
        PlaybackStatus.Unavailable -> stringResource(R.string.status_chip_unavailable) to Icons.Outlined.ErrorOutline
        PlaybackStatus.None -> return
    }
    val bad = status == PlaybackStatus.Unavailable
    val isLive = status == PlaybackStatus.Live && !behindLive
    val fg = when {
        bad -> MaterialTheme.colorScheme.error
        isLive -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val fullLabel = if (!extraDetail.isNullOrBlank() && isLive) "$label · $extraDetail" else label
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (bad) fg.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
            )
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isLive) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(fg),
            )
        } else {
            Icon(icon, null, Modifier.size(13.dp), tint = fg)
        }
        Spacer(Modifier.width(6.dp))
        Text(
            fullLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (bad) fg else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Static decorative waveform inside a recessed trough; real metering is post-MVP. */
@Composable
fun WaveformArt(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val heights = remember {
        List(44) { i ->
            0.22f + 0.78f * kotlin.math.abs(kotlin.math.sin(i * 0.55f) * kotlin.math.cos(i * 0.23f))
        }
    }
    Box(
        modifier = modifier
            .neuInset(shape = RoundedCornerShape(16.dp), depth = 3.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Canvas(Modifier.fillMaxWidth().height(34.dp).semantics { contentDescription = "" }) {
            val gap = size.width / heights.size
            heights.forEachIndexed { i, h ->
                val bar = size.height * h
                val active = i % 3 != 0
                drawLine(
                    color = if (active) color.copy(alpha = 0.9f) else color.copy(alpha = 0.35f),
                    start = Offset(gap * i + gap / 2, (size.height - bar) / 2),
                    end = Offset(gap * i + gap / 2, (size.height + bar) / 2),
                    strokeWidth = gap * 0.44f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        when {
            trailingAction != null -> trailingAction()
            trailing != null -> Text(
                trailing,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun MessagePanel(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(20.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (body.isNotEmpty()) {
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.FilledTonalButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}
