package com.lostf1sh.pixelplayeross.presentation.viewmodel

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.MainCoroutineExtension
import com.lostf1sh.pixelplayeross.data.offline.CloudOfflineRepository
import com.lostf1sh.pixelplayeross.data.repository.MusicRepository
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyApiException
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyCatalog
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import com.lostf1sh.pixelplayeross.presentation.navigation.Screen
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** The album screen's view model showing an album from Spotify's catalogue. */
@OptIn(ExperimentalCoroutinesApi::class)
class AlbumDetailViewModelSpotifyTest {

    @JvmField
    @RegisterExtension
    val mainCoroutineExtension = MainCoroutineExtension(UnconfinedTestDispatcher())

    private val context = mockk<Context>(relaxed = true) {
        every { getString(any()) } returns "Could not load this album"
    }

    private val musicRepository = mockk<MusicRepository>(relaxed = true) {
        every { getAlbumById(any()) } returns flowOf(null)
        every { getSongsForAlbum(any()) } returns flowOf(emptyList())
    }

    private val cloudOfflineRepository = mockk<CloudOfflineRepository>(relaxed = true) {
        every { observeCompleted() } returns flowOf(emptyList())
    }

    private val catalog = mockk<SpotifyCatalog>()

    private val album = SpotifyAlbum(
        id = "al1",
        uri = "spotify:album:al1",
        name = "The Album",
        artist = "The Artist",
        imageUrl = "https://i.scdn.co/image/cover",
        year = 2019,
        totalTracks = 3,
        albumType = "album"
    )

    private fun track(id: String, playable: Boolean = true) = SpotifyTrack(
        id = id,
        uri = "spotify:track:$id",
        title = "Song $id",
        artist = "The Artist",
        album = "The Album",
        albumId = "al1",
        imageUrl = "https://i.scdn.co/image/cover",
        durationMs = 200_000,
        trackNumber = 1,
        discNumber = 1,
        year = 2019,
        addedAt = 0L,
        isLocal = false,
        isPlayable = playable
    )

    private fun viewModelFor(routeAlbumId: String) = AlbumDetailViewModel(
        context = context,
        musicRepository = musicRepository,
        cloudOfflineRepository = cloudOfflineRepository,
        spotifyCatalog = catalog,
        savedStateHandle = SavedStateHandle(mapOf("albumId" to routeAlbumId))
    )

    private fun spotifyRouteArgument(id: String) =
        Screen.AlbumDetail.createSpotifyRoute(id).substringAfter("album_detail/")

    @Test
    fun `a Spotify album is shown as one of the app's albums with its playable songs`() {
        coEvery { catalog.album("al1") } returns Result.success(album)
        coEvery { catalog.albumTracks(album) } returns
            Result.success(listOf(track("t1"), track("t2", playable = false), track("t3")))

        val state = viewModelFor(spotifyRouteArgument("al1")).uiState.value

        assertThat(state.isLoading).isFalse()
        assertThat(state.error).isNull()
        assertThat(state.album?.title).isEqualTo("The Album")
        assertThat(state.album?.artist).isEqualTo("The Artist")
        assertThat(state.album?.albumArtUriString).isEqualTo("https://i.scdn.co/image/cover")
        assertThat(state.songs.map { it.id }).containsExactly("spotify:track:t1", "spotify:track:t3").inOrder()
        verify(exactly = 0) { musicRepository.getAlbumById(any()) }
    }

    @Test
    fun `an album Spotify will not give shows an error, and retrying loads it`() {
        coEvery { catalog.album("al1") } returns Result.failure(SpotifyApiException(500, "boom"))

        val viewModel = viewModelFor(spotifyRouteArgument("al1"))

        assertThat(viewModel.uiState.value.album).isNull()
        assertThat(viewModel.uiState.value.error).isEqualTo("Could not load this album")
        assertThat(viewModel.uiState.value.isLoading).isFalse()

        coEvery { catalog.album("al1") } returns Result.success(album)
        coEvery { catalog.albumTracks(album) } returns Result.success(listOf(track("t1")))
        viewModel.retry()

        assertThat(viewModel.uiState.value.error).isNull()
        assertThat(viewModel.uiState.value.songs.map { it.id }).containsExactly("spotify:track:t1")
    }

    @Test
    fun `tracks that fail to load are an error, not an empty album`() {
        coEvery { catalog.album("al1") } returns Result.success(album)
        coEvery { catalog.albumTracks(album) } returns Result.failure(SpotifyApiException(500, "boom"))

        val state = viewModelFor(spotifyRouteArgument("al1")).uiState.value

        assertThat(state.album).isNull()
        assertThat(state.error).isNotNull()
    }

    @Test
    fun `a song whose album is not known yet is asked of Spotify, then its album is shown`() {
        coEvery { catalog.track("t9") } returns Result.success(track("t9"))
        coEvery { catalog.album("al1") } returns Result.success(album)
        coEvery { catalog.albumTracks(album) } returns Result.success(listOf(track("t9")))
        val argument = Screen.AlbumDetail.createSpotifyTrackRoute("t9").substringAfter("album_detail/")

        val state = viewModelFor(argument).uiState.value

        assertThat(state.error).isNull()
        assertThat(state.isLoading).isFalse()
        assertThat(state.album?.title).isEqualTo("The Album")
        assertThat(state.songs.map { it.id }).containsExactly("spotify:track:t9")
    }

    @Test
    fun `a song Spotify no longer has shows an error instead of an album`() {
        coEvery { catalog.track("t9") } returns Result.failure(SpotifyApiException(404, "gone"))
        val argument = Screen.AlbumDetail.createSpotifyTrackRoute("t9").substringAfter("album_detail/")

        val state = viewModelFor(argument).uiState.value

        assertThat(state.album).isNull()
        assertThat(state.error).isEqualTo("Could not load this album")
        coVerify(exactly = 0) { catalog.album(any()) }
    }

    @Test
    fun `a library album never asks Spotify`() {
        viewModelFor("42")

        verify { musicRepository.getAlbumById(42L) }
        coVerify(exactly = 0) { catalog.album(any()) }
    }
}
