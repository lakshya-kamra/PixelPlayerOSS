package com.lostf1sh.pixelplayeross.data.spotify

import androidx.media3.common.MediaItem
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.utils.MediaItemBuilder
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import javax.inject.Inject
import javax.inject.Singleton

/** One entry of a Spotify queue: what to tell Spotify, and what to show for it. */
data class SpotifyQueueItem(
    val uri: String,
    val durationMs: Long,
    val mediaItem: MediaItem
)

data class SpotifyPlayRequest(
    val items: List<SpotifyQueueItem>,
    val startIndex: Int
)

/**
 * Hands "play these Spotify tracks" from the UI to the playback service, which owns the media
 * session, and carries failures back the other way.
 */
@Singleton
class SpotifyPlaybackController @Inject constructor(
    private val repository: SpotifyRepository
) {
    // Conflated: only the latest tap matters, and it waits here if the service is still starting.
    private val _requests = Channel<SpotifyPlayRequest>(Channel.CONFLATED)
    val requests: Flow<SpotifyPlayRequest> = _requests.receiveAsFlow()

    private val _events = MutableSharedFlow<SpotifyPlaybackEvent>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<SpotifyPlaybackEvent> = _events.asSharedFlow()

    /** Plays [tracks] starting with the one at [position] in its collection. */
    fun play(tracks: List<SpotifyTrackEntity>, position: Int) {
        if (!repository.hasPlaybackScopes) {
            report(SpotifyPlaybackEvent.NeedsReconnect)
            return
        }
        val window = windowSpotifyTracks(tracks, position)
        if (window == null) {
            report(SpotifyPlaybackEvent.NothingPlayable)
            return
        }
        val request = SpotifyPlayRequest(
            items = window.tracks.map { it.toQueueItem() },
            startIndex = window.startIndex
        )
        _requests.trySend(request)
    }

    fun report(event: SpotifyPlaybackEvent) {
        _events.tryEmit(event)
    }
}

/**
 * Drops what Spotify cannot be told to play (local files have no catalogue entry) and cuts the
 * rest down to the window around the tapped track. Null if nothing playable is left.
 */
internal fun windowSpotifyTracks(tracks: List<SpotifyTrackEntity>, position: Int): SpotifyTrackWindow? {
    val playable = tracks.filter { !it.isLocal && it.uri.startsWith("spotify:track:") }
    if (playable.isEmpty()) return null
    // The tapped track may itself be unplayable; start from the next one that is.
    val tappedIndex = playable.indexOfFirst { it.position >= position }.takeIf { it >= 0 } ?: 0
    val window = spotifyQueueWindow(playable.size, tappedIndex)
    return SpotifyTrackWindow(
        tracks = playable.slice(window),
        startIndex = tappedIndex - window.first
    )
}

internal data class SpotifyTrackWindow(val tracks: List<SpotifyTrackEntity>, val startIndex: Int)

/** Shown through the same media item path as any other song the library does not hold. */
private fun SpotifyTrackEntity.toQueueItem(): SpotifyQueueItem {
    val song = Song(
        id = uri,
        title = title,
        artist = artist,
        artistId = -1L,
        album = album,
        albumId = -1L,
        path = "",
        contentUriString = uri,
        albumArtUriString = imageUrl,
        duration = duration,
        trackNumber = trackNumber,
        year = year,
        dateAdded = addedAt,
        mimeType = null,
        bitrate = null,
        sampleRate = null
    )
    return SpotifyQueueItem(uri = uri, durationMs = duration, mediaItem = MediaItemBuilder.build(song))
}
