package com.lostf1sh.pixelplayeross.data.spotify

import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyResponseParser
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyDevice
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaybackSnapshot
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** What [SpotifyRemotePlayer] needs from Spotify; an interface so the player can be tested. */
interface SpotifyPlaybackCommands {
    suspend fun devices(): Result<List<SpotifyDevice>>

    /** Replaces what [deviceId] is playing with [uris], starting at [startIndex]. */
    suspend fun play(deviceId: String, uris: List<String>, startIndex: Int, positionMs: Long): Result<Unit>

    suspend fun resume(deviceId: String?): Result<Unit>
    suspend fun pause(): Result<Unit>
    suspend fun seek(positionMs: Long): Result<Unit>

    /** Null when the account has nothing playing or paused anywhere. */
    suspend fun playbackState(): Result<SpotifyPlaybackSnapshot?>

    /** Plays an album, playlist or artist by its address, in Spotify's own order. */
    suspend fun playContext(deviceId: String, contextUri: String): Result<Unit>

    suspend fun skipNext(): Result<Unit>
    suspend fun skipPrevious(): Result<Unit>

    /** [state] is Spotify's own word for it: `off`, `track` or `context`. */
    suspend fun setRepeat(state: String): Result<Unit>
    suspend fun setShuffle(enabled: Boolean): Result<Unit>

    /** Lines [uri] up to play after the current track, ahead of what Spotify had next. */
    suspend fun addToQueue(uri: String): Result<Unit>

    /** The tracks Spotify will play after the current one, as far as it tells. */
    suspend fun upcoming(): Result<List<SpotifyTrack>>
}

/**
 * Spotify Connect over the Web API: the audio comes out of a Spotify client (normally the
 * Spotify app on this phone) and these calls tell it what to do. Needs Spotify Premium.
 */
@Singleton
class SpotifyPlaybackApi @Inject constructor(
    private val repository: SpotifyRepository
) : SpotifyPlaybackCommands {

    private val playerUrl = "${SpotifyAuthConfig.API_BASE_URL}/me/player"

    private fun url(path: String, vararg query: Pair<String, String?>): String =
        "$playerUrl$path".toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> if (value != null) addQueryParameter(name, value) }
        }.build().toString()

    override suspend fun devices(): Result<List<SpotifyDevice>> =
        repository.authorizedRequest("GET", url("/devices")).map(SpotifyResponseParser::parseDevices)

    override suspend fun play(
        deviceId: String,
        uris: List<String>,
        startIndex: Int,
        positionMs: Long
    ): Result<Unit> {
        val body = JSONObject()
            .put("uris", JSONArray(uris))
            .put("offset", JSONObject().put("position", startIndex))
            .put("position_ms", positionMs)
        return repository.authorizedRequest("PUT", url("/play", "device_id" to deviceId), body).map { }
    }

    override suspend fun resume(deviceId: String?): Result<Unit> =
        repository.authorizedRequest("PUT", url("/play", "device_id" to deviceId)).map { }

    override suspend fun pause(): Result<Unit> =
        repository.authorizedRequest("PUT", url("/pause")).map { }

    override suspend fun seek(positionMs: Long): Result<Unit> =
        repository.authorizedRequest("PUT", url("/seek", "position_ms" to positionMs.toString())).map { }

    override suspend fun playbackState(): Result<SpotifyPlaybackSnapshot?> =
        repository.authorizedRequest("GET", playerUrl).map(SpotifyResponseParser::parsePlaybackSnapshot)

    override suspend fun playContext(deviceId: String, contextUri: String): Result<Unit> =
        repository.authorizedRequest(
            "PUT",
            url("/play", "device_id" to deviceId),
            JSONObject().put("context_uri", contextUri)
        ).map { }

    override suspend fun skipNext(): Result<Unit> =
        repository.authorizedRequest("POST", url("/next")).map { }

    override suspend fun skipPrevious(): Result<Unit> =
        repository.authorizedRequest("POST", url("/previous")).map { }

    override suspend fun setRepeat(state: String): Result<Unit> =
        repository.authorizedRequest("PUT", url("/repeat", "state" to state)).map { }

    override suspend fun setShuffle(enabled: Boolean): Result<Unit> =
        repository.authorizedRequest("PUT", url("/shuffle", "state" to enabled.toString())).map { }

    override suspend fun addToQueue(uri: String): Result<Unit> =
        repository.authorizedRequest("POST", url("/queue", "uri" to uri)).map { }

    override suspend fun upcoming(): Result<List<SpotifyTrack>> =
        repository.authorizedRequest("GET", url("/queue")).map(SpotifyResponseParser::parseUpcomingQueue)
}

