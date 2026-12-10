package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The queue PixelPlayer shows for Spotify playback, and how it stays in step with Spotify. */
class SpotifyPlayQueueTest {

    /** Entries are their own URIs here; the real queue holds media items. */
    private fun queueOf(vararg uris: String, start: Int = 0): SpotifyPlayQueue<String> =
        SpotifyPlayQueue<String> { it }.apply {
            set(uris.toList(), start)
            planPlay(start)
        }

    @Test
    fun `starting a queue sends Spotify the whole of a short one`() {
        val queue = SpotifyPlayQueue<String> { it }
        queue.set(listOf("a", "b", "c", "d", "e"), startIndex = 2)

        val plan = queue.planPlay(2)

        assertThat(plan.uris).containsExactly("a", "b", "c", "d", "e").inOrder()
        assertThat(plan.offset).isEqualTo(2)
        assertThat(queue.currentIndex).isEqualTo(2)
        assertThat(queue.current).isEqualTo("c")
    }

    @Test
    fun `a long queue is sent as a window around the entry to play`() {
        val queue = SpotifyPlayQueue<String> { it }
        queue.set((0 until 500).map { "t$it" }, startIndex = 250)

        val plan = queue.planPlay(250)

        assertThat(plan.uris).hasSize(100)
        assertThat(plan.uris.first()).isEqualTo("t230")
        assertThat(plan.uris[plan.offset]).isEqualTo("t250")
        // The queue itself stays whole; only what Spotify is handed is cut down.
        assertThat(queue.items).hasSize(500)
    }

    @Test
    fun `Spotify moving on to the next track it was sent moves the queue along`() {
        val queue = queueOf("a", "b", "c")

        val change = queue.onRemoteTrack("b") { null }

        assertThat(change).isEqualTo(RemoteTrackChange.Moved)
        assertThat(queue.currentIndex).isEqualTo(1)
    }

    @Test
    fun `Spotify still on the same track changes nothing`() {
        val queue = queueOf("a", "b", "c")

        assertThat(queue.onRemoteTrack("a") { null }).isEqualTo(RemoteTrackChange.None)
        assertThat(queue.onRemoteTrack(null) { null }).isEqualTo(RemoteTrackChange.None)
        assertThat(queue.currentIndex).isEqualTo(0)
    }

    @Test
    fun `an untouched queue needs no handoff`() {
        val queue = queueOf("a", "b", "c")

        assertThat(queue.needsHandoff()).isFalse()
    }

    @Test
    fun `after a reorder the next transition needs a handoff to the new next entry`() {
        val queue = queueOf("a", "b", "c")

        queue.move(fromIndex = 2, toIndex = 3, newIndex = 1)

        assertThat(queue.items).containsExactly("a", "c", "b").inOrder()
        assertThat(queue.needsHandoff()).isTrue()
        assertThat(queue.nextIndex()).isEqualTo(1)
    }

    @Test
    fun `playing an entry again brings Spotify back in step`() {
        val queue = queueOf("a", "b", "c")
        queue.move(fromIndex = 2, toIndex = 3, newIndex = 1)

        queue.planPlay(1)

        assertThat(queue.needsHandoff()).isFalse()
    }

    @Test
    fun `Spotify carrying on in an order the queue no longer has is reported for correction`() {
        val queue = queueOf("a", "b", "c")
        queue.move(fromIndex = 2, toIndex = 3, newIndex = 1)

        // The handoff was missed: Spotify went from a to b, but the queue now wants c.
        val change = queue.onRemoteTrack("b") { null }

        assertThat(change).isEqualTo(RemoteTrackChange.Misplaced(wantedIndex = 1))
        assertThat(queue.currentIndex).isEqualTo(0)
    }

    @Test
    fun `Spotify carrying on past the end of the queue is reported as the end`() {
        val queue = queueOf("a", "b", "c")
        queue.remove(fromIndex = 1, toIndex = 3)

        val change = queue.onRemoteTrack("b") { null }

        assertThat(change).isEqualTo(RemoteTrackChange.Misplaced(wantedIndex = null))
    }

