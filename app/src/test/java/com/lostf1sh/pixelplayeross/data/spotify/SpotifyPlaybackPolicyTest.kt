package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity
import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyResponseParser
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyDevice
import org.json.JSONObject
import org.junit.jupiter.api.Test

class SpotifyPlaybackPolicyTest {

    private fun device(
        id: String,
        name: String,
        type: String = "Smartphone",
        active: Boolean = false,
        restricted: Boolean = false
    ) = SpotifyDevice(id, name, type, active, restricted)

    private fun track(position: Int, local: Boolean = false) = SpotifyTrackEntity(
        collectionId = "c",
        position = position,
        spotifyId = "id$position",
        uri = if (local) "spotify:local:a:b:c:$position" else "spotify:track:id$position",
        title = "Track $position",
        artist = "Artist",
        album = "Album",
        albumId = null,
        imageUrl = null,
        duration = 1000L,
        trackNumber = 1,
        discNumber = 1,
        year = 2020,
        addedAt = 0L,
        isLocal = local,
        isPlayable = true
    )

    @Test
    fun `the active device wins over this phone`() {
        val picked = pickSpotifyDevice(
            listOf(device("phone", "Pixel 9"), device("tv", "Living room", type = "TV", active = true)),
            phoneNames = setOf("Pixel 9")
        )

        assertThat(picked?.id).isEqualTo("tv")
    }

    @Test
    fun `with nothing active this phone is picked by name`() {
        val picked = pickSpotifyDevice(
            listOf(device("other", "Old phone"), device("phone", "pixel 9 ")),
            phoneNames = setOf("Pixel 9", "Google Pixel 9")
        )

        assertThat(picked?.id).isEqualTo("phone")
    }

    @Test
    fun `a lone phone is picked even under another name`() {
        val picked = pickSpotifyDevice(
            listOf(device("laptop", "Laptop", type = "Computer"), device("phone", "Renamed")),
            phoneNames = setOf("Pixel 9")
        )

        assertThat(picked?.id).isEqualTo("phone")
    }

    @Test
    fun `idle speakers, ambiguous phones and restricted devices are never picked`() {
        assertThat(pickSpotifyDevice(listOf(device("s", "Kitchen", type = "Speaker")), setOf("Pixel 9"))).isNull()
        assertThat(
            pickSpotifyDevice(listOf(device("a", "Phone A"), device("b", "Phone B")), setOf("Pixel 9"))
        ).isNull()
        assertThat(
            pickSpotifyDevice(listOf(device("p", "Pixel 9", active = true, restricted = true)), setOf("Pixel 9"))
        ).isNull()
        assertThat(pickSpotifyDevice(emptyList(), setOf("Pixel 9"))).isNull()
    }

    @Test
    fun `short collections are sent whole`() {
        assertThat(spotifyQueueWindow(size = 50, index = 45)).isEqualTo(0 until 50)
        assertThat(spotifyQueueWindow(size = 1, index = 0)).isEqualTo(0 until 1)
        assertThat(spotifyQueueWindow(size = 0, index = 0).isEmpty()).isTrue()
    }

    @Test
    fun `long collections are cut to a window around the tapped track`() {
        assertThat(spotifyQueueWindow(size = 500, index = 300)).isEqualTo(280 until 380)
        assertThat(spotifyQueueWindow(size = 500, index = 5)).isEqualTo(0 until 100)
        assertThat(spotifyQueueWindow(size = 500, index = 499)).isEqualTo(400 until 500)
        assertThat(spotifyQueueWindow(size = 500, index = 9_999)).isEqualTo(400 until 500)
    }

    @Test
    fun `every song Spotify can play is queued and the tapped one keeps its place`() {
        val songs = (0 until 500).map { "spotify:track:id$it" }

        val selection = selectSpotifyPlayable(songs, tappedIndex = 300) { isSpotifyTrackUri(it) }

        assertThat(selection?.items).hasSize(500)
        assertThat(selection?.items?.get(selection.startIndex)).isEqualTo("spotify:track:id300")
    }

