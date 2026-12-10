package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.jupiter.api.Test

class SpotifyCatalogTest {

    private class FakeSession : SpotifySession {
        val urls = mutableListOf<String>()
        var respond: (String) -> Result<JSONObject> = { Result.success(JSONObject()) }

        override val hasLibraryEditScopes: Boolean = true
        override val userId: String = "me"
        override val displayName: String = "Me"

        override suspend fun authorizedRequest(method: String, url: String, jsonBody: JSONObject?): Result<JSONObject> {
            urls += url
            return respond(url)
        }
    }

    private val album = SpotifyAlbum(
        id = "al1",
        uri = "spotify:album:al1",
        name = "The Album",
        artist = "The Artist",
        imageUrl = "https://i.scdn.co/image/cover",
        year = 2019,
        totalTracks = 3,
        albumType = "album"
    )

    private fun trackJson(id: String) =
        """{"id": "$id", "uri": "spotify:track:$id", "type": "track", "name": "Song $id",
            "duration_ms": 1000, "track_number": 1, "disc_number": 1,
            "artists": [{"name": "The Artist"}]}"""

    @Test
    fun `a search asks for every kind of result and returns what was found`() = runTest {
        val session = FakeSession()
        session.respond = {
            Result.success(JSONObject("""{"tracks": {"items": [${trackJson("t1")}]}}"""))
        }

        val results = SpotifyCatalog(session).search("  daft punk ").getOrThrow()

        val url = session.urls.single().toHttpUrl()
        assertThat(url.encodedPath).isEqualTo("/v1/search")
        assertThat(url.queryParameter("q")).isEqualTo("daft punk")
        assertThat(url.queryParameter("type")).isEqualTo("track,album,artist,playlist")
        assertThat(results.tracks.map { it.uri }).containsExactly("spotify:track:t1")
    }

    @Test
    fun `a blank search finds nothing without asking Spotify`() = runTest {
        val session = FakeSession()

        val results = SpotifyCatalog(session).search("   ").getOrThrow()

        assertThat(results.isEmpty).isTrue()
        assertThat(session.urls).isEmpty()
    }

    @Test
    fun `a failed search is reported, not swallowed`() = runTest {
        val session = FakeSession()
        session.respond = { Result.failure(SpotifyRateLimitException(30)) }

        val result = SpotifyCatalog(session).search("anything")

        assertThat(result.exceptionOrNull()).isInstanceOf(SpotifyRateLimitException::class.java)
    }

    @Test
    fun `an album's tracks are read page by page and carry the album's cover`() = runTest {
        val session = FakeSession()
        val second = "https://api.spotify.com/v1/albums/al1/tracks?offset=50&limit=50"
        session.respond = { url ->
            Result.success(
                if (url == second) JSONObject("""{"items": [${trackJson("t3")}], "next": null}""")
                else JSONObject("""{"items": [${trackJson("t1")}, ${trackJson("t2")}], "next": "$second"}""")
            )
        }

        val tracks = SpotifyCatalog(session).albumTracks(album).getOrThrow()

        assertThat(tracks.map { it.id }).containsExactly("t1", "t2", "t3").inOrder()
        assertThat(tracks.map { it.imageUrl }.distinct()).containsExactly(album.imageUrl)
        assertThat(tracks.map { it.albumId }.distinct()).containsExactly("al1")
        assertThat(session.urls).hasSize(2)
    }

    @Test
    fun `album tracks that fail part way are a failure, not a short album`() = runTest {
        val session = FakeSession()
        var calls = 0
        session.respond = {
            calls++
            if (calls == 1) {
                Result.success(JSONObject("""{"items": [${trackJson("t1")}], "next": "https://api.spotify.com/v1/next"}"""))
            } else {
                Result.failure(SpotifyApiException(500, "boom"))
            }
        }

        assertThat(SpotifyCatalog(session).albumTracks(album).isFailure).isTrue()
    }

    @Test
    fun `an artist's albums come from their discography`() = runTest {
        val session = FakeSession()
        session.respond = {
            Result.success(
                JSONObject("""{"items": [{"id": "al9", "name": "Nine", "artists": [{"name": "The Artist"}]}], "next": null}""")
            )
        }

        val albums = SpotifyCatalog(session).artistAlbums("ar1").getOrThrow()

        assertThat(session.urls.single().toHttpUrl().encodedPath).isEqualTo("/v1/artists/ar1/albums")
        assertThat(albums.map { it.id }).containsExactly("al9")
    }
}
