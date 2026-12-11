package com.lostf1sh.pixelplayeross.presentation.viewmodel

import com.lostf1sh.pixelplayeross.data.model.SearchFilterType
import com.lostf1sh.pixelplayeross.data.model.SearchHistoryItem
import com.lostf1sh.pixelplayeross.data.model.SearchResultItem
import com.lostf1sh.pixelplayeross.data.repository.MusicRepository
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyCatalog
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyEndpoints
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyRepository
import com.lostf1sh.pixelplayeross.data.spotify.SpotifySearchType
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifySearchResults
import com.lostf1sh.pixelplayeross.data.spotify.toSong
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.FlowPreview

/**
 * Manages search state and operations.
 * Extracted from PlayerViewModel to improve modularity.
 *
 * Responsibilities:
 * - Search query execution
 * - Search filter management
 * - Search history CRUD operations
 */
@Singleton
class SearchStateHolder @Inject constructor(
    private val musicRepository: MusicRepository,
    private val spotifyCatalog: SpotifyCatalog,
    private val spotifyRepository: SpotifyRepository,
) {
    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L

        /** Spotify is asked later than the library, so typing does not spend its quota. */
        const val SPOTIFY_SEARCH_DEBOUNCE_MS = 400L

        /** Shorter queries match too much on Spotify to be worth a request. */
        const val SPOTIFY_MIN_QUERY_LENGTH = 2

        /** How many pages of one search are worth asking for: 100 results of each type. */
        const val SPOTIFY_MAX_PAGES = 10
    }

    private data class SearchRequest(
        val query: String,
        val filter: SearchFilterType,
        val requestId: Long,
        // A filter change re-runs a query the user already finished typing, so it skips the
        // typing debounce.
        val immediate: Boolean = false,
    )

    private val _searchResults = MutableStateFlow<ImmutableList<SearchResultItem>>(persistentListOf())
    val searchResults = _searchResults.asStateFlow()

    private val _selectedSearchFilter = MutableStateFlow(SearchFilterType.ALL)
    val selectedSearchFilter = _selectedSearchFilter.asStateFlow()

    private val _searchHistory = MutableStateFlow<ImmutableList<SearchHistoryItem>>(persistentListOf())
    val searchHistory = _searchHistory.asStateFlow()

    private val _isSearchingSpotify = MutableStateFlow(false)
    val isSearchingSpotify = _isSearchingSpotify.asStateFlow()

    private val _canLoadMoreFromSpotify = MutableStateFlow(false)

    /** Whether Spotify has more results for the search on screen than are shown. */
    val canLoadMoreFromSpotify = _canLoadMoreFromSpotify.asStateFlow()

    private val _isLoadingMoreFromSpotify = MutableStateFlow(false)
    val isLoadingMoreFromSpotify = _isLoadingMoreFromSpotify.asStateFlow()

    // Replays the latest request so a collector restarted for another PlayerViewModel resumes
    // the current search; the request id check below drops a replayed query that is stale.
    private val searchRequests = MutableSharedFlow<SearchRequest>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    // Spotify keeps its own request stream: it debounces longer than the library and must never
    // hold up the local results.
    private val spotifySearchRequests = MutableSharedFlow<SearchRequest>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val latestSearchRequestId = AtomicLong(0L)

    // The two result sets are kept apart so a late Spotify reply can be appended, and a library
    // update can replace the local rows, without either one dropping the other.
    private var localResults: ImmutableList<SearchResultItem> = persistentListOf()
    private var localResultsRequestId: Long = -1L
    private var spotifyResults: ImmutableList<SearchResultItem> = persistentListOf()
    private var spotifyResultsRequestId: Long = -1L

    // Everything Spotify has returned for the request on screen, page after page.
    private var spotifyPages = SpotifySearchResults()
    private var spotifyPagesLoaded = 0

    private var scope: CoroutineScope? = null
    private var searchJob: Job? = null
    private var spotifySearchJob: Job? = null
    private var spotifyLoadMoreJob: Job? = null
    private val owners = OwnerStack<CoroutineScope> { it }

    /**
     * Initialize with ViewModel scope.
     */
    fun initialize(scope: CoroutineScope) {
        owners.push(scope)
        this.scope = scope
        observeSearchRequests()
    }

    @OptIn(FlowPreview::class)
    private fun observeSearchRequests() {
        searchJob?.cancel()
        searchJob = scope?.launch {
            searchRequests
                .debounce { request -> if (request.immediate) 0L else SEARCH_DEBOUNCE_MS }
                .collectLatest { request ->
                    val normalizedQuery = request.query

                    if (normalizedQuery.isBlank()) {
                        clearResults()
                        return@collectLatest
                    }

                    try {
                        musicRepository.searchAll(normalizedQuery, request.filter).collect { resultsList ->
                            val sortedResults = resultsList.sortedWith(
                                compareBy { result ->
                                    when (result) {
                                        is SearchResultItem.SongItem -> 0
                                        is SearchResultItem.AlbumItem -> 1
                                        is SearchResultItem.ArtistItem -> 2
                                        is SearchResultItem.PlaylistItem -> 3
                                        is SearchResultItem.SpotifyAlbumItem -> 4
                                        is SearchResultItem.SpotifyArtistItem -> 5
                                        is SearchResultItem.SpotifyPlaylistItem -> 6
                                    }
                                }
                            )

                            if (request.requestId != latestSearchRequestId.get()) {
                                return@collect
                            }

                            localResults = sortedResults.toImmutableList()
                            if (localResultsRequestId != request.requestId) {
                                localResultsRequestId = request.requestId
                                // A Spotify reply for another request must not stay under these
                                // local rows; a reply already made for this request is kept.
                                if (spotifyResultsRequestId != request.requestId) {
                                    clearSpotifyResults()
                                }
                            }
                            publishResults()
                        }
                    } catch (_: CancellationException) {
                    } catch (e: Exception) {
                        if (request.requestId == latestSearchRequestId.get()) {
                            Timber.e(e, "Error performing search for query: $normalizedQuery")
                            localResults = persistentListOf()
                            localResultsRequestId = request.requestId
                            clearSpotifyResults()
                            publishResults()
                        }
                    }
                }
        }
        observeSpotifySearchRequests()
    }

    @OptIn(FlowPreview::class)
    private fun observeSpotifySearchRequests() {
        spotifySearchJob?.cancel()
        spotifySearchJob = scope?.launch {
            spotifySearchRequests
                .debounce { request -> if (request.immediate) 0L else SPOTIFY_SEARCH_DEBOUNCE_MS }
                .collectLatest { request ->
                    if (request.requestId != latestSearchRequestId.get()) {
                        return@collectLatest
                    }

                    val query = request.query
                    val types = request.filter.spotifySearchTypes()
                    if (
                        query.length < SPOTIFY_MIN_QUERY_LENGTH ||
                        types.isEmpty() ||
                        !spotifyRepository.isLoggedIn
                    ) {
                        if (spotifyResultsRequestId != request.requestId) {
                            clearSpotifyResults()
                            publishResults()
                        }
                        _isSearchingSpotify.value = false
                        return@collectLatest
                    }

                    _isSearchingSpotify.value = true
                    try {
                        val results = spotifyCatalog.search(query, types).getOrElse { error ->
                            if (error is CancellationException) throw error
                            Timber.w(error, "Spotify search failed for query: $query")
                            return@collectLatest
                        }
                        if (request.requestId != latestSearchRequestId.get()) {
                            return@collectLatest
                        }
                        spotifyLoadMoreJob?.cancel()
                        spotifyPages = results
                        spotifyPagesLoaded = 1
                        _canLoadMoreFromSpotify.value = results.hasMore
                        spotifyResults = results.toSearchResultItems(request.filter)
                        spotifyResultsRequestId = request.requestId
                        publishResults()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Spotify search failed for query: $query")
                    } finally {
                        if (request.requestId == latestSearchRequestId.get()) {
                            _isSearchingSpotify.value = false
                        }
                    }
                }
        }
    }

    private fun clearResults() {
        localResults = persistentListOf()
        localResultsRequestId = -1L
        clearSpotifyResults()
        _isSearchingSpotify.value = false
        if (_searchResults.value.isNotEmpty()) {
            _searchResults.value = persistentListOf()
        }
    }

    private fun clearSpotifyResults() {
        stopLoadingMoreFromSpotify()
        spotifyResults = persistentListOf()
        spotifyResultsRequestId = -1L
        spotifyPages = SpotifySearchResults()
        spotifyPagesLoaded = 0
    }

    private fun stopLoadingMoreFromSpotify() {
        spotifyLoadMoreJob?.cancel()
        _canLoadMoreFromSpotify.value = false
        _isLoadingMoreFromSpotify.value = false
    }

    /**
     * Asks Spotify for the next page of the search on screen and adds it under what is
     * shown. A page that fails leaves the offer standing, to be asked for again.
     */
    fun loadMoreSpotifyResults() {
        val owner = scope ?: return
        if (!_canLoadMoreFromSpotify.value || spotifyLoadMoreJob?.isActive == true) return
        val request = spotifySearchRequests.replayCache.lastOrNull() ?: return
        if (!isShownSpotifyRequest(request)) return

        val offset = spotifyPagesLoaded * SpotifyEndpoints.SEARCH_PAGE_SIZE
        _isLoadingMoreFromSpotify.value = true
        spotifyLoadMoreJob = owner.launch {
            try {
                val types = request.filter.spotifySearchTypes()
                val page = spotifyCatalog.search(request.query, types, offset).getOrElse { error ->
                    if (error is CancellationException) throw error
                    Timber.w(error, "Spotify search page failed for query: ${request.query}")
                    return@launch
                }
                if (!isShownSpotifyRequest(request)) return@launch
                spotifyPages = spotifyPages + page
                spotifyPagesLoaded++
                _canLoadMoreFromSpotify.value = page.hasMore && spotifyPagesLoaded < SPOTIFY_MAX_PAGES
                spotifyResults = spotifyPages.toSearchResultItems(request.filter)
                publishResults()
            } finally {
                if (isShownSpotifyRequest(request)) {
                    _isLoadingMoreFromSpotify.value = false
                }
            }
        }
    }

    /** Whether [request] is both the latest search and the one whose Spotify results are shown. */
    private fun isShownSpotifyRequest(request: SearchRequest): Boolean =
        request.requestId == latestSearchRequestId.get() && spotifyResultsRequestId == request.requestId

    private fun publishResults() {
        val includeSpotify = spotifyResults.isNotEmpty() &&
            (localResultsRequestId == spotifyResultsRequestId || localResults.isEmpty())
        val combined = if (includeSpotify) {
            (localResults + spotifyResults).toImmutableList()
        } else {
            localResults
        }
        if (_searchResults.value != combined) {
            _searchResults.value = combined
        }
    }

    private fun SearchFilterType.spotifySearchTypes(): Collection<SpotifySearchType> = when (this) {
        SearchFilterType.ALL -> SpotifySearchType.entries
        SearchFilterType.SONGS -> listOf(SpotifySearchType.TRACK)
        SearchFilterType.ALBUMS -> listOf(SpotifySearchType.ALBUM)
        SearchFilterType.ARTISTS -> listOf(SpotifySearchType.ARTIST)
        SearchFilterType.PLAYLISTS -> listOf(SpotifySearchType.PLAYLIST)
        SearchFilterType.LYRICS -> emptyList()
    }

    private fun SpotifySearchResults.toSearchResultItems(
        filter: SearchFilterType
    ): ImmutableList<SearchResultItem> {
        val items = mutableListOf<SearchResultItem>()
        if (filter == SearchFilterType.ALL || filter == SearchFilterType.SONGS) {
            tracks.forEach { track ->
                if (!track.isLocal && track.isPlayable) {
                    items += SearchResultItem.SongItem(track.toSong())
                }
            }
        }
        if (filter == SearchFilterType.ALL || filter == SearchFilterType.ALBUMS) {
            albums.forEach { items += SearchResultItem.SpotifyAlbumItem(it) }
        }
        if (filter == SearchFilterType.ALL || filter == SearchFilterType.ARTISTS) {
            artists.forEach { items += SearchResultItem.SpotifyArtistItem(it) }
        }
        if (filter == SearchFilterType.ALL || filter == SearchFilterType.PLAYLISTS) {
            playlists.forEach { items += SearchResultItem.SpotifyPlaylistItem(it) }
        }
        return items.toImmutableList()
    }

    /**
     * Selects [filterType] and re-runs the current query with it straight away, so the results
     * switch together with the chip instead of after the screen re-issues the query and the
     * typing debounce runs out.
     */
    fun updateSearchFilter(filterType: SearchFilterType) {
        val previousFilter = _selectedSearchFilter.value
        if (previousFilter == filterType) return
        if (filterType == SearchFilterType.LYRICS || previousFilter == SearchFilterType.LYRICS) {
            clearResults()
        }
        _selectedSearchFilter.value = filterType

        val currentQuery = searchRequests.replayCache.lastOrNull()?.query
        if (!currentQuery.isNullOrBlank()) {
            requestSearch(currentQuery, immediate = true)
        }
    }

    fun loadSearchHistory(limit: Int = 15) {
        scope?.launch {
            try {
                val history = withContext(Dispatchers.IO) {
                    musicRepository.getRecentSearchHistory(limit)
                }
                _searchHistory.value = history.toImmutableList()
            } catch (e: Exception) {
                Timber.e(e, "Error loading search history")
            }
        }
    }

    fun onSearchQuerySubmitted(query: String) {
        scope?.launch {
            if (query.isNotBlank()) {
                try {
                    withContext(Dispatchers.IO) {
                        musicRepository.addSearchHistoryItem(query)
                    }
                    loadSearchHistory()
                } catch (e: Exception) {
                    Timber.e(e, "Error adding search history item")
                }
            }
        }
    }

    fun performSearch(query: String) {
        requestSearch(query.trim(), immediate = false)
    }

    private fun requestSearch(normalizedQuery: String, immediate: Boolean) {
        val requestId = latestSearchRequestId.incrementAndGet()
        // More of the previous search is no longer wanted; the new one makes its own offer.
        stopLoadingMoreFromSpotify()
        val filter = _selectedSearchFilter.value

        if (normalizedQuery.isBlank()) {
            clearResults()
        } else {
            _isSearchingSpotify.value = normalizedQuery.length >= SPOTIFY_MIN_QUERY_LENGTH &&
                filter != SearchFilterType.LYRICS &&
                spotifyRepository.isLoggedIn
        }

        // The request carries its filter, so a request replayed for another PlayerViewModel
        // searches with the filter it was made for.
        val request = SearchRequest(
            query = normalizedQuery,
            filter = filter,
            requestId = requestId,
            immediate = immediate,
        )
        searchRequests.tryEmit(request)
        spotifySearchRequests.tryEmit(request)
    }

    fun deleteSearchHistoryItem(query: String) {
        scope?.launch {
            try {
                withContext(Dispatchers.IO) {
                    musicRepository.deleteSearchHistoryItemByQuery(query)
                }
                loadSearchHistory()
            } catch (e: Exception) {
                Timber.e(e, "Error deleting search history item")
            }
        }
    }

    fun clearSearchHistory() {
        scope?.launch {
            try {
                withContext(Dispatchers.IO) {
                    musicRepository.clearSearchHistory()
                }
                _searchHistory.value = persistentListOf()
            } catch (e: Exception) {
                Timber.e(e, "Error clearing search history")
            }
        }
    }

    /**
     * A stale PlayerViewModel clearing leaves the newer binding alone; the current one clearing
     * moves the search collector to the previous live PlayerViewModel's scope, where it resumes
     * the current query, so search keeps answering after ExternalPlayerActivity finishes over
     * MainActivity.
     */
    fun onCleared(owner: CoroutineScope) {
        owners.remove(owner) { next ->
            scope = next
            if (next != null) {
                observeSearchRequests()
            } else {
                searchJob?.cancel()
                spotifySearchJob?.cancel()
                spotifyLoadMoreJob?.cancel()
            }
        }
    }
}
