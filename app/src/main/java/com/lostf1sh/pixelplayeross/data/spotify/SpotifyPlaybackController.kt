package com.lostf1sh.pixelplayeross.data.spotify

import androidx.media3.common.MediaItem
import com.lostf1sh.pixelplayeross.data.model.Song
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

private val nextQueueKey = AtomicLong(1L)

/**
 * One entry of a Spotify queue: what to tell Spotify, and what to show for it.
 *
 * @property key identifies this entry for as long as it is queued, so the same track queued
 *   twice stays two entries and reordering the queue does not look like a change of track
 */
data class SpotifyQueueItem(
    val uri: String,
    val durationMs: Long,
    val mediaItem: MediaItem,
    val key: Long = nextQueueKey.getAndIncrement()
)

sealed interface SpotifyPlayRequest {
    /** Play these tracks, in this order, starting with the one at [startIndex]. */
    data class Queue(val items: List<SpotifyQueueItem>, val startIndex: Int) : SpotifyPlayRequest

    /**
     * Play an album, playlist or artist by its address and let Spotify line the tracks up. The
     * only way to play a playlist whose tracks Spotify will not list, which since February
     * 2026 is every playlist the user does not own.
     */
    data class Context(val contextUri: String) : SpotifyPlayRequest
}

/**
 * Hands "play this on Spotify" from the UI to the playback service, which owns the media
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

    /**
     * Plays [songs] starting with the one at [startIndex]. Songs Spotify cannot be told to play
     * (local files in a playlist) are left out. Returns false, having reported why, if nothing
     * was started.
     */
    fun play(songs: List<Song>, startIndex: Int): Boolean {
        if (!repository.hasPlaybackScopes) {
            report(SpotifyPlaybackEvent.NeedsReconnect)
            return false
        }
        val selection = selectSpotifyPlayable(songs, startIndex) { it.isSpotifyTrack() }
        if (selection == null) {
            report(SpotifyPlaybackEvent.NothingPlayable)
            return false
        }
        _requests.trySend(
            SpotifyPlayRequest.Queue(
                items = selection.items.mapNotNull { it.toSpotifyQueueItem() },
                startIndex = selection.startIndex
            )
        )
        return true
    }

    /** Plays the album, playlist or artist at [contextUri] in Spotify's own order. */
    fun playContext(contextUri: String): Boolean {
        if (!repository.hasPlaybackScopes) {
            report(SpotifyPlaybackEvent.NeedsReconnect)
            return false
        }
        _requests.trySend(SpotifyPlayRequest.Context(contextUri))
        return true
    }

    fun report(event: SpotifyPlaybackEvent) {
        _events.tryEmit(event)
    }
}

internal data class SpotifyPlayableSelection<T>(val items: List<T>, val startIndex: Int)

/**
 * The entries of [items] Spotify can play, and where the tapped one sits among them. A tapped
 * entry that cannot be played starts the next one that can. Null if nothing can be played.
 */
internal fun <T> selectSpotifyPlayable(
    items: List<T>,
    tappedIndex: Int,
    isPlayable: (T) -> Boolean
): SpotifyPlayableSelection<T>? {
    val playable = ArrayList<T>(items.size)
    var startIndex = -1
    items.forEachIndexed { index, item ->
        if (!isPlayable(item)) return@forEachIndexed
        if (startIndex < 0 && index >= tappedIndex) startIndex = playable.size
        playable.add(item)
    }
    if (playable.isEmpty()) return null
    return SpotifyPlayableSelection(playable, startIndex.coerceAtLeast(0))
}
