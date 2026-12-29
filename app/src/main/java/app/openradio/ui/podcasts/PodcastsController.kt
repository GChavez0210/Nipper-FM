package app.openradio.ui.podcasts

import app.openradio.R
import app.openradio.data.PodcastRepository
import app.openradio.data.remote.OpmlParser
import app.openradio.domain.EpisodeProgress
import app.openradio.domain.FeedUrlNormalizer
import app.openradio.domain.PodcastEpisode
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.PodcastFeed
import app.openradio.domain.PodcastShow
import app.openradio.domain.PodcastSummary
import app.openradio.domain.PodcastTag
import app.openradio.playback.PlaybackConnection
import app.openradio.ui.UiMessage
import app.openradio.ui.podcastFeedErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PodcastTab(val label: String) {
    Top50("Top 50"),
    Browse("Browse"),
    Search("Search"),
    Following("Following"),
}

sealed interface PodcastSearchUi {
    data object Idle : PodcastSearchUi
    data class Loading(val query: String) : PodcastSearchUi
    data class Results(val query: String, val items: List<PodcastSummary>) : PodcastSearchUi
    data class Empty(val query: String) : PodcastSearchUi
    data class Error(val query: String, val message: UiMessage) : PodcastSearchUi
}

data class PodcastBrowseUi(
    val tags: List<PodcastTag> = emptyList(),
    val tagsLoading: Boolean = false,
    val tagsError: UiMessage? = null,
    val tagsFromCache: Boolean = false,
    val tagsStaleNotice: UiMessage? = null,
    val selectedTag: PodcastTag? = null,
    val shows: List<PodcastSummary> = emptyList(),
    val showsLoading: Boolean = false,
    val showsError: UiMessage? = null,
    val showsFromCache: Boolean = false,
    val showsStaleNotice: UiMessage? = null,
)

data class PodcastTop50Ui(
    val shows: List<PodcastSummary> = emptyList(),
    val loading: Boolean = false,
    val error: UiMessage? = null,
    val fromCache: Boolean = false,
    val staleNotice: UiMessage? = null,
)

data class PodcastShowDetailUi(
    val requestedUrl: String,
    val canonicalUrl: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val artworkUrl: String? = null,
    val feed: PodcastFeed? = null,
    val loading: Boolean = true,
    val error: UiMessage? = null,
    val staleNotice: UiMessage? = null,
)

/**
 * Owns state for the Podcasts destination: Browse (gPodder tags + shows), Search (Podcast Index
 * keyless search with debounce + distinct empty/error states), Top 50 (gPodder chart), Following
 * (Room), Show detail (publisher RSS), and Add by RSS URL.
 */
