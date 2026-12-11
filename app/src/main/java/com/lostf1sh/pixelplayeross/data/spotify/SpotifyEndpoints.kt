package com.lostf1sh.pixelplayeross.data.spotify

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

/** The kinds of thing `GET /search` can be asked for. */
enum class SpotifySearchType(val apiName: String) {
    TRACK("track"),
    ALBUM("album"),
    ARTIST("artist"),
    PLAYLIST("playlist")
}

/**
 * Addresses of the Web API endpoints this app calls, as they stand after the February 2026
 * changes: saving and removing goes through `/me/library` with URIs, playlist contents live
 * under `/items`, and a search page holds ten results at most.
 */
object SpotifyEndpoints {
    /** The most `GET /search` returns per type in one request. */
    const val SEARCH_PAGE_SIZE = 10

    /** The most URIs `/me/library` and `/me/library/contains` take in one request. */
    const val LIBRARY_BATCH_SIZE = 40

    /** The most items a playlist add or remove takes in one request. */
    const val PLAYLIST_BATCH_SIZE = 100

    const val PAGE_SIZE = 50

    const val MY_PLAYLISTS = "${SpotifyAuthConfig.API_BASE_URL}/me/playlists"

    private fun base(): HttpUrl.Builder = SpotifyAuthConfig.API_BASE_URL.toHttpUrl().newBuilder()

    fun search(query: String, types: Collection<SpotifySearchType>, offset: Int = 0): String =
        base().addPathSegment("search")
            .addQueryParameter("q", query)
            .addQueryParameter("type", types.joinToString(",") { it.apiName })
            .addQueryParameter("limit", SEARCH_PAGE_SIZE.toString())
            .addQueryParameter("offset", offset.coerceAtLeast(0).toString())
            .build().toString()

    /** `PUT` saves [uris] to the library, `DELETE` removes them. */
    fun library(uris: List<String>): String =
        base().addPathSegments("me/library")
            .addQueryParameter("uris", uris.joinToString(","))
            .build().toString()

    fun libraryContains(uris: List<String>): String =
        base().addPathSegments("me/library/contains")
            .addQueryParameter("uris", uris.joinToString(","))
            .build().toString()

    fun album(id: String): String = base().addPathSegment("albums").addPathSegment(id).build().toString()

    fun track(id: String): String = base().addPathSegment("tracks").addPathSegment(id).build().toString()

    fun albumTracks(id: String): String =
        base().addPathSegment("albums").addPathSegment(id).addPathSegment("tracks")
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .build().toString()

    fun artist(id: String): String = base().addPathSegment("artists").addPathSegment(id).build().toString()

    fun artistAlbums(id: String): String =
        base().addPathSegment("artists").addPathSegment(id).addPathSegment("albums")
            .addQueryParameter("include_groups", "album,single")
            .addQueryParameter("limit", SEARCH_PAGE_SIZE.toString())
            .build().toString()

    fun playlist(id: String): String = base().addPathSegment("playlists").addPathSegment(id).build().toString()

    fun playlistItems(id: String): String =
        base().addPathSegment("playlists").addPathSegment(id).addPathSegment("items").build().toString()

    /** Body of `POST /playlists/{id}/items`: the tracks to append, in order. */
    fun addItemsBody(uris: List<String>): JSONObject = JSONObject().put("uris", JSONArray(uris))

    /**
     * Body of `DELETE /playlists/{id}/items`. Spotify removes every occurrence of each URI. The
     * field is `items` since February 2026; it used to be `tracks`.
     */
    fun removeItemsBody(uris: List<String>): JSONObject =
        JSONObject().put("items", JSONArray(uris.map { JSONObject().put("uri", it) }))

    /** Body of `POST /me/playlists`. New playlists start private, as they do in Spotify. */
    fun createPlaylistBody(name: String): JSONObject =
        JSONObject().put("name", name.trim()).put("public", false)

    /** Body of `PUT /playlists/{id}` for a rename. */
    fun renamePlaylistBody(name: String): JSONObject = JSONObject().put("name", name.trim())
}

private const val SPOTIFY_TRACK_URI_PREFIX = "spotify:track:"

/**
 * Whether [uri] names a track in Spotify's catalogue. Local files in a Spotify playlist
 * (`spotify:local:`) and podcast episodes are not: Spotify cannot be told to play the former
 * through the Web API, and this app does not handle the latter.
 */
fun isSpotifyTrackUri(uri: String?): Boolean =
    uri != null && uri.length > SPOTIFY_TRACK_URI_PREFIX.length && uri.startsWith(SPOTIFY_TRACK_URI_PREFIX)
