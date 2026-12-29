package app.openradio.ui.podcasts

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.openradio.R
import app.openradio.domain.EpisodeProgress
import app.openradio.domain.FeedUrlNormalizer
import app.openradio.domain.PodcastEpisode
import app.openradio.domain.PodcastShow
import app.openradio.domain.PodcastSummary
import app.openradio.ui.AppViewModel
import app.openradio.ui.UiMessage
import app.openradio.ui.components.AnimatedEqualizerBars
import app.openradio.ui.components.CompactNeuSearchField
import app.openradio.ui.components.MessagePanel
import app.openradio.ui.components.NipperLogo
import app.openradio.ui.components.NipperSubTopBar
import app.openradio.ui.components.NipperTopBar
import app.openradio.ui.components.SectionHeader
import app.openradio.ui.formatPodcastDate
import app.openradio.ui.localizedEpisodeDuration
import app.openradio.ui.localizedEpisodeTitle
import app.openradio.ui.localizedPodcastCategoryLabel
import app.openradio.ui.theme.LocalNeumorphicStyle
import app.openradio.ui.theme.neuInset
import app.openradio.ui.theme.neuRaised
import app.openradio.ui.theme.rememberArtworkAmbientColor
import app.openradio.ui.theme.tabular
import coil3.compose.SubcomposeAsyncImage

private enum class PodcastMode(@param:StringRes val labelRes: Int) {
    Following(R.string.podcasts_mode_following),
    Discover(R.string.podcasts_mode_discover),
}

