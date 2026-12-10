package com.lostf1sh.pixelplayeross.data.spotify

import androidx.media3.common.MediaItem
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity
import com.lostf1sh.pixelplayeross.data.model.Album
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import com.lostf1sh.pixelplayeross.utils.MediaItemBuilder
import java.util.concurrent.ConcurrentHashMap

/*
 * Spotify tracks travel through the app as ordinary songs, so the player screen, the queue,
 * the song rows and their menus need no Spotify versions of their own. What marks one is its
 * id: the track's Spotify URI, which is also what Spotify is told to play.
 */

/** Whether this song is a track in Spotify's catalogue rather than a file or a server stream. */
fun Song.isSpotifyTrack(): Boolean = isSpotifyTrackUri(id)

fun SpotifyTrack.toSong(): Song {
    SpotifyAlbumIds.remember(uri, albumId)
    return Song(
        id = uri,
        title = title,
        artist = artist,
        artistId = -1L,
        album = album,
        albumId = -1L,
        path = "",
        contentUriString = uri,
        albumArtUriString = imageUrl,
        duration = durationMs,
        trackNumber = trackNumber,
        discNumber = discNumber.takeIf { it > 0 },
        year = year,
        dateAdded = addedAt,
        mimeType = null,
        bitrate = null,
        sampleRate = null
    )
}

fun SpotifyTrackEntity.toSong(): Song = toTrack().toSong()

/**
 * A Spotify album as one of the app's albums, for the album screen. Library albums have
 * positive ids; this one gets a negative id made from its Spotify id, which nothing looks
 * up but which keeps one album's title styling apart from another's.
 */
fun SpotifyAlbum.toAlbum(): Album = Album(
    id = -2L - (id.hashCode().toLong() and 0x7FFFFFFFL),
    title = name,
    artist = artist,
    year = year,
    dateAdded = 0L,
    albumArtUriString = imageUrl,
    songCount = totalTracks,
    albumArtist = artist
)

fun SpotifyTrackEntity.toTrack(): SpotifyTrack = SpotifyTrack(
    id = spotifyId,
    uri = uri,
    title = title,
    artist = artist,
    album = album,
    albumId = albumId,
    imageUrl = imageUrl,
    durationMs = duration,
    trackNumber = trackNumber,
    discNumber = discNumber,
    year = year,
    addedAt = addedAt,
    isLocal = isLocal,
    isPlayable = isPlayable
)

/** The track behind a song that came from [toSong], for telling Spotify about it again. */
fun Song.toSpotifyTrack(): SpotifyTrack = SpotifyTrack(
    id = id.substringAfterLast(':'),
    uri = id,
    title = title,
    artist = artist,
    album = album,
    albumId = SpotifyAlbumIds.of(id),
    imageUrl = albumArtUriString,
    durationMs = duration,
    trackNumber = trackNumber,
    discNumber = discNumber ?: 0,
    year = year,
    addedAt = dateAdded,
    isLocal = !isSpotifyTrackUri(id),
    isPlayable = true
)

/**
 * Which album each track seen so far belongs to. A song has no field for a Spotify album id,
 * and "go to album" needs it for tracks that came from a search and are in no cached list.
 */
object SpotifyAlbumIds {
    private const val MAX_ENTRIES = 20_000
    private val albumByTrack = ConcurrentHashMap<String, String>()

    fun remember(trackUri: String, albumId: String?) {
        if (albumId.isNullOrBlank()) return
        if (albumByTrack.size >= MAX_ENTRIES) albumByTrack.clear()
        albumByTrack[trackUri] = albumId
    }

    fun of(trackUri: String): String? = albumByTrack[trackUri]
}

/** A queue entry for this song, or null if it is not something Spotify can be told to play. */
fun Song.toSpotifyQueueItem(): SpotifyQueueItem? {
    if (!isSpotifyTrack()) return null
    return SpotifyQueueItem(uri = id, durationMs = duration, mediaItem = MediaItemBuilder.build(this))
}

/**
 * A queue entry for a media item the app built from a Spotify song, or null for anything else.
 * The app rebuilds queue items from its songs when it shuffles or reorders, so the Spotify
 * player has to recognise its own tracks coming back through the media session.
 */
fun MediaItem.toSpotifyQueueItem(): SpotifyQueueItem? {
    if (!isSpotifyTrackUri(mediaId)) return null
    val duration = mediaMetadata.extras?.getLong(MediaItemBuilder.EXTERNAL_EXTRA_DURATION, 0L) ?: 0L
    return SpotifyQueueItem(uri = mediaId, durationMs = duration.coerceAtLeast(0L), mediaItem = this)
}