    @Test
    fun `a jump made in the Spotify app within the sent tracks is followed`() {
        val queue = queueOf("a", "b", "c", "d")

        val change = queue.onRemoteTrack("c") { null }

        assertThat(change).isEqualTo(RemoteTrackChange.Moved)
        assertThat(queue.currentIndex).isEqualTo(2)
        assertThat(queue.needsHandoff()).isFalse()
    }

    @Test
    fun `a track queued twice is found at its next place, not its first`() {
        val queue = queueOf("a", "b", "a", "c", start = 1)

        queue.onRemoteTrack("a") { null }

        assertThat(queue.currentIndex).isEqualTo(2)
    }

    @Test
    fun `inserting ahead of the playing entry keeps it the playing one`() {
        val queue = queueOf("a", "b", "c", start = 1)

        queue.insert(0, listOf("x", "y"))

        assertThat(queue.items).containsExactly("x", "y", "a", "b", "c").inOrder()
        assertThat(queue.current).isEqualTo("b")
    }

    @Test
    fun `play next puts the entry right after the playing one and needs a handoff`() {
        val queue = queueOf("a", "b", "c")

        queue.insert(1, listOf("x"))

        assertThat(queue.items).containsExactly("a", "x", "b", "c").inOrder()
        assertThat(queue.nextIndex()).isEqualTo(1)
        assertThat(queue.needsHandoff()).isTrue()
    }

    @Test
    fun `removing another entry keeps the playing one playing`() {
        val queue = queueOf("a", "b", "c", start = 2)

        val removedPlaying = queue.remove(fromIndex = 0, toIndex = 1)

        assertThat(removedPlaying).isFalse()
        assertThat(queue.current).isEqualTo("c")
        assertThat(queue.currentIndex).isEqualTo(1)
    }

    @Test
    fun `removing the playing entry lands on the one that took its place`() {
        val queue = queueOf("a", "b", "c", start = 1)

        val removedPlaying = queue.remove(fromIndex = 1, toIndex = 2)

        assertThat(removedPlaying).isTrue()
        assertThat(queue.items).containsExactly("a", "c").inOrder()
        assertThat(queue.current).isEqualTo("c")
    }

    @Test
    fun `removing the last entry while it plays falls back to the new last`() {
        val queue = queueOf("a", "b", start = 1)

        val removedPlaying = queue.remove(fromIndex = 1, toIndex = 2)

        assertThat(removedPlaying).isTrue()
        assertThat(queue.current).isEqualTo("a")
    }

    @Test
    fun `removing everything leaves an empty queue`() {
        val queue = queueOf("a", "b")

        queue.remove(fromIndex = 0, toIndex = 2)

        assertThat(queue.isEmpty).isTrue()
        assertThat(queue.current).isNull()
        assertThat(queue.nextIndex()).isNull()
    }

    @Test
    fun `replacing entries around the playing one keeps it playing`() {
        // Shuffle rewrites the queue before and after the playing entry.
        val queue = queueOf("a", "b", "c", "d", start = 1)

        val replacedPlaying = queue.replace(fromIndex = 2, toIndex = 4, replacement = listOf("d", "c"))

        assertThat(replacedPlaying).isFalse()
        assertThat(queue.items).containsExactly("a", "b", "d", "c").inOrder()
        assertThat(queue.current).isEqualTo("b")
        assertThat(queue.needsHandoff()).isTrue()
    }

    @Test
    fun `a queue that repeats wraps round by handoff when Spotify's list runs out`() {
        val queue = queueOf("a", "b", start = 1)
        queue.repeatAll = true

        assertThat(queue.nextIndex()).isEqualTo(0)
        assertThat(queue.needsHandoff()).isTrue()
    }

