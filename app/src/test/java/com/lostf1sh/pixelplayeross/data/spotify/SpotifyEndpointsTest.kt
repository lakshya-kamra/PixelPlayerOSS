package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test

class SpotifyEndpointsTest {

    @Test
    fun `search asks for the wanted types at the largest page Spotify allows`() {
        val url = SpotifyEndpoints.search(
            query = "daft punk & friends",
            types = listOf(SpotifySearchType.TRACK, SpotifySearchType.ALBUM),
            offset = 20
        ).toHttpUrl()

        assertThat(url.host).isEqualTo("api.spotify.com")
        assertThat(url.encodedPath).isEqualTo("/v1/search")
        assertThat(url.queryParameter("q")).isEqualTo("daft punk & friends")
        assertThat(url.queryParameter("type")).isEqualTo("track,album")
        // Ten is the ceiling since the February 2026 Web API changes.
        assertThat(url.queryParameter("limit")).isEqualTo("10")
        assertThat(url.queryParameter("offset")).isEqualTo("20")
    }

    @Test
    fun `library changes name the items by URI`() {
        val url = SpotifyEndpoints.library(listOf("spotify:track:a", "spotify:track:b")).toHttpUrl()

        assertThat(url.encodedPath).isEqualTo("/v1/me/library")
        assertThat(url.queryParameter("uris")).isEqualTo("spotify:track:a,spotify:track:b")
    }

    @Test
    fun `library check names the items by URI`() {
        val url = SpotifyEndpoints.libraryContains(listOf("spotify:track:a")).toHttpUrl()

        assertThat(url.encodedPath).isEqualTo("/v1/me/library/contains")
        assertThat(url.queryParameter("uris")).isEqualTo("spotify:track:a")
    }

    @Test
    fun `catalogue addresses use the item's id`() {
        assertThat(SpotifyEndpoints.album("al1")).isEqualTo("https://api.spotify.com/v1/albums/al1")
        assertThat(SpotifyEndpoints.albumTracks("al1").toHttpUrl().encodedPath)
            .isEqualTo("/v1/albums/al1/tracks")
        assertThat(SpotifyEndpoints.artist("ar1")).isEqualTo("https://api.spotify.com/v1/artists/ar1")
        assertThat(SpotifyEndpoints.artistAlbums("ar1").toHttpUrl().encodedPath)
            .isEqualTo("/v1/artists/ar1/albums")
        assertThat(SpotifyEndpoints.playlist("p1")).isEqualTo("https://api.spotify.com/v1/playlists/p1")
        assertThat(SpotifyEndpoints.playlistItems("p1")).isEqualTo("https://api.spotify.com/v1/playlists/p1/items")
        assertThat(SpotifyEndpoints.MY_PLAYLISTS).isEqualTo("https://api.spotify.com/v1/me/playlists")
    }

    @Test
    fun `an id cannot smuggle in another path`() {
        // Ids arrive from search results and deep links; a slash must not reach another endpoint.
        assertThat(SpotifyEndpoints.playlist("../me/player").toHttpUrl().encodedPath)
            .isEqualTo("/v1/playlists/..%2Fme%2Fplayer")
    }

    @Test
    fun `adding to a playlist sends the tracks in order in the body`() {
        val body = SpotifyEndpoints.addItemsBody(listOf("spotify:track:a", "spotify:track:b"))

        val uris = body.getJSONArray("uris")
        assertThat(uris.length()).isEqualTo(2)
        assertThat(uris.getString(0)).isEqualTo("spotify:track:a")
        assertThat(uris.getString(1)).isEqualTo("spotify:track:b")
    }

    @Test
    fun `removing from a playlist names each track as an item`() {
        // The field is `items` since February 2026; it was `tracks` before.
        val body = SpotifyEndpoints.removeItemsBody(listOf("spotify:track:a"))

        val items = body.getJSONArray("items")
        assertThat(items.length()).isEqualTo(1)
        assertThat(items.getJSONObject(0).getString("uri")).isEqualTo("spotify:track:a")
        assertThat(body.has("tracks")).isFalse()
    }

    @Test
    fun `a new playlist is created private under the trimmed name`() {
        val body = SpotifyEndpoints.createPlaylistBody("  Gym  ")

        assertThat(body.getString("name")).isEqualTo("Gym")
        assertThat(body.getBoolean("public")).isFalse()
    }

    @Test
    fun `renaming a playlist sends only the trimmed name`() {
        val body = SpotifyEndpoints.renamePlaylistBody(" Road Trip ")

        assertThat(body.getString("name")).isEqualTo("Road Trip")
        assertThat(body.length()).isEqualTo(1)
    }

    @Test
    fun `a track URI is recognised and anything else is not`() {
        assertThat(isSpotifyTrackUri("spotify:track:4iV5W9uYEdYUVa79Axb7Rh")).isTrue()
        assertThat(isSpotifyTrackUri("spotify:local:Artist:Album:Song:200")).isFalse()
        assertThat(isSpotifyTrackUri("spotify:episode:512ojhOuo1ktJprKbVcKyQ")).isFalse()
        assertThat(isSpotifyTrackUri("content://media/external/audio/media/12")).isFalse()
        assertThat(isSpotifyTrackUri("12345")).isFalse()
        assertThat(isSpotifyTrackUri(null)).isFalse()
    }
}
