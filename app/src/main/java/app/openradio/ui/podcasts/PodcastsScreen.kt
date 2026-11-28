package app.openradio.ui.podcasts

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.openradio.domain.EpisodeProgress
import app.openradio.domain.FeedUrlNormalizer
import app.openradio.domain.PodcastEpisode
import app.openradio.domain.PodcastShow
import app.openradio.domain.PodcastSummary
import app.openradio.ui.AppViewModel
import app.openradio.ui.components.NipperLogo
import app.openradio.ui.components.MessagePanel
import app.openradio.ui.components.SectionHeader
import app.openradio.ui.theme.LocalNeumorphicStyle
import app.openradio.ui.theme.neuInset
import app.openradio.ui.theme.neuRaised
import coil3.compose.SubcomposeAsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    val playerUi by vm.playback.state.collectAsState()
    var activeTab by rememberSaveable { mutableStateOf(PodcastTab.Top50) }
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
        // Header row: title + Add RSS + Settings
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Podcasts", style = MaterialTheme.typography.headlineMedium)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 3.5.dp)
                        .clickable { showAddRss = true }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.RssFeed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Add RSS",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(42.dp)
                        .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 3.5.dp),
                ) {
                    Icon(Icons.Filled.Settings, contentDescription = "Settings")
                }
            }
        }

        // 4-way segmented selector: Top 50, Browse, Search, Following
        val accent = MaterialTheme.colorScheme.primary
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .neuInset(shape = RoundedCornerShape(20.dp), depth = 3.5.dp)
                .padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PodcastTab.entries.forEach { tab ->
                val selected = activeTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (selected) {
                                Modifier.neuRaised(shape = RoundedCornerShape(15.dp), elevation = 3.dp, accentGlow = accent)
                            } else {
                                Modifier
                            },
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { activeTab = tab },
                        )
                        .padding(vertical = 9.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        when (activeTab) {
            PodcastTab.Top50 -> Top50TabContent(
                controller = controller,
                followedKeys = followedKeys,
                modifier = Modifier.weight(1f),
            )
            PodcastTab.Browse -> BrowseTabContent(
                controller = controller,
                followedKeys = followedKeys,
                modifier = Modifier.weight(1f),
            )
            PodcastTab.Search -> SearchTabContent(
                controller = controller,
                followedKeys = followedKeys,
                onOpenAddRss = { showAddRss = true },
                modifier = Modifier.weight(1f),
            )
            PodcastTab.Following -> FollowingTabContent(
                controller = controller,
                onOpenAddRss = { showAddRss = true },
                onResumeEpisode = { prog ->
                    controller.resumeRecentEpisode(prog)
                    onOpenNowPlaying()
                },
                modifier = Modifier.weight(1f),
            )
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
private fun BrowseTabContent(
    controller: PodcastsController,
    followedKeys: Set<String>,
    modifier: Modifier = Modifier,
) {
    val state by controller.browse.collectAsState()

    Column(modifier.fillMaxSize()) {
        val notice = state.tagsStaleNotice ?: state.showsStaleNotice
        if (notice != null) {
            StaleNoticeBanner(notice, onRefresh = controller::retryBrowse)
        }

        if (state.tagsLoading && state.tags.isEmpty()) {
            LoadingBox("Loading categories…")
            return
        }
        if (state.tagsError != null && state.tags.isEmpty()) {
            MessagePanel(
                title = "Couldn't load categories",
                body = state.tagsError!!,
                actionLabel = "Retry",
                onAction = controller::retryBrowse,
            )
            return
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.tags, key = { it.tag }) { tag ->
                val selected = state.selectedTag?.tag == tag.tag
                FilterChip(
                    selected = selected,
                    onClick = { controller.selectTag(tag) },
                    label = { Text(tag.title, maxLines = 1) },
                )
            }
        }

        when {
            state.showsLoading && state.shows.isEmpty() -> {
                LoadingBox("Loading ${state.selectedTag?.title ?: "shows"}…")
            }
            state.showsError != null && state.shows.isEmpty() -> {
                MessagePanel(
                    title = "Couldn't load shows",
                    body = state.showsError!!,
                    actionLabel = "Retry",
                    onAction = controller::retryBrowse,
                )
            }
            state.shows.isEmpty() -> {
                MessagePanel(
                    title = "No shows in this category",
                    body = "Try another category or search Podcast Index.",
                )
            }
            else -> {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(state.shows, key = { "browse:${it.feedUrl}" }) { summary ->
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
private fun SearchTabContent(
    controller: PodcastsController,
    followedKeys: Set<String>,
    onOpenAddRss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val query by controller.searchQuery.collectAsState()
    val state by controller.search.collectAsState()

    Column(modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = controller::onSearchQueryChange,
            placeholder = { Text("Search podcasts…") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { controller.onSearchQueryChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { controller.submitSearchNow() }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )

        when (val s = state) {
            PodcastSearchUi.Idle -> {
                MessagePanel(
                    title = "Search podcasts",
                    body = "Search shows by title, host, or topic, or add any publisher RSS feed.",
                    actionLabel = "Add by RSS URL",
                    onAction = onOpenAddRss,
                )
            }
            is PodcastSearchUi.Loading -> {
                LoadingBox("Searching for \"${s.query}\"…")
            }
            is PodcastSearchUi.Empty -> {
                MessagePanel(
                    title = "No podcasts found",
                    body = "No shows matched \"${s.query}\". Try another search term or add the show directly by RSS URL.",
                    actionLabel = "Add by RSS URL",
                    onAction = onOpenAddRss,
                )
            }
            is PodcastSearchUi.Error -> {
                MessagePanel(
                    title = "Search unavailable",
                    body = s.message,
                    actionLabel = "Retry",
                    onAction = controller::submitSearchNow,
                )
            }
            is PodcastSearchUi.Results -> {
                LazyColumn(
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
}

@Composable
private fun Top50TabContent(
    controller: PodcastsController,
    followedKeys: Set<String>,
    modifier: Modifier = Modifier,
) {
    val state by controller.top50.collectAsState()

    Column(modifier.fillMaxSize()) {
        if (state.staleNotice != null) {
            StaleNoticeBanner(state.staleNotice!!) { controller.loadTop50(forceRefresh = true) }
        }
        when {
            state.loading && state.shows.isEmpty() -> {
                LoadingBox("Loading Top 50 chart…")
            }
            state.error != null && state.shows.isEmpty() -> {
                MessagePanel(
                    title = "Couldn't load Top 50",
                    body = state.error!!,
                    actionLabel = "Retry",
                    onAction = { controller.loadTop50(forceRefresh = true) },
                )
            }
            else -> {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    item(key = "top50-header") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "Top 50 Podcasts",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            IconButton(onClick = { controller.loadTop50(forceRefresh = true) }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Refresh Top 50")
                            }
                        }
                    }
                    items(state.shows, key = { "top50:${it.feedUrl}" }) { summary ->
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
private fun FollowingTabContent(
    controller: PodcastsController,
    onOpenAddRss: () -> Unit,
    onResumeEpisode: (EpisodeProgress) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shows by controller.followedShows.collectAsState()
    val recent by controller.recentProgress.collectAsState()
    val inProgress = remember(recent) {
        recent.filter { !it.completed && it.positionMs > 0L }.take(3)
    }

    if (shows.isEmpty() && inProgress.isEmpty()) {
        Column(modifier.fillMaxSize()) {
            MessagePanel(
                title = "No followed shows yet",
                body = "Follow podcasts from Browse, Top 50, or Search, or add any show by RSS URL.",
                actionLabel = "Add by RSS URL",
                onAction = onOpenAddRss,
                modifier = Modifier.padding(top = 24.dp),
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
                SectionHeader("Continue listening")
            }
            items(inProgress, key = { "prog:${it.feedUrl}:${it.episodeId}" }) { progress ->
                ContinueListeningRow(progress = progress, onClick = { onResumeEpisode(progress) })
            }
        }
        if (shows.isNotEmpty()) {
            item(key = "following-header") {
                SectionHeader("Following", trailing = "${shows.size}")
            }
            items(shows, key = { "show:${it.feedUrl}" }) { show ->
                FollowedShowRow(
                    show = show,
                    onClick = { controller.openShow(show) },
                    onUnfollow = { controller.unfollow(show.feedUrl, show.title) },
                )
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
    onPlayEpisode: (PodcastEpisode, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val progressMap by controller.detailProgress.collectAsState()
    val accent = MaterialTheme.colorScheme.primary
    val show = detail.feed?.show ?: PodcastShow(
        feedUrl = detail.canonicalUrl,
        title = detail.title,
        author = detail.author,
        description = detail.description,
        artworkUrl = detail.artworkUrl,
    )

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = controller::closeDetail,
                modifier = Modifier
                    .size(42.dp)
                    .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 3.5.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Podcasts")
            }
            Spacer(Modifier.width(12.dp))
            Text(
                detail.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = controller::refreshDetail) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh episodes")
            }
            FollowButton(
                isFollowed = isFollowed,
                showTitle = detail.title,
                onClick = { controller.toggleFollowShow(show) },
            )
        }

        if (detail.staleNotice != null) {
            StaleNoticeBanner(detail.staleNotice, onRefresh = controller::refreshDetail)
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "detail-header") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
                        .padding(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    PodcastArtwork(detail.artworkUrl, size = 86.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            detail.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        detail.author?.takeIf { it.isNotBlank() }?.let { author ->
                            Spacer(Modifier.height(2.dp))
                            Text(
                                author,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        detail.description?.takeIf { it.isNotBlank() }?.let { desc ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            val episodes = detail.feed?.episodes.orEmpty()
            when {
                detail.loading && episodes.isEmpty() -> {
                    item(key = "detail-loading") {
                        LoadingBox("Reading RSS feed…")
                    }
                }
                detail.error != null && episodes.isEmpty() -> {
                    item(key = "detail-error") {
                        MessagePanel(
                            title = "Couldn't read podcast feed",
                            body = detail.error,
                            actionLabel = "Retry",
                            onAction = controller::refreshDetail,
                        )
                    }
                }
                episodes.isEmpty() -> {
                    item(key = "detail-empty") {
                        MessagePanel(
                            title = "No playable episodes found",
                            body = "This RSS feed did not include any audio enclosures.",
                        )
                    }
                }
                else -> {
                    item(key = "ep-header") {
                        SectionHeader("Episodes", trailing = "${episodes.size}")
                    }
                    items(episodes, key = { "${it.feedUrl}:${it.episodeId}" }) { ep ->
                        val prog = progressMap[ep.episodeId]
                        val isPlaying = currentEpisodeId == ep.episodeId &&
                            currentFeedUrl != null &&
                            FeedUrlNormalizer.schemeAgnosticKey(currentFeedUrl) == FeedUrlNormalizer.schemeAgnosticKey(ep.feedUrl)
                        EpisodeRow(
                            episode = ep,
                            progress = prog,
                            isCurrent = isPlaying,
                            accent = accent,
                            onPlay = { onPlayEpisode(ep, prog?.completed == true) },
                        )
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
    accent: androidx.compose.ui.graphics.Color,
    onPlay: () -> Unit,
) {
    val dateFormatter = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
    val metaParts = buildList {
        if (episode.publishedAtMs > 0L) add(dateFormatter.format(Date(episode.publishedAtMs)))
        if (episode.durationMs > 0L) add(formatEpisodeDuration(episode.durationMs))
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .neuRaised(
                shape = RoundedCornerShape(20.dp),
                elevation = if (isCurrent) 6.dp else 4.dp,
                accentGlow = if (isCurrent) accent else null,
                borderWidth = if (isCurrent) 1.5.dp else 1.dp,
            )
            .clickable(onClick = onPlay)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    episode.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaParts.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            IconButton(
                onClick = onPlay,
                modifier = Modifier
                    .size(40.dp)
                    .neuRaised(shape = RoundedCornerShape(13.dp), elevation = 3.dp),
            ) {
                Icon(
                    if (isCurrent) Icons.Filled.GraphicEq else Icons.Filled.PlayArrow,
                    contentDescription = if (progress != null && !progress.completed && progress.positionMs > 0L) {
                        "Resume ${episode.title}"
                    } else {
                        "Play ${episode.title}"
                    },
                    tint = accent,
                )
            }
        }
        episode.description?.takeIf { it.isNotBlank() }?.let { desc ->
            Spacer(Modifier.height(4.dp))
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
                    Text("Played", style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.SemiBold)
                }
            } else {
                val frac = progress.progressFraction
                if (frac > 0f) {
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                    )
                    Spacer(Modifier.height(4.dp))
                }
                val rem = (progress.effectiveDurationMs - progress.positionMs).coerceAtLeast(0L)
                Text(
                    if (rem > 0L) "${formatEpisodeDuration(rem)} left"
                    else "At ${formatEpisodeDuration(progress.positionMs)}",
                    style = MaterialTheme.typography.labelSmall,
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
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .neuRaised(shape = RoundedCornerShape(20.dp), elevation = 4.5.dp, accentGlow = accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PodcastArtwork(progress.artworkUrl, size = 50.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                progress.title,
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
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Icon(Icons.Filled.PlayArrow, contentDescription = "Resume ${progress.title}", tint = accent)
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
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 4.5.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        summary.rank?.let { rank ->
            Text(
                "#$rank",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(34.dp),
            )
        }
        PodcastArtwork(summary.artworkUrl, size = 54.dp)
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
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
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
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 4.5.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PodcastArtwork(show.artworkUrl, size = 54.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                show.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = show.author?.takeIf { it.isNotBlank() } ?: show.description?.takeIf { it.isNotBlank() } ?: show.feedUrl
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
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .then(
                if (isFollowed) {
                    Modifier.neuInset(shape = shape, depth = 3.dp, accentBorder = accent)
                } else {
                    Modifier.neuRaised(shape = shape, elevation = 3.dp)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (isFollowed) Icons.Filled.Check else Icons.Filled.Add,
            contentDescription = if (isFollowed) "Unfollow $showTitle" else "Follow $showTitle",
            tint = if (isFollowed) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            if (isFollowed) "Following" else "Follow",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (isFollowed) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun PodcastArtwork(artworkUrl: String?, size: Dp, modifier: Modifier = Modifier) {
    PodcastArtworkBox(artworkUrl, modifier.size(size))
}

@Composable
fun PodcastArtworkBox(artworkUrl: String?, modifier: Modifier = Modifier) {
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val placeholder: @Composable () -> Unit = {
            val isDark = LocalNeumorphicStyle.current.isDark
            if (isDark) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .neuInset(shape = RoundedCornerShape(10.dp), depth = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    NipperLogo(
                        contentDescription = "Podcast artwork",
                        modifier = Modifier.fillMaxSize(0.72f),
                    )
                }
            } else {
                NipperLogo(
                    contentDescription = "Podcast artwork",
                    modifier = Modifier.fillMaxSize(),
                )
            }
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
            Text("Retry", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun LoadingBox(label: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AddRssFeedDialog(
    controller: PodcastsController,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var statusLabel by remember { mutableStateOf("Checking feed…") }
    var error by remember { mutableStateOf<String?>(null) }

    val opmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        loading = true
        statusLabel = "Importing OPML…"
        error = null
        val xml = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
        if (xml.isNullOrBlank()) {
            loading = false
            error = "Couldn't read the selected OPML file."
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
        title = { Text("Add podcast by RSS or OPML") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Paste a publisher RSS or Atom feed URL, or import an OPML subscription file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        error = null
                    },
                    label = { Text("RSS feed URL") },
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
                    Text("Import OPML file")
                }
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(statusLabel, style = MaterialTheme.typography.bodySmall)
                    }
                }
                error?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    loading = true
                    statusLabel = "Checking feed…"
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
                Text("Follow")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !loading) { Text("Cancel") }
        },
    )
}

internal fun formatEpisodeDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return when {
        hours > 0L -> "%dh %02dm".format(hours, mins)
        mins > 0L -> "%d min".format(mins)
        else -> "%ds".format(secs)
    }
}
