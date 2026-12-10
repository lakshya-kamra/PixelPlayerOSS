package com.lostf1sh.pixelplayeross.presentation.navigation

import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import com.lostf1sh.pixelplayeross.data.spotify.toSong
import org.junit.jupiter.api.Test

class AlbumRouteTest {

    private fun spotifyTrack(id: String, albumId: String?) = SpotifyTrack(
        id = id,
        uri = "spotify:track:$id",
        title = "Song",
        artist = "Artist",
        album = "Album",
        albumId = albumId,
        imageUrl = null,
        durationMs = 1000,
        trackNumber = 1,
        discNumber = 1,
        year = 2020,
        addedAt = 0L,
        isLocal = false,
        isPlayable = true
    )

    @Test
    fun `a Spotify album id survives the trip through a route`() {
        val argument = Screen.AlbumDetail.createSpotifyRoute("6akEvsycLGftJxYudPjmqK")
            .substringAfter("album_detail/")

        assertThat(Screen.AlbumDetail.spotifyAlbumId(argument)).isEqualTo("6akEvsycLGftJxYudPjmqK")
    }

    @Test
    fun `a library album id is not taken for a Spotify one`() {
        val argument = Screen.AlbumDetail.createRoute(42L).substringAfter("album_detail/")

        assertThat(Screen.AlbumDetail.spotifyAlbumId(argument)).isNull()
        assertThat(Screen.AlbumDetail.spotifyAlbumId(null)).isNull()
        assertThat(Screen.AlbumDetail.spotifyAlbumId("spotify-")).isNull()
    }

    @Test
    fun `a Spotify song leads to its Spotify album`() {
        val song = spotifyTrack("routeTestKnown", albumId = "al7").toSong()

        assertThat(Screen.AlbumDetail.routeFor(song)).isEqualTo(Screen.AlbumDetail.createSpotifyRoute("al7"))
    }

    @Test
    fun `a library song leads to its library album`() {
        val song = spotifyTrack("x", albumId = null).toSong().copy(id = "12", albumId = 7L)

        assertThat(Screen.AlbumDetail.routeFor(song)).isEqualTo(Screen.AlbumDetail.createRoute(7L))
    }

    @Test
    fun `a Spotify song whose album is unknown falls back to the song's own album id`() {
        val song = spotifyTrack("routeTestUnknown", albumId = null).toSong()

        assertThat(Screen.AlbumDetail.routeFor(song)).isEqualTo(Screen.AlbumDetail.createRoute(song.albumId))
    }
}
