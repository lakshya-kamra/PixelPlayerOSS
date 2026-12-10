package com.lostf1sh.pixelplayeross.data.spotify

import com.lostf1sh.pixelplayeross.data.database.SpotifyDao
import com.lostf1sh.pixelplayeross.data.database.SpotifyPlaylistEntity
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity.Companion.LIKED_COLLECTION_ID
import com.lostf1sh.pixelplayeross.data.database.toEntity
import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyResponseParser
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** What the editor and the catalogue need from the signed-in account. */
interface SpotifySession {
    /** Whether the sign-in was granted the scopes for liking songs and editing playlists. */
    val hasLibraryEditScopes: Boolean
    val userId: String?
    val displayName: String?

    /** Any Web API call with the stored sign-in. Replies without a body are an empty object. */
    suspend fun authorizedRequest(method: String, url: String, jsonBody: JSONObject? = null): Result<JSONObject>
}

/** The sign-in predates editing and was not granted the scopes for it; reconnecting fixes it. */
class SpotifyEditNotAllowedException : Exception("This Spotify sign-in cannot change your library")

/**
 * Changes to the user's Spotify library: liking songs and editing playlists. Each change is
 * made on Spotify and mirrored in the local cache, so the screens update without a sync.
 */
@Singleton
class SpotifyLibraryEditor @Inject constructor(
    private val session: SpotifySession,
    private val dao: SpotifyDao
) {
    val canEdit: Boolean get() = session.hasLibraryEditScopes

    /** URIs of the songs in Liked Songs, as far as the cache knows. */
    val likedTrackUris: Flow<Set<String>> = dao.getTrackUris(LIKED_COLLECTION_ID)
        .map { it.toSet() }
        .distinctUntilChanged()

    /**
     * Likes or unlikes [track]. The cache changes first, so the heart responds at once, and is
     * put back if Spotify refuses.
     */
    suspend fun setLiked(track: SpotifyTrack, liked: Boolean): Result<Unit> {
        if (!canEdit) return Result.failure(SpotifyEditNotAllowedException())
        if (!isSpotifyTrackUri(track.uri)) {
            return Result.failure(IllegalArgumentException("Only Spotify tracks can be liked"))
        }

        if (liked) {
            val wasLiked = dao.countTrack(LIKED_COLLECTION_ID, track.uri) > 0
            if (!wasLiked) insertLiked(track)
            return session.authorizedRequest("PUT", SpotifyEndpoints.library(listOf(track.uri)))
                .map { }
                .onFailure { if (!wasLiked) dao.deleteTrackByUri(LIKED_COLLECTION_ID, track.uri) }
        }

        val removed = dao.getTracksByUri(LIKED_COLLECTION_ID, track.uri)
        dao.deleteTrackByUri(LIKED_COLLECTION_ID, track.uri)
        return session.authorizedRequest("DELETE", SpotifyEndpoints.library(listOf(track.uri)))
            .map { }
            .onFailure { if (removed.isNotEmpty()) dao.insertTracks(removed) }
    }

    /** Liked Songs is newest first, so a new like takes a position ahead of the current first. */
    private suspend fun insertLiked(track: SpotifyTrack) {
        val position = (dao.getMinPosition(LIKED_COLLECTION_ID) ?: 0) - 1
        dao.insertTracks(
            listOf(track.copy(addedAt = System.currentTimeMillis()).toEntity(LIKED_COLLECTION_ID, position))
        )
    }

    /**
     * Appends [tracks] to a playlist and returns how many were added. Local files are left
     * out: they have no catalogue entry Spotify could add.
     */
    suspend fun addToPlaylist(playlistId: String, tracks: List<SpotifyTrack>): Result<Int> {
        if (!canEdit) return Result.failure(SpotifyEditNotAllowedException())
        val addable = tracks.filter { isSpotifyTrackUri(it.uri) }
        if (addable.isEmpty()) return Result.success(0)

        var snapshotId: String? = null
        var nextPosition = (dao.getMaxPosition(playlistId) ?: -1) + 1
        var added = 0
        for (batch in addable.chunked(SpotifyEndpoints.PLAYLIST_BATCH_SIZE)) {
            val reply = session.authorizedRequest(
                "POST",
                SpotifyEndpoints.playlistItems(playlistId),
                SpotifyEndpoints.addItemsBody(batch.map { it.uri })
            ).getOrElse { error ->
                // Earlier batches did reach Spotify; the cache must still say so.
                if (added > 0) {
                    dao.updatePlaylistContents(playlistId, dao.getTrackCountOnce(playlistId), snapshotId)
                }
                return Result.failure(error)
            }
            snapshotId = SpotifyResponseParser.parseSnapshotId(reply)
            val now = System.currentTimeMillis()
            dao.insertTracks(
                batch.mapIndexed { index, track ->
                    track.copy(addedAt = now).toEntity(playlistId, nextPosition + index)
                }
            )
            nextPosition += batch.size
            added += batch.size
        }
        dao.updatePlaylistContents(playlistId, dao.getTrackCountOnce(playlistId), snapshotId)
        return Result.success(added)
    }

    /** Removes every copy of the track [uri] from a playlist, which is how Spotify removes. */
    suspend fun removeFromPlaylist(playlistId: String, uri: String): Result<Unit> {
        if (!canEdit) return Result.failure(SpotifyEditNotAllowedException())
        val reply = session.authorizedRequest(
            "DELETE",
            SpotifyEndpoints.playlistItems(playlistId),
            SpotifyEndpoints.removeItemsBody(listOf(uri))
        ).getOrElse { return Result.failure(it) }
        dao.deleteTrackByUri(playlistId, uri)
        dao.updatePlaylistContents(
            playlistId,
            dao.getTrackCountOnce(playlistId),
            SpotifyResponseParser.parseSnapshotId(reply)
        )
        return Result.success(Unit)
    }

    /** Creates an empty private playlist and lists it first, where Spotify puts new ones. */
    suspend fun createPlaylist(name: String): Result<SpotifyPlaylistEntity> {
        if (!canEdit) return Result.failure(SpotifyEditNotAllowedException())
        if (name.isBlank()) return Result.failure(IllegalArgumentException("A playlist needs a name"))

        val reply = session.authorizedRequest(
            "POST",
            SpotifyEndpoints.MY_PLAYLISTS,
            SpotifyEndpoints.createPlaylistBody(name)
        ).getOrElse { return Result.failure(it) }
        val created = SpotifyResponseParser.parsePlaylist(reply)
            ?: return Result.failure(SpotifyApiException(0, "Spotify returned no playlist"))

        val entity = SpotifyPlaylistEntity(
            id = created.id,
            name = created.name,
            description = created.description,
            ownerId = created.ownerId ?: session.userId,
            ownerName = created.ownerName ?: session.displayName,
            imageUrl = created.imageUrl,
            trackCount = 0,
            snapshotId = created.snapshotId,
            // Nothing to fetch for an empty playlist: its contents are already current.
            syncedSnapshotId = created.snapshotId,
            isReadable = true,
            sortIndex = (dao.getMinPlaylistSortIndex() ?: 0) - 1,
            lastSyncTime = System.currentTimeMillis()
        )
        dao.insertPlaylists(listOf(entity))
        return Result.success(entity)
    }

    suspend fun renamePlaylist(playlistId: String, name: String): Result<Unit> {
        if (!canEdit) return Result.failure(SpotifyEditNotAllowedException())
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("A playlist needs a name"))

        session.authorizedRequest(
            "PUT",
            SpotifyEndpoints.playlist(playlistId),
            SpotifyEndpoints.renamePlaylistBody(trimmed)
        ).getOrElse { return Result.failure(it) }
        dao.renamePlaylist(playlistId, trimmed)
        return Result.success(Unit)
    }

    /**
     * Takes a playlist out of the user's library. Spotify has no delete: an owned playlist is
     * "deleted" by unfollowing it, exactly as a followed one is removed.
     */
    suspend fun deletePlaylist(playlistId: String): Result<Unit> {
        if (!canEdit) return Result.failure(SpotifyEditNotAllowedException())
        session.authorizedRequest("DELETE", SpotifyEndpoints.library(listOf("spotify:playlist:$playlistId")))
            .getOrElse { return Result.failure(it) }
        dao.deletePlaylistWithTracks(playlistId)
        return Result.success(Unit)
    }
}
