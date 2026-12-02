package com.lostf1sh.pixelplayeross.data.network.spotify

import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class SpotifyResponseParserTest {

    private fun trackJson(
        id: String = "track-1",
        type: String = "track",
        name: String = "Song"
    ) = """
        {
          "id": "$id",
          "uri": "spotify:$type:$id",
          "type": "$type",
          "name": "$name",
          "duration_ms": 215000,
          "track_number": 4,
          "disc_number": 1,
          "is_local": false,
          "artists": [{"id": "a1", "name": "First"}, {"id": "a2", "name": "Second"}],
          "album": {
            "id": "album-1",
            "name": "The Album",
            "release_date": "2019-05-17",
            "images": [
              {"url": "https://i.scdn.co/image/large", "width": 640, "height": 640},
              {"url": "https://i.scdn.co/image/medium", "width": 300, "height": 300},
              {"url": "https://i.scdn.co/image/small", "width": 64, "height": 64}
            ]
          }
        }
    """.trimIndent()

    @Test
    fun `saved tracks page maps each track and its saved time`() {
        val page = SpotifyResponseParser.parseSavedTracksPage(
            JSONObject(
                """
                {
                  "total": 120,
                  "next": "https://api.spotify.com/v1/me/tracks?offset=50&limit=50",
                  "items": [{"added_at": "2024-03-01T10:15:30Z", "track": ${trackJson()}}]
                }
                """.trimIndent()
            )
        )

        assertThat(page.total).isEqualTo(120)
        assertThat(page.rawItemCount).isEqualTo(1)
        assertThat(page.nextUrl).isEqualTo("https://api.spotify.com/v1/me/tracks?offset=50&limit=50")
        val track = page.items.single()
        assertThat(track.id).isEqualTo("track-1")
        assertThat(track.uri).isEqualTo("spotify:track:track-1")
        assertThat(track.title).isEqualTo("Song")
        assertThat(track.artist).isEqualTo("First, Second")
        assertThat(track.album).isEqualTo("The Album")
        assertThat(track.albumId).isEqualTo("album-1")
        assertThat(track.durationMs).isEqualTo(215000L)
        assertThat(track.trackNumber).isEqualTo(4)
        assertThat(track.discNumber).isEqualTo(1)
        assertThat(track.year).isEqualTo(2019)
        assertThat(track.addedAt).isEqualTo(1709288130000L)
        assertThat(track.isLocal).isFalse()
        assertThat(track.isPlayable).isTrue()
    }

    @Test
    fun `the smallest cover that is large enough is chosen`() {
        val track = SpotifyResponseParser.parseTrack(JSONObject(trackJson()))

        assertThat(track?.imageUrl).isEqualTo("https://i.scdn.co/image/medium")
    }

    @Test
    fun `covers without sizes fall back to the first one`() {
        val playlist = SpotifyResponseParser.parsePlaylist(
            JSONObject(
                """
                {"id": "p1", "name": "Mix",
                 "images": [{"url": "https://mosaic.scdn.co/a", "width": null, "height": null},
                            {"url": "https://mosaic.scdn.co/b", "width": null, "height": null}]}
                """.trimIndent()
            )
        )

        assertThat(playlist?.imageUrl).isEqualTo("https://mosaic.scdn.co/a")
    }

    @Test
    fun `the last page has no next url`() {
        val page = SpotifyResponseParser.parseSavedTracksPage(
            JSONObject("""{"total": 0, "next": null, "items": []}""")
        )

        assertThat(page.nextUrl).isNull()
        assertThat(page.items).isEmpty()
    }

    @Test
    fun `playlist items are read from the item key`() {
        val page = SpotifyResponseParser.parsePlaylistItemsPage(
            JSONObject("""{"total": 1, "items": [{"added_at": null, "item": ${trackJson()}}]}""")
        )

        assertThat(page.items.single().id).isEqualTo("track-1")
        assertThat(page.items.single().addedAt).isEqualTo(0L)
    }

    @Test
    fun `playlist items fall back to the deprecated track key`() {
        val page = SpotifyResponseParser.parsePlaylistItemsPage(
            JSONObject("""{"total": 1, "items": [{"track": ${trackJson(id = "legacy")}}]}""")
        )

        assertThat(page.items.single().id).isEqualTo("legacy")
    }

    @Test
    fun `episodes and removed entries are dropped but still counted as raw`() {
        val page = SpotifyResponseParser.parsePlaylistItemsPage(
            JSONObject(
                """
                {"total": 4, "items": [
                  {"item": ${trackJson(id = "kept")}},
                  {"item": ${trackJson(id = "ep", type = "episode")}},
                  {"item": null},
                  null
                ]}
                """.trimIndent()
            )
        )

        assertThat(page.items.map { it.id }).containsExactly("kept")
        assertThat(page.rawItemCount).isEqualTo(4)
    }

    @Test
    fun `local files without an id are keyed by their uri`() {
        val track = SpotifyResponseParser.parseTrack(
            JSONObject(
                """
                {"id": null, "uri": "spotify:local:Artist:Album:Title:200", "type": "track",
                 "name": "Title", "is_local": true, "duration_ms": 200000,
                 "artists": [{"name": "Artist"}], "album": {"name": "Album", "images": []}}
                """.trimIndent()
            )
        )

        assertThat(track?.id).isEqualTo("spotify:local:Artist:Album:Title:200")
        assertThat(track?.isLocal).isTrue()
        assertThat(track?.imageUrl).isNull()
        assertThat(track?.albumId).isNull()
    }

    @Test
    fun `missing artists and album get placeholders`() {
        val track = SpotifyResponseParser.parseTrack(JSONObject("""{"id": "t", "name": "Bare"}"""))

        assertThat(track?.artist).isEqualTo("Unknown Artist")
        assertThat(track?.album).isEqualTo("Unknown Album")
        assertThat(track?.uri).isEqualTo("spotify:track:t")
        assertThat(track?.year).isEqualTo(0)
    }

    @Test
    fun `playlist count is read from items and falls back to tracks`() {
        val current = SpotifyResponseParser.parsePlaylist(
            JSONObject(
                """
                {"id": "p1", "name": "Road trip", "description": null, "collaborative": true,
                 "snapshot_id": "snap-1",
                 "owner": {"id": "me", "display_name": "Me"},
                 "items": {"href": "x", "total": 42}, "tracks": {"href": "x", "total": 7}}
                """.trimIndent()
            )
        )
        val legacy = SpotifyResponseParser.parsePlaylist(
            JSONObject("""{"id": "p2", "name": "Old", "tracks": {"total": 7}}""")
        )

        assertThat(current?.trackCount).isEqualTo(42)
        assertThat(current?.description).isNull()
        assertThat(current?.isCollaborative).isTrue()
        assertThat(current?.snapshotId).isEqualTo("snap-1")
        assertThat(current?.ownerId).isEqualTo("me")
        assertThat(current?.ownerName).isEqualTo("Me")
        assertThat(legacy?.trackCount).isEqualTo(7)
        assertThat(legacy?.ownerId).isNull()
    }

    @Test
    fun `null playlist entries are skipped`() {
        val page = SpotifyResponseParser.parsePlaylistsPage(
            JSONObject("""{"total": 2, "items": [null, {"id": "p1", "name": "Only"}]}""")
        )

        assertThat(page.items.map { it.id }).containsExactly("p1")
    }

    @Test
    fun `tokens are parsed and a refresh without a new refresh token is accepted`() {
        val full = SpotifyResponseParser.parseTokens(
            JSONObject("""{"access_token": "at", "refresh_token": "rt", "expires_in": 3600}""")
        )
        val refreshed = SpotifyResponseParser.parseTokens(
            JSONObject("""{"access_token": "at2", "expires_in": 1800}""")
        )

        assertThat(full?.accessToken).isEqualTo("at")
        assertThat(full?.refreshToken).isEqualTo("rt")
        assertThat(full?.expiresInSeconds).isEqualTo(3600L)
        assertThat(refreshed?.refreshToken).isNull()
        assertThat(SpotifyResponseParser.parseTokens(JSONObject("""{"error": "invalid_grant"}"""))).isNull()
    }

    @Test
    fun `profile needs an id and tolerates a missing display name`() {
        val profile = SpotifyResponseParser.parseProfile(JSONObject("""{"id": "user-1", "display_name": null}"""))

        assertThat(profile?.id).isEqualTo("user-1")
        assertThat(profile?.displayName).isNull()
        assertThat(SpotifyResponseParser.parseProfile(JSONObject("{}"))).isNull()
    }

    @Test
    fun `error text is read from both error shapes`() {
        assertThat(
            SpotifyResponseParser.parseErrorMessage("""{"error": {"status": 403, "message": "Forbidden"}}""")
        ).isEqualTo("Forbidden")
        assertThat(
            SpotifyResponseParser.parseErrorMessage(
                """{"error": "invalid_grant", "error_description": "Refresh token revoked"}"""
            )
        ).isEqualTo("Refresh token revoked")
        assertThat(SpotifyResponseParser.parseErrorMessage("<html>Bad gateway</html>")).isNull()
        assertThat(SpotifyResponseParser.parseTokenErrorCode("""{"error": "invalid_grant"}"""))
            .isEqualTo("invalid_grant")
    }
}
