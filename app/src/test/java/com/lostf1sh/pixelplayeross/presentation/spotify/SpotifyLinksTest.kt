package com.lostf1sh.pixelplayeross.presentation.spotify

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SpotifyLinksTest {

    @Test
    fun `tracks and playlists map to their web pages`() {
        assertThat(SpotifyLinks.webUrl("spotify:track:4uLU6hMCjMI75M1A2tKUQC"))
            .isEqualTo("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")
        assertThat(SpotifyLinks.webUrl(SpotifyLinks.playlistUri("37i9dQZF1DXcBWIGoYBM5M")))
            .isEqualTo("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M")
    }

    @Test
    fun `liked songs map to the collection page`() {
        assertThat(SpotifyLinks.webUrl(SpotifyLinks.LIKED_SONGS_URI))
            .isEqualTo("https://open.spotify.com/collection/tracks")
    }

    @Test
    fun `local files and malformed uris have no web page`() {
        assertThat(SpotifyLinks.webUrl("spotify:local:Artist:Album:Title:200")).isNull()
        assertThat(SpotifyLinks.webUrl("spotify:track:")).isNull()
        assertThat(SpotifyLinks.webUrl("spotify:track:abc/../../evil")).isNull()
        assertThat(SpotifyLinks.webUrl("https://open.spotify.com/track/abc")).isNull()
        assertThat(SpotifyLinks.webUrl("spotify:episode:abc")).isNull()
    }
}
