package com.lostf1sh.pixelplayeross.data.spotify

/** What to send Spotify to start an entry: the tracks, and which of them to begin with. */
internal data class SpotifyPlayPlan(val uris: List<String>, val offset: Int)

/** How the queue reacted to the track Spotify reports playing. */
internal sealed interface RemoteTrackChange {
    /** Spotify is on the entry the queue already had as playing. */
    data object None : RemoteTrackChange

    /** Spotify moved to another entry and the queue followed it there. */
    data object Moved : RemoteTrackChange

    /** Spotify is playing something the queue did not hold; it was added as the playing entry. */
    data object Adopted : RemoteTrackChange

    /**
     * Spotify went on to the next track of the list it was sent, but the queue was edited since
     * and wants [wantedIndex] instead, or nothing at all (null) because it has ended. The owner
     * has to tell Spotify.
     */
    data class Misplaced(val wantedIndex: Int?) : RemoteTrackChange
}

/**
 * The queue shown for Spotify playback, kept in step with a Spotify client that produces the
 * sound and moves from track to track by itself.
 *
 * The queue is in one of two states. While it is *in charge*, its entries are what plays:
 * Spotify is sent a list of their URIs and the queue only has to step in ([needsHandoff]) when
 * that list no longer matches, after an edit, a shuffle or when the list runs out. While it is
 * *following*, Spotify plays something this app did not line up (a playlist started by its
 * address, or music started in the Spotify app) and the queue records what it is told.
 *
 * Holds no Android types so it can be tested on the JVM; [uriOf] gives an entry's track URI.
 */
internal class SpotifyPlayQueue<T>(private val uriOf: (T) -> String) {

    var items: List<T> = emptyList()
        private set

    var currentIndex: Int = 0
        private set

    /** After the last entry, start again from the first. */
    var repeatAll: Boolean = false

    /** Keep playing the same entry; Spotify's own repeat does this, without gaps. */
    var repeatOne: Boolean = false

    /** Spotify decides what plays next; see the class description. */
    var isFollowing: Boolean = false
        private set

    /** The list Spotify was last sent and where it is in it. Empty when it was sent nothing. */
    private var remoteUris: List<String> = emptyList()
    private var remotePosition: Int = 0

    val isEmpty: Boolean get() = items.isEmpty()
    val current: T? get() = items.getOrNull(currentIndex)

    /**
     * Replaces the queue. What Spotify was last sent is kept: if the playing track stays the
     * same the sound carries on and the next transition is handed off.
     */
    fun set(newItems: List<T>, startIndex: Int) {
        items = newItems.toList()
        currentIndex = if (items.isEmpty()) 0 else startIndex.coerceIn(0, items.lastIndex)
        isFollowing = false
    }

    /** Empties the queue and lets Spotify lead, for playing a context by its address. */
    fun follow() {
        items = emptyList()
        currentIndex = 0
        remoteUris = emptyList()
        remotePosition = 0
        isFollowing = true
    }

    fun clear() {
        items = emptyList()
        currentIndex = 0
        remoteUris = emptyList()
        remotePosition = 0
        isFollowing = false
    }

    /**
     * Makes [index] the playing entry and returns what to send Spotify for it. A play request
     * carries every URI in its body, so a long queue is sent as a window around the entry.
     */
    fun planPlay(index: Int): SpotifyPlayPlan {
        if (items.isEmpty()) return SpotifyPlayPlan(emptyList(), 0)
        currentIndex = index.coerceIn(0, items.lastIndex)
        val window = spotifyQueueWindow(items.size, currentIndex)
        remoteUris = items.subList(window.first, window.last + 1).map(uriOf)
        remotePosition = currentIndex - window.first
        isFollowing = false
        return SpotifyPlayPlan(remoteUris, remotePosition)
    }

    /** Points the queue at [index] without sending anything, ahead of Spotify confirming it. */
    fun assume(index: Int) {
        if (index in items.indices) currentIndex = index
    }

    fun insert(index: Int, newItems: List<T>) {
        if (newItems.isEmpty()) return
        val at = index.coerceIn(0, items.size)
        val wasEmpty = items.isEmpty()
        items = items.subList(0, at) + newItems + items.subList(at, items.size)
        currentIndex = if (wasEmpty) 0 else queueIndexAfterInsert(currentIndex, at, newItems.size)
    }

    fun move(fromIndex: Int, toIndex: Int, newIndex: Int) {
        if (fromIndex !in 0..items.size || toIndex !in fromIndex..items.size || fromIndex == toIndex) return
        val target = newIndex.coerceIn(0, items.size - (toIndex - fromIndex))
        currentIndex = queueIndexAfterMove(currentIndex, fromIndex, toIndex, target)
        items = items.withRangeMoved(fromIndex, toIndex, target)
    }

