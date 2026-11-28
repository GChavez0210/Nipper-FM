package app.openradio.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.openradio.domain.EpisodeProgress
import app.openradio.domain.PodcastShow
import kotlinx.coroutines.flow.Flow

/** A followed podcast show, keyed by its canonical RSS feed URL after redirects. */
@Entity(tableName = "podcast_shows")
data class PodcastShowEntity(
    @PrimaryKey val feedUrl: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val artworkUrl: String? = null,
    val websiteUrl: String? = null,
    val followedAt: Long,
    val lastRefreshedAt: Long? = null,
)

/**
 * Maps any normalized/redirected RSS URL to the canonical [canonicalFeedUrl] in `podcast_shows`
 * so feed redirects, http/https upgrades, and trailing-slash differences never cause duplicates.
 */
@Entity(
    tableName = "podcast_feed_aliases",
    indices = [Index("canonicalFeedUrl")],
)
data class PodcastFeedAliasEntity(
    @PrimaryKey val aliasKey: String,
    val canonicalFeedUrl: String,
)

/** Listening progress for an episode, stored independently of directory rankings or follow state. */
@Entity(
    tableName = "podcast_episode_progress",
    primaryKeys = ["feedUrl", "episodeId"],
    indices = [Index("lastPlayedAt")],
)
data class PodcastEpisodeProgressEntity(
    val feedUrl: String,
    val episodeId: String,
    val title: String,
    val showTitle: String,
    val audioUrl: String,
    val artworkUrl: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val completed: Boolean = false,
    val lastPlayedAt: Long = 0L,
)

fun PodcastShowEntity.toDomain() = PodcastShow(
    feedUrl = feedUrl,
    title = title,
    author = author,
    description = description,
    artworkUrl = artworkUrl,
    websiteUrl = websiteUrl,
    followedAt = followedAt,
    lastRefreshedAt = lastRefreshedAt,
)

fun PodcastEpisodeProgressEntity.toDomain() = EpisodeProgress(
    feedUrl = feedUrl,
    episodeId = episodeId,
    title = title,
    showTitle = showTitle,
    audioUrl = audioUrl,
    artworkUrl = artworkUrl,
    positionMs = positionMs,
    durationMs = durationMs,
    completed = completed,
    lastPlayedAt = lastPlayedAt,
)

@Dao
interface PodcastDao {
    @Query("SELECT * FROM podcast_shows ORDER BY followedAt DESC")
    fun observeFollowedShows(): Flow<List<PodcastShowEntity>>

    @Query("SELECT * FROM podcast_shows ORDER BY followedAt DESC")
    suspend fun followedShows(): List<PodcastShowEntity>

    @Query("SELECT * FROM podcast_shows WHERE feedUrl = :feedUrl")
    suspend fun getShow(feedUrl: String): PodcastShowEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertShow(show: PodcastShowEntity)

    @Query("DELETE FROM podcast_shows WHERE feedUrl = :feedUrl")
    suspend fun deleteShow(feedUrl: String)

    // ---- Feed redirect / duplicate aliases --------------------------------------------------

    @Query("SELECT canonicalFeedUrl FROM podcast_feed_aliases WHERE aliasKey = :aliasKey")
    suspend fun resolveAlias(aliasKey: String): String?

    @Query("SELECT * FROM podcast_feed_aliases")
    fun observeAliases(): Flow<List<PodcastFeedAliasEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlias(alias: PodcastFeedAliasEntity)

    @Query("UPDATE podcast_feed_aliases SET canonicalFeedUrl = :newUrl WHERE canonicalFeedUrl = :oldUrl")
    suspend fun remapAliases(oldUrl: String, newUrl: String)

    @Query("DELETE FROM podcast_feed_aliases WHERE canonicalFeedUrl = :canonicalFeedUrl")
    suspend fun deleteAliasesFor(canonicalFeedUrl: String)

    // ---- Episode progress -------------------------------------------------------------------

    @Query("SELECT * FROM podcast_episode_progress WHERE feedUrl = :feedUrl")
    fun observeProgressForFeed(feedUrl: String): Flow<List<PodcastEpisodeProgressEntity>>

    @Query("SELECT * FROM podcast_episode_progress ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun observeRecentProgress(limit: Int = 40): Flow<List<PodcastEpisodeProgressEntity>>

    @Query("SELECT * FROM podcast_episode_progress WHERE feedUrl = :feedUrl AND episodeId = :episodeId")
    suspend fun getProgress(feedUrl: String, episodeId: String): PodcastEpisodeProgressEntity?

    @Query("SELECT * FROM podcast_episode_progress WHERE audioUrl = :audioUrl ORDER BY lastPlayedAt DESC LIMIT 1")
    suspend fun getProgressByAudioUrl(audioUrl: String): PodcastEpisodeProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(progress: PodcastEpisodeProgressEntity)

    @Query("SELECT * FROM podcast_episode_progress WHERE feedUrl = :feedUrl")
    suspend fun progressForFeed(feedUrl: String): List<PodcastEpisodeProgressEntity>

    @Query("DELETE FROM podcast_episode_progress WHERE feedUrl = :feedUrl AND episodeId = :episodeId")
    suspend fun deleteProgress(feedUrl: String, episodeId: String)
}
