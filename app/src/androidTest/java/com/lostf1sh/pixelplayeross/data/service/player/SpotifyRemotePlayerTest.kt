package com.lostf1sh.pixelplayeross.data.service.player

import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyNotFoundException
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackCommands
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackEvent
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyQueueItem
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyDevice
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaybackSnapshot
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** Drives [SpotifyRemotePlayer] on a real main looper against a scripted stand-in for Spotify. */
@RunWith(AndroidJUnit4::class)
class SpotifyRemotePlayerTest {

    private class FakeSpotify : SpotifyPlaybackCommands {
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var devices = listOf(SpotifyDevice("phone", "Pixel", "Smartphone", isActive = false, isRestricted = false))
        @Volatile var snapshot: SpotifyPlaybackSnapshot? = null
        @Volatile var failPlayWith: Exception? = null

        override suspend fun devices(): Result<List<SpotifyDevice>> {
            calls += "devices"
            return Result.success(devices)
        }

        override suspend fun play(deviceId: String, uris: List<String>, startIndex: Int, positionMs: Long): Result<Unit> {
            calls += "play:$deviceId:${uris.size}:$startIndex:$positionMs"
            return failPlayWith?.let { Result.failure(it) } ?: Result.success(Unit)
        }

        override suspend fun resume(deviceId: String?): Result<Unit> {
            calls += "resume:$deviceId"
            return Result.success(Unit)
        }

        override suspend fun pause(): Result<Unit> {
            calls += "pause"
            return Result.success(Unit)
        }

        override suspend fun seek(positionMs: Long): Result<Unit> {
            calls += "seek:$positionMs"
            return Result.success(Unit)
        }

        override suspend fun playbackState(): Result<SpotifyPlaybackSnapshot?> = Result.success(snapshot)

        @Volatile var upcomingTracks: List<SpotifyTrack> = emptyList()

        override suspend fun playContext(deviceId: String, contextUri: String): Result<Unit> {
            calls += "playContext:$deviceId:$contextUri"
            return Result.success(Unit)
        }

        override suspend fun skipNext(): Result<Unit> {
            calls += "next"
            return Result.success(Unit)
        }

        override suspend fun skipPrevious(): Result<Unit> {
            calls += "previous"
            return Result.success(Unit)
        }

        override suspend fun setRepeat(state: String): Result<Unit> {
            calls += "repeat:$state"
            return Result.success(Unit)
        }

        override suspend fun setShuffle(enabled: Boolean): Result<Unit> {
            calls += "shuffle:$enabled"
            return Result.success(Unit)
        }

        override suspend fun addToQueue(uri: String): Result<Unit> {
            calls += "queue:$uri"
            return Result.success(Unit)
        }

        override suspend fun upcoming(): Result<List<SpotifyTrack>> = Result.success(upcomingTracks)
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val spotify = FakeSpotify()
    private val events = CopyOnWriteArrayList<SpotifyPlaybackEvent>()
    private val handedBack = CopyOnWriteArrayList<List<MediaItem>>()
    private lateinit var scope: CoroutineScope
    private lateinit var player: SpotifyRemotePlayer

    private val queue = (0 until 3).map { index ->
        val uri = "spotify:track:t$index"
        SpotifyQueueItem(
            uri = uri,
            durationMs = 200_000L,
            mediaItem = MediaItem.Builder()
                .setMediaId(uri)
                .setUri(uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle("Track $index").build())
                .build()
        )
    }

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        onMain {
            player = SpotifyRemotePlayer(
                looper = Looper.getMainLooper(),
                scope = scope,
                commands = spotify,
                phoneNames = setOf("Pixel"),
                onEvent = { events += it },
                onLocalPlaybackRequested = { items, _, _ -> handedBack += items }
            )
        }
    }