@Composable
fun PodcastsScreen(
    vm: AppViewModel,
    onOpenSettings: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = vm.podcasts
    val detail by controller.detail.collectAsState()
    val followedKeys by controller.followedKeys.collectAsState()
    val followedShows by controller.followedShows.collectAsState()
    val recentProgress by controller.recentProgress.collectAsState()
    val playerUi by vm.playback.state.collectAsState()
    val searchQuery by controller.searchQuery.collectAsState()

    val focusManager = LocalFocusManager.current
    val hasLibrary = followedShows.isNotEmpty() || recentProgress.any { !it.completed && it.positionMs > 0L }
    var activeMode by rememberSaveable { mutableStateOf(if (hasLibrary) PodcastMode.Following else PodcastMode.Discover) }
    var showAddRss by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        controller.onPodcastsOpened()
    }

    if (detail != null) {
        BackHandler { controller.closeDetail() }
        PodcastDetailView(
            detail = detail!!,
            controller = controller,
            isFollowed = controller.isFollowed(detail!!.canonicalUrl),
            currentEpisodeId = playerUi.podcastEpisode?.episodeId,
            currentFeedUrl = playerUi.podcastEpisode?.feedUrl,
            isActivelyPlaying = playerUi.isPlaying,
            onPlayEpisode = { ep, fromStart ->
                controller.playEpisode(
                    showTitle = detail!!.title,
                    author = detail!!.author,
                    showArtworkUrl = detail!!.artworkUrl,
                    episode = ep,
                    fromStart = fromStart,
                )
                onOpenNowPlaying()
            },
            modifier = modifier,
        )
        return
    }

    Column(modifier.fillMaxSize()) {
        NipperTopBar(
            title = stringResource(R.string.nav_podcasts),
            actions = {
                IconButton(onClick = { showAddRss = true }) {
                    Icon(
                        Icons.Filled.RssFeed,
                        contentDescription = stringResource(R.string.podcasts_add_rss_opml),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.action_settings),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )

        // Persistent recessed search pill (replaces dedicated Search tab)
        CompactNeuSearchField(
            value = searchQuery,
            onValueChange = controller::onSearchQueryChange,
            placeholder = stringResource(R.string.podcasts_search_placeholder),
            onSearch = {
                controller.submitSearchNow()
                focusManager.clearFocus()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )

        if (searchQuery.isNotBlank()) {
            SearchResultsContent(
                controller = controller,
                followedKeys = followedKeys,
                onOpenAddRss = { showAddRss = true },
                modifier = Modifier.weight(1f),
            )
        } else {
            // Streamlined 2-mode tactile segmented switcher: Following | Discover
            val accent = MaterialTheme.colorScheme.primary
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .neuInset(shape = RoundedCornerShape(18.dp), depth = 3.5.dp)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PodcastMode.entries.forEach { mode ->
                    val selected = activeMode == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (selected) {
                                    Modifier.neuRaised(shape = RoundedCornerShape(14.dp), elevation = 4.dp)
                                } else {
                                    Modifier
                                },
                            )
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = { activeMode = mode },
                            )
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(mode.labelRes),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }

            when (activeMode) {
                PodcastMode.Following -> FollowingContent(
                    controller = controller,
                    onOpenAddRss = { showAddRss = true },
                    onSwitchToDiscover = { activeMode = PodcastMode.Discover },
                    onResumeEpisode = { prog ->
                        controller.resumeRecentEpisode(prog)
                        onOpenNowPlaying()
                    },
                    modifier = Modifier.weight(1f),
                )
                PodcastMode.Discover -> DiscoverContent(
                    controller = controller,
                    followedKeys = followedKeys,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showAddRss) {
        AddRssFeedDialog(
            controller = controller,
            onDismiss = { showAddRss = false },
        )
    }
}

@Composable
private fun DiscoverContent(
    controller: PodcastsController,
    followedKeys: Set<String>,
    modifier: Modifier = Modifier,
) {
    val top50 by controller.top50.collectAsState()
    val browse by controller.browse.collectAsState()
    val accent = MaterialTheme.colorScheme.primary
    val isDark = LocalNeumorphicStyle.current.isDark
    val resources = LocalResources.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        val notice = top50.staleNotice ?: browse.tagsStaleNotice ?: browse.showsStaleNotice
        if (notice != null) {
            item(key = "stale-notice") {
                StaleNoticeBanner(notice.resolve(resources)) {
                    controller.loadTop50(forceRefresh = true)
                    controller.retryBrowse()
                }
            }
        }

        // Top Charts horizontal cover carousel
        item(key = "top50-section-header") {
            SectionHeader(
                text = stringResource(R.string.podcasts_top_charts),
                trailingAction = {
                    IconButton(
                        onClick = { controller.loadTop50(forceRefresh = true) },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.podcasts_refresh_top_charts),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                },
            )
        }

        when {
            top50.loading && top50.shows.isEmpty() -> {
                item(key = "top50-loading") { LoadingBox(stringResource(R.string.podcasts_loading_charts)) }
            }
            top50.error != null && top50.shows.isEmpty() -> {
                item(key = "top50-error") {
                    MessagePanel(
                        title = stringResource(R.string.podcasts_error_top_charts_title),
                        body = top50.error!!.resolve(resources),
                        actionLabel = stringResource(R.string.action_retry),
                        onAction = { controller.loadTop50(forceRefresh = true) },
                    )
                }
            }
            top50.shows.isNotEmpty() -> {
                item(key = "top50-carousel") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(top50.shows.take(20), key = { "chart:${it.feedUrl}" }) { summary ->
                            ChartPodcastCard(
                                summary = summary,
                                onClick = { controller.openSummary(summary) },
                            )
                        }
                    }
                }
            }
        }

        // Categories chip strip + borderless show rows
        item(key = "categories-header") {
            SectionHeader(stringResource(R.string.podcasts_browse_categories))
        }

        if (browse.tagsLoading && browse.tags.isEmpty()) {
            item(key = "tags-loading") { LoadingBox(stringResource(R.string.podcasts_loading_categories)) }
        } else if (browse.tagsError != null && browse.tags.isEmpty()) {
            item(key = "tags-error") {
                MessagePanel(
                    title = stringResource(R.string.podcasts_error_categories_title),
                    body = browse.tagsError!!.resolve(resources),
                    actionLabel = stringResource(R.string.action_retry),
                    onAction = controller::retryBrowse,
                )
            }
        } else if (browse.tags.isNotEmpty()) {
            item(key = "tags-row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(browse.tags, key = { it.tag }) { tag ->
                        val selected = browse.selectedTag?.tag == tag.tag
                        val shape = RoundedCornerShape(50)
                        val bg = if (selected) accent
                        else if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(shape)
                                .background(bg)
                                .clickable { controller.selectTag(tag) }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                localizedPodcastCategoryLabel(resources, tag),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            when {
                browse.showsLoading && browse.shows.isEmpty() -> {
                    item(key = "shows-loading") {
                        val selectedTag = browse.selectedTag
                        LoadingBox(
                            if (selectedTag != null) {
                                stringResource(
                                    R.string.podcasts_loading_category,
                                    localizedPodcastCategoryLabel(resources, selectedTag),
                                )
                            } else {
                                stringResource(R.string.podcasts_loading_shows)
                            },
                        )
                    }
                }
                browse.showsError != null && browse.shows.isEmpty() -> {
                    item(key = "shows-error") {
                        MessagePanel(
                            title = stringResource(R.string.podcasts_error_shows_title),
                            body = browse.showsError!!.resolve(resources),
                            actionLabel = stringResource(R.string.action_retry),
                            onAction = controller::retryBrowse,
                        )
                    }
                }
                browse.shows.isEmpty() -> {
                    item(key = "shows-empty") {
                        MessagePanel(
                            title = stringResource(R.string.podcasts_empty_category_title),
                            body = stringResource(R.string.podcasts_empty_category_body),
                        )
                    }
                }
                else -> {
                    items(browse.shows, key = { "browse:${it.feedUrl}" }) { summary ->
                        val followed = FeedUrlNormalizer.schemeAgnosticKey(summary.feedUrl) in followedKeys
                        PodcastSummaryRow(
                            summary = summary,
                            isFollowed = followed,
                            onClick = { controller.openSummary(summary) },
                            onToggleFollow = { controller.toggleFollow(summary) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartPodcastCard(
    summary: PodcastSummary,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(126.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Box {
            PodcastArtwork(summary.artworkUrl, size = 126.dp, cornerRadius = 14.dp)
            summary.rank?.let { rank ->
                Box(
                    modifier = Modifier
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        "#$rank",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            summary.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        summary.author?.takeIf { it.isNotBlank() }?.let { author ->
            Text(
                author,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SearchResultsContent(
    controller: PodcastsController,
    followedKeys: Set<String>,
    onOpenAddRss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by controller.search.collectAsState()
    val resources = LocalResources.current
    Box(modifier.fillMaxSize()) {
        when (val s = state) {
            PodcastSearchUi.Idle -> Unit
            is PodcastSearchUi.Loading -> LoadingBox(stringResource(R.string.podcasts_searching_for, s.query))
            is PodcastSearchUi.Empty -> MessagePanel(
                title = stringResource(R.string.podcasts_search_empty_title),
                body = stringResource(R.string.podcasts_search_empty_body, s.query),
                actionLabel = stringResource(R.string.podcasts_add_by_rss_url),
                onAction = onOpenAddRss,
            )
            is PodcastSearchUi.Error -> MessagePanel(
                title = stringResource(R.string.podcasts_search_error_title),
                body = s.message.resolve(resources),
                actionLabel = stringResource(R.string.action_retry),
                onAction = controller::submitSearchNow,
            )
            is PodcastSearchUi.Results -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(s.items, key = { "search:${it.feedUrl}" }) { summary ->
                    val followed = FeedUrlNormalizer.schemeAgnosticKey(summary.feedUrl) in followedKeys
                    PodcastSummaryRow(
                        summary = summary,
                        isFollowed = followed,
                        onClick = { controller.openSummary(summary) },
                        onToggleFollow = { controller.toggleFollow(summary) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FollowingContent(
    controller: PodcastsController,
    onOpenAddRss: () -> Unit,
    onSwitchToDiscover: () -> Unit,
    onResumeEpisode: (EpisodeProgress) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shows by controller.followedShows.collectAsState()
    val recent by controller.recentProgress.collectAsState()
    val inProgress = remember(recent) {
        recent.filter { !it.completed && it.positionMs > 0L }.take(3)
    }

    if (shows.isEmpty() && inProgress.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            MessagePanel(
                title = stringResource(R.string.podcasts_following_empty_title),
                body = stringResource(R.string.podcasts_following_empty_body),
                actionLabel = stringResource(R.string.podcasts_discover_shows),
                onAction = onSwitchToDiscover,
            )
        }
        return
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        if (inProgress.isNotEmpty()) {
            item(key = "continue-header") {
                SectionHeader(stringResource(R.string.podcasts_continue_listening))
            }
            items(inProgress, key = { "prog:${it.feedUrl}:${it.episodeId}" }) { progress ->
                ContinueListeningRow(progress = progress, onClick = { onResumeEpisode(progress) })
            }
        }
        if (shows.isNotEmpty()) {
            item(key = "following-header") {
                SectionHeader(
                    stringResource(R.string.podcasts_mode_following),
                    trailing = pluralStringResource(R.plurals.podcasts_show_count, shows.size, shows.size),
                )
            }
            items(shows, key = { "show:${it.feedUrl}" }) { show ->
                FollowedShowRow(
                    show = show,
                    onClick = { controller.openShow(show) },
                    onUnfollow = { controller.unfollow(show.feedUrl, show.title) },
                )
            }
        }
        item(key = "rss-footer") {
            Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                TextButton(onClick = onOpenAddRss) {
                    Icon(Icons.Filled.RssFeed, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.podcasts_add_rss_or_import_opml))
                }
            }
        }
    }
}

@Composable
private fun PodcastDetailView(
    detail: PodcastShowDetailUi,
    controller: PodcastsController,
    isFollowed: Boolean,
    currentEpisodeId: String?,
    currentFeedUrl: String?,
    isActivelyPlaying: Boolean,
    onPlayEpisode: (PodcastEpisode, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val progressMap by controller.detailProgress.collectAsState()
    val accent = MaterialTheme.colorScheme.primary
    val isDark = LocalNeumorphicStyle.current.isDark
    val bg = MaterialTheme.colorScheme.background
    val resources = LocalResources.current
    val rawAmbient = rememberArtworkAmbientColor(detail.artworkUrl, null, fallback = accent)
    val ambient by animateColorAsState(rawAmbient, tween(500), label = "podcast-detail-ambient")
    var descExpanded by remember(detail.canonicalUrl) { mutableStateOf(false) }

    val show = detail.feed?.show ?: PodcastShow(
        feedUrl = detail.canonicalUrl,
        title = detail.title,
        author = detail.author,
        description = detail.description,
        artworkUrl = detail.artworkUrl,
    )

    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to ambient.copy(alpha = if (isDark) 0.36f else 0.18f),
                        0.38f to bg,
                        1.0f to bg,
                    ),
                ),
            ),
    ) {
        Column(Modifier.fillMaxSize()) {
            NipperSubTopBar(
                title = detail.title,
                onBack = controller::closeDetail,
                backDescription = stringResource(R.string.podcasts_back_desc),
                actions = {
                    IconButton(onClick = controller::refreshDetail) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.podcasts_refresh_episodes_desc),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
            )

            if (detail.staleNotice != null) {
                StaleNoticeBanner(detail.staleNotice.resolve(resources), onRefresh = controller::refreshDetail)
            }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                // Editorial centered hero show header (inspired by YouTube Music show detail)
                item(key = "detail-hero") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(168.dp)
                                .shadow(
                                    elevation = 18.dp,
                                    shape = RoundedCornerShape(18.dp),
                                    ambientColor = ambient,
                                    spotColor = ambient,
                                ),
                        ) {
                            PodcastArtwork(detail.artworkUrl, size = 168.dp, cornerRadius = 18.dp)
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            detail.title,
                            style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        detail.author?.takeIf { it.isNotBlank() }?.let { author ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                author,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        detail.description?.takeIf { it.isNotBlank() }?.let { desc ->
                            Spacer(Modifier.height(10.dp))
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = if (descExpanded) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { descExpanded = !descExpanded },
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        FilledTonalButton(
                            onClick = { controller.toggleFollowShow(show) },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
                        ) {
                            Icon(
                                if (isFollowed) Icons.Filled.Check else Icons.Filled.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(if (isFollowed) R.string.podcasts_mode_following else R.string.podcasts_follow_show),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                val episodes = detail.feed?.episodes.orEmpty()
                when {
                    detail.loading && episodes.isEmpty() -> {
                        item(key = "detail-loading") { LoadingBox(stringResource(R.string.podcasts_reading_rss)) }
                    }
                    detail.error != null && episodes.isEmpty() -> {
                        item(key = "detail-error") {
                            MessagePanel(
                                title = stringResource(R.string.podcasts_error_feed_title),
                                body = detail.error.resolve(resources),
                                actionLabel = stringResource(R.string.action_retry),
                                onAction = controller::refreshDetail,
                            )
                        }
                    }
                    episodes.isEmpty() -> {
                        item(key = "detail-empty") {
                            MessagePanel(
                                title = stringResource(R.string.podcasts_no_episodes_title),
                                body = stringResource(R.string.podcasts_no_episodes_body),
                            )
                        }
                    }
                    else -> {
                        item(key = "ep-header") {
                            SectionHeader(
                                stringResource(R.string.podcasts_episodes),
                                trailing = pluralStringResource(R.plurals.podcasts_episode_count, episodes.size, episodes.size),
                            )
                        }
                        items(episodes, key = { "${it.feedUrl}:${it.episodeId}" }) { ep ->
                            val prog = progressMap[ep.episodeId]
                            val isCurrent = currentEpisodeId == ep.episodeId &&
                                currentFeedUrl != null &&
                                FeedUrlNormalizer.schemeAgnosticKey(currentFeedUrl) == FeedUrlNormalizer.schemeAgnosticKey(ep.feedUrl)
                            EpisodeRow(
                                episode = ep,
                                progress = prog,
                                isCurrent = isCurrent,
                                isPlaying = isCurrent && isActivelyPlaying,
                                accent = accent,
                                onPlay = { onPlayEpisode(ep, prog?.completed == true) },
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 20.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: PodcastEpisode,
    progress: EpisodeProgress?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    accent: Color,
    onPlay: () -> Unit,
) {
    val resources = LocalResources.current
    val currentLocale = LocalLocale.current.platformLocale
    val metaParts = buildList {
        if (episode.publishedAtMs > 0L) add(formatPodcastDate(resources, episode.publishedAtMs, currentLocale))
        if (episode.durationMs > 0L) add(localizedEpisodeDuration(resources, episode.durationMs))
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(if (isCurrent) accent.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(onClick = onPlay)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val displayTitle = localizedEpisodeTitle(resources, episode.title)
                    Text(
                        displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCurrent) accent else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isCurrent) {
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
                if (metaParts.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (isCurrent) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                val displayTitle = localizedEpisodeTitle(resources, episode.title)
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = if (progress != null && !progress.completed && progress.positionMs > 0L) {
                        stringResource(R.string.podcasts_resume_episode_desc, displayTitle)
                    } else {
                        stringResource(R.string.podcasts_play_episode_desc, displayTitle)
                    },
                    tint = if (isCurrent) accent else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        episode.description?.takeIf { it.isNotBlank() }?.let { desc ->
            Spacer(Modifier.height(5.dp))
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (progress != null && (progress.completed || progress.positionMs > 0L)) {
            Spacer(Modifier.height(8.dp))
            if (progress.completed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(R.string.podcasts_episode_played),
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                val frac = progress.progressFraction
                if (frac > 0f) {
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                    )
                    Spacer(Modifier.height(4.dp))
                }
                val rem = (progress.effectiveDurationMs - progress.positionMs).coerceAtLeast(0L)
                Text(
                    if (rem > 0L) {
                        stringResource(R.string.podcasts_time_left, localizedEpisodeDuration(resources, rem))
                    } else {
                        stringResource(R.string.podcasts_at_time, localizedEpisodeDuration(resources, progress.positionMs))
                    },
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = accent,
                )
            }
        }
    }
}

@Composable
private fun ContinueListeningRow(progress: EpisodeProgress, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .neuRaised(shape = RoundedCornerShape(18.dp), elevation = 4.5.dp, accentGlow = accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PodcastArtwork(progress.artworkUrl, size = 48.dp, cornerRadius = 11.dp)
        Spacer(Modifier.width(12.dp))
        val displayTitle = localizedEpisodeTitle(LocalResources.current, progress.title)
        Column(Modifier.weight(1f)) {
            Text(
                displayTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                progress.showTitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            if (progress.progressFraction > 0f) {
                LinearProgressIndicator(
                    progress = { progress.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Icon(
            Icons.Filled.PlayArrow,
            contentDescription = stringResource(R.string.podcasts_resume_episode_desc, displayTitle),
            tint = accent,
        )
    }
}

@Composable
private fun PodcastSummaryRow(
    summary: PodcastSummary,
    isFollowed: Boolean,
    onClick: () -> Unit,
    onToggleFollow: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        summary.rank?.let { rank ->
            Text(
                "#$rank",
                style = MaterialTheme.typography.labelMedium.tabular(),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(30.dp),
            )
        }
        PodcastArtwork(summary.artworkUrl, size = 52.dp, cornerRadius = 12.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                summary.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = summary.author?.takeIf { it.isNotBlank() }
                ?: summary.description?.takeIf { it.isNotBlank() }
                ?: ""
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        FollowButton(
            isFollowed = isFollowed,
            showTitle = summary.title,
            onClick = onToggleFollow,
        )
    }
}

@Composable
private fun FollowedShowRow(
    show: PodcastShow,
    onClick: () -> Unit,
    onUnfollow: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PodcastArtwork(show.artworkUrl, size = 52.dp, cornerRadius = 12.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                show.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = show.author?.takeIf { it.isNotBlank() } ?: show.description?.takeIf { it.isNotBlank() } ?: show.feedUrl
            Spacer(Modifier.height(2.dp))
            Text(
                sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        FollowButton(isFollowed = true, showTitle = show.title, onClick = onUnfollow)
    }
}

@Composable
private fun FollowButton(isFollowed: Boolean, showTitle: String, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(
                if (isFollowed) accent.copy(alpha = 0.16f)
                else MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            .border(
                1.dp,
                if (isFollowed) accent.copy(alpha = 0.4f) else Color.Transparent,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (isFollowed) Icons.Filled.Check else Icons.Filled.Add,
            contentDescription = stringResource(
                if (isFollowed) R.string.now_playing_unfollow_show else R.string.now_playing_follow_show,
                showTitle,
            ),
            tint = if (isFollowed) accent else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            stringResource(if (isFollowed) R.string.podcasts_mode_following else R.string.podcasts_follow),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (isFollowed) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun PodcastArtwork(
    artworkUrl: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
) {
    PodcastArtworkBox(artworkUrl, modifier.size(size), cornerRadius = cornerRadius)
}

@Composable
fun PodcastArtworkBox(
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val placeholder: @Composable () -> Unit = {
            NipperLogo(
                contentDescription = stringResource(R.string.podcasts_artwork_desc),
                modifier = Modifier.fillMaxSize(0.72f),
            )
        }
        if (artworkUrl.isNullOrBlank()) {
            placeholder()
        } else {
            SubcomposeAsyncImage(
                model = artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = { placeholder() },
                error = { placeholder() },
            )
        }
    }
}

@Composable
private fun StaleNoticeBanner(message: String, onRefresh: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .neuInset(shape = RoundedCornerShape(14.dp), depth = 2.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
            Text(stringResource(R.string.action_retry), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun LoadingBox(label: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AddRssFeedDialog(
    controller: PodcastsController,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var statusLabel by remember { mutableStateOf<UiMessage>(UiMessage.StringRes(R.string.podcasts_checking_feed)) }
    var error by remember { mutableStateOf<UiMessage?>(null) }

    val opmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        loading = true
        statusLabel = UiMessage.StringRes(R.string.podcasts_importing_opml)
        error = null
        val xml = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
        if (xml.isNullOrBlank()) {
            loading = false
            error = UiMessage.StringRes(R.string.podcasts_error_read_selected_opml)
            return@rememberLauncherForActivityResult
        }
        controller.importOpmlXml(
            xml = xml,
            onSuccess = {
                loading = false
                onDismiss()
            },
            onError = { msg ->
                loading = false
                error = msg
            },
        )
    }

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        title = { Text(stringResource(R.string.podcasts_add_rss_opml)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.podcasts_add_rss_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.podcasts_rss_url_label)) },
                    placeholder = { Text("https://example.com/feed.xml") },
                    singleLine = true,
                    enabled = !loading,
                    isError = error != null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        opmlLauncher.launch(
                            arrayOf(
                                "text/xml",
                                "application/xml",
                                "text/x-opml",
                                "application/octet-stream",
                                "*/*",
                            ),
                        )
                    },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.podcasts_import_opml_file))
                }
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(statusLabel.resolve(resources), style = MaterialTheme.typography.bodySmall)
                    }
                }
                error?.let { msg ->
                    Text(
                        msg.resolve(resources),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    loading = true
                    statusLabel = UiMessage.StringRes(R.string.podcasts_checking_feed)
                    error = null
                    controller.followByRssUrl(
                        rawUrl = url,
                        onSuccess = {
                            loading = false
                            onDismiss()
                        },
                        onError = { msg ->
                            loading = false
                            error = msg
                        },
                    )
                },
                enabled = !loading && url.isNotBlank(),
            ) {
                Text(stringResource(R.string.podcasts_follow))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !loading) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
