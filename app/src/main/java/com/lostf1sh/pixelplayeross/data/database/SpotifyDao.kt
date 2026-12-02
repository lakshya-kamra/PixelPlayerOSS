package com.lostf1sh.pixelplayeross.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SpotifyDao {

    @Query("SELECT * FROM spotify_tracks WHERE collection_id = :collectionId ORDER BY position ASC")
    fun getTracks(collectionId: String): Flow<List<SpotifyTrackEntity>>

    @Query("SELECT COUNT(*) FROM spotify_tracks WHERE collection_id = :collectionId")
    fun getTrackCount(collectionId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM spotify_tracks WHERE collection_id = :collectionId")
    suspend fun getTrackCountOnce(collectionId: String): Int

    /** Ids of the first [limit] tracks of a collection, in order. */
    @Query("SELECT spotify_id FROM spotify_tracks WHERE collection_id = :collectionId ORDER BY position ASC LIMIT :limit")
    suspend fun getLeadingTrackIds(collectionId: String, limit: Int): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTracks(tracks: List<SpotifyTrackEntity>)

    @Query("DELETE FROM spotify_tracks WHERE collection_id = :collectionId")
    suspend fun deleteTracks(collectionId: String)

    /**
     * Atomically swaps a collection's cached tracks, so a sync that dies halfway leaves the
     * previous copy in place instead of a truncated one.
     */
    @Transaction
    suspend fun replaceTracks(collectionId: String, tracks: List<SpotifyTrackEntity>) {
        deleteTracks(collectionId)
        tracks.chunked(INSERT_BATCH_SIZE).forEach { insertTracks(it) }
    }

    @Query("SELECT * FROM spotify_playlists ORDER BY sort_index ASC")
    fun getPlaylists(): Flow<List<SpotifyPlaylistEntity>>

    @Query("SELECT * FROM spotify_playlists")
    suspend fun getPlaylistsOnce(): List<SpotifyPlaylistEntity>

    @Query("SELECT * FROM spotify_playlists WHERE id = :playlistId LIMIT 1")
    fun getPlaylist(playlistId: String): Flow<SpotifyPlaylistEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylists(playlists: List<SpotifyPlaylistEntity>)

    @Query("UPDATE spotify_playlists SET synced_snapshot_id = :snapshotId, last_sync_time = :syncTime WHERE id = :playlistId")
    suspend fun markPlaylistTracksSynced(playlistId: String, snapshotId: String?, syncTime: Long)

    @Query("UPDATE spotify_playlists SET is_readable = 0, synced_snapshot_id = NULL WHERE id = :playlistId")
    suspend fun markPlaylistUnreadable(playlistId: String)

    @Query("DELETE FROM spotify_playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    /** Stores the playlist list as fetched and drops playlists, with their tracks, no longer in it. */
    @Transaction
    suspend fun replacePlaylists(playlists: List<SpotifyPlaylistEntity>) {
        val keptIds = playlists.mapTo(HashSet()) { it.id }
        getPlaylistsOnce().filter { it.id !in keptIds }.forEach { stale ->
            deleteTracks(stale.id)
            deletePlaylist(stale.id)
        }
        insertPlaylists(playlists)
    }

    @Query("DELETE FROM spotify_tracks")
    suspend fun clearAllTracks()

    @Query("DELETE FROM spotify_playlists")
    suspend fun clearAllPlaylists()

    @Transaction
    suspend fun clearAll() {
        clearAllTracks()
        clearAllPlaylists()
    }
}

private const val INSERT_BATCH_SIZE = 500
