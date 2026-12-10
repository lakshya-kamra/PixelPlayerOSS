package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.database.SpotifyDao
import com.lostf1sh.pixelplayeross.data.database.SpotifyPlaylistEntity
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity.Companion.LIKED_COLLECTION_ID
import com.lostf1sh.pixelplayeross.data.database.toEntity
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.jupiter.api.Test

class SpotifyLibraryEditorTest {

    private data class Request(val method: String, val url: String, val body: JSONObject?)

    private class FakeSession(override val hasLibraryEditScopes: Boolean = true) : SpotifySession {
        val requests = mutableListOf<Request>()
        var respond: (Request) -> Result<JSONObject> = { Result.success(JSONObject()) }

        override val userId: String = "me"
        override val displayName: String = "Me"

        override suspend fun authorizedRequest(method: String, url: String, jsonBody: JSONObject?): Result<JSONObject> {
            val request = Request(method, url, jsonBody)
            requests += request
            return respond(request)
        }
    }

    private val dao = mockk<SpotifyDao>(relaxed = true)

    private fun track(id: String, isLocal: Boolean = false) = SpotifyTrack(
        id = id,
        uri = if (isLocal) "spotify:local:a:b:$id:100" else "spotify:track:$id",
        title = "Song $id",
        artist = "Artist",
        album = "Album",
        albumId = "album-1",
        imageUrl = "https://i.scdn.co/image/$id",
        durationMs = 200_000,
        trackNumber = 1,
        discNumber = 1,
        year = 2020,
        addedAt = 0L,
        isLocal = isLocal,
        isPlayable = true
    )

    private fun urisOf(request: Request): List<String> =
        request.url.toHttpUrl().queryParameter("uris").orEmpty().split(",")

    @Test
    fun `liking a song saves it on Spotify and puts it first in Liked Songs`() = runTest {
        val session = FakeSession()
        coEvery { dao.countTrack(LIKED_COLLECTION_ID, "spotify:track:t1") } returns 0
        coEvery { dao.getMinPosition(LIKED_COLLECTION_ID) } returns 0
        val inserted = slot<List<SpotifyTrackEntity>>()
        coEvery { dao.insertTracks(capture(inserted)) } returns Unit

        val result = SpotifyLibraryEditor(session, dao).setLiked(track("t1"), liked = true)

        assertThat(result.isSuccess).isTrue()
        val request = session.requests.single()
        assertThat(request.method).isEqualTo("PUT")
        assertThat(request.url.toHttpUrl().encodedPath).isEqualTo("/v1/me/library")
        assertThat(urisOf(request)).containsExactly("spotify:track:t1")
        val row = inserted.captured.single()
        assertThat(row.collectionId).isEqualTo(LIKED_COLLECTION_ID)
        assertThat(row.uri).isEqualTo("spotify:track:t1")
        // Liked Songs is newest first, so the new row sorts ahead of the current first one.
        assertThat(row.position).isEqualTo(-1)
        assertThat(row.addedAt).isGreaterThan(0L)
    }

    @Test
    fun `liking a song that is already liked adds no second copy`() = runTest {
        val session = FakeSession()
        coEvery { dao.countTrack(LIKED_COLLECTION_ID, "spotify:track:t1") } returns 1

        val result = SpotifyLibraryEditor(session, dao).setLiked(track("t1"), liked = true)

        assertThat(result.isSuccess).isTrue()
        coVerify(exactly = 0) { dao.insertTracks(any()) }
    }

    @Test
    fun `unliking a song removes it from Spotify and from Liked Songs`() = runTest {
        val session = FakeSession()
        coEvery { dao.getTracksByUri(LIKED_COLLECTION_ID, "spotify:track:t1") } returns
            listOf(track("t1").toEntity(LIKED_COLLECTION_ID, 3))

        val result = SpotifyLibraryEditor(session, dao).setLiked(track("t1"), liked = false)

        assertThat(result.isSuccess).isTrue()
        val request = session.requests.single()
        assertThat(request.method).isEqualTo("DELETE")
        assertThat(urisOf(request)).containsExactly("spotify:track:t1")
        coVerify(exactly = 1) { dao.deleteTrackByUri(LIKED_COLLECTION_ID, "spotify:track:t1") }
    }

    @Test
    fun `a like Spotify refuses is undone locally`() = runTest {
        val session = FakeSession()
        session.respond = { Result.failure(SpotifyApiException(500, "boom")) }
        coEvery { dao.countTrack(LIKED_COLLECTION_ID, "spotify:track:t1") } returns 0
        coEvery { dao.getMinPosition(LIKED_COLLECTION_ID) } returns 5

        val result = SpotifyLibraryEditor(session, dao).setLiked(track("t1"), liked = true)

        assertThat(result.isFailure).isTrue()
        coVerify(exactly = 1) { dao.insertTracks(any()) }
        coVerify(exactly = 1) { dao.deleteTrackByUri(LIKED_COLLECTION_ID, "spotify:track:t1") }
    }

