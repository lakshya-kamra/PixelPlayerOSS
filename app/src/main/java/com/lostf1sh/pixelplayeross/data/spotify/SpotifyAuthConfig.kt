package com.lostf1sh.pixelplayeross.data.spotify

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Authorization Code with PKCE against Spotify Accounts.
 *
 * Spotify only accepts HTTPS redirect URIs or an HTTP loopback IP literal, so the redirect lands
 * on a short-lived listener inside the app ([SpotifyLoopbackServer]). The URI has to be
 * registered character for character in the Spotify developer dashboard.
 */
object SpotifyAuthConfig {
    const val REDIRECT_HOST = "127.0.0.1"
    const val REDIRECT_PORT = 43897
    const val REDIRECT_PATH = "/spotify-callback"
    const val REDIRECT_URI = "http://$REDIRECT_HOST:$REDIRECT_PORT$REDIRECT_PATH"

    const val AUTHORIZE_URL = "https://accounts.spotify.com/authorize"
    const val TOKEN_URL = "https://accounts.spotify.com/api/token"
    const val API_BASE_URL = "https://api.spotify.com/v1"
    const val DASHBOARD_URL = "https://developer.spotify.com/dashboard"

    /** Reading and controlling what the account is playing. */
    val PLAYBACK_SCOPES = listOf(
        "user-read-playback-state",
        "user-modify-playback-state"
    )

    /** Liking and unliking songs, and creating, editing and deleting the user's playlists. */
    val LIBRARY_EDIT_SCOPES = listOf(
        "user-library-modify",
        "playlist-modify-private",
        "playlist-modify-public"
    )

    /** Saved tracks, the user's private and collaborative playlists, playback control, edits. */
    val SCOPES = listOf(
        "user-library-read",
        "playlist-read-private",
        "playlist-read-collaborative"
    ) + PLAYBACK_SCOPES + LIBRARY_EDIT_SCOPES

    private const val VERIFIER_CHARS =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private const val VERIFIER_LENGTH = 64
    private const val STATE_BYTES = 16

    /** Spotify client ids are 32 hex characters. */
    private val CLIENT_ID_PATTERN = Regex("^[0-9a-fA-F]{32}$")

    fun isValidClientId(clientId: String): Boolean = CLIENT_ID_PATTERN.matches(clientId.trim())

    fun generateCodeVerifier(random: SecureRandom = SecureRandom()): String =
        buildString(VERIFIER_LENGTH) {
            repeat(VERIFIER_LENGTH) { append(VERIFIER_CHARS[random.nextInt(VERIFIER_CHARS.length)]) }
        }

    /** S256 challenge: unpadded base64url of the verifier's SHA-256. */
    fun codeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun generateState(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(STATE_BYTES).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun buildAuthorizeUrl(clientId: String, codeChallenge: String, state: String): String =
        AUTHORIZE_URL.toHttpUrl().newBuilder()
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("redirect_uri", REDIRECT_URI)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("code_challenge", codeChallenge)
            .addQueryParameter("state", state)
            .addQueryParameter("scope", SCOPES.joinToString(" "))
            .build()
            .toString()

    /**
     * Reads the redirect Spotify sent the browser to. [redirect] is either the full address
     * (what a user copies from the address bar) or just the path and query of an HTTP request.
     */
    fun parseCallback(redirect: String): SpotifyAuthCallback {
        val trimmed = redirect.trim()
        val url: HttpUrl = when {
            trimmed.startsWith("/") ->
                "http://$REDIRECT_HOST:$REDIRECT_PORT$trimmed".toHttpUrlOrNull()
            else -> trimmed.toHttpUrlOrNull()
        } ?: return SpotifyAuthCallback.Invalid

        if (url.host != REDIRECT_HOST || url.encodedPath != REDIRECT_PATH) {
            return SpotifyAuthCallback.Invalid
        }

        val state = url.queryParameter("state").orEmpty()
        url.queryParameter("error")?.takeIf { it.isNotBlank() }?.let { error ->
            return SpotifyAuthCallback.Denied(error = error, state = state)
        }
        val code = url.queryParameter("code")?.takeIf { it.isNotBlank() }
            ?: return SpotifyAuthCallback.Invalid
        return SpotifyAuthCallback.Authorized(code = code, state = state)
    }
}

sealed interface SpotifyAuthCallback {
    data class Authorized(val code: String, val state: String) : SpotifyAuthCallback
    data class Denied(val error: String, val state: String) : SpotifyAuthCallback

    /** Not a redirect from Spotify's authorize page at all. */
    data object Invalid : SpotifyAuthCallback
}
