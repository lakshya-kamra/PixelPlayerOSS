package com.lostf1sh.pixelplayeross.presentation.spotify.catalog

import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.MainCoroutineExtension
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyApiException
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyCatalog
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyArtist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import com.lostf1sh.pixelplayeross.presentation.navigation.Screen
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyArtistViewModelTest {

    @JvmField
    @RegisterExtension
    val mainCoroutineExtension = MainCoroutineExtension(UnconfinedTestDispatcher())

    private val catalog = mockk<SpotifyCatalog>()

    private val artist = SpotifyArtist(
        id = "ar1",
        uri = "spotify:artist:ar1",
        name = "The Artist",
        imageUrl = null,
        genres = listOf("house")
    )

    private fun album(id: String) = SpotifyAlbum(
        id = id,
        uri = "spotify:album:$id",
        name = "Album $id",
        artist = "The Artist",
        imageUrl = null,
        year = 2020,
        totalTracks = 10,
        albumType = "album"
    )

    @Test
    fun `an artist is shown with their releases in Spotify's order`() {
        coEvery { catalog.artist("ar1") } returns Result.success(artist)
        coEvery { catalog.artistAlbums("ar1") } returns Result.success(listOf(album("b"), album("a")))

        val viewModel = SpotifyArtistViewModel(catalog).apply { load("ar1") }

        val state = viewModel.uiState.value as SpotifyArtistUiState.Loaded
        assertThat(state.artist.name).isEqualTo("The Artist")
        assertThat(state.albums.map { it.id }).containsExactly("b", "a").inOrder()
    }

    @Test
    fun `releases that fail to load are a failure, not an artist with none`() {
        coEvery { catalog.artist("ar1") } returns Result.success(artist)
        coEvery { catalog.artistAlbums("ar1") } returns Result.failure(SpotifyApiException(500, "boom"))

        val viewModel = SpotifyArtistViewModel(catalog).apply { load("ar1") }

        assertThat(viewModel.uiState.value).isEqualTo(SpotifyArtistUiState.Failed)
    }

    @Test
    fun `retrying after a failure loads the artist`() {
        coEvery { catalog.artist("ar1") } returns Result.failure(SpotifyApiException(500, "boom"))
        val viewModel = SpotifyArtistViewModel(catalog).apply { load("ar1") }
        assertThat(viewModel.uiState.value).isEqualTo(SpotifyArtistUiState.Failed)

        coEvery { catalog.artist("ar1") } returns Result.success(artist)
        coEvery { catalog.artistAlbums("ar1") } returns Result.success(emptyList())
        viewModel.retry()

        assertThat(viewModel.uiState.value).isInstanceOf(SpotifyArtistUiState.Loaded::class.java)
    }

    @Test
    fun `an artist reached from a song is found through that song`() {
        coEvery { catalog.track("t1") } returns Result.success(
            SpotifyTrack(
                id = "t1",
                uri = "spotify:track:t1",
                title = "Song",
                artist = "The Artist",
                album = "Album",
                albumId = "al1",
                imageUrl = null,
                durationMs = 1000,
                trackNumber = 1,
                discNumber = 1,
                year = 2020,
                addedAt = 0L,
                isLocal = false,
                isPlayable = true,
                artistId = "ar1"
            )
        )
        coEvery { catalog.artist("ar1") } returns Result.success(artist)
        coEvery { catalog.artistAlbums("ar1") } returns Result.success(listOf(album("a")))
        val argument = Screen.SpotifyArtist.createRouteForTrack("spotify:track:t1").substringAfter("spotify_artist/")

        val viewModel = SpotifyArtistViewModel(catalog).apply { load(argument) }

        val state = viewModel.uiState.value as SpotifyArtistUiState.Loaded
        assertThat(state.artist.name).isEqualTo("The Artist")
        assertThat(state.albums.map { it.id }).containsExactly("a")
    }

    @Test
    fun `showing the same artist again does not ask Spotify twice`() {
        coEvery { catalog.artist("ar1") } returns Result.success(artist)
        coEvery { catalog.artistAlbums("ar1") } returns Result.success(emptyList())

        SpotifyArtistViewModel(catalog).apply {
            load("ar1")
            load("ar1")
        }

        coVerify(exactly = 1) { catalog.artist("ar1") }
    }
}
