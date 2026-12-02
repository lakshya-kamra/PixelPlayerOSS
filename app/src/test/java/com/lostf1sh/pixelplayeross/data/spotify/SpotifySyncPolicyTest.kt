package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPage
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaylist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import org.junit.jupiter.api.Test

class SpotifySyncPolicyTest {

    private fun playlist(ownerId: String?, collaborative: Boolean = false) = SpotifyPlaylist(
        id = "p",
        name = "Playlist",
        description = null,
        ownerId = ownerId,
        ownerName = null,
        imageUrl = null,
        trackCount = 3,
        snapshotId = "snap",
        isCollaborative = collaborative
    )

    private fun track(id: String) = SpotifyTrack(
        id = id,
        uri = "spotify:track:$id",
        title = id,
        artist = "Artist",
        album = "Album",
        albumId = null,
        imageUrl = null,
        durationMs = 1000L,
        trackNumber = 1,
        discNumber = 1,
        year = 2020,
        addedAt = 0L,
        isLocal = false,
        isPlayable = true
    )

    private fun page(ids: List<String>, total: Int, rawItemCount: Int = ids.size) = SpotifyPage(
        items = ids.map(::track),
        rawItemCount = rawItemCount,
        total = total,
        nextUrl = null
    )

    @Test
    fun `own and collaborative playlists are readable`() {
        assertThat(isSpotifyPlaylistReadable(playlist(ownerId = "me"), userId = "me")).isTrue()
        assertThat(isSpotifyPlaylistReadable(playlist(ownerId = "friend", collaborative = true), userId = "me")).isTrue()
    }

    @Test
    fun `followed playlists and unknown owners are not readable`() {
        assertThat(isSpotifyPlaylistReadable(playlist(ownerId = "spotify"), userId = "me")).isFalse()
        assertThat(isSpotifyPlaylistReadable(playlist(ownerId = null), userId = "me")).isFalse()
        assertThat(isSpotifyPlaylistReadable(playlist(ownerId = "me"), userId = null)).isFalse()
        assertThat(isSpotifyPlaylistReadable(playlist(ownerId = ""), userId = "")).isFalse()
    }

    @Test
    fun `saved tracks cache is current when count and head are unchanged`() {
        val current = isSavedTracksCacheCurrent(
            cachedCount = 120,
            cachedLeadingIds = listOf("a", "b", "c"),
            firstPage = page(listOf("a", "b", "c"), total = 120)
        )

        assertThat(current).isTrue()
    }

    @Test
    fun `a newly saved track invalidates the cache`() {
        val current = isSavedTracksCacheCurrent(
            cachedCount = 120,
            cachedLeadingIds = listOf("a", "b", "c"),
            firstPage = page(listOf("new", "a", "b"), total = 121)
        )

        assertThat(current).isFalse()
    }

    @Test
    fun `a removal deeper in the list invalidates the cache through the total`() {
        val current = isSavedTracksCacheCurrent(
            cachedCount = 120,
            cachedLeadingIds = listOf("a", "b", "c"),
            firstPage = page(listOf("a", "b", "c"), total = 119)
        )

        assertThat(current).isFalse()
    }

    @Test
    fun `swapping one saved track for another invalidates the cache through the head`() {
        val current = isSavedTracksCacheCurrent(
            cachedCount = 120,
            cachedLeadingIds = listOf("a", "b", "c"),
            firstPage = page(listOf("new", "a", "b"), total = 120)
        )

        assertThat(current).isFalse()
    }

    @Test
    fun `an empty cache or page is never treated as current`() {
        assertThat(isSavedTracksCacheCurrent(0, emptyList(), page(emptyList(), total = 0))).isFalse()
        assertThat(isSavedTracksCacheCurrent(0, emptyList(), page(listOf("a"), total = 1))).isFalse()
    }

    @Test
    fun `a page with dropped entries forces a refetch`() {
        val current = isSavedTracksCacheCurrent(
            cachedCount = 3,
            cachedLeadingIds = listOf("a", "b"),
            firstPage = page(listOf("a", "b"), total = 3, rawItemCount = 3)
        )

        assertThat(current).isFalse()
    }

    @Test
    fun `sync is due after the threshold and on first run`() {
        val now = 1_700_000_000_000L

        assertThat(isSpotifySyncDue(lastFullSyncMs = 0L, nowMs = now)).isTrue()
        assertThat(isSpotifySyncDue(lastFullSyncMs = now - SPOTIFY_SYNC_THRESHOLD_MS - 1, nowMs = now)).isTrue()
        assertThat(isSpotifySyncDue(lastFullSyncMs = now - 60_000L, nowMs = now)).isFalse()
    }
}
