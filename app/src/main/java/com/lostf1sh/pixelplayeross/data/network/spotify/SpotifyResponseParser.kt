package com.lostf1sh.pixelplayeross.data.network.spotify

import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyArtist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyDevice
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPage
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaybackSnapshot
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaylist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyProfile
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifySearchResults
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTokens
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Parser for Spotify Web API responses.
 *
 * Reads the field names in use since the February 2026 API changes (`item` and `items`) and
 * falls back to the names they replaced (`track` and `tracks`), which Spotify still sends as
 * deprecated aliases.
 */
object SpotifyResponseParser {

    private const val PREFERRED_IMAGE_WIDTH = 640

    fun parseTokens(json: JSONObject): SpotifyTokens? {
        val accessToken = json.stringOrNull("access_token") ?: return null
        return SpotifyTokens(
            accessToken = accessToken,
            refreshToken = json.stringOrNull("refresh_token"),
            scope = json.stringOrNull("scope"),
            expiresInSeconds = json.optLong("expires_in", 3600L).coerceAtLeast(0L)
        )
    }

    fun parseProfile(json: JSONObject): SpotifyProfile? {
        val id = json.stringOrNull("id") ?: return null
        return SpotifyProfile(id = id, displayName = json.stringOrNull("display_name"))
    }

    /** `GET /me/tracks`: each entry wraps the track with the time it was saved. */
    fun parseSavedTracksPage(json: JSONObject): SpotifyPage<SpotifyTrack> =
        parsePage(json) { entry ->
            entry.optJSONObject("track")?.let { parseTrack(it, entry.stringOrNull("added_at")) }
        }

    /** `GET /playlists/{id}/items`: the track sits under `item` (formerly `track`). */
    fun parsePlaylistItemsPage(json: JSONObject): SpotifyPage<SpotifyTrack> =
        parsePage(json) { entry ->
            val track = entry.optJSONObject("item") ?: entry.optJSONObject("track")
            track?.let { parseTrack(it, entry.stringOrNull("added_at")) }
        }

    /** `GET /me/playlists`. */
    fun parsePlaylistsPage(json: JSONObject): SpotifyPage<SpotifyPlaylist> =
        parsePage(json, ::parsePlaylist)

    /** Null for anything that is not a music track: podcast episodes and removed entries. */
    fun parseTrack(json: JSONObject, addedAt: String? = null): SpotifyTrack? {
        val type = json.stringOrNull("type")
        if (type != null && type != "track") return null

        val uri = json.stringOrNull("uri")
        val id = json.stringOrNull("id") ?: uri ?: return null
        val title = json.stringOrNull("name") ?: return null

        val album = json.optJSONObject("album")
        val artists = json.optJSONArray("artists").objects()
        val artistNames = artists.mapNotNull { it.stringOrNull("name") }

        return SpotifyTrack(
            id = id,
            uri = uri ?: "spotify:track:$id",
            title = title,
            artist = artistNames.joinToString(", ").ifBlank { "Unknown Artist" },
            album = album?.stringOrNull("name") ?: "Unknown Album",
            albumId = album?.stringOrNull("id"),
            imageUrl = pickImageUrl(album?.optJSONArray("images")),
            durationMs = json.optLong("duration_ms", 0L).coerceAtLeast(0L),
            trackNumber = json.optInt("track_number", 0),
            discNumber = json.optInt("disc_number", 0),
            year = album?.stringOrNull("release_date")?.take(4)?.toIntOrNull() ?: 0,
            addedAt = parseTimestamp(addedAt),
            isLocal = json.optBoolean("is_local", false),
            // Only present when the request named a market; absent means "not known to be blocked".
            isPlayable = json.optBoolean("is_playable", true),
            artistId = artists.firstNotNullOfOrNull { it.stringOrNull("id") }
        )
    }

    fun parsePlaylist(json: JSONObject): SpotifyPlaylist? {
        val id = json.stringOrNull("id") ?: return null
        val owner = json.optJSONObject("owner")
        val contents = json.optJSONObject("items") ?: json.optJSONObject("tracks")
        return SpotifyPlaylist(
            id = id,
            name = json.stringOrNull("name") ?: "Untitled playlist",
            description = json.stringOrNull("description"),
            ownerId = owner?.stringOrNull("id"),
            ownerName = owner?.stringOrNull("display_name"),
            imageUrl = pickImageUrl(json.optJSONArray("images")),
            trackCount = contents?.optInt("total", 0) ?: 0,
            snapshotId = json.stringOrNull("snapshot_id"),
            isCollaborative = json.optBoolean("collaborative", false)
        )
    }

