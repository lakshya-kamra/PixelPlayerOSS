package com.lostf1sh.pixelplayeross.presentation.navigation

import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyAlbumIds
import com.lostf1sh.pixelplayeross.data.spotify.isSpotifyTrack
import com.lostf1sh.pixelplayeross.data.spotify.isSpotifyTrackUri

import android.net.Uri
import androidx.compose.runtime.Immutable


@Immutable
sealed class Screen(val route: String) {
    object Home : Screen("home")
    object Search : Screen("search")
    object Library : Screen("library")
    object Settings : Screen("settings")
    object Accounts : Screen("settings_accounts?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "settings_accounts?highlightKey=$highlightKey" else "settings_accounts"
    }
    object SettingsCategory : Screen("settings_category/{categoryId}?highlightKey={highlightKey}") {
        fun createRoute(categoryId: String, highlightKey: String? = null) =
            if (highlightKey != null) "settings_category/$categoryId?highlightKey=$highlightKey" else "settings_category/$categoryId"
    }
    object PaletteStyle : Screen("palette_style_settings?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "palette_style_settings?highlightKey=$highlightKey" else "palette_style_settings"
    }
    object Experimental : Screen("experimental_settings?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "experimental_settings?highlightKey=$highlightKey" else "experimental_settings"
    }
    object LyricsSettings : Screen("lyrics_settings?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "lyrics_settings?highlightKey=$highlightKey" else "lyrics_settings"
    }
    object NavBarCrRad : Screen("nav_bar_corner_radius?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "nav_bar_corner_radius?highlightKey=$highlightKey" else "nav_bar_corner_radius"
    }
    object PlaylistDetail : Screen("playlist_detail/{playlistId}") {
        fun createRoute(playlistId: String) = "playlist_detail/$playlistId"
    }

    object  DailyMixScreen : Screen("daily_mix")
    object RecentlyPlayed : Screen("recently_played")
    object Stats : Screen("stats")
    object Recap : Screen("recap/{year}") {
        fun createRoute(year: Int) = "recap/$year"
    }
    object Duplicates : Screen("duplicates?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "duplicates?highlightKey=$highlightKey" else "duplicates"
    }
    object GenreDetail : Screen("genre_detail/{genreId}") {
        fun createRoute(genreId: String) = "genre_detail/$genreId"
    }
    object DJSpace : Screen("dj_space")
    object AlbumDetail : Screen("album_detail/{albumId}") {
        /** Marks an album id in the route as one of Spotify's rather than the library's. */
        private const val SPOTIFY_PREFIX = "spotify-"

        /** Marks the route's id as a Spotify track whose album has still to be looked up. */
        private const val SPOTIFY_TRACK_PREFIX = "spotifytrack-"

        fun createRoute(albumId: Long) = "album_detail/$albumId"

        fun createSpotifyRoute(spotifyAlbumId: String) = "album_detail/$SPOTIFY_PREFIX$spotifyAlbumId"

        fun createSpotifyTrackRoute(spotifyTrackId: String) = "album_detail/$SPOTIFY_TRACK_PREFIX$spotifyTrackId"

        /** The album [song] is on, wherever that album lives. */
        fun routeFor(song: Song): String = spotifyRouteFor(song) ?: createRoute(song.albumId)

        /** The Spotify album [song] is on, or null if it is not a Spotify song. */
        fun spotifyRouteFor(song: Song): String? = spotifyRouteForTrack(song.id)

        /**
         * The album the Spotify track [trackUri] is on, or null if that is not a Spotify track.
         * An album the app has not seen since it started is left for the album screen to look
         * up from the track.
         */
        fun spotifyRouteForTrack(trackUri: String): String? {
            if (!isSpotifyTrackUri(trackUri)) return null
            val albumId = SpotifyAlbumIds.of(trackUri)
            return if (albumId != null) {
                createSpotifyRoute(albumId)
            } else {
                createSpotifyTrackRoute(trackUri.substringAfterLast(':'))
            }
        }

        /** The Spotify album id in the route's `albumId` argument, or null for a library album. */
        fun spotifyAlbumId(routeArgument: String?): String? =
            routeArgument
                ?.takeIf { it.startsWith(SPOTIFY_PREFIX) }
                ?.removePrefix(SPOTIFY_PREFIX)
                ?.takeIf { it.isNotBlank() }

        /** The Spotify track id in a route made by [createSpotifyTrackRoute], or null for any other. */
        fun spotifyTrackId(routeArgument: String?): String? =
            routeArgument
                ?.takeIf { it.startsWith(SPOTIFY_TRACK_PREFIX) }
                ?.removePrefix(SPOTIFY_TRACK_PREFIX)
                ?.takeIf { it.isNotBlank() }
    }

    object ArtistDetail : Screen("artist_detail/{artistId}") {
        fun createRoute(artistId: Long) = "artist_detail/$artistId"

        /** The page of [song]'s artist: Spotify's for a Spotify song, the library's otherwise. */
        fun routeFor(song: Song): String =
            if (song.isSpotifyTrack()) SpotifyArtist.createRouteForTrack(song.id) else createRoute(song.artistId)
    }

    object EditTransition : Screen("edit_transition?playlistId={playlistId}") {
        fun createRoute(playlistId: String?) =
            if (playlistId != null) "edit_transition?playlistId=$playlistId" else "edit_transition"
    }

    object About : Screen("about")
    object Licenses : Screen("licenses")
    object EasterEgg : Screen("easter_egg")

    object ArtistSettings : Screen("artist_settings?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "artist_settings?highlightKey=$highlightKey" else "artist_settings"
    }
    object DelimiterConfig : Screen("delimiter_config")
    object WordDelimiterConfig : Screen("word_delimiter_config")
    object ExcludedDirectories : Screen("excluded_directories")
    object Equalizer : Screen("equalizer?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "equalizer?highlightKey=$highlightKey" else "equalizer"
    }
    object DeviceCapabilities : Screen("device_capabilities?highlightKey={highlightKey}") {
        fun createRoute(highlightKey: String? = null) =
            if (highlightKey != null) "device_capabilities?highlightKey=$highlightKey" else "device_capabilities"
    }
    object NavidromeDashboard : Screen("navidrome_dashboard")
    object JellyfinDashboard : Screen("jellyfin_dashboard")
    object SpotifyDashboard : Screen("spotify_dashboard")
    object SpotifyArtist : Screen("spotify_artist/{artistId}") {
        /** Marks the route's id as a track whose artist has still to be looked up. */
        private const val TRACK_PREFIX = "track-"

        fun createRoute(spotifyArtistId: String) = "spotify_artist/$spotifyArtistId"

        /** The artist of a Spotify track: a song names its artist but has no id for them. */
        fun createRouteForTrack(trackUri: String) =
            "spotify_artist/$TRACK_PREFIX${trackUri.substringAfterLast(':')}"

        /** The track id in a route made by [createRouteForTrack], or null for a plain artist id. */
        fun trackId(routeArgument: String): String? =
            routeArgument
                .takeIf { it.startsWith(TRACK_PREFIX) }
                ?.removePrefix(TRACK_PREFIX)
                ?.takeIf { it.isNotBlank() }
    }
    object CloudDownloads : Screen("cloud_downloads")
    object Updates : Screen("updates")

    object AudioBookmarks : Screen("audio_bookmarks")
    object AudioBookmarkFolder : Screen("audio_bookmarks/{songId}") {
        fun createRoute(songId: String) = "audio_bookmarks/${Uri.encode(songId)}"
    }

}
