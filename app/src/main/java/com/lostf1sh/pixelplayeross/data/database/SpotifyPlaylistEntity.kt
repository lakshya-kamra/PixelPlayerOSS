package com.lostf1sh.pixelplayeross.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A playlist from the user's Spotify library.
 *
 * @property snapshotId version of the playlist's contents as last reported by Spotify
 * @property syncedSnapshotId the [snapshotId] whose tracks are cached, or null if none are; when
 *   the two match, the tracks are current and a sync skips fetching them again
 * @property isReadable whether Spotify lets this account list the tracks. Since February 2026
 *   that is limited to playlists the user owns or collaborates on; followed playlists are
 *   listed by name only.
 * @property sortIndex position in the user's playlist list, as Spotify orders it
 */
@Entity(tableName = "spotify_playlists")
data class SpotifyPlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String?,
    @ColumnInfo(name = "owner_id") val ownerId: String?,
    @ColumnInfo(name = "owner_name") val ownerName: String?,
    @ColumnInfo(name = "image_url") val imageUrl: String?,
    @ColumnInfo(name = "track_count") val trackCount: Int,
    @ColumnInfo(name = "snapshot_id") val snapshotId: String?,
    @ColumnInfo(name = "synced_snapshot_id") val syncedSnapshotId: String?,
    @ColumnInfo(name = "is_readable") val isReadable: Boolean,
    @ColumnInfo(name = "sort_index") val sortIndex: Int,
    @ColumnInfo(name = "last_sync_time") val lastSyncTime: Long
)
