package com.lostf1sh.pixelplayeross.data.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.coroutines.coroutineContext

/**
 * Receives Spotify's authorization redirect on [SpotifyAuthConfig.REDIRECT_URI].
 *
 * Bound to the loopback interface only, serves a single path, and is closed as soon as the
 * redirect arrives or the login is abandoned. The constructor throws if the port is taken.
 *
 * Any app on the device can reach a loopback port, so a request is only taken for the redirect
 * if it echoes [expectedState]; anything else is turned away and the wait goes on.
 *
 * @param returnToAppUrl link shown on the confirmation page that brings the app back to the front
 * @param expectedState the `state` of the sign-in this listener was started for
 */
class SpotifyLoopbackServer(
    private val returnToAppUrl: String,
    private val expectedState: String,
    port: Int = SpotifyAuthConfig.REDIRECT_PORT
) : Closeable {

    private val serverSocket = ServerSocket(
        port,
        BACKLOG,
        InetAddress.getByName(SpotifyAuthConfig.REDIRECT_HOST)
    ).apply { soTimeout = ACCEPT_POLL_MS }

    val port: Int get() = serverSocket.localPort

    /** Suspends until the browser is redirected here; any other request is answered and ignored. */
    suspend fun awaitCallback(): SpotifyAuthCallback = withContext(Dispatchers.IO) { acceptLoop() }

    private suspend fun acceptLoop(): SpotifyAuthCallback {
        while (true) {
            // accept() wakes every ACCEPT_POLL_MS so an abandoned login is noticed promptly.
            coroutineContext.ensureActive()
            val socket = try {
                serverSocket.accept()
            } catch (_: SocketTimeoutException) {
                continue
            }
            val callback = runCatching { socket.use(::handle) }
                .onFailure { Timber.w(it, "$TAG: Dropped a malformed request") }
                .getOrNull()
            if (callback != null) return callback
        }
    }

    private fun handle(socket: Socket): SpotifyAuthCallback? {
        socket.soTimeout = READ_TIMEOUT_MS
        val requestLine = readRequestLine(socket.getInputStream()) ?: return null
        val parts = requestLine.split(' ')
        val target = parts.getOrNull(1)
        if (parts.size < 3 || parts[0] != "GET" || target == null) {
            respond(socket, 400, "Bad Request", page("Unsupported request", null))
            return null
        }

        val callback = SpotifyAuthConfig.parseCallback(target)
        val state = when (callback) {
            is SpotifyAuthCallback.Authorized -> callback.state
            is SpotifyAuthCallback.Denied -> callback.state
            SpotifyAuthCallback.Invalid -> null
        }
        if (state != null && state != expectedState) {
            respond(
                socket, 400, "Bad Request",
                page("This is not the sign-in PixelPlayer is waiting for. Start again from the app.", null)
            )
            return null
        }
        return when (callback) {
            is SpotifyAuthCallback.Authorized -> {
                respond(
                    socket, 200, "OK",
                    page("Spotify is connected. You can go back to PixelPlayer.", returnToAppUrl)
                )
                callback
            }
            is SpotifyAuthCallback.Denied -> {
                respond(
                    socket, 200, "OK",
                    page("Spotify access was not granted. Go back to PixelPlayer to try again.", returnToAppUrl)
                )
                callback
            }
            SpotifyAuthCallback.Invalid -> {
                respond(socket, 404, "Not Found", page("Nothing here.", null))
                null
            }
        }
    }

    /** First line of the request, or null if it is missing or longer than a redirect can be. */
    private fun readRequestLine(input: InputStream): String? {
        val line = StringBuilder()
        while (line.length <= MAX_REQUEST_LINE_CHARS) {
            val byte = input.read()
            if (byte == -1 || byte == '\n'.code) break
            if (byte != '\r'.code) line.append(byte.toChar())
        }
        return line.toString().takeIf { it.isNotBlank() && it.length <= MAX_REQUEST_LINE_CHARS }
    }

    private fun respond(socket: Socket, status: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII))
            write(bytes)
            flush()
        }
    }

    private fun page(message: String, linkUrl: String?): String {
        val link = linkUrl?.let { """<p><a href="$it">Return to PixelPlayer</a></p>""" }.orEmpty()
        return """
            <!doctype html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>PixelPlayer</title>
            <style>
            body { font-family: sans-serif; margin: 15vh 8vw; text-align: center; color: #1b1b1f; }
            a { display: inline-block; padding: 12px 22px; border-radius: 24px;
                background: #1b1b1f; color: #ffffff; text-decoration: none; }
            @media (prefers-color-scheme: dark) {
                body { background: #121212; color: #e6e1e5; }
                a { background: #e6e1e5; color: #121212; }
            }
            </style>
            </head>
            <body>
            <p>$message</p>
            $link
            </body>
            </html>
        """.trimIndent()
    }

    override fun close() {
        runCatching { serverSocket.close() }
    }

    private companion object {
        const val TAG = "SpotifyLoopback"
        const val BACKLOG = 4
        const val ACCEPT_POLL_MS = 500
        const val READ_TIMEOUT_MS = 3_000
        const val MAX_REQUEST_LINE_CHARS = 4_096
    }
}
