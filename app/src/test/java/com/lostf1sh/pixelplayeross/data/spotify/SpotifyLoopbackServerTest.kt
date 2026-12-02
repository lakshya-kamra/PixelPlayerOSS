package com.lostf1sh.pixelplayeross.data.spotify

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.net.HttpURLConnection
import java.net.URL

class SpotifyLoopbackServerTest {

    private data class HttpReply(val status: Int, val body: String)

    private fun server() = SpotifyLoopbackServer(
        returnToAppUrl = "intent://back#Intent;end",
        expectedState = "the-state",
        port = 0
    )

    private suspend fun get(port: Int, target: String): HttpReply = withContext(Dispatchers.IO) {
        val connection = URL("http://127.0.0.1:$port$target").openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        try {
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            HttpReply(status, stream?.bufferedReader()?.readText().orEmpty())
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `the redirect is answered with a confirmation page and returned`() = runBlocking {
        server().use { server ->
            val callback = async { server.awaitCallback() }

            val reply = get(server.port, "/spotify-callback?code=the-code&state=the-state")

            assertThat(reply.status).isEqualTo(200)
            assertThat(reply.body).contains("Spotify is connected")
            assertThat(reply.body).contains("""href="intent://back#Intent;end"""")
            assertThat(withTimeout(5_000) { callback.await() })
                .isEqualTo(SpotifyAuthCallback.Authorized(code = "the-code", state = "the-state"))
        }
    }

    @Test
    fun `other paths get a 404 and the server keeps waiting`() = runBlocking {
        server().use { server ->
            val callback = async { server.awaitCallback() }

            assertThat(get(server.port, "/favicon.ico").status).isEqualTo(404)
            assertThat(callback.isCompleted).isFalse()

            get(server.port, "/spotify-callback?error=access_denied&state=the-state")
            assertThat(withTimeout(5_000) { callback.await() })
                .isEqualTo(SpotifyAuthCallback.Denied(error = "access_denied", state = "the-state"))
        }
    }

    @Test
    fun `a redirect with another state is refused and the server keeps waiting`() = runBlocking {
        server().use { server ->
            val callback = async { server.awaitCallback() }

            val forged = get(server.port, "/spotify-callback?code=forged&state=someone-else")
            assertThat(forged.status).isEqualTo(400)
            assertThat(forged.body).doesNotContain("Spotify is connected")
            assertThat(callback.isCompleted).isFalse()

            get(server.port, "/spotify-callback?code=the-code&state=the-state")
            assertThat(withTimeout(5_000) { callback.await() })
                .isEqualTo(SpotifyAuthCallback.Authorized(code = "the-code", state = "the-state"))
        }
    }

    @Test
    fun `an abandoned login stops the listener`() = runBlocking {
        server().use { server ->
            val callback = async { server.awaitCallback() }

            withTimeout(5_000) { callback.cancelAndJoin() }

            assertThat(callback.isCancelled).isTrue()
        }
    }
}
