package org.michimusic.data.cache

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {
    @Query("SELECT * FROM play_history ORDER BY playedAt DESC LIMIT :limit")
    suspend fun getRecentHistory(limit: Int = 50): List<HistoryEntity>

    @Query("SELECT * FROM play_history WHERE ownerKey != '' ORDER BY playedAt DESC, id DESC LIMIT :limit")
    suspend fun getVerifiedRecentHistory(limit: Int = 50): List<HistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: HistoryEntity)

    @Query("DELETE FROM play_history WHERE id NOT IN (SELECT id FROM play_history ORDER BY playedAt DESC LIMIT :limit)")
    suspend fun trimHistory(limit: Int = 250)

    @Query("DELETE FROM play_history")
    suspend fun clearHistory()

    @Query("SELECT * FROM play_counts WHERE trackId = :trackId AND ownerKey = ''")
    suspend fun getPlayCount(trackId: String): PlayCountEntity?

    @Query("SELECT * FROM play_counts WHERE trackId = :trackId AND ownerKey = :ownerKey")
    suspend fun getVerifiedPlayCount(trackId: String, ownerKey: String): PlayCountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlayCount(count: PlayCountEntity)

    @Query(
        """
        INSERT OR REPLACE INTO play_counts(trackId, playCount, lastPlayed)
        VALUES(
            :trackId,
            COALESCE((SELECT playCount FROM play_counts WHERE trackId = :trackId AND ownerKey = ''), 0) + 1,
            :playedAt
        )
        """
    )
    suspend fun incrementPlayCount(trackId: String, playedAt: Long)

    @Query("SELECT * FROM play_counts WHERE ownerKey = '' ORDER BY playCount DESC LIMIT :limit")
    suspend fun getTopTracks(limit: Int = 50): List<PlayCountEntity>

    @Query("""
        INSERT OR REPLACE INTO play_counts(trackId, playCount, lastPlayed, ownerKey)
        VALUES(:trackId,
            COALESCE((SELECT playCount FROM play_counts WHERE trackId = :trackId AND ownerKey = :ownerKey), 0) + 1,
            :playedAt, :ownerKey)
    """)
    suspend fun incrementVerifiedPlayCount(trackId: String, ownerKey: String, playedAt: Long)

    @Query("SELECT * FROM play_counts WHERE ownerKey != '' ORDER BY playCount DESC, lastPlayed DESC, trackId, ownerKey LIMIT :limit")
    suspend fun getVerifiedTopTracks(limit: Int = 50): List<PlayCountEntity>

    @Query("DELETE FROM play_counts")
    suspend fun clearPlayCounts()

    @Query("SELECT * FROM saved_queue WHERE id = 0")
    suspend fun getSavedQueue(): QueueEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveQueue(queue: QueueEntity)

    @Query("DELETE FROM saved_queue")
    suspend fun clearQueue()

    @Query("SELECT value FROM app_settings WHERE `key` = :key")
    suspend fun getSetting(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setSetting(setting: SettingsEntity)

    /** MI-02R: only clean up legacy prototype MI keys in the backup-eligible DB. */
    @Query("DELETE FROM app_settings WHERE `key` GLOB 'michi_intelligence.v1.*'")
    suspend fun eraseLegacyIntelligenceProfile(): Int

    @Query("SELECT COUNT(*) FROM app_settings WHERE `key` GLOB 'michi_intelligence.v1.*'")
    suspend fun countIntelligencePrototypeRows(): Int
}
