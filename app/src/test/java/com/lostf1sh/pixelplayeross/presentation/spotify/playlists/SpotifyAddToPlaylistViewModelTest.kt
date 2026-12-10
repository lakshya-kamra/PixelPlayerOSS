package com.lostf1sh.pixelplayeross.presentation.spotify.playlists

import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.MainCoroutineExtension
import com.lostf1sh.pixelplayeross.data.database.SpotifyPlaylistEntity
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyLibraryEditor
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyRepository
import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(MainCoroutineExtension::class)
class SpotifyAddToPlaylistViewModelTest {

    private val repository = mockk<SpotifyRepository>(relaxed = true)
    private val editor = mockk<SpotifyLibraryEditor>(relaxed = true)

    private fun playlist(id: String, ownerId: String?, name: String = "Playlist $id") =
        SpotifyPlaylistEntity(
            id = id,
            name = name,
            description = null,
            ownerId = ownerId,
            ownerName = null,
            imageUrl = null,
            trackCount = 3,
            snapshotId = null,
            syncedSnapshotId = null,
            isReadable = true,
            sortIndex = 0,
            lastSyncTime = 0L
        )

    private fun spotifySong(id: String = "spotify:track:t1"): Song = Song(
        id = id,
        title = "Song $id",
        artist = "Artist",
        artistId = -1L,
        album = "Album",
        albumId = -1L,
        path = "",
        contentUriString = id,
        albumArtUriString = null,
        duration = 180_000L,
        trackNumber = 1,
        discNumber = 1,
        year = 2020,
        dateAdded = 0L,
        mimeType = null,
        bitrate = null,
        sampleRate = null
    )

    @Test
    fun `only owned playlists are offered`() = runTest {
        every { repository.userId } returns "me"
        every { repository.getPlaylists() } returns flowOf(
            listOf(
                playlist("mine-1", ownerId = "me", name = "Mine 1"),
                playlist("theirs", ownerId = "someone-else", name = "Theirs"),
                playlist("mine-2", ownerId = "me", name = "Mine 2")
            )
        )

        val viewModel = SpotifyAddToPlaylistViewModel(repository, editor)
        backgroundScope.launch { viewModel.playlists.collect {} }
        advanceUntilIdle()

        assertThat(viewModel.playlists.value.map { it.id }).containsExactly("mine-1", "mine-2").inOrder()
    }

    @Test
    fun `adding reports the playlist name`() = runTest {
        every { repository.userId } returns "me"
        every { repository.getPlaylists() } returns flowOf(emptyList())
        coEvery { editor.addToPlaylist("p1", any()) } returns Result.success(2)
        val viewModel = SpotifyAddToPlaylistViewModel(repository, editor)

        viewModel.addToPlaylist(playlist("p1", ownerId = "me", name = "Road Trip"), listOf(spotifySong()))
        advanceUntilIdle()

        val message = viewModel.message.value
        assertThat(message).isInstanceOf(SpotifyAddToPlaylistMessage.Added::class.java)
        val added = message as SpotifyAddToPlaylistMessage.Added
        assertThat(added.playlistName).isEqualTo("Road Trip")
        assertThat(added.addedCount).isEqualTo(2)
    }

    @Test
    fun `a failure is reported and nothing is dismissed`() = runTest {
        every { repository.userId } returns "me"
        every { repository.getPlaylists() } returns flowOf(emptyList())
        coEvery { editor.addToPlaylist("p1", any()) } returns Result.failure(RuntimeException("boom"))
        val viewModel = SpotifyAddToPlaylistViewModel(repository, editor)

        viewModel.addToPlaylist(playlist("p1", ownerId = "me", name = "Road Trip"), listOf(spotifySong()))
        advanceUntilIdle()

        val message = viewModel.message.value
        assertThat(message).isInstanceOf(SpotifyAddToPlaylistMessage.Failed::class.java)
        assertThat((message as SpotifyAddToPlaylistMessage.Failed).message).contains("boom")
        // A failed add leaves the sheet open: only Added signals dismissal.
        assertThat(message).isNotInstanceOf(SpotifyAddToPlaylistMessage.Added::class.java)
    }

    @Test
    fun `creating then adding does both in order`() = runTest {
        every { repository.userId } returns "me"
        every { repository.getPlaylists() } returns flowOf(emptyList())
        val created = playlist("new1", ownerId = "me", name = "Gym")
        coEvery { editor.createPlaylist("Gym") } returns Result.success(created)
        coEvery { editor.addToPlaylist("new1", any()) } returns Result.success(1)
        val viewModel = SpotifyAddToPlaylistViewModel(repository, editor)

        viewModel.createPlaylistAndAdd("Gym", listOf(spotifySong()))
        advanceUntilIdle()

        coVerifyOrder {
            editor.createPlaylist("Gym")
            editor.addToPlaylist("new1", any())
        }
        val message = viewModel.message.value
        assertThat(message).isInstanceOf(SpotifyAddToPlaylistMessage.Added::class.java)
        assertThat((message as SpotifyAddToPlaylistMessage.Added).playlistName).isEqualTo("Gym")
    }
}
