package app.openradio.data

import androidx.room.withTransaction
import app.openradio.data.local.AppDatabase
import app.openradio.data.local.PodcastEpisodeProgressEntity
import app.openradio.data.local.PodcastFeedAliasEntity
import app.openradio.data.local.PodcastShowEntity
import app.openradio.data.local.toDomain
import app.openradio.data.remote.ApplePodcastsClient
import app.openradio.data.remote.GPodderClient
import app.openradio.data.remote.OpmlEntry
import app.openradio.data.remote.PodcastIndexSearchClient
import app.openradio.data.remote.RssFeedClient
import app.openradio.domain.EpisodeProgress
import app.openradio.domain.FeedLoadException
import app.openradio.domain.FeedUrlNormalizer
import java.util.Locale
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.PodcastFeed
import app.openradio.domain.PodcastShow
import app.openradio.domain.PodcastSummary
import app.openradio.domain.PodcastTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private inline fun <T> trySource(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

/** Result of loading a cached directory source (Browse tags, Browse shows, or Top 50). */
data class CachedLoadResult<T>(
    val data: T?,
    val updatedAtMs: Long? = null,
    val fromCache: Boolean = false,
    val refreshFailed: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Coordinates podcast discovery (gPodder.net Browse & Top 50 + Podcast Index keyless search),
 * on-device caching with outage resilience, publisher RSS fetching with redirect & duplicate
 * handling, and Room persistence for followed shows and episode listening progress.
 */
class PodcastRepository(
    private val db: AppDatabase,
    private val gpodder: GPodderClient,
    private val searchClient: PodcastIndexSearchClient,
    private val rssClient: RssFeedClient,
    private val cache: PodcastDirectoryCache,
    private val clock: () -> Long = System::currentTimeMillis,
    private val applePodcasts: ApplePodcastsClient? = null,
) {
    private val dao = db.podcasts()

    val followedShows: Flow<List<PodcastShow>> =
        dao.observeFollowedShows().map { list -> list.map { it.toDomain() } }

    /** Scheme-agnostic keys for all followed shows and their redirect aliases. */
    val followedKeys: Flow<Set<String>> = combine(
        dao.observeFollowedShows(),
        dao.observeAliases(),
    ) { shows, aliases ->
        val keys = HashSet<String>(shows.size + aliases.size)
        shows.forEach { keys += FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) }
        aliases.forEach { keys += it.aliasKey }
        keys
    }

    val recentProgress: Flow<List<EpisodeProgress>> =
        dao.observeRecentProgress().map { rows -> rows.map { it.toDomain() } }

    fun observeProgressForFeed(feedUrl: String): Flow<Map<String, EpisodeProgress>> {
        val norm = FeedUrlNormalizer.normalize(feedUrl)
        return dao.observeProgressForFeed(norm).map { list ->
            list.associate { it.episodeId to it.toDomain() }
        }
    }

    fun isFollowedKey(feedUrl: String, followedKeys: Set<String>): Boolean =
        FeedUrlNormalizer.schemeAgnosticKey(feedUrl) in followedKeys

    // ---- Cached Directory Sources (Browse & Top 50) -----------------------------------------

    suspend fun cachedTags(): CachedSnapshot<List<PodcastTag>>? =
        withContext(Dispatchers.IO) { cache.readTags() }
    suspend fun cachedTop50(): CachedSnapshot<List<PodcastSummary>>? =
        withContext(Dispatchers.IO) { cache.readTop50() }
    suspend fun cachedTagShows(tag: String): CachedSnapshot<List<PodcastSummary>>? =
        withContext(Dispatchers.IO) { cache.readTagShows(tag) }

    suspend fun loadTags(forceRefresh: Boolean = false): CachedLoadResult<List<PodcastTag>> =
        withContext(Dispatchers.IO) {
            if (applePodcasts != null) {
                val genres = applePodcasts.genres()
                val snap = cache.writeTags(genres)
                return@withContext CachedLoadResult(snap.data, snap.updatedAtMs, fromCache = false)
            }
            val cached = cache.readTags()
            if (cached != null && !forceRefresh && !cache.isStale(cached.updatedAtMs)) {
                return@withContext CachedLoadResult(cached.data, cached.updatedAtMs, fromCache = true)
            }
            return@withContext try {
                val fresh = filterNonEmptyTags(gpodder.popularTags())
                val snap = cache.writeTags(fresh)
                CachedLoadResult(snap.data, snap.updatedAtMs, fromCache = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cached != null) {
                    CachedLoadResult(
                        data = cached.data,
                        updatedAtMs = cached.updatedAtMs,
                        fromCache = true,
                        refreshFailed = true,
                        errorMessage = e.message ?: "Directory unavailable",
                    )
                } else {
                    CachedLoadResult(
                        data = null,
                        refreshFailed = true,
                        errorMessage = e.message ?: "Couldn't load categories",
                    )
                }
            }
        }

    suspend fun loadTop50(forceRefresh: Boolean = false): CachedLoadResult<List<PodcastSummary>> =
        withContext(Dispatchers.IO) {
            val cached = cache.readTop50()
            if (cached != null && !forceRefresh && !cache.isStale(cached.updatedAtMs)) {
                return@withContext CachedLoadResult(cached.data, cached.updatedAtMs, fromCache = true)
            }
            return@withContext try {
                val fresh = fetchTop50FromSources()
                val snap = cache.writeTop50(fresh)
                CachedLoadResult(snap.data, snap.updatedAtMs, fromCache = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cached != null) {
                    CachedLoadResult(
                        data = cached.data,
                        updatedAtMs = cached.updatedAtMs,
                        fromCache = true,
                        refreshFailed = true,
                        errorMessage = e.message ?: "Top 50 unavailable",
                    )
                } else {
                    CachedLoadResult(
                        data = null,
                        refreshFailed = true,
                        errorMessage = e.message ?: "Couldn't load Top 50",
                    )
                }
            }
        }

    suspend fun loadTagShows(tag: String, forceRefresh: Boolean = false): CachedLoadResult<List<PodcastSummary>> =
        withContext(Dispatchers.IO) {
            val cleanTag = tag.trim()
            val cached = cache.readTagShows(cleanTag)
            if (cached != null && !forceRefresh && !cache.isStale(cached.updatedAtMs)) {
                return@withContext CachedLoadResult(cached.data, cached.updatedAtMs, fromCache = true)
            }
            return@withContext try {
                val fresh = fetchTagShowsFromSources(cleanTag)
                val snap = cache.writeTagShows(cleanTag, fresh)
                cache.rememberCachedTagKey(cleanTag)
                CachedLoadResult(snap.data, snap.updatedAtMs, fromCache = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cached != null) {
                    CachedLoadResult(
                        data = cached.data,
                        updatedAtMs = cached.updatedAtMs,
                        fromCache = true,
                        refreshFailed = true,
                        errorMessage = e.message ?: "Directory unavailable",
                    )
                } else {
                    CachedLoadResult(
                        data = null,
                        refreshFailed = true,
                        errorMessage = e.message ?: "Couldn't load shows for $cleanTag",
                    )
                }
            }
        }

    private suspend fun fetchTop50FromSources(): List<PodcastSummary> {
        val apple = applePodcasts
        if (apple != null) {
            val primary = trySource { apple.top50() }.getOrNull()
            if (!primary.isNullOrEmpty()) return primary
        }
        return gpodder.top50()
    }

    private suspend fun fetchTagShowsFromSources(cleanTag: String): List<PodcastSummary> {
        val appleGenreId = ApplePodcastsClient.extractGenreId(cleanTag)
        if (appleGenreId != null && applePodcasts != null) {
            return applePodcasts.showsByGenre(appleGenreId)
        }
        return gpodder.showsByTag(cleanTag)
    }

    /** Removes a category confirmed empty from the cached Browse tags list. */
    suspend fun hideEmptyTag(tagSlug: String): Unit =
        withContext(Dispatchers.IO) {
            val cached = cache.readTags() ?: return@withContext
            val filtered = cached.data.filterNot { it.tag.equals(tagSlug, ignoreCase = true) }
            if (filtered.size != cached.data.size) {
                cache.writeTags(filtered)
            }
        }

    /**
     * Filters out gPodder.net tags whose show list is currently empty (`[]`), probing with bounded
     * concurrency. Conservatively keeps a tag if its probe fails due to a transient error.
     */
    private suspend fun filterNonEmptyTags(tags: List<PodcastTag>): List<PodcastTag> = coroutineScope {
        val semaphore = Semaphore(TAG_PROBE_CONCURRENCY)
        tags.map { tag ->
            async {
                val keep = semaphore.withPermit {
                    try {
                        gpodder.tagHasShows(tag.tag)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        true
                    }
                }
                tag.takeIf { keep }
            }
        }.awaitAll().filterNotNull()
    }

    /**
     * Background daily refresh for WorkManager: refreshes Top 50, popular tags, and previously
     * viewed Browse tags. Preserves each source's last successful cached data on outage.
     * Returns true if at least one source refreshed cleanly (or nothing needed refresh).
     */
    suspend fun refreshCachedDirectorySources(): Boolean =
        withContext(Dispatchers.IO) {
            var anySuccess = false
            if (applePodcasts != null) {
                cache.writeTags(applePodcasts.genres())
            } else {
                trySource {
                    val tags = filterNonEmptyTags(gpodder.popularTags())
                    if (tags.isNotEmpty()) {
                        cache.writeTags(tags)
                        anySuccess = true
                    }
                }
            }
            trySource {
                val top = fetchTop50FromSources()
                if (top.isNotEmpty()) {
                    cache.writeTop50(top)
                    anySuccess = true
                }
            }
            cache.readCachedTagKeys().forEach { tag ->
                trySource {
                    val shows = fetchTagShowsFromSources(tag)
                    if (shows.isNotEmpty()) {
                        cache.writeTagShows(tag, shows)
                        anySuccess = true
                    }
                }
            }
            return@withContext anySuccess
        }

    // ---- Search (cached to respect API rate limits, Podcast Index + Apple fallback) ---------

    suspend fun search(query: String): List<PodcastSummary> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            val cached = cache.readSearch(trimmed)
            if (cached != null && cache.isSearchFresh(cached.updatedAtMs)) {
                return@withContext cached.data
            }
            val results = try {
                searchClient.search(trimmed)
            } catch (e: CancellationException) {
                throw e
            } catch (primaryError: Exception) {
                val apple = applePodcasts
                if (apple != null) {
                    trySource { apple.search(trimmed) }.getOrNull()
                        ?: cached?.data
                        ?: throw primaryError
                } else {
                    cached?.data ?: throw primaryError
                }
            }
            cache.writeSearch(trimmed, results)
            return@withContext results
        }

    /**
     * Bulk-follows podcast feeds parsed from an OPML subscription file.
     * Skips feeds that are already followed (including redirect aliases) and returns the number
     * of newly added shows.
     */
    suspend fun importOpml(entries: List<OpmlEntry>): Int = db.withTransaction {
        var added = 0
        val now = clock()
        for (entry in entries) {
            if (!FeedUrlNormalizer.isValidHttpUrl(entry.feedUrl)) continue
            val norm = FeedUrlNormalizer.normalize(entry.feedUrl)
            val key = FeedUrlNormalizer.schemeAgnosticKey(norm)
            val existingCanonical = dao.resolveAlias(key)
            if (dao.getShow(norm) != null || (existingCanonical != null && dao.getShow(existingCanonical) != null)) {
                continue
            }
            dao.upsertShow(
                PodcastShowEntity(
                    feedUrl = norm,
                    title = entry.title.ifBlank { norm },
                    websiteUrl = entry.websiteUrl,
                    followedAt = now + added,
                ),
            )
            dao.upsertAlias(PodcastFeedAliasEntity(key, norm))
            added++
        }
        added
    }

    // ---- Publisher RSS, Redirect Reconciliation & Following ---------------------------------

    suspend fun cachedFeed(rawUrl: String): PodcastFeed? =
        withContext(Dispatchers.IO) {
            val canonical = resolveCanonicalUrl(rawUrl)
            return@withContext cache.readFeed(canonical)?.data ?: cache.readFeed(FeedUrlNormalizer.normalize(rawUrl))?.data
        }

    /**
     * Loads show details and episodes from the publisher RSS URL. Reconciles HTTP redirects and
     * `<itunes:new-feed-url>` migrations against Room so followed shows and episode progress follow
     * the canonical URL without duplicates.
     *
     * When a legacy directory URL (such as retired `leo.am` links in gPodder.net) is unreachable
     * and [fallbackTitle] is provided, attempts to locate the publisher's current live feed via
     * Podcast Index keyless search.
     */
    suspend fun fetchFeed(
        rawUrl: String,
        fallbackTitle: String? = null,
        fallbackAuthor: String? = null,
    ): PodcastFeed =
        withContext(Dispatchers.IO) {
            val knownCanonical = resolveCanonicalUrl(rawUrl)
            val feed = try {
                rssClient.fetch(knownCanonical)
            } catch (primaryError: FeedLoadException) {
                if (primaryError is FeedLoadException.NetworkError || primaryError is FeedLoadException.HttpError) {
                    resolveMovedDirectoryFeed(
                        deadUrl = knownCanonical,
                        title = fallbackTitle,
                        author = fallbackAuthor,
                    ) ?: throw primaryError
                } else {
                    throw primaryError
                }
            }
            val canonical = feed.canonicalFeedUrl
            cache.writeFeed(feed)
            if (FeedUrlNormalizer.schemeAgnosticKey(rawUrl) != FeedUrlNormalizer.schemeAgnosticKey(canonical)) {
                cache.writeFeed(feed.copy(canonicalFeedUrl = FeedUrlNormalizer.normalize(rawUrl)))
            }
            reconcileRedirectAndMetadata(requestedUrl = rawUrl, knownUrl = knownCanonical, feed = feed)
            return@withContext feed.copy(canonicalFeedUrl = canonical)
        }

    private suspend fun resolveMovedDirectoryFeed(
        deadUrl: String,
        title: String?,
        author: String?,
    ): PodcastFeed? {
        val cleanTitle = title?.trim()?.takeIf { it.length >= 2 } ?: return null
        val deadKey = FeedUrlNormalizer.schemeAgnosticKey(deadUrl)
        val queries = linkedSetOf(cleanTitle, stripMediaQualifier(cleanTitle)).filter { it.length >= 2 }
        val candidates = mutableListOf<PodcastSummary>()
        for (q in queries) {
            val found = trySource { searchClient.search(q) }.getOrDefault(emptyList())
            candidates += found
            if (found.isNotEmpty()) break
        }
        val ranked = rankReplacementCandidates(
            deadKey = deadKey,
            targetTitle = cleanTitle,
            targetAuthor = author,
            candidates = candidates,
        )
        for (candidate in ranked.take(2)) {
            val live = trySource { rssClient.fetch(candidate.feedUrl) }.getOrNull()
            if (live != null && live.episodes.isNotEmpty()) {
                return live.copy(requestedUrl = deadUrl)
            }
        }
        return null
    }

    /** Follows a show from an RSS URL entered by the user (validates & parses RSS first). */
    suspend fun followByRssUrl(rawUrl: String): PodcastFeed {
        val feed = fetchFeed(rawUrl)
        persistFollow(feed.show, aliasUrls = listOf(rawUrl, feed.requestedUrl, feed.canonicalFeedUrl))
        return feed
    }

    /**
     * Follows a show discovered via Browse, Top 50, or Search. Fetches RSS when reachable to
     * resolve feed redirects and prevent duplicate follows; falls back to directory metadata if
     * the publisher server is momentarily unreachable.
     */
    suspend fun followSummary(summary: PodcastSummary): PodcastShow {
        val existingCanonical = resolveCanonicalUrlOrNull(summary.feedUrl)
        if (existingCanonical != null) {
            dao.getShow(existingCanonical)?.let { return it.toDomain() }
        }
        val fetched = trySource {
            fetchFeed(
                rawUrl = summary.feedUrl,
                fallbackTitle = summary.title,
                fallbackAuthor = summary.author,
            )
        }.getOrNull()
        if (fetched != null) {
            return persistFollow(
                fetched.show.copy(
                    artworkUrl = fetched.show.artworkUrl ?: summary.artworkUrl,
                    author = fetched.show.author ?: summary.author,
                    description = fetched.show.description ?: summary.description,
                    websiteUrl = fetched.show.websiteUrl ?: summary.websiteUrl,
                ),
                aliasUrls = listOf(summary.feedUrl, fetched.requestedUrl, fetched.canonicalFeedUrl),
            )
        }
        val norm = FeedUrlNormalizer.normalize(summary.feedUrl)
        val show = PodcastShow(
            feedUrl = norm,
            title = summary.title,
            author = summary.author,
            description = summary.description,
            artworkUrl = summary.artworkUrl,
            websiteUrl = summary.websiteUrl,
        )
        return persistFollow(show, aliasUrls = listOf(summary.feedUrl, norm))
    }

    suspend fun unfollow(feedUrl: String) = db.withTransaction {
        val canonical = resolveCanonicalUrl(feedUrl)
        dao.deleteShow(canonical)
        dao.deleteAliasesFor(canonical)
        // Episode progress is intentionally kept independent of follow state.
    }

    private suspend fun persistFollow(show: PodcastShow, aliasUrls: List<String>): PodcastShow = db.withTransaction {
        val canonical = FeedUrlNormalizer.normalize(show.feedUrl)
        // Check if any alias already points to an existing followed show to prevent duplicates.
        val existingCanonical = aliasUrls
            .mapNotNull { dao.resolveAlias(FeedUrlNormalizer.schemeAgnosticKey(it)) }
            .firstOrNull { dao.getShow(it) != null }
            ?: canonical
        val existing = dao.getShow(existingCanonical)
        val now = clock()

        // If the canonical URL changed (redirect), migrate the existing show row & episode progress.
        if (existing != null && existingCanonical != canonical) {
            migrateShowFeedUrl(oldUrl = existingCanonical, newUrl = canonical, updatedShow = show, now = now)
        } else {
            dao.upsertShow(
                PodcastShowEntity(
                    feedUrl = canonical,
                    title = show.title.ifBlank { existing?.title ?: canonical },
                    author = show.author ?: existing?.author,
                    description = show.description ?: existing?.description,
                    artworkUrl = show.artworkUrl ?: existing?.artworkUrl,
                    websiteUrl = show.websiteUrl ?: existing?.websiteUrl,
                    followedAt = existing?.followedAt ?: now,
                    lastRefreshedAt = show.lastRefreshedAt ?: existing?.lastRefreshedAt,
                ),
            )
        }
        (aliasUrls + canonical).distinct().forEach { url ->
            dao.upsertAlias(PodcastFeedAliasEntity(FeedUrlNormalizer.schemeAgnosticKey(url), canonical))
        }
        dao.getShow(canonical)!!.toDomain()
    }

    private suspend fun reconcileRedirectAndMetadata(requestedUrl: String, knownUrl: String, feed: PodcastFeed) =
        db.withTransaction {
            val canonical = feed.canonicalFeedUrl
            val candidates = listOf(requestedUrl, knownUrl, feed.requestedUrl, canonical)
                .map { FeedUrlNormalizer.normalize(it) }
                .distinct()
            val matchedExisting = candidates
                .firstNotNullOfOrNull { url ->
                    dao.getShow(url) ?: dao.resolveAlias(FeedUrlNormalizer.schemeAgnosticKey(url))?.let { dao.getShow(it) }
                }

            if (matchedExisting != null) {
                if (matchedExisting.feedUrl != canonical) {
                    migrateShowFeedUrl(
                        oldUrl = matchedExisting.feedUrl,
                        newUrl = canonical,
                        updatedShow = feed.show,
                        now = clock(),
                    )
                } else {
                    dao.upsertShow(
                        matchedExisting.copy(
                            title = feed.show.title.ifBlank { matchedExisting.title },
                            author = feed.show.author ?: matchedExisting.author,
                            description = feed.show.description ?: matchedExisting.description,
                            artworkUrl = feed.show.artworkUrl ?: matchedExisting.artworkUrl,
                            websiteUrl = feed.show.websiteUrl ?: matchedExisting.websiteUrl,
                            lastRefreshedAt = feed.show.lastRefreshedAt ?: clock(),
                        ),
                    )
                }
                candidates.forEach { url ->
                    dao.upsertAlias(PodcastFeedAliasEntity(FeedUrlNormalizer.schemeAgnosticKey(url), canonical))
                }
            } else {
                // Even for unfollowed shows, migrate any episode progress stored under the old URL.
                candidates.filter { it != canonical }.forEach { oldUrl ->
                    migrateProgressFeedUrl(oldUrl, canonical)
                }
            }
        }

    private suspend fun migrateShowFeedUrl(
        oldUrl: String,
        newUrl: String,
        updatedShow: PodcastShow,
        now: Long,
    ) {
        val old = dao.getShow(oldUrl)
        val existingNew = dao.getShow(newUrl)
        dao.upsertShow(
            PodcastShowEntity(
                feedUrl = newUrl,
                title = updatedShow.title.ifBlank { existingNew?.title ?: old?.title ?: newUrl },
                author = updatedShow.author ?: existingNew?.author ?: old?.author,
                description = updatedShow.description ?: existingNew?.description ?: old?.description,
                artworkUrl = updatedShow.artworkUrl ?: existingNew?.artworkUrl ?: old?.artworkUrl,
                websiteUrl = updatedShow.websiteUrl ?: existingNew?.websiteUrl ?: old?.websiteUrl,
                followedAt = minOfNotNull(old?.followedAt, existingNew?.followedAt) ?: now,
                lastRefreshedAt = updatedShow.lastRefreshedAt ?: now,
            ),
        )
        dao.remapAliases(oldUrl, newUrl)
        dao.upsertAlias(PodcastFeedAliasEntity(FeedUrlNormalizer.schemeAgnosticKey(oldUrl), newUrl))
        dao.upsertAlias(PodcastFeedAliasEntity(FeedUrlNormalizer.schemeAgnosticKey(newUrl), newUrl))
        migrateProgressFeedUrl(oldUrl, newUrl)
        if (oldUrl != newUrl) dao.deleteShow(oldUrl)
    }

    private suspend fun migrateProgressFeedUrl(oldUrl: String, newUrl: String) {
        if (oldUrl == newUrl) return
        val oldRows = dao.progressForFeed(oldUrl)
        for (row in oldRows) {
            val target = dao.getProgress(newUrl, row.episodeId)
            if (target == null || row.lastPlayedAt > target.lastPlayedAt) {
                dao.upsertProgress(row.copy(feedUrl = newUrl))
            }
            dao.deleteProgress(oldUrl, row.episodeId)
        }
    }

    private fun minOfNotNull(a: Long?, b: Long?): Long? = when {
        a != null && b != null -> minOf(a, b)
        else -> a ?: b
    }

    suspend fun resolveCanonicalUrl(rawUrl: String): String =
        resolveCanonicalUrlOrNull(rawUrl) ?: FeedUrlNormalizer.normalize(rawUrl)

    private suspend fun resolveCanonicalUrlOrNull(rawUrl: String): String? {
        val norm = FeedUrlNormalizer.normalize(rawUrl)
        if (dao.getShow(norm) != null) return norm
        return dao.resolveAlias(FeedUrlNormalizer.schemeAgnosticKey(rawUrl))
    }

    // ---- Episode Progress -------------------------------------------------------------------

    suspend fun getProgress(feedUrl: String, episodeId: String, audioUrl: String? = null): EpisodeProgress? {
        val canonical = resolveCanonicalUrl(feedUrl)
        return (dao.getProgress(canonical, episodeId)
            ?: dao.getProgress(FeedUrlNormalizer.normalize(feedUrl), episodeId)
            ?: audioUrl?.let { dao.getProgressByAudioUrl(it) })?.toDomain()
    }

    suspend fun saveProgress(
        episode: PodcastEpisodePlayback,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean = false,
    ) {
        val canonical = resolveCanonicalUrl(episode.feedUrl)
        val existing = dao.getProgress(canonical, episode.episodeId)
        val effectiveDuration = maxOf(durationMs, episode.durationMs, existing?.durationMs ?: 0L)
        val isCompleted = completed || (effectiveDuration > 30_000L && positionMs >= effectiveDuration - COMPLETED_THRESHOLD_MS)
        dao.upsertProgress(
            PodcastEpisodeProgressEntity(
                feedUrl = canonical,
                episodeId = episode.episodeId,
                title = episode.title,
                showTitle = episode.showTitle,
                audioUrl = episode.audioUrl,
                artworkUrl = episode.artworkUrl ?: existing?.artworkUrl,
                positionMs = if (isCompleted) effectiveDuration else positionMs.coerceAtLeast(0L),
                durationMs = effectiveDuration,
                completed = isCompleted,
                lastPlayedAt = clock(),
            ),
        )
    }

    companion object {
        private const val COMPLETED_THRESHOLD_MS = 10_000L
        private const val TAG_PROBE_CONCURRENCY = 6

        private fun normalizeTitleForMatch(raw: String): String =
            raw.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), " ")
                .trim()

        private fun stripMediaQualifier(raw: String): String =
            raw.replace(Regex("\\((audio|video|mp3|hd|sd|aac|ogg)[^)]*\\)", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+"), " ")
                .trim()

        internal fun rankReplacementCandidates(
            deadKey: String,
            targetTitle: String,
            targetAuthor: String?,
            candidates: List<PodcastSummary>,
        ): List<PodcastSummary> {
            val targetNorm = normalizeTitleForMatch(targetTitle)
            val targetBase = normalizeTitleForMatch(stripMediaQualifier(targetTitle))
            val wantsVideo = targetTitle.contains("video", ignoreCase = true)
            val authorTokens = targetAuthor
                ?.let(::normalizeTitleForMatch)
                ?.split(" ")
                ?.filter { it.length >= 3 }
                .orEmpty()

            return candidates
                .distinctBy { FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) }
                .filter { FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) != deadKey }
                .mapNotNull { candidate ->
                    val candNorm = normalizeTitleForMatch(candidate.title)
                    val candBase = normalizeTitleForMatch(stripMediaQualifier(candidate.title))
                    val candIsVideo = candidate.title.contains("video", ignoreCase = true) ||
                        candidate.feedUrl.contains("video", ignoreCase = true)
                    if (!wantsVideo && candIsVideo) return@mapNotNull null

                    val titleScore = when {
                        candNorm == targetNorm -> 100
                        targetBase.isNotEmpty() && candBase == targetBase -> 85
                        else -> return@mapNotNull null
                    }
                    val authorBonus = if (authorTokens.isNotEmpty() && candidate.author != null) {
                        val candAuthor = normalizeTitleForMatch(candidate.author)
                        if (authorTokens.any { it in candAuthor }) 10 else 0
                    } else {
                        0
                    }
                    val audioBonus = if (!wantsVideo && candidate.title.contains("audio", ignoreCase = true)) 5 else 0
                    candidate to (titleScore + authorBonus + audioBonus)
                }
                .sortedByDescending { it.second }
                .map { it.first }
        }
    }
}
