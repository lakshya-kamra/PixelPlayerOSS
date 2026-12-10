package com.lostf1sh.pixelplayeross.data.model

import androidx.compose.runtime.Immutable
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyArtist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaylist

@Immutable
sealed interface SearchResultItem {
    data class SongItem(val song: Song) : SearchResultItem
    data class AlbumItem(val album: Album) : SearchResultItem
    data class ArtistItem(val artist: Artist) : SearchResultItem
    data class PlaylistItem(val playlist: Playlist) : SearchResultItem
    data class SpotifyAlbumItem(val album: SpotifyAlbum) : SearchResultItem
    data class SpotifyArtistItem(val artist: SpotifyArtist) : SearchResultItem
    data class SpotifyPlaylistItem(val playlist: SpotifyPlaylist) : SearchResultItem
}