class PodcastsController(
    private val scope: CoroutineScope,
    private val repo: PodcastRepository,
    private val playback: PlaybackConnection,
    private val onMessage: (UiMessage) -> Unit,
    private val searchDebounceMs: Long = 350L,
) {
    val followedShows: StateFlow<List<PodcastShow>> =
        repo.followedShows.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val followedKeys: StateFlow<Set<String>> =
        repo.followedKeys.stateIn(scope, SharingStarted.Eagerly, emptySet())

    val recentProgress: StateFlow<List<EpisodeProgress>> =
        repo.recentProgress.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _browse = MutableStateFlow(PodcastBrowseUi())
    val browse: StateFlow<PodcastBrowseUi> = _browse.asStateFlow()

    private val _top50 = MutableStateFlow(PodcastTop50Ui())
    val top50: StateFlow<PodcastTop50Ui> = _top50.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _search = MutableStateFlow<PodcastSearchUi>(PodcastSearchUi.Idle)
    val search: StateFlow<PodcastSearchUi> = _search.asStateFlow()

    private val _detail = MutableStateFlow<PodcastShowDetailUi?>(null)
    val detail: StateFlow<PodcastShowDetailUi?> = _detail.asStateFlow()

    private val _detailProgress = MutableStateFlow<Map<String, EpisodeProgress>>(emptyMap())
    val detailProgress: StateFlow<Map<String, EpisodeProgress>> = _detailProgress.asStateFlow()

    private var tagsJob: Job? = null
    private var tagShowsJob: Job? = null
    private var top50Job: Job? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var detailProgressJob: Job? = null

    /** Called when the Podcasts destination is opened: shows cached data and refreshes if missing or stale. */
    fun onPodcastsOpened() {
        loadTags(forceRefresh = false)
        loadTop50(forceRefresh = false)
    }

    fun isFollowed(feedUrl: String): Boolean = repo.isFollowedKey(feedUrl, followedKeys.value)

    // ---- Browse (gPodder.net tags & shows by tag) -------------------------------------------

    fun loadTags(forceRefresh: Boolean = false) {
        if (tagsJob?.isActive == true && !forceRefresh) return
        tagsJob?.cancel()
        tagsJob = scope.launch {
            val cached = repo.cachedTags()
            if (cached != null && _browse.value.tags.isEmpty()) {
                _browse.update {
                    it.copy(
                        tags = cached.data,
                        tagsFromCache = true,
                        tagsError = null,
                    )
                }
            }
            _browse.update { it.copy(tagsLoading = true, tagsError = null) }
            val result = repo.loadTags(forceRefresh = forceRefresh)
            val tags = result.data.orEmpty()
            val prevSelected = _browse.value.selectedTag
            val chosenTag = prevSelected?.takeIf { sel -> tags.any { it.tag == sel.tag } }
                ?: tags.firstOrNull()
            _browse.update { cur ->
                cur.copy(
                    tags = tags.ifEmpty { cur.tags },
                    tagsLoading = false,
                    tagsFromCache = result.fromCache,
                    tagsError = if (tags.isEmpty() && cur.tags.isEmpty()) {
                        UiMessage.StringRes(R.string.podcasts_error_load_categories)
                    } else {
                        null
                    },
                    tagsStaleNotice = if (result.refreshFailed && (tags.isNotEmpty() || cur.tags.isNotEmpty())) {
                        UiMessage.StringRes(R.string.podcasts_stale_categories)
                    } else {
                        null
                    },
                    selectedTag = chosenTag ?: cur.selectedTag,
                )
            }
            if (chosenTag != null && (prevSelected?.tag != chosenTag.tag || forceRefresh || _browse.value.shows.isEmpty())) {
                loadTagShows(chosenTag, forceRefresh = forceRefresh, autoFallback = prevSelected == null)
            }
        }
    }

    fun selectTag(tag: PodcastTag) {
        if (_browse.value.selectedTag?.tag == tag.tag && _browse.value.shows.isNotEmpty() && _browse.value.showsError == null) {
            return
        }
        _browse.update {
            it.copy(
                selectedTag = tag,
                shows = emptyList(),
                showsError = null,
                showsStaleNotice = null,
            )
        }
        loadTagShows(tag, forceRefresh = false)
    }

    fun retryBrowse() {
        val selected = _browse.value.selectedTag
        if (_browse.value.tags.isEmpty() || selected == null) {
            loadTags(forceRefresh = true)
        } else {
            loadTagShows(selected, forceRefresh = true)
        }
    }

    fun loadTagShows(
        tag: PodcastTag,
        forceRefresh: Boolean = false,
        autoFallback: Boolean = false,
        fallbackDepth: Int = 0,
    ) {
        tagShowsJob?.cancel()
        tagShowsJob = scope.launch {
            val cached = repo.cachedTagShows(tag.tag)
            if (cached != null) {
                _browse.update {
                    if (it.selectedTag?.tag == tag.tag) {
                        it.copy(shows = cached.data, showsFromCache = true, showsError = null)
                    } else {
                        it
                    }
                }
            }
            _browse.update {
                if (it.selectedTag?.tag == tag.tag) it.copy(showsLoading = true, showsError = null) else it
            }
            val result = repo.loadTagShows(tag.tag, forceRefresh = forceRefresh)
            val shows = result.data.orEmpty()
            // Hide any category that cleanly returns zero shows and step to the next non-empty one.
            if (!result.refreshFailed && shows.isEmpty()) {
                repo.hideEmptyTag(tag.tag)
                var nextTag: PodcastTag? = null
                _browse.update { cur ->
                    val oldIdx = cur.tags.indexOfFirst { it.tag.equals(tag.tag, ignoreCase = true) }
                    val remaining = cur.tags.filterNot { it.tag.equals(tag.tag, ignoreCase = true) }
                    if (cur.selectedTag?.tag?.equals(tag.tag, ignoreCase = true) == true) {
                        val candidate = remaining.getOrNull(oldIdx.coerceAtLeast(0)) ?: remaining.firstOrNull()
                        nextTag = candidate
                        cur.copy(
                            tags = remaining,
                            selectedTag = candidate,
                            shows = emptyList(),
                            showsLoading = candidate != null && fallbackDepth < 6,
                            showsError = null,
                        )
                    } else {
                        cur.copy(tags = remaining)
                    }
                }
                val followUp = nextTag
                if (followUp != null && fallbackDepth < 6) {
                    loadTagShows(
                        followUp,
                        forceRefresh = forceRefresh,
                        autoFallback = autoFallback,
                        fallbackDepth = fallbackDepth + 1,
                    )
                    return@launch
                }
                return@launch
            }
            _browse.update { cur ->
                if (cur.selectedTag?.tag != tag.tag) return@update cur
                cur.copy(
                    shows = shows.ifEmpty { cur.shows },
                    showsLoading = false,
                    showsFromCache = result.fromCache,
                    showsError = if (result.refreshFailed && shows.isEmpty() && cur.shows.isEmpty()) {
                        UiMessage.PodcastCategoryLoadError(tag)
                    } else {
                        null
                    },
                    showsStaleNotice = if (result.refreshFailed && (shows.isNotEmpty() || cur.shows.isNotEmpty())) {
                        UiMessage.StringRes(R.string.podcasts_stale_shows)
                    } else {
                        null
                    },
                )
            }
        }
    }

    // ---- Top 50 (gPodder.net toplist) -------------------------------------------------------

    fun loadTop50(forceRefresh: Boolean = false) {
        if (top50Job?.isActive == true && !forceRefresh) return
        top50Job?.cancel()
        top50Job = scope.launch {
            val cached = repo.cachedTop50()
            if (cached != null && _top50.value.shows.isEmpty()) {
                _top50.update { it.copy(shows = cached.data, fromCache = true, error = null) }
            }
            _top50.update { it.copy(loading = true, error = null) }
            val result = repo.loadTop50(forceRefresh = forceRefresh)
            _top50.update { cur ->
                val shows = result.data.orEmpty()
                cur.copy(
                    shows = shows.ifEmpty { cur.shows },
                    loading = false,
                    fromCache = result.fromCache,
                    error = if (shows.isEmpty() && cur.shows.isEmpty()) {
                        UiMessage.StringRes(R.string.podcasts_error_load_top50)
                    } else {
                        null
                    },
                    staleNotice = if (result.refreshFailed && (shows.isNotEmpty() || cur.shows.isNotEmpty())) {
                        UiMessage.StringRes(R.string.podcasts_stale_top50)
                    } else {
                        null
                    },
                )
            }
        }
    }

    // ---- Search (Podcast Index keyless search, debounced) -----------------------------------

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _search.value = PodcastSearchUi.Idle
            return
        }
        searchJob = scope.launch {
            delay(searchDebounceMs)
            executeSearch(trimmed)
        }
    }

    fun submitSearchNow() {
        searchJob?.cancel()
        val trimmed = _searchQuery.value.trim()
        if (trimmed.isEmpty()) {
            _search.value = PodcastSearchUi.Idle
            return
        }
        searchJob = scope.launch { executeSearch(trimmed) }
    }

    private suspend fun executeSearch(trimmed: String) {
        _search.value = PodcastSearchUi.Loading(trimmed)
        try {
            val results = repo.search(trimmed)
            _search.value = if (results.isEmpty()) {
                PodcastSearchUi.Empty(trimmed)
            } else {
                PodcastSearchUi.Results(trimmed, results)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _search.value = PodcastSearchUi.Error(
                query = trimmed,
                message = UiMessage.StringRes(R.string.podcasts_error_search),
            )
        }
    }

    // ---- Following & Manual RSS Entry -------------------------------------------------------

    fun toggleFollow(summary: PodcastSummary) {
        scope.launch {
            if (repo.isFollowedKey(summary.feedUrl, followedKeys.value)) {
                repo.unfollow(summary.feedUrl)
                onMessage(UiMessage.StringRes(R.string.podcasts_msg_unfollowed, listOf(summary.title)))
            } else {
                val show = repo.followSummary(summary)
                onMessage(UiMessage.StringRes(R.string.podcasts_msg_following, listOf(show.title)))
            }
        }
    }

    fun toggleFollowShow(show: PodcastShow) {
        scope.launch {
            if (repo.isFollowedKey(show.feedUrl, followedKeys.value)) {
                repo.unfollow(show.feedUrl)
                onMessage(UiMessage.StringRes(R.string.podcasts_msg_unfollowed, listOf(show.title)))
            } else {
                val summary = PodcastSummary(
                    feedUrl = show.feedUrl,
                    title = show.title,
                    author = show.author,
                    description = show.description,
                    artworkUrl = show.artworkUrl,
                    websiteUrl = show.websiteUrl,
                )
                val saved = repo.followSummary(summary)
                onMessage(UiMessage.StringRes(R.string.podcasts_msg_following, listOf(saved.title)))
            }
        }
    }

    fun unfollow(feedUrl: String, title: String) {
        scope.launch {
            repo.unfollow(feedUrl)
            onMessage(UiMessage.StringRes(R.string.podcasts_msg_unfollowed, listOf(title)))
        }
    }

    /**
     * Validates, fetches, and follows a podcast by publisher RSS URL.
     * Calls [onSuccess] with the loaded feed or [onError] with a localized user-facing error message.
     */
    fun followByRssUrl(
        rawUrl: String,
        onSuccess: (PodcastFeed) -> Unit,
        onError: (UiMessage) -> Unit,
    ) {
        val trimmed = rawUrl.trim()
        if (!FeedUrlNormalizer.isValidHttpUrl(trimmed)) {
            onError(UiMessage.StringRes(R.string.podcasts_error_invalid_rss_url))
            return
        }
        scope.launch {
            try {
                val feed = repo.followByRssUrl(trimmed)
                onMessage(UiMessage.StringRes(R.string.podcasts_msg_following, listOf(feed.show.title)))
                openLoadedFeed(feed)
                onSuccess(feed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(podcastFeedErrorMessage(e))
            }
        }
    }

    /** Parses an OPML subscription list and bulk-follows any podcasts not already followed. */
    fun importOpmlXml(
        xml: String,
        onSuccess: (Int) -> Unit,
        onError: (UiMessage) -> Unit,
    ) {
        scope.launch {
            try {
                val entries = withContext(Dispatchers.Default) { OpmlParser.parse(xml) }
                if (entries.isEmpty()) {
                    onError(UiMessage.StringRes(R.string.podcasts_error_opml_empty))
                    return@launch
                }
                val added = repo.importOpml(entries)
                onMessage(
                    if (added == 0) {
                        UiMessage.PluralRes(
                            R.plurals.podcasts_opml_all_already_followed,
                            entries.size,
                            listOf(entries.size),
                        )
                    } else {
                        UiMessage.PluralRes(
                            R.plurals.podcasts_opml_imported,
                            added,
                            listOf(added),
                        )
                    },
                )
                onSuccess(added)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onError(UiMessage.StringRes(R.string.podcasts_error_read_opml))
            }
        }
    }

    // ---- Show Detail & Episode Playback -----------------------------------------------------

    fun openSummary(summary: PodcastSummary) {
        openShowByUrl(
            feedUrl = summary.feedUrl,
            title = summary.title,
            author = summary.author,
            description = summary.description,
            artworkUrl = summary.artworkUrl,
        )
    }

    fun openShow(show: PodcastShow) {
        openShowByUrl(
            feedUrl = show.feedUrl,
            title = show.title,
            author = show.author,
            description = show.description,
            artworkUrl = show.artworkUrl,
        )
    }

    fun openLoadedFeed(feed: PodcastFeed) {
        detailJob?.cancel()
        val canonical = feed.canonicalFeedUrl
        _detail.value = PodcastShowDetailUi(
            requestedUrl = feed.requestedUrl,
            canonicalUrl = canonical,
            title = feed.show.title,
            author = feed.show.author,
            description = feed.show.description,
            artworkUrl = feed.show.artworkUrl,
            feed = feed,
            loading = false,
            error = null,
            staleNotice = null,
        )
        observeDetailProgress(canonical)
    }

    fun closeDetail() {
        detailJob?.cancel()
        detailProgressJob?.cancel()
        _detail.value = null
        _detailProgress.value = emptyMap()
    }

    fun refreshDetail() {
        val current = _detail.value ?: return
        openShowByUrl(
            feedUrl = current.canonicalUrl,
            title = current.title,
            author = current.author,
            description = current.description,
            artworkUrl = current.artworkUrl,
        )
    }

    private fun openShowByUrl(
        feedUrl: String,
        title: String,
        author: String?,
        description: String?,
        artworkUrl: String?,
    ) {
        detailJob?.cancel()
        val norm = FeedUrlNormalizer.normalize(feedUrl)
        _detail.value = PodcastShowDetailUi(
            requestedUrl = feedUrl,
            canonicalUrl = norm,
            title = title,
            author = author,
            description = description,
            artworkUrl = artworkUrl,
            loading = true,
        )
        observeDetailProgress(norm)
        detailJob = scope.launch {
            val cached = repo.cachedFeed(feedUrl)
            if (cached != null) {
                observeDetailProgress(cached.canonicalFeedUrl)
                _detail.update { cur ->
                    if (cur == null) return@update null
                    cur.copy(
                        canonicalUrl = cached.canonicalFeedUrl,
                        title = cached.show.title.ifBlank { cur.title },
                        author = cached.show.author ?: cur.author,
                        description = cached.show.description ?: cur.description,
                        artworkUrl = cached.show.artworkUrl ?: cur.artworkUrl,
                        feed = cached,
                    )
                }
            }
            try {
                val fresh = repo.fetchFeed(
                    rawUrl = feedUrl,
                    fallbackTitle = title,
                    fallbackAuthor = author,
                )
                observeDetailProgress(fresh.canonicalFeedUrl)
                _detail.update { cur ->
                    if (cur == null) return@update null
                    cur.copy(
                        canonicalUrl = fresh.canonicalFeedUrl,
                        title = fresh.show.title.ifBlank { cur.title },
                        author = fresh.show.author ?: cur.author,
                        description = fresh.show.description ?: cur.description,
                        artworkUrl = fresh.show.artworkUrl ?: cur.artworkUrl,
                        feed = fresh,
                        loading = false,
                        error = null,
                        staleNotice = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = podcastFeedErrorMessage(e)
                _detail.update { cur ->
                    if (cur == null) return@update null
                    if (cur.feed != null) {
                        cur.copy(
                            loading = false,
                            error = null,
                            staleNotice = UiMessage.StringRes(R.string.podcasts_stale_episodes),
                        )
                    } else {
                        cur.copy(loading = false, error = msg)
                    }
                }
            }
        }
    }

    private fun observeDetailProgress(canonicalFeedUrl: String) {
        detailProgressJob?.cancel()
        detailProgressJob = scope.launch {
            repo.observeProgressForFeed(canonicalFeedUrl).collect { map ->
                _detailProgress.value = map
            }
        }
    }

    fun playEpisode(
        showTitle: String,
        author: String?,
        showArtworkUrl: String?,
        episode: PodcastEpisode,
        fromStart: Boolean = false,
    ) {
        val playbackItem = PodcastEpisodePlayback(
            feedUrl = episode.feedUrl,
            episodeId = episode.episodeId,
            title = episode.title,
            showTitle = showTitle,
            author = author,
            audioUrl = episode.audioUrl,
            artworkUrl = episode.artworkUrl ?: showArtworkUrl,
            durationMs = episode.durationMs,
        )
        if (fromStart) {
            playback.playPodcast(playbackItem, startPositionMs = 0L)
        } else {
            playback.playPodcast(playbackItem)
        }
    }

    fun resumeRecentEpisode(progress: EpisodeProgress) {
        val playbackItem = PodcastEpisodePlayback(
            feedUrl = progress.feedUrl,
            episodeId = progress.episodeId,
            title = progress.title,
            showTitle = progress.showTitle,
            author = null,
            audioUrl = progress.audioUrl,
            artworkUrl = progress.artworkUrl,
            durationMs = progress.durationMs,
        )
        playback.playPodcast(playbackItem)
    }
}