    /** Removes [fromIndex, toIndex) and returns whether the playing entry was among them. */
    fun remove(fromIndex: Int, toIndex: Int): Boolean {
        val from = fromIndex.coerceIn(0, items.size)
        val to = toIndex.coerceIn(from, items.size)
        if (from == to) return false
        val kept = queueIndexAfterRemove(currentIndex, from, to)
        items = items.subList(0, from) + items.subList(to, items.size)
        // The entry that slid into the playing one's place takes over, else the new last.
        currentIndex = (kept ?: from).coerceIn(0, (items.size - 1).coerceAtLeast(0))
        return kept == null
    }

    /** Replaces [fromIndex, toIndex) and returns whether the playing entry was among them. */
    fun replace(fromIndex: Int, toIndex: Int, replacement: List<T>): Boolean {
        val from = fromIndex.coerceIn(0, items.size)
        val to = toIndex.coerceIn(from, items.size)
        val playingReplaced = currentIndex in from until to
        val before = items.subList(0, from)
        val after = items.subList(to, items.size)
        items = before + replacement + after
        currentIndex = when {
            items.isEmpty() -> 0
            playingReplaced -> from.coerceIn(0, items.lastIndex)
            currentIndex >= to -> currentIndex - (to - from) + replacement.size
            else -> currentIndex
        }
        return playingReplaced
    }

    /** The entry to play after the current one, or null when the queue ends there. */
    fun nextIndex(): Int? = nextSpotifyQueueIndex(currentIndex, items.size, repeatAll)

    /**
     * Whether Spotify has to be told what to play when the current track ends, because left to
     * itself it would play something else, or carry on when the queue has ended.
     */
    fun needsHandoff(): Boolean {
        if (isFollowing || repeatOne || items.isEmpty()) return false
        val localNext = nextIndex()?.let { uriOf(items[it]) }
        return spotifyHandoffNeeded(remoteUris, remotePosition, localNext)
    }

    /**
     * Brings the queue in line with the track Spotify reports playing. [adopt] builds an entry
     * for a track the queue does not hold, or returns null if it cannot be shown.
     */
    fun onRemoteTrack(trackUri: String?, adopt: () -> T?): RemoteTrackChange {
        if (trackUri == null) return RemoteTrackChange.None
        if (current?.let(uriOf) == trackUri) return RemoteTrackChange.None

        if (!isFollowing) {
            if (remoteUris.getOrNull(remotePosition + 1) == trackUri) {
                // Spotify reached the end of the track and went on down its list.
                val wanted = nextIndex()
                if (wanted == null || uriOf(items[wanted]) != trackUri) {
                    return RemoteTrackChange.Misplaced(wanted)
                }
                currentIndex = wanted
                remotePosition += 1
                return RemoteTrackChange.Moved
            }
            val jumpedTo = positionInRemote(trackUri)
            val localIndex = locateSpotifyQueueIndex(items.map(uriOf), trackUri, currentIndex)
            if (jumpedTo != null && localIndex != null) {
                // Skipped about in the Spotify app, inside the list it was sent.
                currentIndex = localIndex
                remotePosition = jumpedTo
                return RemoteTrackChange.Moved
            }
        }

        // From here on Spotify is playing something this app did not send it.
        remoteUris = emptyList()
        remotePosition = 0
        isFollowing = true

        val listed = locateSpotifyQueueIndex(items.map(uriOf), trackUri, currentIndex)
        if (listed != null) {
            currentIndex = listed
            return RemoteTrackChange.Moved
        }
        val entry = adopt() ?: return RemoteTrackChange.None
        if (items.isEmpty()) {
            items = listOf(entry)
            currentIndex = 0
        } else {
            val at = currentIndex + 1
            items = items.subList(0, at) + entry + items.subList(at, items.size)
            currentIndex = at
        }
        return RemoteTrackChange.Adopted
    }

    /**
     * While following, lists [upcoming] (what Spotify says it will play next) after the playing
     * entry in place of what was there. Ignored while the queue is in charge.
     */
    fun setUpcoming(upcoming: List<T>) {
        if (!isFollowing || items.isEmpty()) return
        items = items.subList(0, currentIndex + 1) + upcoming
    }

    /** Where [trackUri] is in the list Spotify holds, looking ahead of its place first. */
    private fun positionInRemote(trackUri: String): Int? {
        for (i in remotePosition + 1 until remoteUris.size) {
            if (remoteUris[i] == trackUri) return i
        }
        return remoteUris.indexOf(trackUri).takeIf { it >= 0 }
    }
}
