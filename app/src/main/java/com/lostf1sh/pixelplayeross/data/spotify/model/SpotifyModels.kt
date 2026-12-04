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
    val isPlayable: Boolean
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
    val deviceId: String?
)