    @Test
    fun `local files are left out and a tapped one starts at the next playable track`() {
        val songs = listOf(track(0), track(1, local = true), track(2), track(3)).map { it.uri }

        val afterLocal = selectSpotifyPlayable(songs, tappedIndex = 2) { isSpotifyTrackUri(it) }
        val onLocal = selectSpotifyPlayable(songs, tappedIndex = 1) { isSpotifyTrackUri(it) }

        assertThat(afterLocal?.items).containsExactly(track(0).uri, track(2).uri, track(3).uri).inOrder()
        assertThat(afterLocal?.items?.get(afterLocal.startIndex)).isEqualTo(track(2).uri)
        assertThat(onLocal?.items?.get(onLocal.startIndex)).isEqualTo(track(2).uri)
    }

    @Test
    fun `a list with nothing Spotify can play selects nothing`() {
        val songs = listOf(track(0, local = true).uri, "content://media/external/audio/media/7")

        assertThat(selectSpotifyPlayable(songs, tappedIndex = 0) { isSpotifyTrackUri(it) }).isNull()
        assertThat(selectSpotifyPlayable(emptyList<String>(), tappedIndex = 0) { true }).isNull()
    }

    @Test
    fun `a playing track is located at or after the current index first`() {
        val uris = listOf("a", "b", "a", "c")

        assertThat(locateSpotifyQueueIndex(uris, "a", currentIndex = 0)).isEqualTo(0)
        assertThat(locateSpotifyQueueIndex(uris, "a", currentIndex = 1)).isEqualTo(2)
        assertThat(locateSpotifyQueueIndex(uris, "b", currentIndex = 3)).isEqualTo(1)
        assertThat(locateSpotifyQueueIndex(uris, "zzz", currentIndex = 0)).isNull()
        assertThat(locateSpotifyQueueIndex(uris, null, currentIndex = 0)).isNull()
    }

    @Test
    fun `failures map to what the user can do about them`() {
        assertThat(SpotifyNotFoundException("NO_ACTIVE_DEVICE").toSpotifyPlaybackEvent())
            .isEqualTo(SpotifyPlaybackEvent.NoDevice)
        assertThat(SpotifyForbiddenException("PREMIUM_REQUIRED", "Player command failed").toSpotifyPlaybackEvent())
            .isEqualTo(SpotifyPlaybackEvent.PremiumRequired)
        assertThat(SpotifyForbiddenException(null, "Insufficient client scope").toSpotifyPlaybackEvent())
            .isEqualTo(SpotifyPlaybackEvent.NeedsReconnect)
        assertThat(SpotifyAuthException("expired", requiresLogin = true).toSpotifyPlaybackEvent())
            .isEqualTo(SpotifyPlaybackEvent.NeedsReconnect)
        assertThat(SpotifyApiException(502, "Bad gateway").toSpotifyPlaybackEvent())
            .isEqualTo(SpotifyPlaybackEvent.Failed("Bad gateway"))
    }

    @Test
    fun `devices and playback state are parsed`() {
        val devices = SpotifyResponseParser.parseDevices(
            JSONObject(
                """
                {"devices": [
                  {"id": "abc", "name": "Pixel 9", "type": "Smartphone", "is_active": true, "is_restricted": false},
                  {"id": null, "name": "Ghost", "type": "Speaker"}
                ]}
                """.trimIndent()
            )
        )
        val snapshot = SpotifyResponseParser.parsePlaybackSnapshot(
            JSONObject(
                """
                {"is_playing": true, "progress_ms": 12345, "device": {"id": "abc"},
                 "item": {"uri": "spotify:track:xyz", "duration_ms": 200000}}
                """.trimIndent()
            )
        )

        assertThat(devices).containsExactly(SpotifyDevice("abc", "Pixel 9", "Smartphone", true, false))
        assertThat(snapshot?.isPlaying).isTrue()
        assertThat(snapshot?.progressMs).isEqualTo(12345L)
        assertThat(snapshot?.trackUri).isEqualTo("spotify:track:xyz")
        assertThat(snapshot?.durationMs).isEqualTo(200000L)
        assertThat(snapshot?.deviceId).isEqualTo("abc")
        assertThat(SpotifyResponseParser.parsePlaybackSnapshot(JSONObject())).isNull()
        assertThat(
            SpotifyResponseParser.parseErrorReason(
                """{"error": {"status": 404, "message": "Player command failed", "reason": "NO_ACTIVE_DEVICE"}}"""
            )
        ).isEqualTo("NO_ACTIVE_DEVICE")
    }
}