/** Why Spotify playback could not start or carry on, for the UI to explain. */
sealed interface SpotifyPlaybackEvent {
    /** No Spotify client is reachable; opening the Spotify app once fixes it. */
    data object NoDevice : SpotifyPlaybackEvent

    /** The sign-in predates playback and was not granted the scopes for it. */
    data object NeedsReconnect : SpotifyPlaybackEvent

    data object PremiumRequired : SpotifyPlaybackEvent
    data object NothingPlayable : SpotifyPlaybackEvent
    data class Failed(val message: String) : SpotifyPlaybackEvent
}

internal fun Throwable.toSpotifyPlaybackEvent(): SpotifyPlaybackEvent = when {
    this is SpotifyNotFoundException -> SpotifyPlaybackEvent.NoDevice
    this is SpotifyForbiddenException && reason == "PREMIUM_REQUIRED" -> SpotifyPlaybackEvent.PremiumRequired
    this is SpotifyForbiddenException && message.orEmpty().contains("scope", ignoreCase = true) ->
        SpotifyPlaybackEvent.NeedsReconnect
    this is SpotifyAuthException && requiresLogin -> SpotifyPlaybackEvent.NeedsReconnect
    else -> SpotifyPlaybackEvent.Failed(message ?: "Spotify playback failed")
}

/**
 * The device to play on. Whatever is already active wins, since that is where the user is
 * listening; otherwise this phone's Spotify app, recognised by name or by being the only
 * phone. Other idle devices are never picked: music starting on a speaker in another room is
 * worse than being asked to open Spotify.
 */
internal fun pickSpotifyDevice(devices: List<SpotifyDevice>, phoneNames: Set<String>): SpotifyDevice? {
    val usable = devices.filter { !it.isRestricted }
    usable.firstOrNull { it.isActive }?.let { return it }
    val phones = usable.filter { it.type.equals("Smartphone", ignoreCase = true) }
    val wanted = phoneNames.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    return phones.firstOrNull { it.name.trim().lowercase() in wanted } ?: phones.singleOrNull()
}

/**
 * The slice of a collection handed to Spotify when the track at [index] is tapped: a few
 * tracks before it so "previous" works, and the rest after, [maxSize] in total at most. A play
 * request carries every URI in its body, so whole libraries cannot be sent.
 */
internal fun spotifyQueueWindow(size: Int, index: Int, maxSize: Int = 100, before: Int = 20): IntRange {
    if (size <= 0) return IntRange.EMPTY
    val safeIndex = index.coerceIn(0, size - 1)
    val end = minOf(size, maxOf(safeIndex - before, 0) + maxSize)
    val start = maxOf(0, minOf(safeIndex - before, end - maxSize))
    return start until end
}

/**
 * Where [trackUri] sits in the queue, preferring the nearest match at or after [currentIndex]
 * because a queue may hold the same track twice and playback moves forward. Null if the
 * account is playing something this queue does not contain.
 */
internal fun locateSpotifyQueueIndex(queueUris: List<String>, trackUri: String?, currentIndex: Int): Int? {
    if (trackUri == null) return null
    if (queueUris.getOrNull(currentIndex) == trackUri) return currentIndex
    for (i in (currentIndex + 1).coerceAtLeast(0) until queueUris.size) {
        if (queueUris[i] == trackUri) return i
    }
    val earlier = queueUris.indexOf(trackUri)
    return earlier.takeIf { it >= 0 }
}