    @Test
    fun `a queue that does not repeat ends with Spotify's list and needs no handoff`() {
        val queue = queueOf("a", "b", start = 1)

        assertThat(queue.nextIndex()).isNull()
        assertThat(queue.needsHandoff()).isFalse()
    }

    @Test
    fun `repeating one track is left to Spotify and never needs a handoff`() {
        val queue = queueOf("a", "b", "c")
        queue.move(fromIndex = 2, toIndex = 3, newIndex = 1)
        queue.repeatOne = true

        assertThat(queue.needsHandoff()).isFalse()
    }

    @Test
    fun `a track from elsewhere is adopted after the playing one and Spotify is followed`() {
        val queue = queueOf("a", "b")

        val change = queue.onRemoteTrack("z") { "z" }

        assertThat(change).isEqualTo(RemoteTrackChange.Adopted)
        assertThat(queue.items).containsExactly("a", "z", "b").inOrder()
        assertThat(queue.current).isEqualTo("z")
        assertThat(queue.isFollowing).isTrue()
        // Whatever Spotify plays next is its own business now; the queue must not fight it.
        assertThat(queue.needsHandoff()).isFalse()
    }

    @Test
    fun `something that cannot be shown is followed without being added`() {
        val queue = queueOf("a", "b")

        // A podcast episode: there is no track to build an entry from.
        val change = queue.onRemoteTrack("spotify:episode:e1") { null }

        assertThat(change).isEqualTo(RemoteTrackChange.None)
        assertThat(queue.items).containsExactly("a", "b").inOrder()
        assertThat(queue.isFollowing).isTrue()
    }

    @Test
    fun `while following, the upcoming tracks replace what was listed after the playing one`() {
        val queue = queueOf("a", "b")
        queue.onRemoteTrack("z") { "z" }

        queue.setUpcoming(listOf("p", "q"))

        assertThat(queue.items).containsExactly("a", "z", "p", "q").inOrder()
        assertThat(queue.current).isEqualTo("z")
    }

    @Test
    fun `the upcoming tracks are ignored while the queue is in charge`() {
        val queue = queueOf("a", "b")

        queue.setUpcoming(listOf("p", "q"))

        assertThat(queue.items).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `while following, Spotify reaching a listed upcoming track moves the queue to it`() {
        val queue = queueOf("a")
        queue.onRemoteTrack("z") { "z" }
        queue.setUpcoming(listOf("p", "q"))

        val change = queue.onRemoteTrack("p") { "p" }

        assertThat(change).isEqualTo(RemoteTrackChange.Moved)
        assertThat(queue.items).containsExactly("a", "z", "p", "q").inOrder()
        assertThat(queue.current).isEqualTo("p")
    }

    @Test
    fun `following a context starts from an empty queue`() {
        val queue = queueOf("a", "b")

        queue.follow()

        assertThat(queue.isEmpty).isTrue()
        assertThat(queue.isFollowing).isTrue()
    }

    @Test
    fun `the first track of a followed context becomes the queue`() {
        val queue = SpotifyPlayQueue<String> { it }
        queue.follow()

        val change = queue.onRemoteTrack("first") { "first" }

        assertThat(change).isEqualTo(RemoteTrackChange.Adopted)
        assertThat(queue.items).containsExactly("first")
        assertThat(queue.currentIndex).isEqualTo(0)
    }

    @Test
    fun `taking charge again after following stops following`() {
        val queue = queueOf("a", "b")
        queue.onRemoteTrack("z") { "z" }

        queue.planPlay(0)

        assertThat(queue.isFollowing).isFalse()
    }

    @Test
    fun `swapping the queue under a playing track keeps it playing and needs a handoff`() {
        // The app replaces the whole queue when a large one is shuffled.
        val queue = queueOf("a", "b", "c")

        queue.set(listOf("a", "c", "b"), startIndex = 0)

        assertThat(queue.current).isEqualTo("a")
        assertThat(queue.needsHandoff()).isTrue()
    }
}
