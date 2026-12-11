package com.lostf1sh.pixelplayeross.data.network.spotify

import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class SpotifyCatalogParserTest {

    private val albumImages = """
        [
          {"url": "https://i.scdn.co/image/large", "width": 640, "height": 640},
          {"url": "https://i.scdn.co/image/small", "width": 64, "height": 64}
        ]
    """.trimIndent()

    private fun albumJson(id: String = "album-1", name: String = "The Album") = """
        {
          "id": "$id",
          "uri": "spotify:album:$id",
          "type": "album",
          "album_type": "single",
          "name": "$name",
          "release_date": "2021-11-05",
          "total_tracks": 12,
          "artists": [{"id": "a1", "name": "First"}, {"id": "a2", "name": "Second"}],
          "images": $albumImages
        }
    """.trimIndent()

    private fun trackJson(id: String = "track-1", name: String = "Song") = """
        {
          "id": "$id",
          "uri": "spotify:track:$id",
          "type": "track",
          "name": "$name",
          "duration_ms": 215000,
          "track_number": 4,
          "disc_number": 1,
          "artists": [{"id": "a1", "name": "First"}],
          "album": ${albumJson()}
        }
    """.trimIndent()

    @Test
    fun `search results map every requested type`() {
        val results = SpotifyResponseParser.parseSearchResults(
            JSONObject(
                """
                {
                  "tracks": {"total": 900, "next": null, "items": [${trackJson()}]},
                  "albums": {"total": 40, "next": null, "items": [${albumJson()}]},
                  "artists": {"total": 3, "next": null, "items": [
                    {"id": "a1", "uri": "spotify:artist:a1", "name": "First",
                     "genres": ["indie pop", "bedroom pop"], "images": $albumImages}
                  ]},
                  "playlists": {"total": 7, "next": null, "items": [
                    {"id": "p1", "name": "Road Trip", "snapshot_id": "s1",
                     "owner": {"id": "someone", "display_name": "Someone"},
                     "images": [{"url": "https://mosaic.scdn.co/p1"}]}
                  ]}
                }
                """.trimIndent()
            )
        )

        assertThat(results.tracks.single().uri).isEqualTo("spotify:track:track-1")
        assertThat(results.tracks.single().album).isEqualTo("The Album")

        val album = results.albums.single()
        assertThat(album.id).isEqualTo("album-1")
        assertThat(album.uri).isEqualTo("spotify:album:album-1")
        assertThat(album.name).isEqualTo("The Album")
        assertThat(album.artist).isEqualTo("First, Second")
        assertThat(album.imageUrl).isEqualTo("https://i.scdn.co/image/large")
        assertThat(album.year).isEqualTo(2021)
        assertThat(album.totalTracks).isEqualTo(12)
        assertThat(album.albumType).isEqualTo("single")

        val artist = results.artists.single()
        assertThat(artist.id).isEqualTo("a1")
        assertThat(artist.uri).isEqualTo("spotify:artist:a1")
        assertThat(artist.name).isEqualTo("First")
        assertThat(artist.imageUrl).isEqualTo("https://i.scdn.co/image/large")
        assertThat(artist.genres).containsExactly("indie pop", "bedroom pop").inOrder()

        val playlist = results.playlists.single()
        assertThat(playlist.id).isEqualTo("p1")
        assertThat(playlist.name).isEqualTo("Road Trip")
        assertThat(playlist.ownerName).isEqualTo("Someone")
    }

    @Test
    fun `search results skip the null entries Spotify leaves in a page`() {
        val results = SpotifyResponseParser.parseSearchResults(
            JSONObject(
                """
                {
                  "playlists": {"items": [null, {"id": "p1", "name": "Kept"}, null]},
                  "tracks": {"items": [null, ${trackJson()}]}
                }
                """.trimIndent()
            )
        )

        assertThat(results.playlists.map { it.id }).containsExactly("p1")
        assertThat(results.tracks.map { it.id }).containsExactly("track-1")
    }

    @Test
    fun `search results say whether Spotify has another page`() {
        val more = SpotifyResponseParser.parseSearchResults(
            JSONObject(
                """{"tracks": {"next": "https://api.spotify.com/v1/search?offset=10", "items": [${trackJson()}]},
                    "albums": {"next": null, "items": []}}"""
            )
        )
        val last = SpotifyResponseParser.parseSearchResults(
            JSONObject("""{"tracks": {"next": null, "items": [${trackJson()}]}}""")
        )

        assertThat(more.hasMore).isTrue()
        assertThat(last.hasMore).isFalse()
    }

    @Test
    fun `a track keeps the id of its first artist`() {
        val track = SpotifyResponseParser.parseTrack(JSONObject(trackJson()))

        assertThat(track?.artistId).isEqualTo("a1")
    }

    @Test
    fun `search results for a type that was not requested are empty`() {
        val results = SpotifyResponseParser.parseSearchResults(
            JSONObject("""{"tracks": {"items": [${trackJson()}]}}""")
        )

        assertThat(results.albums).isEmpty()
        assertThat(results.artists).isEmpty()
        assertThat(results.playlists).isEmpty()
        assertThat(results.isEmpty).isFalse()
    }

    @Test
    fun `search results with nothing in them report empty`() {
        val results = SpotifyResponseParser.parseSearchResults(
            JSONObject("""{"tracks": {"items": []}, "albums": {"items": []}}""")
        )

        assertThat(results.isEmpty).isTrue()
    }

    @Test
    fun `album tracks take their album details from the album they belong to`() {
        // GET /albums/{id}/tracks returns tracks without an album object.
        val album = SpotifyResponseParser.parseAlbum(JSONObject(albumJson()))!!
        val page = SpotifyResponseParser.parseAlbumTracksPage(
            JSONObject(
                """
                {
                  "total": 2,
                  "next": null,
                  "items": [
                    {"id": "t1", "uri": "spotify:track:t1", "type": "track", "name": "One",
                     "duration_ms": 1000, "track_number": 1, "disc_number": 1,
                     "artists": [{"name": "First"}]},
                    {"id": "t2", "uri": "spotify:track:t2", "type": "track", "name": "Two",
                     "duration_ms": 2000, "track_number": 2, "disc_number": 1,
                     "artists": [{"name": "First"}, {"name": "Guest"}]}
                  ]
                }
                """.trimIndent()
            ),
            album
        )

        assertThat(page.items.map { it.title }).containsExactly("One", "Two").inOrder()
        assertThat(page.items.map { it.album }.distinct()).containsExactly("The Album")
        assertThat(page.items.map { it.albumId }.distinct()).containsExactly("album-1")
        assertThat(page.items.map { it.imageUrl }.distinct())
            .containsExactly("https://i.scdn.co/image/large")
        assertThat(page.items.map { it.year }.distinct()).containsExactly(2021)
        assertThat(page.items[1].artist).isEqualTo("First, Guest")
    }

    @Test
    fun `an artist's albums page maps each album`() {
        val page = SpotifyResponseParser.parseAlbumsPage(
            JSONObject(
                """
                {
                  "total": 31,
                  "next": "https://api.spotify.com/v1/artists/a1/albums?offset=10&limit=10",
                  "items": [${albumJson("album-1", "First LP")}, ${albumJson("album-2", "Second LP")}]
                }
                """.trimIndent()
            )
        )

        assertThat(page.total).isEqualTo(31)
        assertThat(page.nextUrl).isEqualTo("https://api.spotify.com/v1/artists/a1/albums?offset=10&limit=10")
        assertThat(page.items.map { it.name }).containsExactly("First LP", "Second LP").inOrder()
    }

    @Test
    fun `an artist without pictures or genres still parses`() {
        val artist = SpotifyResponseParser.parseArtist(
            JSONObject("""{"id": "a9", "name": "Bare", "images": []}""")
        )!!

        assertThat(artist.uri).isEqualTo("spotify:artist:a9")
        assertThat(artist.imageUrl).isNull()
        assertThat(artist.genres).isEmpty()
    }

    @Test
    fun `a response body that is a JSON array is kept instead of being dropped`() {
        // GET /me/library/contains answers with a bare array, not an object.
        val json = SpotifyResponseParser.parseResponseBody("[false, true, true]")

        assertThat(SpotifyResponseParser.parseContains(json))
            .containsExactly(false, true, true).inOrder()
    }

    @Test
    fun `an object response body parses as itself and an empty one as nothing`() {
        assertThat(SpotifyResponseParser.parseResponseBody("""{"snapshot_id": "abc"}""").getString("snapshot_id"))
            .isEqualTo("abc")
        assertThat(SpotifyResponseParser.parseResponseBody("").length()).isEqualTo(0)
        assertThat(SpotifyResponseParser.parseResponseBody("not json").length()).isEqualTo(0)
        assertThat(SpotifyResponseParser.parseContains(SpotifyResponseParser.parseResponseBody(""))).isEmpty()
    }

    @Test
    fun `a playlist change reports the new snapshot id`() {
        assertThat(SpotifyResponseParser.parseSnapshotId(JSONObject("""{"snapshot_id": "v2"}""")))
            .isEqualTo("v2")
        assertThat(SpotifyResponseParser.parseSnapshotId(JSONObject("{}"))).isNull()
    }

    @Test
    fun `playback snapshot carries shuffle, repeat and the whole playing track`() {
        val snapshot = SpotifyResponseParser.parsePlaybackSnapshot(
            JSONObject(
                """
                {
                  "is_playing": true,
                  "progress_ms": 42000,
                  "shuffle_state": true,
                  "repeat_state": "context",
                  "device": {"id": "dev-1"},
                  "item": ${trackJson("playing", "Now Playing")}
                }
                """.trimIndent()
            )
        )!!

        assertThat(snapshot.shuffle).isTrue()
        assertThat(snapshot.repeatState).isEqualTo("context")
        assertThat(snapshot.trackUri).isEqualTo("spotify:track:playing")
        assertThat(snapshot.track?.title).isEqualTo("Now Playing")
        assertThat(snapshot.track?.imageUrl).isEqualTo("https://i.scdn.co/image/large")
        assertThat(snapshot.track?.durationMs).isEqualTo(215000)
    }

    @Test
    fun `the upcoming queue lists the tracks Spotify will play next, in order`() {
        val upcoming = SpotifyResponseParser.parseUpcomingQueue(
            JSONObject(
                """
                {
                  "currently_playing": ${trackJson("now", "Now")},
                  "queue": [
                    ${trackJson("n1", "Next One")},
                    {"id": "e1", "uri": "spotify:episode:e1", "type": "episode", "name": "A Podcast"},
                    ${trackJson("n2", "Next Two")}
                  ]
                }
                """.trimIndent()
            )
        )

        // Episodes are not shown; the playing track is not part of what is upcoming.
        assertThat(upcoming.map { it.title }).containsExactly("Next One", "Next Two").inOrder()
    }

    @Test
    fun `an empty reply has nothing upcoming`() {
        assertThat(SpotifyResponseParser.parseUpcomingQueue(JSONObject("{}"))).isEmpty()
    }

    @Test
    fun `playback snapshot of a podcast episode has no track to show`() {
        val snapshot = SpotifyResponseParser.parsePlaybackSnapshot(
            JSONObject(
                """
                {
                  "is_playing": true,
                  "progress_ms": 10,
                  "item": {"id": "e1", "uri": "spotify:episode:e1", "type": "episode", "name": "Ep"}
                }
                """.trimIndent()
            )
        )!!

        assertThat(snapshot.trackUri).isEqualTo("spotify:episode:e1")
        assertThat(snapshot.track).isNull()
        assertThat(snapshot.shuffle).isFalse()
        assertThat(snapshot.repeatState).isEqualTo("off")
    }
}
