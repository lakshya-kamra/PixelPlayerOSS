package com.lostf1sh.pixelplayeross.data.spotify

/*
 * Index bookkeeping for a queue that is edited while one of its entries is playing. The edits
 * follow Media3's conventions: ranges are [fromIndex, toIndex), and a moved range lands with
 * its first entry at newIndex.
 */

/** Where the playing entry sits after [count] entries were inserted at [insertIndex]. */
internal fun queueIndexAfterInsert(currentIndex: Int, insertIndex: Int, count: Int): Int =
    if (insertIndex <= currentIndex) currentIndex + count else currentIndex

/**
 * Where the playing entry sits after [fromIndex, toIndex) was removed, or null if it was one
 * of the entries removed.
 */
internal fun queueIndexAfterRemove(currentIndex: Int, fromIndex: Int, toIndex: Int): Int? = when {
    currentIndex in fromIndex until toIndex -> null
    currentIndex >= toIndex -> currentIndex - (toIndex - fromIndex)
    else -> currentIndex
}

/** Where the playing entry sits after [fromIndex, toIndex) was moved to start at [newIndex]. */
internal fun queueIndexAfterMove(currentIndex: Int, fromIndex: Int, toIndex: Int, newIndex: Int): Int {
    val count = toIndex - fromIndex
    if (currentIndex in fromIndex until toIndex) return newIndex + (currentIndex - fromIndex)
    val withoutBlock = if (currentIndex >= toIndex) currentIndex - count else currentIndex
    return if (withoutBlock >= newIndex) withoutBlock + count else withoutBlock
}

/** This list with [fromIndex, toIndex) moved to start at [newIndex], kept inside the list. */
internal fun <T> List<T>.withRangeMoved(fromIndex: Int, toIndex: Int, newIndex: Int): List<T> {
    val block = subList(fromIndex, toIndex)
    val rest = subList(0, fromIndex) + subList(toIndex, size)
    val target = newIndex.coerceIn(0, rest.size)
    return rest.subList(0, target) + block + rest.subList(target, rest.size)
}

/** The entry that follows [currentIndex], wrapping round if the queue repeats; null at its end. */
internal fun nextSpotifyQueueIndex(currentIndex: Int, size: Int, repeatAll: Boolean): Int? = when {
    size <= 0 -> null
    currentIndex + 1 < size -> currentIndex + 1
    repeatAll -> 0
    else -> null
}

/**
 * Whether Spotify has to be told what to play when the current track ends.
 *
 * Spotify holds [remoteUris], the list it was last sent, and moves through it by itself, which
 * is what keeps transitions gapless. That only stays right while the track after
 * [remotePosition] in that list is the one the queue wants next ([localNextUri], null when the
 * queue ends). After a shuffle, a reorder, an insert or a removal, or when the list sent runs
 * out before the queue does, the two differ and Spotify must be handed the right track.
 */
internal fun spotifyHandoffNeeded(remoteUris: List<String>, remotePosition: Int, localNextUri: String?): Boolean =
    remoteUris.getOrNull(remotePosition + 1) != localNextUri
