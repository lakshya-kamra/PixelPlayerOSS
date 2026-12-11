package com.lostf1sh.pixelplayeross.data.spotify

import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyResponseParser
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyArtist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPage
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifySearchResults
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spotify's catalogue: what the signed-in account can search for and open, as opposed to what
 * it has saved. Nothing here is cached; every call asks Spotify.
 */
@Singleton
class SpotifyCatalog @Inject constructor(
    private val session: SpotifySession
) {
    /**
     * One page of results for [query]. Spotify returns at most
     * [SpotifyEndpoints.SEARCH_PAGE_SIZE] of each type per request; ask again with a larger
     * [offset] for more.
     */
    suspend fun search(
        query: String,
        types: Collection<SpotifySearchType> = SpotifySearchType.entries,
        offset: Int = 0
    ): Result<SpotifySearchResults> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || types.isEmpty()) return Result.success(SpotifySearchResults())
        return session.authorizedRequest("GET", SpotifyEndpoints.search(trimmed, types, offset))
            .map(SpotifyResponseParser::parseSearchResults)
    }

    suspend fun album(id: String): Result<SpotifyAlbum> =
        session.authorizedRequest("GET", SpotifyEndpoints.album(id)).mapCatching { json ->
            SpotifyResponseParser.parseAlbum(json) ?: throw SpotifyNotFoundException(null)
        }

    /**
     * One track, with the album and artist it belongs to. A song the app holds only by its
     * URI, such as one restored from the play history, does not say which those are.
     */
    suspend fun track(id: String): Result<SpotifyTrack> =
        session.authorizedRequest("GET", SpotifyEndpoints.track(id)).mapCatching { json ->
            SpotifyResponseParser.parseTrack(json) ?: throw SpotifyNotFoundException(null)
        }

    /** Every track of [album], in album order. */
    suspend fun albumTracks(album: SpotifyAlbum): Result<List<SpotifyTrack>> =
        allPages(SpotifyEndpoints.albumTracks(album.id)) { json ->
            SpotifyResponseParser.parseAlbumTracksPage(json, album)
        }

    suspend fun artist(id: String): Result<SpotifyArtist> =
        session.authorizedRequest("GET", SpotifyEndpoints.artist(id)).mapCatching { json ->
            SpotifyResponseParser.parseArtist(json) ?: throw SpotifyNotFoundException(null)
        }

    /** The albums and singles [artistId] has released, as far as [MAX_PAGES] pages go. */
    suspend fun artistAlbums(artistId: String): Result<List<SpotifyAlbum>> =
        allPages(SpotifyEndpoints.artistAlbums(artistId), SpotifyResponseParser::parseAlbumsPage)

    /**
     * Follows a paged listing from [firstUrl] to its end. A page that fails fails the whole
     * listing: half an album shown as if it were all of it would be worse than an error.
     */
    private suspend fun <T> allPages(firstUrl: String, parse: (JSONObject) -> SpotifyPage<T>): Result<List<T>> {
        val items = ArrayList<T>()
        var url: String? = firstUrl
        var pages = 0
        try {
            while (url != null && pages < MAX_PAGES) {
                val page = parse(session.authorizedRequest("GET", url).getOrThrow())
                items += page.items
                url = page.nextUrl
                pages++
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }
        return Result.success(items)
    }

    private companion object {
        /** Enough for a 1,000-track box set or a 200-release discography; stops a runaway. */
        const val MAX_PAGES = 20
    }
}
