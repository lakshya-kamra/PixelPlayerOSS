package com.lostf1sh.pixelplayeross.presentation.viewmodel

import com.lostf1sh.pixelplayeross.data.model.Album
import com.lostf1sh.pixelplayeross.data.model.Artist
import com.lostf1sh.pixelplayeross.data.model.SearchFilterType
import com.lostf1sh.pixelplayeross.data.model.SearchResultItem
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.repository.MusicRepository
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyCatalog
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyRepository
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyArtist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaylist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifySearchResults
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import com.lostf1sh.pixelplayeross.data.spotify.toSong
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The Search screen's filter chips: picking one has to swap the results for that filter's
 * results, for the query already on screen, at once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchStateHolderTest {

    private val nightSongs = listOf(SearchResultItem.SongItem(song("night-drive")))
    private val nightAlbums = listOf(SearchResultItem.AlbumItem(album(id = 7L, title = "Night Signals")))
    private val nightArtists = listOf(
        SearchResultItem.ArtistItem(Artist(id = 9L, name = "Nightfall Choir", songCount = 2))
    )

    private val musicRepository = mockk<MusicRepository>(relaxed = true) {
        every { searchAll(any(), SearchFilterType.ALL) } returns
            flowOf(nightSongs + nightAlbums + nightArtists)
        every { searchAll(any(), SearchFilterType.SONGS) } returns flowOf(nightSongs)
        every { searchAll(any(), SearchFilterType.ALBUMS) } returns flowOf(nightAlbums)
        every { searchAll(any(), SearchFilterType.ARTISTS) } returns flowOf(nightArtists)
        every { searchAll(any(), SearchFilterType.PLAYLISTS) } returns flowOf(emptyList())
    }
    private val spotifyCatalog = mockk<SpotifyCatalog>(relaxed = true)
    private val spotifyRepository = mockk<SpotifyRepository>(relaxed = true) {
        every { isLoggedIn } returns false
    }
    private val signedInSpotifyRepository = mockk<SpotifyRepository>(relaxed = true) {
        every { isLoggedIn } returns true
    }

    @Test
    fun `changing the filter shows that filter's results without waiting for the typing debounce`() = runTest {
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, spotifyRepository).apply { initialize(owner) }
        runCurrent()
        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        holder.updateSearchFilter(SearchFilterType.ARTISTS)
        runCurrent()

        assertEquals(SearchFilterType.ARTISTS, holder.selectedSearchFilter.value)
        assertEquals(nightArtists, holder.searchResults.value)
        verify(exactly = 1) { musicRepository.searchAll("night", SearchFilterType.ARTISTS) }
        owner.cancel()
    }

    @Test
    fun `the previous filter's results stop reaching the screen after a filter change`() = runTest {
        val allMatches = MutableStateFlow<List<SearchResultItem>>(nightSongs + nightAlbums)
        every { musicRepository.searchAll("night", SearchFilterType.ALL) } returns allMatches
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, spotifyRepository).apply { initialize(owner) }
        runCurrent()
        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        holder.updateSearchFilter(SearchFilterType.SONGS)
        runCurrent()
        // A library change re-emits the All query; it must not replace the Songs results.
        allMatches.value = nightSongs + nightAlbums + nightArtists
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        assertEquals(nightSongs, holder.searchResults.value)
        owner.cancel()
    }

    @Test
    fun `a filter change while the query is still debouncing searches that query with the new filter`() = runTest {
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, spotifyRepository).apply { initialize(owner) }
        runCurrent()
        holder.performSearch("night")
        advanceTimeBy(100L)
        runCurrent()

        holder.updateSearchFilter(SearchFilterType.ALBUMS)
        runCurrent()

        assertEquals(nightAlbums, holder.searchResults.value)
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()
        verify(exactly = 1) { musicRepository.searchAll("night", SearchFilterType.ALBUMS) }
        verify(exactly = 0) { musicRepository.searchAll(any(), SearchFilterType.ALL) }
        owner.cancel()
    }

    @Test
    fun `selecting the filter that is already selected does not search again`() = runTest {
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, spotifyRepository).apply { initialize(owner) }
        runCurrent()
        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        holder.updateSearchFilter(SearchFilterType.ALL)
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        verify(exactly = 1) { musicRepository.searchAll("night", any()) }
        owner.cancel()
    }

    @Test
    fun `changing the filter before typing a query does not search`() = runTest {
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, spotifyRepository).apply { initialize(owner) }
        runCurrent()

        holder.updateSearchFilter(SearchFilterType.ALBUMS)
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        verify(exactly = 0) { musicRepository.searchAll(any(), any()) }
        assertTrue(holder.searchResults.value.isEmpty())
        owner.cancel()
    }

    @Test
    fun `a query typed after picking a filter searches with that filter`() = runTest {
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, spotifyRepository).apply { initialize(owner) }
        runCurrent()

        holder.updateSearchFilter(SearchFilterType.ALBUMS)
        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        assertEquals(nightAlbums, holder.searchResults.value)
        verify(exactly = 0) { musicRepository.searchAll(any(), SearchFilterType.ALL) }
        owner.cancel()
    }

    @Test
    fun `the search resumed for the surviving owner keeps its filter`() = runTest {
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, spotifyRepository)
        val mainActivityOwner = ownerScope()
        val externalPlayerOwner = ownerScope()
        holder.initialize(mainActivityOwner)
        holder.initialize(externalPlayerOwner)
        runCurrent()
        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()
        holder.updateSearchFilter(SearchFilterType.ARTISTS)
        runCurrent()

        externalPlayerOwner.cancel()
        holder.onCleared(externalPlayerOwner)
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        assertEquals(nightArtists, holder.searchResults.value)
        // Once for the first owner, once replayed for the surviving one.
        verify(exactly = 2) { musicRepository.searchAll("night", SearchFilterType.ARTISTS) }
        mainActivityOwner.cancel()
    }

    @Test
    fun `spotify results are appended after the local results`() = runTest {
        val track = spotifyTrack("spotify-track")
        val album = spotifyAlbum("spotify-album")
        val artist = spotifyArtist("spotify-artist")
        val playlist = spotifyPlaylist("spotify-playlist")
        coEvery { spotifyCatalog.search("night", any(), any()) } returns Result.success(
            SpotifySearchResults(
                tracks = listOf(track),
                albums = listOf(album),
                artists = listOf(artist),
                playlists = listOf(playlist)
            )
        )
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, signedInSpotifyRepository)
            .apply { initialize(owner) }
        runCurrent()

        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        assertEquals(
            nightSongs + nightAlbums + nightArtists + listOf(
                SearchResultItem.SongItem(track.toSong()),
                SearchResultItem.SpotifyAlbumItem(album),
                SearchResultItem.SpotifyArtistItem(artist),
                SearchResultItem.SpotifyPlaylistItem(playlist)
            ),
            holder.searchResults.value
        )
        owner.cancel()
    }

    @Test
    fun `a failed spotify search keeps the local results`() = runTest {
        coEvery { spotifyCatalog.search("night", any(), any()) } returns
            Result.failure(IllegalStateException("Spotify is offline"))
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, signedInSpotifyRepository)
            .apply { initialize(owner) }
        runCurrent()

        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        assertEquals(nightSongs + nightAlbums + nightArtists, holder.searchResults.value)
        assertEquals(false, holder.isSearchingSpotify.value)
        owner.cancel()
    }

    @Test
    fun `nothing is asked of Spotify when signed out`() = runTest {
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, spotifyRepository)
            .apply { initialize(owner) }
        runCurrent()

        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        coVerify(exactly = 0) { spotifyCatalog.search(any(), any(), any()) }
        assertEquals(nightSongs + nightAlbums + nightArtists, holder.searchResults.value)
        owner.cancel()
    }

    @Test
    fun `more Spotify results are added under the ones already shown`() = runTest {
        val first = spotifyTrack("first")
        val second = spotifyTrack("second")
        coEvery { spotifyCatalog.search("night", any(), 0) } returns
            Result.success(SpotifySearchResults(tracks = listOf(first), hasMore = true))
        // The next page repeats a track, as Spotify's pages sometimes do.
        coEvery { spotifyCatalog.search("night", any(), 10) } returns
            Result.success(SpotifySearchResults(tracks = listOf(first, second), hasMore = false))
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, signedInSpotifyRepository)
            .apply { initialize(owner) }
        runCurrent()

        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()
        assertEquals(true, holder.canLoadMoreFromSpotify.value)

        holder.loadMoreSpotifyResults()
        runCurrent()

        assertEquals(
            nightSongs + nightAlbums + nightArtists + listOf(
                SearchResultItem.SongItem(first.toSong()),
                SearchResultItem.SongItem(second.toSong())
            ),
            holder.searchResults.value
        )
        assertEquals(false, holder.canLoadMoreFromSpotify.value)
        assertEquals(false, holder.isLoadingMoreFromSpotify.value)
        owner.cancel()
    }

    @Test
    fun `a page that fails leaves the results and the offer of more as they were`() = runTest {
        val first = spotifyTrack("first")
        coEvery { spotifyCatalog.search("night", any(), 0) } returns
            Result.success(SpotifySearchResults(tracks = listOf(first), hasMore = true))
        coEvery { spotifyCatalog.search("night", any(), 10) } returns
            Result.failure(IllegalStateException("Spotify is offline"))
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, signedInSpotifyRepository)
            .apply { initialize(owner) }
        runCurrent()
        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        holder.loadMoreSpotifyResults()
        runCurrent()

        assertEquals(
            nightSongs + nightAlbums + nightArtists + listOf(SearchResultItem.SongItem(first.toSong())),
            holder.searchResults.value
        )
        assertEquals(true, holder.canLoadMoreFromSpotify.value)
        assertEquals(false, holder.isLoadingMoreFromSpotify.value)
        owner.cancel()
    }

    @Test
    fun `a new search withdraws the offer of more from the previous one`() = runTest {
        coEvery { spotifyCatalog.search("night", any(), 0) } returns
            Result.success(SpotifySearchResults(tracks = listOf(spotifyTrack("first")), hasMore = true))
        coEvery { spotifyCatalog.search("day", any(), any()) } returns Result.success(SpotifySearchResults())
        val owner = ownerScope()
        val holder = SearchStateHolder(musicRepository, spotifyCatalog, signedInSpotifyRepository)
            .apply { initialize(owner) }
        runCurrent()
        holder.performSearch("night")
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        holder.performSearch("day")
        assertEquals(false, holder.canLoadMoreFromSpotify.value)
        holder.loadMoreSpotifyResults()
        advanceTimeBy(SEARCH_SETTLE_MS)
        runCurrent()

        assertEquals(false, holder.canLoadMoreFromSpotify.value)
        coVerify(exactly = 0) { spotifyCatalog.search(any(), any(), 10) }
        owner.cancel()
    }

    // Separate Job so each owner has its own identity, while still running on the test
    // dispatcher that runCurrent and advanceTimeBy drive.
    private fun TestScope.ownerScope(): CoroutineScope = CoroutineScope(coroutineContext + Job())

    private fun song(id: String) = Song(
        id = id,
        title = id,
        artist = "Aurora Lane",
        artistId = 1L,
        album = "Coastal Lights",
        albumId = 1L,
        path = "/music/$id.mp3",
        contentUriString = "content://media/external/audio/media/$id",
        albumArtUriString = null,
        duration = 180_000L,
        mimeType = "audio/mpeg",
        bitrate = 320_000,
        sampleRate = 44_100
    )

    private fun album(id: Long, title: String) = Album(
        id = id,
        title = title,
        artist = "Aurora Lane",
        year = 2021,
        dateAdded = 0L,
        albumArtUriString = null,
        songCount = 2
    )

    private fun spotifyTrack(id: String) = SpotifyTrack(
        id = id,
        uri = "spotify:track:$id",
        title = id,
        artist = "Aurora Lane",
        album = "Coastal Lights",
        albumId = "spotify-album",
        imageUrl = null,
        durationMs = 180_000L,
        trackNumber = 1,
        discNumber = 1,
        year = 2021,
        addedAt = 0L,
        isLocal = false,
        isPlayable = true
    )

    private fun spotifyAlbum(id: String) = SpotifyAlbum(
        id = id,
        uri = "spotify:album:$id",
        name = id,
        artist = "Aurora Lane",
        imageUrl = null,
        year = 2021,
        totalTracks = 2,
        albumType = "album"
    )

    private fun spotifyArtist(id: String) = SpotifyArtist(
        id = id,
        uri = "spotify:artist:$id",
        name = id,
        imageUrl = null,
        genres = listOf("ambient")
    )

    private fun spotifyPlaylist(id: String) = SpotifyPlaylist(
        id = id,
        name = id,
        description = null,
        ownerId = "owner",
        ownerName = "Owner",
        imageUrl = null,
        trackCount = 2,
        snapshotId = null,
        isCollaborative = false
    )

    private companion object {
        /** Past SearchStateHolder's 300 ms typing debounce. */
        const val SEARCH_SETTLE_MS = 500L
    }
}
