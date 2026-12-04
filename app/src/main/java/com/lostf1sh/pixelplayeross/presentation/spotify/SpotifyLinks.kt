package com.lostf1sh.pixelplayeross.presentation.spotify

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Hands Spotify content to the Spotify app, or to the browser when the app is not installed. */
object SpotifyLinks {
    private const val SPOTIFY_PACKAGE = "com.spotify.music"
    const val LIKED_SONGS_URI = "spotify:collection:tracks"

    fun playlistUri(playlistId: String): String = "spotify:playlist:$playlistId"

    /** Brings up the Spotify app, which also registers this phone as a device to play on. */
    fun openApp(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE)
            ?: return open(context, LIKED_SONGS_URI)
        return runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** Returns false when neither the app nor a browser could take the link. */
    fun open(context: Context, spotifyUri: String): Boolean {
        val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse(spotifyUri))
            .setPackage(SPOTIFY_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(appIntent) }.isSuccess) return true

        val webUrl = webUrl(spotifyUri) ?: return false
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(webIntent) }.isSuccess
    }

    /**
     * `spotify:track:ID` as `https://open.spotify.com/track/ID`. Null for URIs with no web
     * page, such as local files (`spotify:local:...`).
     */
    internal fun webUrl(spotifyUri: String): String? {
        val parts = spotifyUri.split(':')
        if (parts.size != 3 || parts[0] != "spotify") return null
        val (_, type, id) = parts
        return when {
            type == "collection" && id == "tracks" -> "https://open.spotify.com/collection/tracks"
            type in WEB_TYPES && id.isNotBlank() && id.all(Char::isLetterOrDigit) ->
                "https://open.spotify.com/$type/$id"
            else -> null
        }
    }

    private val WEB_TYPES = setOf("track", "playlist", "album", "artist")
}
