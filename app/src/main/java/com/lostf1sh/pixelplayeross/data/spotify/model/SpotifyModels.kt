package com.lostf1sh.pixelplayeross.data.spotify.model

/** One page of a paged Spotify Web API listing. */
data class SpotifyPage<T>(
    val items: List<T>,
    /** How many entries the page held before unusable ones (episodes, removed tracks) were dropped. */
    val rawItemCount: Int,
    val total: Int,
    /** Absolute URL of the next page, or null on the last page. */
    val nextUrl: String?
)

data class SpotifyProfile(
    val id: String,
    val displayName: String?
)

data class SpotifyTrack(
    /** Spotify track id, or the track URI for local files, which have no id. */
    val id: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: String?,
    val imageUrl: String?,
    val durationMs: Long,
    val trackNumber: Int,
    val discNumber: Int,
    val year: Int,
    /** Epoch millis the track was saved or added to the playlist, 0 if Spotify did not say. */
    val addedAt: Long,
    val isLocal: Boolean,
    val isPlayable: Boolean,
    /** The first credited artist, where Spotify named one by id. Not kept in the cache. */
    val artistId: String? = null
)

data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val description: String?,
    val ownerId: String?,
    val ownerName: String?,
    val imageUrl: String?,
    val trackCount: Int,
    val snapshotId: String?,
    val isCollaborative: Boolean
)

data class SpotifyTokens(
    val accessToken: String,
    /** Spotify may omit this on a refresh; the previous refresh token then stays valid. */
    val refreshToken: String?,
    val expiresInSeconds: Long,
    /** Space-separated scopes the token carries, when Spotify reports them. */
    val scope: String? = null
)

/** Something Spotify can play on: this phone's Spotify app, a speaker, a computer. */
data class SpotifyDevice(
    val id: String,
    val name: String,
    /** Spotify's label, e.g. `Smartphone`, `Computer`, `Speaker`. */
    val type: String,
    val isActive: Boolean,
    /** Restricted devices refuse Web API commands. */
    val isRestricted: Boolean
)

/** What the account is playing right now, as last reported by Spotify. */
data class SpotifyPlaybackSnapshot(
    val isPlaying: Boolean,
    val progressMs: Long,
    val trackUri: String?,
    val durationMs: Long,
    val deviceId: String?,
    val shuffle: Boolean = false,
    /** Spotify's own repeat setting: `off`, `track` or `context`. */
    val repeatState: String = "off",
    /** The playing track in full, or null for anything that is not a music track. */
    val track: SpotifyTrack? = null
)

data class SpotifyAlbum(
    val id: String,
    val uri: String,
    val name: String,
    val artist: String,
    val imageUrl: String?,
    val year: Int,
    val totalTracks: Int,
    /** Spotify's label: `album`, `single` or `compilation`. */
    val albumType: String?
)

data class SpotifyArtist(
    val id: String,
    val uri: String,
    val name: String,
    val imageUrl: String?,
    val genres: List<String>
)

/** One page of `GET /search`, split by the kind of thing found. */
data class SpotifySearchResults(
    val tracks: List<SpotifyTrack> = emptyList(),
    val albums: List<SpotifyAlbum> = emptyList(),
    val artists: List<SpotifyArtist> = emptyList(),
    val playlists: List<SpotifyPlaylist> = emptyList(),
    /** Whether Spotify has another page of any of these types. */
    val hasMore: Boolean = false
) {
    val isEmpty: Boolean
        get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty()

    /** These results followed by the [next] page's, with nothing listed twice. */
    operator fun plus(next: SpotifySearchResults): SpotifySearchResults = SpotifySearchResults(
        tracks = (tracks + next.tracks).distinctBy { it.uri },
        albums = (albums + next.albums).distinctBy { it.id },
        artists = (artists + next.artists).distinctBy { it.id },
        playlists = (playlists + next.playlists).distinctBy { it.id },
        hasMore = next.hasMore
    )
}
