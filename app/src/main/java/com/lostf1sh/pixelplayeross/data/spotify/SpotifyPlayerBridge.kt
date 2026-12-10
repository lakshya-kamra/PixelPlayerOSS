package com.lostf1sh.pixelplayeross.data.spotify

import com.lostf1sh.pixelplayeross.data.model.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the app's player needs from Spotify, in the app's own terms: songs in, songs out. Lets
 * the player treat a Spotify track as one more kind of song (play it, like it) without knowing
 * how either is done.
 */
@Singleton
class SpotifyPlayerBridge @Inject constructor(
    private val playback: SpotifyPlaybackController,
    private val editor: SpotifyLibraryEditor
) {
    /** The ids of the Spotify songs the account has liked. A Spotify song's id is its URI. */
    val likedSongIds: Flow<Set<String>> get() = editor.likedTrackUris

    /** Reasons Spotify playback could not start or carry on. */
    val playbackEvents: SharedFlow<SpotifyPlaybackEvent> get() = playback.events

    /** False when the sign-in predates library editing and has to be made again. */
    val canEditLibrary: Boolean get() = editor.canEdit

    /**
     * Plays the Spotify tracks among [songs], starting with the one at [startIndex]. Returns
     * false if nothing was started; the reason has then been reported through
     * [SpotifyPlaybackController.events].
     */
    fun play(songs: List<Song>, startIndex: Int): Boolean = playback.play(songs, startIndex)

    /**
     * Plays an album, artist or playlist by its Spotify URI, in Spotify's own order. Returns
     * false, having reported why, if nothing was started.
     */
    fun playContext(contextUri: String): Boolean = playback.playContext(contextUri)

    suspend fun setLiked(song: Song, liked: Boolean): Result<Unit> =
        editor.setLiked(song.toSpotifyTrack(), liked)
}
