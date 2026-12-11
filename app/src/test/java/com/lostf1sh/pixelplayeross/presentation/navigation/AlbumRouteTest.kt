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
    fun `a Spotify song whose album is not known leads to a route that names the song`() {
        val song = spotifyTrack("routeTestUnknown", albumId = null).toSong()

        val route = Screen.AlbumDetail.routeFor(song)
        val argument = route.substringAfter("album_detail/")

        assertThat(route).isEqualTo(Screen.AlbumDetail.createSpotifyTrackRoute("routeTestUnknown"))
        assertThat(Screen.AlbumDetail.spotifyTrackId(argument)).isEqualTo("routeTestUnknown")
        assertThat(Screen.AlbumDetail.spotifyAlbumId(argument)).isNull()
    }

    @Test
    fun `an album route is not taken for a track route`() {
        val spotifyAlbum = Screen.AlbumDetail.createSpotifyRoute("al7").substringAfter("album_detail/")
        val libraryAlbum = Screen.AlbumDetail.createRoute(42L).substringAfter("album_detail/")

        assertThat(Screen.AlbumDetail.spotifyTrackId(spotifyAlbum)).isNull()
        assertThat(Screen.AlbumDetail.spotifyTrackId(libraryAlbum)).isNull()
    }

    @Test
    fun `a Spotify song leads to Spotify's page for its artist, found from the song`() {
        val song = spotifyTrack("artistRouteTest", albumId = "al7").toSong()

        val route = Screen.ArtistDetail.routeFor(song)

        assertThat(route).startsWith("spotify_artist/")
        assertThat(Screen.SpotifyArtist.trackId(route.substringAfter("spotify_artist/")))
            .isEqualTo("artistRouteTest")
    }

    @Test
    fun `a library song leads to the library's page for its artist`() {
        val song = spotifyTrack("x", albumId = null).toSong().copy(id = "12", artistId = 5L)

        assertThat(Screen.ArtistDetail.routeFor(song)).isEqualTo(Screen.ArtistDetail.createRoute(5L))
    }

    @Test
    fun `a plain Spotify artist id is not taken for a track`() {
        val argument = Screen.SpotifyArtist.createRoute("0TnOYISbd1XYRBk9myaseg").substringAfter("spotify_artist/")

        assertThat(Screen.SpotifyArtist.trackId(argument)).isNull()
    }
}
