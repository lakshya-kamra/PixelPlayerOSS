package com.lostf1sh.pixelplayeross.data.service.player

import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackCommands
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackEvent
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyQueueItem
import com.lostf1sh.pixelplayeross.data.spotify.locateSpotifyQueueIndex
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaybackSnapshot
import com.lostf1sh.pixelplayeross.data.spotify.pickSpotifyDevice
import com.lostf1sh.pixelplayeross.data.spotify.toSpotifyPlaybackEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * A Media3 player whose audio is produced elsewhere: by a Spotify client, normally the Spotify
 * app on this phone, which this class steers over Spotify Connect.
 *
 * Published as the media session's player while Spotify tracks are playing, so the app's
 * player screen, the notification and headset buttons work as they do for local music. There
 * is no audio pipeline here: the equalizer, crossfade and ReplayGain do not apply.
 *
 * Spotify does not push state changes to Web API clients, so the player polls while it is the
 * active source and estimates the position in between. Everything runs on [looper]'s thread.
 *
 * @param phoneNames names this phone may go by in Spotify's device list
 * @param onEvent failures worth telling the user about
 * @param onLocalPlaybackRequested called when the session is handed items that are not Spotify
 *   tracks, i.e. the user started local music; the owner must switch the session back
 */
@OptIn(UnstableApi::class)
class SpotifyRemotePlayer(
    looper: Looper,
    private val scope: CoroutineScope,
    private val commands: SpotifyPlaybackCommands,
    private val phoneNames: Set<String>,
    private val onEvent: (SpotifyPlaybackEvent) -> Unit,
    private val onLocalPlaybackRequested: (items: List<MediaItem>, startIndex: Int, startPositionMs: Long) -> Unit
) : SimpleBasePlayer(looper) {

    private var queue: List<SpotifyQueueItem> = emptyList()
    private var currentIndex = 0
    private var playWhenReady = false
    private var isBuffering = false

    /** Position at [positionAnchorRealtimeMs]; it advances from there while playing. */
    private var positionAnchorMs = 0L
    private var positionAnchorRealtimeMs = 0L

    private var deviceId: String? = null
    private var isSource = false
    private var pollJob: Job? = null
    private var commandJob: Job? = null

    /** Snapshots fetched before this moment may predate the last command and are ignored. */
    private var ignoreSnapshotsUntilRealtimeMs = 0L

    /** Whether this player is the one currently steering Spotify. */
    val isActiveSource: Boolean get() = isSource

    private val isAdvancing: Boolean get() = playWhenReady && !isBuffering && queue.isNotEmpty()

    private fun currentPositionMs(): Long {
        val elapsed = if (isAdvancing) SystemClock.elapsedRealtime() - positionAnchorRealtimeMs else 0L
        val duration = queue.getOrNull(currentIndex)?.durationMs ?: 0L
        val position = positionAnchorMs + elapsed
        return if (duration > 0L) position.coerceIn(0L, duration) else position.coerceAtLeast(0L)
    }

    private fun anchorPosition(positionMs: Long) {
        positionAnchorMs = positionMs.coerceAtLeast(0L)
        positionAnchorRealtimeMs = SystemClock.elapsedRealtime()
    }

    override fun getState(): State {
        val builder = State.Builder()
            .setAvailableCommands(AVAILABLE_COMMANDS)
            .setPlayWhenReady(playWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)

        if (queue.isEmpty()) {
            return builder.setPlaybackState(STATE_IDLE).build()
        }

        val playlist = queue.mapIndexed { index, item ->
            MediaItemData.Builder(/* uid = */ "$index:${item.uri}")
                .setMediaItem(item.mediaItem)
                .setMediaMetadata(item.mediaItem.mediaMetadata)
                .setDurationUs(if (item.durationMs > 0L) item.durationMs * 1000L else C.TIME_UNSET)
                .setIsSeekable(true)
                .build()
        }
        val position = currentPositionMs()
        return builder
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(currentIndex.coerceIn(0, queue.lastIndex))
            .setPlaybackState(if (isBuffering) STATE_BUFFERING else STATE_READY)
            .setContentPositionMs(
                if (isAdvancing) PositionSupplier.getExtrapolating(position, 1f)
                else PositionSupplier.getConstant(position)
            )
            .build()
    }

    /** Makes this the playing source: starts [items] on Spotify at [startIndex]. */
    fun startQueue(items: List<SpotifyQueueItem>, startIndex: Int) {
        if (items.isEmpty()) return
        isSource = true
        queue = items
        playWhenReady = true
        beginTrack(startIndex.coerceIn(0, items.lastIndex), positionMs = 0L)
        startPolling()
    }

    /** Stops steering Spotify because another source took over. Pauses it unless told not to. */
    fun deactivate(pauseRemote: Boolean = true) {
        if (!isSource && queue.isEmpty()) return
        val wasPlaying = isSource && playWhenReady
        isSource = false
        pollJob?.cancel()
        commandJob?.cancel()
        queue = emptyList()
        currentIndex = 0
        playWhenReady = false
        isBuffering = false
        anchorPosition(0L)
        invalidateState()
        if (pauseRemote && wasPlaying) {
            scope.launch { commands.pause() }
        }
    }

    /** Tells Spotify to play the queue from [index]; used for the first start and every skip. */
    private fun beginTrack(index: Int, positionMs: Long) {
        currentIndex = index
        isBuffering = true
        anchorPosition(positionMs)
        invalidateState()

        val uris = queue.map { it.uri }
        runCommand(onFailure = {
            isBuffering = false
            playWhenReady = false
        }) {
            val device = resolveDevice().getOrThrow()
            commands.play(device, uris, index, positionMs).getOrThrow()
            isBuffering = false
            playWhenReady = true
            anchorPosition(positionMs)
        }
    }

    private suspend fun resolveDevice(): Result<String> {
        deviceId?.let { return Result.success(it) }
        return commands.devices().mapCatching { devices ->
            val device = pickSpotifyDevice(devices, phoneNames)
                ?: throw NoSpotifyDeviceException()
            device.id.also { deviceId = it }
        }
    }

    /**
     * Runs one command against Spotify, replacing any still in flight: the newest tap wins.
     * State is republished afterwards either way, and failures reach the user through
     * [onEvent].
     */
    private fun runCommand(onFailure: () -> Unit = {}, block: suspend () -> Unit) {
        commandJob?.cancel()
        ignoreSnapshotsUntilRealtimeMs = Long.MAX_VALUE
        commandJob = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "$TAG: Command failed")
                // A device that went away is looked up again on the next attempt.
                deviceId = null
                onFailure()
                onEvent(
                    if (e is NoSpotifyDeviceException) SpotifyPlaybackEvent.NoDevice
                    else e.toSpotifyPlaybackEvent()
                )
            }
            ignoreSnapshotsUntilRealtimeMs = SystemClock.elapsedRealtime() + SNAPSHOT_SETTLE_MS
            invalidateState()
        }
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (queue.isEmpty()) return Futures.immediateVoidFuture()
        val previous = this.playWhenReady
        // Freeze or restart the position estimate at the moment of the request.
        anchorPosition(currentPositionMs())
        this.playWhenReady = playWhenReady
        runCommand(onFailure = { this.playWhenReady = previous }) {
            if (playWhenReady) {
                commands.resume(resolveDevice().getOrThrow()).getOrThrow()
                anchorPosition(positionAnchorMs)
            } else {
                commands.pause().getOrThrow()
            }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (queue.isEmpty()) return Futures.immediateVoidFuture()
        val targetIndex = if (mediaItemIndex == C.INDEX_UNSET) currentIndex else mediaItemIndex
        val targetPosition = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
        if (targetIndex !in queue.indices) return Futures.immediateVoidFuture()

        if (targetIndex != currentIndex) {
            playWhenReady = true
            beginTrack(targetIndex, targetPosition)
        } else {
            val previous = currentPositionMs()
            anchorPosition(targetPosition)
            runCommand(onFailure = { anchorPosition(previous) }) {
                commands.seek(targetPosition).getOrThrow()
                anchorPosition(targetPosition)
            }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<*> {
        // Spotify queues arrive through startQueue; anything set through the session is local
        // music, which this player cannot play. Hand the session back to whoever can.
        if (mediaItems.isNotEmpty()) {
            onLocalPlaybackRequested(mediaItems.toList(), startIndex, startPositionMs)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> {
        if (queue.isNotEmpty() && playWhenReady) {
            anchorPosition(currentPositionMs())
            playWhenReady = false
            runCommand { commands.pause().getOrThrow() }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        pollJob?.cancel()
        commandJob?.cancel()
        isSource = false
        return Futures.immediateVoidFuture()
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive && isSource) {
                delay(if (playWhenReady) POLL_PLAYING_MS else POLL_PAUSED_MS)
                val requestedAt = SystemClock.elapsedRealtime()
                val snapshot = commands.playbackState().getOrNull() ?: continue
                // Ignore a reply that raced a command: it may describe the state before it.
                if (requestedAt < ignoreSnapshotsUntilRealtimeMs) continue
                applySnapshot(snapshot)
            }
        }
    }

    private fun applySnapshot(snapshot: SpotifyPlaybackSnapshot) {
        if (queue.isEmpty()) return
        // An unknown track means the account was pointed at something else from another app;
        // the queue shown here is kept and only the position follows.
        val index = locateSpotifyQueueIndex(queue.map { it.uri }, snapshot.trackUri, currentIndex)
        if (index != null) currentIndex = index
        isBuffering = false
        playWhenReady = snapshot.isPlaying
        anchorPosition(snapshot.progressMs)
        invalidateState()
    }

    private class NoSpotifyDeviceException : Exception("No Spotify device available")

    private companion object {
        const val TAG = "SpotifyRemotePlayer"
        const val POLL_PLAYING_MS = 2_000L
        const val POLL_PAUSED_MS = 8_000L

        /** How long Spotify's reported state can lag behind a command it just accepted. */
        const val SNAPSHOT_SETTLE_MS = 1_500L

        val AVAILABLE_COMMANDS: Player.Commands = Player.Commands.Builder()
            .addAll(
                COMMAND_PLAY_PAUSE,
                COMMAND_PREPARE,
                COMMAND_STOP,
                COMMAND_SEEK_TO_DEFAULT_POSITION,
                COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_TO_NEXT,
                COMMAND_SEEK_TO_MEDIA_ITEM,
                COMMAND_SEEK_BACK,
                COMMAND_SEEK_FORWARD,
                COMMAND_GET_CURRENT_MEDIA_ITEM,
                COMMAND_GET_TIMELINE,
                COMMAND_GET_METADATA,
                COMMAND_SET_MEDIA_ITEM,
                COMMAND_CHANGE_MEDIA_ITEMS,
                COMMAND_RELEASE
            )
            .build()
    }
}
