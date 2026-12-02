package com.lostf1sh.pixelplayeross.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack

/**
 * A track cached from Spotify, one row per place it appears: the Liked Songs collection
 * ([LIKED_COLLECTION_ID]) or a playlist. A playlist may hold the same track more than once, so
 * rows are keyed by their position in the collection rather than by track id.
 */
@Entity(
    tableName = "spotify_tracks",
    primaryKeys = ["collection_id", "position"],
    indices = [Index(value = ["spotify_id"])]
)
data class SpotifyTrackEntity(
    @ColumnInfo(name = "collection_id") val collectionId: String,
    val position: Int,
    @ColumnInfo(name = "spotify_id") val spotifyId: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    @ColumnInfo(name = "album_id") val albumId: String?,
    @ColumnInfo(name = "image_url") val imageUrl: String?,
    val duration: Long,
    @ColumnInfo(name = "track_number") val trackNumber: Int,
    @ColumnInfo(name = "disc_number") val discNumber: Int,
    val year: Int,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "is_local") val isLocal: Boolean,
    @ColumnInfo(name = "is_playable") val isPlayable: Boolean
) {
    companion object {
        /** Collection id of the user's saved tracks; real playlist ids are base-62 strings. */
        const val LIKED_COLLECTION_ID = "__liked__"
    }
}

fun SpotifyTrack.toEntity(collectionId: String, position: Int): SpotifyTrackEntity =
    SpotifyTrackEntity(
        collectionId = collectionId,
        position = position,
        spotifyId = id,
        uri = uri,
        title = title,
        artist = artist,
        album = album,
        albumId = albumId,
        imageUrl = imageUrl,
        duration = durationMs,
        trackNumber = trackNumber,
        discNumber = discNumber,
        year = year,
        addedAt = addedAt,
        isLocal = isLocal,
        isPlayable = isPlayable
    )
