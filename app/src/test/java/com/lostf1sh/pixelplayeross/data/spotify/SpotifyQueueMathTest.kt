package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Index bookkeeping for a queue that is edited while one of its entries is playing. */
class SpotifyQueueMathTest {

    @Test
    fun `inserting before or at the playing entry pushes it back`() {
        assertThat(queueIndexAfterInsert(currentIndex = 3, insertIndex = 0, count = 2)).isEqualTo(5)
        assertThat(queueIndexAfterInsert(currentIndex = 3, insertIndex = 3, count = 1)).isEqualTo(4)
    }

    @Test
    fun `inserting after the playing entry leaves it where it is`() {
        assertThat(queueIndexAfterInsert(currentIndex = 3, insertIndex = 4, count = 5)).isEqualTo(3)
    }

    @Test
    fun `removing entries before the playing one pulls it forward`() {
        assertThat(queueIndexAfterRemove(currentIndex = 5, fromIndex = 1, toIndex = 3)).isEqualTo(3)
    }

    @Test
    fun `removing entries after the playing one leaves it where it is`() {
        assertThat(queueIndexAfterRemove(currentIndex = 2, fromIndex = 3, toIndex = 6)).isEqualTo(2)
    }

    @Test
    fun `removing the playing entry is reported as such`() {
        assertThat(queueIndexAfterRemove(currentIndex = 2, fromIndex = 2, toIndex = 3)).isNull()
        assertThat(queueIndexAfterRemove(currentIndex = 2, fromIndex = 0, toIndex = 5)).isNull()
    }

    @Test
    fun `moving the playing entry carries the index with it`() {
        // Shuffle moves the playing song to the front of the queue.
        assertThat(queueIndexAfterMove(currentIndex = 4, fromIndex = 4, toIndex = 5, newIndex = 0)).isEqualTo(0)
        assertThat(queueIndexAfterMove(currentIndex = 1, fromIndex = 1, toIndex = 2, newIndex = 6)).isEqualTo(6)
    }

    @Test
    fun `moving a block that holds the playing entry keeps its place in the block`() {
        assertThat(queueIndexAfterMove(currentIndex = 3, fromIndex = 2, toIndex = 5, newIndex = 7)).isEqualTo(8)
    }

    @Test
    fun `moving another entry across the playing one shifts it by one`() {
        // From behind it to in front of it.
        assertThat(queueIndexAfterMove(currentIndex = 3, fromIndex = 6, toIndex = 7, newIndex = 1)).isEqualTo(4)
        // From in front of it to behind it.
        assertThat(queueIndexAfterMove(currentIndex = 3, fromIndex = 0, toIndex = 1, newIndex = 5)).isEqualTo(2)
    }

    @Test
    fun `moving entries on one side of the playing one does not move it`() {
        assertThat(queueIndexAfterMove(currentIndex = 3, fromIndex = 5, toIndex = 6, newIndex = 8)).isEqualTo(3)
        assertThat(queueIndexAfterMove(currentIndex = 3, fromIndex = 0, toIndex = 1, newIndex = 2)).isEqualTo(3)
    }

    @Test
    fun `a moved block lands with its first entry at the new index`() {
        val list = listOf("a", "b", "c", "d", "e")

        assertThat(list.withRangeMoved(fromIndex = 0, toIndex = 2, newIndex = 3))
            .containsExactly("c", "d", "e", "a", "b").inOrder()
        assertThat(list.withRangeMoved(fromIndex = 3, toIndex = 4, newIndex = 0))
            .containsExactly("d", "a", "b", "c", "e").inOrder()
    }

    @Test
    fun `a moved block is kept inside the list when the new index overshoots`() {
        assertThat(listOf("a", "b", "c").withRangeMoved(fromIndex = 0, toIndex = 2, newIndex = 9))
            .containsExactly("c", "a", "b").inOrder()
    }

    @Test
    fun `the next entry follows the playing one`() {
        assertThat(nextSpotifyQueueIndex(currentIndex = 1, size = 4, repeatAll = false)).isEqualTo(2)
    }

    @Test
    fun `the queue ends after its last entry unless it repeats`() {
        assertThat(nextSpotifyQueueIndex(currentIndex = 3, size = 4, repeatAll = false)).isNull()
        assertThat(nextSpotifyQueueIndex(currentIndex = 3, size = 4, repeatAll = true)).isEqualTo(0)
    }

    @Test
    fun `an empty queue has no next entry`() {
        assertThat(nextSpotifyQueueIndex(currentIndex = 0, size = 0, repeatAll = true)).isNull()
    }

    @Test
    fun `no handoff is needed while Spotify's own next track is the wanted one`() {
        val sent = listOf("spotify:track:a", "spotify:track:b", "spotify:track:c")

        assertThat(spotifyHandoffNeeded(sent, remotePosition = 0, localNextUri = "spotify:track:b")).isFalse()
    }

    @Test
    fun `a handoff is needed once the queue was reordered behind Spotify's back`() {
        val sent = listOf("spotify:track:a", "spotify:track:b", "spotify:track:c")

        assertThat(spotifyHandoffNeeded(sent, remotePosition = 0, localNextUri = "spotify:track:c")).isTrue()
    }

    @Test
    fun `a handoff is needed when Spotify's list runs out before the queue does`() {
        val sent = listOf("spotify:track:a", "spotify:track:b")

        assertThat(spotifyHandoffNeeded(sent, remotePosition = 1, localNextUri = "spotify:track:c")).isTrue()
    }

    @Test
    fun `a handoff is needed to stop Spotify when the queue ends before its list does`() {
        val sent = listOf("spotify:track:a", "spotify:track:b")

        assertThat(spotifyHandoffNeeded(sent, remotePosition = 0, localNextUri = null)).isTrue()
    }

    @Test
    fun `no handoff is needed when both the queue and Spotify's list end together`() {
        val sent = listOf("spotify:track:a", "spotify:track:b")

        assertThat(spotifyHandoffNeeded(sent, remotePosition = 1, localNextUri = null)).isFalse()
    }
}
