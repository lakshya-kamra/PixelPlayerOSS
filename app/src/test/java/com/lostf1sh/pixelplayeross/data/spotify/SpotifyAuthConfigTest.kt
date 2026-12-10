package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test

class SpotifyAuthConfigTest {

    @Test
    fun `code challenge matches the RFC 7636 example`() {
        val challenge = SpotifyAuthConfig.codeChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")

        assertThat(challenge).isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
    }

    @Test
    fun `code verifier has an allowed length and alphabet`() {
        val verifier = SpotifyAuthConfig.generateCodeVerifier()

        assertThat(verifier.length).isIn(43..128)
        assertThat(verifier).matches("[A-Za-z0-9._~-]+")
        assertThat(SpotifyAuthConfig.generateCodeVerifier()).isNotEqualTo(verifier)
    }

    @Test
    fun `authorize url carries the PKCE request`() {
        val url = SpotifyAuthConfig.buildAuthorizeUrl(
            clientId = "0123456789abcdef0123456789abcdef",
            codeChallenge = "challenge-value",
            state = "state-value"
        ).toHttpUrl()

        assertThat(url.host).isEqualTo("accounts.spotify.com")
        assertThat(url.encodedPath).isEqualTo("/authorize")
        assertThat(url.queryParameter("client_id")).isEqualTo("0123456789abcdef0123456789abcdef")
        assertThat(url.queryParameter("response_type")).isEqualTo("code")
        assertThat(url.queryParameter("redirect_uri")).isEqualTo("http://127.0.0.1:43897/spotify-callback")
        assertThat(url.queryParameter("code_challenge_method")).isEqualTo("S256")
        assertThat(url.queryParameter("code_challenge")).isEqualTo("challenge-value")
        assertThat(url.queryParameter("state")).isEqualTo("state-value")
        assertThat(url.queryParameter("scope"))
            .isEqualTo(
                "user-library-read playlist-read-private playlist-read-collaborative " +
                    "user-read-playback-state user-modify-playback-state " +
                    "user-library-modify playlist-modify-private playlist-modify-public"
            )
    }

    @Test
    fun `sign-in asks for what liking songs and editing playlists need`() {
        assertThat(SpotifyAuthConfig.SCOPES).containsAtLeastElementsIn(SpotifyAuthConfig.LIBRARY_EDIT_SCOPES)
        assertThat(SpotifyAuthConfig.LIBRARY_EDIT_SCOPES).containsExactly(
            "user-library-modify",
            "playlist-modify-private",
            "playlist-modify-public"
        )
    }

    @Test
    fun `a pasted redirect address yields its code and state`() {
        val callback = SpotifyAuthConfig.parseCallback(
            "  http://127.0.0.1:43897/spotify-callback?code=AQD%2Fxyz&state=abc123\n"
        )

        assertThat(callback).isEqualTo(SpotifyAuthCallback.Authorized(code = "AQD/xyz", state = "abc123"))
    }

    @Test
    fun `a request target yields its code and state`() {
        val callback = SpotifyAuthConfig.parseCallback("/spotify-callback?code=the-code&state=the-state")

        assertThat(callback).isEqualTo(SpotifyAuthCallback.Authorized(code = "the-code", state = "the-state"))
    }

    @Test
    fun `a refused authorization is reported as denied`() {
        val callback = SpotifyAuthConfig.parseCallback(
            "http://127.0.0.1:43897/spotify-callback?error=access_denied&state=abc123"
        )

        assertThat(callback).isEqualTo(SpotifyAuthCallback.Denied(error = "access_denied", state = "abc123"))
    }

    @Test
    fun `addresses that are not the redirect are rejected`() {
        val notRedirects = listOf(
            "",
            "not a url",
            "http://127.0.0.1:43897/spotify-callback",
            "http://127.0.0.1:43897/spotify-callback?state=abc",
            "http://127.0.0.1:43897/other?code=x&state=y",
            "https://evil.example/spotify-callback?code=x&state=y",
            "/favicon.ico",
            "https://accounts.spotify.com/authorize?client_id=x"
        )

        notRedirects.forEach { address ->
            assertThat(SpotifyAuthConfig.parseCallback(address)).isEqualTo(SpotifyAuthCallback.Invalid)
        }
    }

    @Test
    fun `client ids are 32 hex characters`() {
        assertThat(SpotifyAuthConfig.isValidClientId("0123456789abcdef0123456789ABCDEF")).isTrue()
        assertThat(SpotifyAuthConfig.isValidClientId(" 0123456789abcdef0123456789abcdef ")).isTrue()
        assertThat(SpotifyAuthConfig.isValidClientId("0123456789abcdef0123456789abcde")).isFalse()
        assertThat(SpotifyAuthConfig.isValidClientId("0123456789abcdef0123456789abcdeg")).isFalse()
        assertThat(SpotifyAuthConfig.isValidClientId("")).isFalse()
    }
}