    /** Error text from a Web API (`error.message`) or Accounts (`error_description`) failure. */
    fun parseErrorMessage(body: String): String? = runCatching {
        val json = JSONObject(body)
        json.optJSONObject("error")?.stringOrNull("message")
            ?: json.stringOrNull("error_description")
            ?: json.stringOrNull("error")
    }.getOrNull()

    /** Machine-readable cause of a player error, e.g. `NO_ACTIVE_DEVICE` or `PREMIUM_REQUIRED`. */
    fun parseErrorReason(body: String): String? = runCatching {
        JSONObject(body).optJSONObject("error")?.stringOrNull("reason")
    }.getOrNull()

    /** `GET /me/player/devices`. Devices without an id cannot be addressed and are dropped. */
    fun parseDevices(json: JSONObject): List<SpotifyDevice> =
        json.optJSONArray("devices").objects().mapNotNull { device ->
            val id = device.stringOrNull("id") ?: return@mapNotNull null
            SpotifyDevice(
                id = id,
                name = device.stringOrNull("name") ?: "Spotify device",
                type = device.stringOrNull("type") ?: "",
                isActive = device.optBoolean("is_active", false),
                isRestricted = device.optBoolean("is_restricted", false)
            )
        }

    /** `GET /me/player`. Null when nothing is or was recently playing (an empty 204 reply). */
    fun parsePlaybackSnapshot(json: JSONObject): SpotifyPlaybackSnapshot? {
        if (json.length() == 0) return null
        val item = json.optJSONObject("item")
        return SpotifyPlaybackSnapshot(
            isPlaying = json.optBoolean("is_playing", false),
            progressMs = json.optLong("progress_ms", 0L).coerceAtLeast(0L),
            trackUri = item?.stringOrNull("uri"),
            durationMs = item?.optLong("duration_ms", 0L)?.coerceAtLeast(0L) ?: 0L,
            deviceId = json.optJSONObject("device")?.stringOrNull("id"),
            shuffle = json.optBoolean("shuffle_state", false),
            repeatState = json.stringOrNull("repeat_state") ?: "off",
            track = item?.let { parseTrack(it) }
        )
    }

    /**
     * `GET /search`. Each requested type comes back as its own page; types that were not asked
     * for are absent. Spotify leaves `null` holes in these pages for items it has withdrawn.
     */
    fun parseSearchResults(json: JSONObject): SpotifySearchResults = SpotifySearchResults(
        tracks = json.optJSONObject("tracks")?.optJSONArray("items").objects().mapNotNull { parseTrack(it) },
        albums = json.optJSONObject("albums")?.optJSONArray("items").objects().mapNotNull(::parseAlbum),
        artists = json.optJSONObject("artists")?.optJSONArray("items").objects().mapNotNull(::parseArtist),
        playlists = json.optJSONObject("playlists")?.optJSONArray("items").objects().mapNotNull(::parsePlaylist),
        // Counting what came back would not do: Spotify pads a page with nulls, which are dropped.
        hasMore = listOf("tracks", "albums", "artists", "playlists")
            .any { json.optJSONObject(it)?.stringOrNull("next") != null }
    )

    /** An album as it appears in search, in an artist's discography or from `GET /albums/{id}`. */
    fun parseAlbum(json: JSONObject): SpotifyAlbum? {
        val id = json.stringOrNull("id") ?: return null
        val name = json.stringOrNull("name") ?: return null
        val artistNames = json.optJSONArray("artists").objects().mapNotNull { it.stringOrNull("name") }
        return SpotifyAlbum(
            id = id,
            uri = json.stringOrNull("uri") ?: "spotify:album:$id",
            name = name,
            artist = artistNames.joinToString(", ").ifBlank { "Unknown Artist" },
            imageUrl = pickImageUrl(json.optJSONArray("images")),
            year = json.stringOrNull("release_date")?.take(4)?.toIntOrNull() ?: 0,
            totalTracks = json.optInt("total_tracks", 0),
            albumType = json.stringOrNull("album_type")
        )
    }