    @Test
    fun `an unlike Spotify refuses puts the song back where it was`() = runTest {
        val session = FakeSession()
        session.respond = { Result.failure(SpotifyApiException(500, "boom")) }
        val existing = track("t1").toEntity(LIKED_COLLECTION_ID, 7)
        coEvery { dao.getTracksByUri(LIKED_COLLECTION_ID, "spotify:track:t1") } returns listOf(existing)

        val result = SpotifyLibraryEditor(session, dao).setLiked(track("t1"), liked = false)

        assertThat(result.isFailure).isTrue()
        coVerify(exactly = 1) { dao.deleteTrackByUri(LIKED_COLLECTION_ID, "spotify:track:t1") }
        coVerify(exactly = 1) { dao.insertTracks(listOf(existing)) }
    }

    @Test
    fun `without permission to edit nothing changes and reconnecting is asked for`() = runTest {
        val session = FakeSession(hasLibraryEditScopes = false)
        val editor = SpotifyLibraryEditor(session, dao)

        val like = editor.setLiked(track("t1"), liked = true)
        val add = editor.addToPlaylist("p1", listOf(track("t1")))
        val create = editor.createPlaylist("Gym")

        assertThat(like.exceptionOrNull()).isInstanceOf(SpotifyEditNotAllowedException::class.java)
        assertThat(add.exceptionOrNull()).isInstanceOf(SpotifyEditNotAllowedException::class.java)
        assertThat(create.exceptionOrNull()).isInstanceOf(SpotifyEditNotAllowedException::class.java)
        assertThat(session.requests).isEmpty()
        coVerify(exactly = 0) { dao.insertTracks(any()) }
        coVerify(exactly = 0) { dao.insertPlaylists(any()) }
    }

    @Test
    fun `local files cannot be liked`() = runTest {
        val session = FakeSession()

        val result = SpotifyLibraryEditor(session, dao).setLiked(track("x", isLocal = true), liked = true)

        assertThat(result.isFailure).isTrue()
        assertThat(session.requests).isEmpty()
    }

