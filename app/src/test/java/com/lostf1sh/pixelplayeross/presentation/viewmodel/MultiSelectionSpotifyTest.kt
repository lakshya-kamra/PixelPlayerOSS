package com.lostf1sh.pixelplayeross.presentation.viewmodel

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.model.Song
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** Spotify tracks are not files, so they stay out of the bulk selection. */
class MultiSelectionSpotifyTest {

    private fun librarySong(id: String) = Song.emptySong().copy(id = id)
    private fun spotifySong(id: String) = Song.emptySong().copy(id = "spotify:track:$id")

    @Test
    fun `a Spotify song is not selected and the refusal is signalled`() = runTest {
        val holder = MultiSelectionStateHolder()

        holder.unselectable.test {
            holder.toggleSelection(spotifySong("a"))

            awaitItem()
            assertThat(holder.selectedSongs.value).isEmpty()
            assertThat(holder.isSelectionMode.value).isFalse()
            assertThat(holder.isSelected("spotify:track:a")).isFalse()
        }
    }

    @Test
    fun `selecting everything in a mixed list takes only the library songs`() = runTest {
        val holder = MultiSelectionStateHolder()

        holder.selectAll(listOf(librarySong("1"), spotifySong("a"), librarySong("2")))

        assertThat(holder.selectedSongs.value.map { it.id }).containsExactly("1", "2").inOrder()
        assertThat(holder.selectedSongIds.value).containsExactly("1", "2")
        assertThat(holder.selectedCount.value).isEqualTo(2)
    }

    @Test
    fun `dragging across a Spotify song skips it`() = runTest {
        val holder = MultiSelectionStateHolder()
        holder.toggleSelection(librarySong("1"))

        holder.applyDragSelection(select = listOf(spotifySong("a"), librarySong("2")), deselect = emptyList())

        assertThat(holder.selectedSongs.value.map { it.id }).containsExactly("1", "2").inOrder()
    }

    @Test
    fun `library songs select as before, with no refusal`() = runTest {
        val holder = MultiSelectionStateHolder()

        holder.unselectable.test {
            holder.toggleSelection(librarySong("1"))

            expectNoEvents()
            assertThat(holder.selectedSongs.value.map { it.id }).containsExactly("1")
        }
    }
}