    /** `GET /artists/{id}/albums`. */
    fun parseAlbumsPage(json: JSONObject): SpotifyPage<SpotifyAlbum> = parsePage(json, ::parseAlbum)

    /**
     * `GET /albums/{id}/tracks`. These tracks carry no album of their own, so the cover, name
     * and year come from [album].
     */
    fun parseAlbumTracksPage(json: JSONObject, album: SpotifyAlbum): SpotifyPage<SpotifyTrack> =
        parsePage(json) { entry ->
            parseTrack(entry)?.copy(
                album = album.name,
                albumId = album.id,
                imageUrl = album.imageUrl,
                year = album.year
            )
        }

    fun parseArtist(json: JSONObject): SpotifyArtist? {
        val id = json.stringOrNull("id") ?: return null
        val name = json.stringOrNull("name") ?: return null
        val genres = json.optJSONArray("genres")
        return SpotifyArtist(
            id = id,
            uri = json.stringOrNull("uri") ?: "spotify:artist:$id",
            name = name,
            imageUrl = pickImageUrl(json.optJSONArray("images")),
            genres = if (genres == null) emptyList() else {
                (0 until genres.length()).mapNotNull { index ->
                    genres.optString(index, "").takeIf { it.isNotBlank() }
                }
            }
        )
    }

    /**
     * Reads a successful reply's body. Most are objects; `GET /me/library/contains` is a bare
     * array, which is kept under [ARRAY_BODY_KEY] so every reply can travel as an object. Empty
     * and non-JSON bodies (player commands answer with either) become an empty object.
     */
    fun parseResponseBody(body: String): JSONObject {
        val trimmed = body.trim()
        return when {
            trimmed.startsWith("{") -> runCatching { JSONObject(trimmed) }.getOrNull()
            trimmed.startsWith("[") -> runCatching { JSONObject().put(ARRAY_BODY_KEY, JSONArray(trimmed)) }.getOrNull()
            else -> null
        } ?: JSONObject()
    }

    /** `GET /me/library/contains`: one answer per URI asked about, in the order asked. */
    fun parseContains(json: JSONObject): List<Boolean> {
        val values = json.optJSONArray(ARRAY_BODY_KEY) ?: return emptyList()
        return (0 until values.length()).map { values.optBoolean(it, false) }
    }

    /** The playlist version a change produced, from any of the playlist item endpoints. */
    fun parseSnapshotId(json: JSONObject): String? = json.stringOrNull("snapshot_id")

    /** `GET /me/player/queue`: the tracks lined up after the playing one. Episodes are left out. */
    fun parseUpcomingQueue(json: JSONObject): List<SpotifyTrack> =
        json.optJSONArray("queue").objects().mapNotNull { parseTrack(it) }

    private const val ARRAY_BODY_KEY = "__array__"

    /** Accounts-service error code such as `invalid_grant`, or null for any other body. */
    fun parseTokenErrorCode(body: String): String? = runCatching {
        JSONObject(body).stringOrNull("error")
    }.getOrNull()

    private fun <T> parsePage(json: JSONObject, parseEntry: (JSONObject) -> T?): SpotifyPage<T> {
        val entries = json.optJSONArray("items")
        return SpotifyPage(
            items = entries.objects().mapNotNull(parseEntry),
            rawItemCount = entries?.length() ?: 0,
            total = json.optInt("total", 0),
            nextUrl = json.stringOrNull("next")
        )
    }

    /**
     * The smallest image at least [PREFERRED_IMAGE_WIDTH] wide: the same cover fills the player
     * screen, and lists downsample it. Playlist mosaics carry no sizes, so the first one is used.
     */
    private fun pickImageUrl(images: JSONArray?): String? {
        val candidates = images.objects().mapNotNull { image ->
            image.stringOrNull("url")?.let { url -> url to image.optInt("width", 0) }
        }
        if (candidates.isEmpty()) return null
        return candidates
            .filter { (_, width) -> width >= PREFERRED_IMAGE_WIDTH }
            .minByOrNull { (_, width) -> width }
            ?.first
            ?: candidates.first().first
    }

    private fun parseTimestamp(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)
    }

    /** org.json reports an explicit JSON null as the string "null". */
    private fun JSONObject.stringOrNull(name: String): String? {
        if (isNull(name)) return null
        return optString(name, "").takeIf { it.isNotBlank() }
    }

    private fun JSONArray?.objects(): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optJSONObject(it) }
    }
}