    @Test
    fun `adding songs to a playlist appends them and records the new version`() = runTest {
        val session = FakeSession()
        session.respond = { Result.success(JSONObject("""{"snapshot_id": "v2"}""")) }
        coEvery { dao.getMaxPosition("p1") } returns 4
        coEvery { dao.getTrackCountOnce("p1") } returns 7
        val inserted = slot<List<SpotifyTrackEntity>>()
        coEvery { dao.insertTracks(capture(inserted)) } returns Unit

        val result = SpotifyLibraryEditor(session, dao).addToPlaylist("p1", listOf(track("a"), track("b")))

        assertThat(result.getOrNull()).isEqualTo(2)
        val request = session.requests.single()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.url).isEqualTo("https://api.spotify.com/v1/playlists/p1/items")
        assertThat(request.body!!.getJSONArray("uris").join(",")).isEqualTo("\"spotify:track:a\",\"spotify:track:b\"")
        assertThat(inserted.captured.map { it.position }).containsExactly(5, 6).inOrder()
        assertThat(inserted.captured.map { it.collectionId }.distinct()).containsExactly("p1")
        coVerify(exactly = 1) { dao.updatePlaylistContents("p1", 7, "v2") }
    }

    @Test
    fun `local files are left out when adding to a playlist`() = runTest {
        val session = FakeSession()
        coEvery { dao.getMaxPosition("p1") } returns null

        val result = SpotifyLibraryEditor(session, dao)
            .addToPlaylist("p1", listOf(track("local", isLocal = true), track("a")))

        assertThat(result.getOrNull()).isEqualTo(1)
        assertThat(session.requests.single().body!!.getJSONArray("uris").length()).isEqualTo(1)
    }

    @Test
    fun `adding nothing playable asks Spotify for nothing`() = runTest {
        val session = FakeSession()

        val result = SpotifyLibraryEditor(session, dao).addToPlaylist("p1", listOf(track("x", isLocal = true)))

        assertThat(result.getOrNull()).isEqualTo(0)
        assertThat(session.requests).isEmpty()
    }

    @Test
    fun `more than a hundred songs are added in batches Spotify accepts`() = runTest {
        val session = FakeSession()
        coEvery { dao.getMaxPosition("p1") } returns null

        val result = SpotifyLibraryEditor(session, dao).addToPlaylist("p1", (1..150).map { track("t$it") })

        assertThat(result.getOrNull()).isEqualTo(150)
        assertThat(session.requests.map { it.body!!.getJSONArray("uris").length() })
            .containsExactly(100, 50).inOrder()
    }

    @Test
    fun `removing a song from a playlist removes every copy of it`() = runTest {
        val session = FakeSession()
        session.respond = { Result.success(JSONObject("""{"snapshot_id": "v3"}""")) }
        coEvery { dao.getTrackCountOnce("p1") } returns 4

        val result = SpotifyLibraryEditor(session, dao).removeFromPlaylist("p1", "spotify:track:a")

        assertThat(result.isSuccess).isTrue()
        val request = session.requests.single()
        assertThat(request.method).isEqualTo("DELETE")
        assertThat(request.url).isEqualTo("https://api.spotify.com/v1/playlists/p1/items")
        assertThat(request.body!!.getJSONArray("items").getJSONObject(0).getString("uri"))
            .isEqualTo("spotify:track:a")
        coVerify(exactly = 1) { dao.deleteTrackByUri("p1", "spotify:track:a") }
        coVerify(exactly = 1) { dao.updatePlaylistContents("p1", 4, "v3") }
    }

    @Test
    fun `a removal Spotify refuses leaves the playlist as it was`() = runTest {
        val session = FakeSession()
        session.respond = { Result.failure(SpotifyForbiddenException()) }

        val result = SpotifyLibraryEditor(session, dao).removeFromPlaylist("p1", "spotify:track:a")

        assertThat(result.isFailure).isTrue()
        coVerify(exactly = 0) { dao.deleteTrackByUri(any(), any()) }
    }

    @Test
    fun `a new playlist goes to the top of the list, owned and empty`() = runTest {
        val session = FakeSession()
        session.respond = {
            Result.success(
                JSONObject(
                    """{"id": "new1", "name": "Gym", "snapshot_id": "s0",
                        "owner": {"id": "me", "display_name": "Me"}}"""
                )
            )
        }
        coEvery { dao.getMinPlaylistSortIndex() } returns 0
        val inserted = slot<List<SpotifyPlaylistEntity>>()
        coEvery { dao.insertPlaylists(capture(inserted)) } returns Unit

        val result = SpotifyLibraryEditor(session, dao).createPlaylist("  Gym ")

        val request = session.requests.single()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.url).isEqualTo("https://api.spotify.com/v1/me/playlists")
        assertThat(request.body!!.getString("name")).isEqualTo("Gym")
        val playlist = inserted.captured.single()
        assertThat(result.getOrNull()).isEqualTo(playlist)
        assertThat(playlist.id).isEqualTo("new1")
        assertThat(playlist.name).isEqualTo("Gym")
        assertThat(playlist.sortIndex).isEqualTo(-1)
        assertThat(playlist.isReadable).isTrue()
        assertThat(playlist.trackCount).isEqualTo(0)
        // Nothing to fetch for an empty playlist: its (empty) contents are already current.
        assertThat(playlist.syncedSnapshotId).isEqualTo("s0")
    }

    @Test
    fun `a blank playlist name is refused before asking Spotify`() = runTest {
        val session = FakeSession()
        val editor = SpotifyLibraryEditor(session, dao)

        assertThat(editor.createPlaylist("   ").isFailure).isTrue()
        assertThat(editor.renamePlaylist("p1", "").isFailure).isTrue()
        assertThat(session.requests).isEmpty()
    }

    @Test
    fun `renaming a playlist renames it on Spotify and in the cache`() = runTest {
        val session = FakeSession()

        val result = SpotifyLibraryEditor(session, dao).renamePlaylist("p1", " Road Trip ")

        assertThat(result.isSuccess).isTrue()
        val request = session.requests.single()
        assertThat(request.method).isEqualTo("PUT")
        assertThat(request.url).isEqualTo("https://api.spotify.com/v1/playlists/p1")
        assertThat(request.body!!.getString("name")).isEqualTo("Road Trip")
        coVerify(exactly = 1) { dao.renamePlaylist("p1", "Road Trip") }
    }

    @Test
    fun `deleting a playlist takes it out of the library with its songs`() = runTest {
        val session = FakeSession()

        val result = SpotifyLibraryEditor(session, dao).deletePlaylist("p1")

        assertThat(result.isSuccess).isTrue()
        val request = session.requests.single()
        // Spotify has no delete; a playlist leaves the library by being unfollowed.
        assertThat(request.method).isEqualTo("DELETE")
        assertThat(request.url.toHttpUrl().encodedPath).isEqualTo("/v1/me/library")
        assertThat(urisOf(request)).containsExactly("spotify:playlist:p1")
        coVerify(exactly = 1) { dao.deletePlaylistWithTracks("p1") }
    }

    @Test
    fun `a delete Spotify refuses keeps the playlist`() = runTest {
        val session = FakeSession()
        session.respond = { Result.failure(SpotifyApiException(500, "boom")) }

        val result = SpotifyLibraryEditor(session, dao).deletePlaylist("p1")

        assertThat(result.isFailure).isTrue()
        coVerify(exactly = 0) { dao.deletePlaylistWithTracks(any()) }
    }
}