    @After
    fun tearDown() {
        onMain { player.release() }
        scope.cancel()
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun <T> fromMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun settle() {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(150)
        instrumentation.waitForIdleSync()
    }

    @Test
    fun startingAQueuePlaysItOnThePhoneAndExposesTheTracks() {
        onMain { player.startQueue(queue, startIndex = 1) }
        settle()

        assertThat(spotify.calls).containsExactly("devices", "play:phone:3:1:0").inOrder()
        assertThat(fromMain { player.playbackState }).isEqualTo(Player.STATE_READY)
        assertThat(fromMain { player.playWhenReady }).isTrue()
        assertThat(fromMain { player.isPlaying }).isTrue()
        assertThat(fromMain { player.mediaItemCount }).isEqualTo(3)
        assertThat(fromMain { player.currentMediaItemIndex }).isEqualTo(1)
        assertThat(fromMain { player.currentMediaItem?.mediaId }).isEqualTo("spotify:track:t1")
        assertThat(fromMain { player.mediaMetadata.title.toString() }).isEqualTo("Track 1")
        assertThat(fromMain { player.duration }).isEqualTo(200_000L)
        assertThat(events).isEmpty()
    }

    @Test
    fun positionAdvancesWhilePlayingAndFreezesWhenPaused() {
        onMain { player.startQueue(queue, startIndex = 0) }
        settle()
        SystemClock.sleep(600)
        val playing = fromMain { player.currentPosition }
        assertThat(playing).isAtLeast(400L)

        onMain { player.pause() }
        settle()
        val paused = fromMain { player.currentPosition }
        SystemClock.sleep(400)

        assertThat(spotify.calls).contains("pause")
        assertThat(fromMain { player.isPlaying }).isFalse()
        assertThat(fromMain { player.currentPosition }).isEqualTo(paused)

        onMain { player.play() }
        settle()
        assertThat(spotify.calls).contains("resume:phone")
        assertThat(fromMain { player.isPlaying }).isTrue()
    }

    @Test
    fun skippingAndSeekingAreForwardedToSpotify() {
        onMain { player.startQueue(queue, startIndex = 0) }
        settle()

        assertThat(fromMain { player.hasNextMediaItem() }).isTrue()
        onMain { player.seekToNextMediaItem() }
        settle()
        assertThat(spotify.calls).contains("play:phone:3:1:0")
        assertThat(fromMain { player.currentMediaItemIndex }).isEqualTo(1)

        onMain { player.seekTo(42_000L) }
        settle()
        assertThat(spotify.calls).contains("seek:42000")
        assertThat(fromMain { player.currentPosition }).isAtLeast(42_000L)

        onMain { player.seekToPreviousMediaItem() }
        settle()
        assertThat(spotify.calls.last()).isEqualTo("play:phone:3:0:0")
        assertThat(fromMain { player.currentMediaItemIndex }).isEqualTo(0)
    }

    @Test
    fun aMissingDeviceIsReportedAndNothingPlays() {
        spotify.devices = emptyList()

        onMain { player.startQueue(queue, startIndex = 0) }
        settle()

        assertThat(events).containsExactly(SpotifyPlaybackEvent.NoDevice)
        assertThat(spotify.calls).containsExactly("devices")
        assertThat(fromMain { player.isPlaying }).isFalse()
        assertThat(fromMain { player.playWhenReady }).isFalse()
    }

    @Test
    fun aDeviceThatVanishedIsReportedAndLookedUpAgainNextTime() {
        spotify.failPlayWith = SpotifyNotFoundException("NO_ACTIVE_DEVICE")
        onMain { player.startQueue(queue, startIndex = 0) }
        settle()
        assertThat(events).containsExactly(SpotifyPlaybackEvent.NoDevice)

        spotify.failPlayWith = null
        onMain { player.startQueue(queue, startIndex = 0) }
        settle()

        assertThat(spotify.calls.count { it == "devices" }).isEqualTo(2)
        assertThat(fromMain { player.isPlaying }).isTrue()
    }

    @Test
    fun spotifyAdvancingOnItsOwnMovesTheCurrentItem() {
        onMain { player.startQueue(queue, startIndex = 0) }
        settle()
        spotify.snapshot = SpotifyPlaybackSnapshot(
            isPlaying = true,
            progressMs = 5_000L,
            trackUri = "spotify:track:t2",
            durationMs = 200_000L,
            deviceId = "phone"
        )

        // One settle period plus two polls.
        SystemClock.sleep(6_000)
        instrumentation.waitForIdleSync()

        assertThat(fromMain { player.currentMediaItemIndex }).isEqualTo(2)
        assertThat(fromMain { player.currentPosition }).isAtLeast(5_000L)
        assertThat(fromMain { player.isPlaying }).isTrue()
    }

    @Test
    fun localItemsAreHandedBackInsteadOfPlayed() {
        onMain { player.startQueue(queue, startIndex = 0) }
        settle()
        val local = MediaItem.Builder().setMediaId("42").setUri("content://media/external/audio/media/42").build()

        onMain { player.setMediaItem(local) }
        settle()

        assertThat(handedBack).hasSize(1)
        assertThat(handedBack.single().single().mediaId).isEqualTo("42")
    }

    @Test
    fun deactivatingPausesSpotifyAndEmptiesThePlayer() {
        onMain { player.startQueue(queue, startIndex = 0) }
        settle()

        onMain { player.deactivate() }
        settle()

        assertThat(spotify.calls.last()).isEqualTo("pause")
        assertThat(fromMain { player.playbackState }).isEqualTo(Player.STATE_IDLE)
        assertThat(fromMain { player.mediaItemCount }).isEqualTo(0)
        assertThat(fromMain { player.isActiveSource }).isFalse()
    }
}
