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
import com.lostf1sh.pixelplayeross.data.spotify.RemoteTrackChange
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlayQueue
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackCommands
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackEvent
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyQueueItem
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaybackSnapshot
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import com.lostf1sh.pixelplayeross.data.spotify.pickSpotifyDevice
import com.lostf1sh.pixelplayeross.data.spotify.toSong
import com.lostf1sh.pixelplayeross.data.spotify.toSpotifyPlaybackEvent
import com.lostf1sh.pixelplayeross.data.spotify.toSpotifyQueueItem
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
 * player screen, queue, notification and headset buttons work as they do for local music.
 * There is no audio pipeline here: the equalizer, crossfade and ReplayGain do not apply.
 *
 * The queue is the app's own ([SpotifyPlayQueue]). Spotify is sent a list of its tracks and
 * moves through them by itself, which keeps transitions gapless; when the queue is shuffled,
 * reordered or added to, the list Spotify holds goes stale, and this class hands it the right
 * track as the current one ends rather than interrupting it. When Spotify plays something the
 * app did not line up, the queue follows it instead.
 *
 * Spotify does not push state changes to Web API clients, so the player polls while it is the
 * active source and estimates the position in between. Everything runs on [looper]'s thread.
 *
 * @param phoneNames names this phone may go by in Spotify's device list
 * @param onEvent failures worth telling the user about
 * @param onLocalPlaybackRequested called when the session is handed items that are not Spotify
 *   tracks, i.e. the user started local music; the owner must switch the session back
 * @param entryFor builds a queue entry for a track Spotify reports; null if it cannot be shown
 */
@OptIn(UnstableApi::class)
class SpotifyRemotePlayer(
    looper: Looper,
    private val scope: CoroutineScope,
    private val commands: SpotifyPlaybackCommands,
    private val phoneNames: Set<String>,
    private val onEvent: (SpotifyPlaybackEvent) -> Unit,
    private val onLocalPlaybackRequested: (items: List<MediaItem>, startIndex: Int, startPositionMs: Long) -> Unit,
    private val entryFor: (SpotifyTrack) -> SpotifyQueueItem? = { it.toSong().toSpotifyQueueItem() }
) : SimpleBasePlayer(looper) {

    private val queue = SpotifyPlayQueue<SpotifyQueueItem> { it.uri }

    /** The timeline built from [queue]'s entries, rebuilt only when the entries change. */
    private var builtFor: List<SpotifyQueueItem>? = null
    private var builtPlaylist: List<MediaItemData> = emptyList()

    private var playWhenReady = false
    private var isBuffering = false
    private var repeatMode = REPEAT_MODE_OFF

    /** Position at [positionAnchorRealtimeMs]; it advances from there while playing. */
    private var positionAnchorMs = 0L
    private var positionAnchorRealtimeMs = 0L

    private var deviceId: String? = null
    private var isSource = false
    private var pollJob: Job? = null
    private var commandJob: Job? = null
    private var handoffJob: Job? = null
    private var upcomingJob: Job? = null

    /** Snapshots fetched before this moment may predate the last command and are ignored. */
    private var ignoreSnapshotsUntilRealtimeMs = 0L

    /** When Spotify's own shuffle or repeat was last corrected, so a refusal is not retried at once. */
    private var lastModeFixRealtimeMs = 0L

    /** Whether this player is the one currently steering Spotify. */
    val isActiveSource: Boolean get() = isSource

    private val isAdvancing: Boolean get() = playWhenReady && !isBuffering && !queue.isEmpty

    private fun currentPositionMs(): Long {
        val elapsed = if (isAdvancing) SystemClock.elapsedRealtime() - positionAnchorRealtimeMs else 0L
        val duration = queue.current?.durationMs ?: 0L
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
            .setRepeatMode(repeatMode)

        if (queue.isEmpty) {
            return builder.setPlaybackState(STATE_IDLE).build()
        }

        val position = currentPositionMs()
        return builder
            .setPlaylist(playlist())
            .setCurrentMediaItemIndex(queue.currentIndex.coerceIn(0, queue.items.lastIndex))
            .setPlaybackState(if (isBuffering) STATE_BUFFERING else STATE_READY)
            .setContentPositionMs(
                if (isAdvancing) PositionSupplier.getExtrapolating(position, 1f)
                else PositionSupplier.getConstant(position)
            )
            .build()
    }

    private fun playlist(): List<MediaItemData> {
        val items = queue.items
        if (items !== builtFor) {
            builtPlaylist = items.map { item ->
                // Keyed by entry, not by place: reordering the queue must not look like a new track.
                MediaItemData.Builder(/* uid = */ item.key)
                    .setMediaItem(item.mediaItem)
                    .setMediaMetadata(item.mediaItem.mediaMetadata)
                    .setDurationUs(if (item.durationMs > 0L) item.durationMs * 1000L else C.TIME_UNSET)
                    .setIsSeekable(true)
                    .build()
            }
            builtFor = items
        }
        return builtPlaylist
    }

    /** Makes this the playing source: starts [items] on Spotify at [startIndex]. */
    fun startQueue(items: List<SpotifyQueueItem>, startIndex: Int) {
        if (items.isEmpty()) return
        isSource = true
        queue.set(items, startIndex)
        playWhenReady = true
        beginTrack(queue.currentIndex, positionMs = 0L)
        startPolling()
    }

    /**
     * Makes this the playing source for an album, playlist or artist played by its address.
     * Spotify lines the tracks up; the queue here fills in as it reports them.
     */
    fun startContext(contextUri: String) {
        isSource = true
        queue.follow()
        playWhenReady = true
        isBuffering = false
        anchorPosition(0L)
        invalidateState()
        runCommand(onFailure = { playWhenReady = false }) {
            val device = resolveDevice().getOrThrow()
            commands.playContext(device, contextUri).getOrThrow()
        }
    }

    /**
     * Tells Spotify's own shuffle what the app's shuffle button was set to. Only matters while
     * following: a queue the app lines up is shuffled by reordering it instead.
     */
    fun onAppShuffleChanged(enabled: Boolean) {
        if (!isSource || !queue.isFollowing) return
        scope.launch {
            commands.setShuffle(enabled)
            refreshUpcoming()
        }
    }

    /** Stops steering Spotify because another source took over. Pauses it unless told not to. */
    fun deactivate(pauseRemote: Boolean = true) {
        if (!isSource && queue.isEmpty) return
        val wasPlaying = isSource && playWhenReady
        isSource = false
        pollJob?.cancel()
        commandJob?.cancel()
        handoffJob?.cancel()
        upcomingJob?.cancel()
        queue.clear()
        playWhenReady = false
        isBuffering = false
        anchorPosition(0L)
        invalidateState()
        if (pauseRemote && wasPlaying) {
            scope.launch { commands.pause() }
        }
    }

    /** Tells Spotify to play the queue from [index]; used for the first start, skips and handoffs. */
    private fun beginTrack(index: Int, positionMs: Long) {
        val plan = queue.planPlay(index)
        if (plan.uris.isEmpty()) return
        isBuffering = true
        anchorPosition(positionMs)
        invalidateState()

        runCommand(onFailure = {
            isBuffering = false
            playWhenReady = false
        }) {
            val device = resolveDevice().getOrThrow()
            commands.play(device, plan.uris, plan.offset, positionMs).getOrThrow()
            isBuffering = false
            playWhenReady = true
            anchorPosition(positionMs)
        }
    }

    /** Moves one track forward or back in what Spotify itself has lined up. */
    private fun skipRemote(forward: Boolean, targetIndex: Int) {
        queue.assume(targetIndex)
        isBuffering = true
        anchorPosition(0L)
        invalidateState()
        runCommand(onFailure = { isBuffering = false }) {
            if (forward) commands.skipNext().getOrThrow() else commands.skipPrevious().getOrThrow()
            isBuffering = false
            playWhenReady = true
            anchorPosition(0L)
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
        handoffJob?.cancel()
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
            armHandoff()
            // Ask Spotify what came of it as soon as its answer can be trusted.
            if (isSource) startPolling(firstDelayMs = SNAPSHOT_SETTLE_MS + POLL_AFTER_COMMAND_MS)
        }
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (queue.isEmpty) return Futures.immediateVoidFuture()
        val previous = this.playWhenReady
        // Freeze or restart the position estimate at the moment of the request.
        val position = currentPositionMs()
        anchorPosition(position)
        this.playWhenReady = playWhenReady
        runCommand(onFailure = { this.playWhenReady = previous }) {
            if (!playWhenReady) {
                commands.pause().getOrThrow()
                return@runCommand
            }
            val resumed = commands.resume(resolveDevice().getOrThrow())
            if (resumed.isFailure) {
                if (queue.isFollowing) resumed.getOrThrow()
                // Spotify was closed or lost its place while paused: hand it the queue again.
                deviceId = null
                val plan = queue.planPlay(queue.currentIndex)
                commands.play(resolveDevice().getOrThrow(), plan.uris, plan.offset, position).getOrThrow()
            }
            anchorPosition(position)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (queue.isEmpty) return Futures.immediateVoidFuture()
        val currentIndex = queue.currentIndex
        val targetIndex = if (mediaItemIndex == C.INDEX_UNSET) currentIndex else mediaItemIndex
        val targetPosition = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
        if (targetIndex !in queue.items.indices) return Futures.immediateVoidFuture()

        when {
            targetIndex == currentIndex -> {
                val previous = currentPositionMs()
                anchorPosition(targetPosition)
                runCommand(onFailure = { anchorPosition(previous) }) {
                    commands.seek(targetPosition).getOrThrow()
                    anchorPosition(targetPosition)
                }
            }
            // What comes next is Spotify's to decide while following; step through its list.
            queue.isFollowing && targetIndex == currentIndex + 1 -> skipRemote(forward = true, targetIndex)
            queue.isFollowing && targetIndex == currentIndex - 1 -> skipRemote(forward = false, targetIndex)
            else -> {
                playWhenReady = true
                beginTrack(targetIndex, targetPosition)
            }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<*> {
        if (mediaItems.isEmpty()) return Futures.immediateVoidFuture()
        val entries = mediaItems.mapNotNull { it.toSpotifyQueueItem() }
        if (entries.size != mediaItems.size) {
            // Anything that is not a Spotify track is local music, which this player cannot
            // play. Hand the session back to whoever can.
            onLocalPlaybackRequested(mediaItems.toList(), startIndex, startPositionMs)
            return Futures.immediateVoidFuture()
        }

        val index = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, entries.lastIndex)
        val playing = queue.current
        if (isSource && playing != null && playing.uri == entries[index].uri) {
            // The app rewrote the queue around the playing track (shuffling a long queue does
            // this). Keep the entry so the track is seen to carry on, not start again.
            val kept = entries.toMutableList().also { it[index] = playing }
            queue.set(kept, index)
            invalidateState()
            armHandoff()
        } else {
            isSource = true
            queue.set(entries, index)
            playWhenReady = true
            beginTrack(queue.currentIndex, if (startPositionMs == C.TIME_UNSET) 0L else startPositionMs)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
        // Local songs cannot join a Spotify queue; the app tells the user before it gets here.
        val entries = mediaItems.mapNotNull { it.toSpotifyQueueItem() }
        if (entries.isEmpty()) return Futures.immediateVoidFuture()
        val following = queue.isFollowing
        queue.insert(index, entries)
        if (following) {
            // Spotify's own queue is the only way to line a track up in what it is playing.
            scope.launch { entries.forEach { commands.addToQueue(it.uri) } }
        }
        armHandoff()
        return Futures.immediateVoidFuture()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        queue.move(fromIndex, toIndex, newIndex)
        armHandoff()
        return Futures.immediateVoidFuture()
    }

    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: MutableList<MediaItem>
    ): ListenableFuture<*> {
        val entries = mediaItems.mapNotNull { it.toSpotifyQueueItem() }
        val playingReplaced = queue.replace(fromIndex, toIndex, entries)
        afterPlayingEntryMaybeGone(playingReplaced)
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val playingRemoved = queue.remove(fromIndex, toIndex)
        afterPlayingEntryMaybeGone(playingRemoved)
        return Futures.immediateVoidFuture()
    }

    /** After an edit that may have taken the playing entry away: play what took its place. */
    private fun afterPlayingEntryMaybeGone(gone: Boolean) {
        when {
            queue.isEmpty -> {
                val wasPlaying = playWhenReady
                playWhenReady = false
                isBuffering = false
                anchorPosition(0L)
                handoffJob?.cancel()
                if (wasPlaying) runCommand { commands.pause().getOrThrow() }
            }
            gone && playWhenReady -> beginTrack(queue.currentIndex, 0L)
            gone -> anchorPosition(0L)
            else -> armHandoff()
        }
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        this.repeatMode = repeatMode
        queue.repeatAll = repeatMode == REPEAT_MODE_ALL
        queue.repeatOne = repeatMode == REPEAT_MODE_ONE
        if (isSource && !queue.isEmpty) {
            val state = spotifyRepeatState(repeatMode, following = queue.isFollowing)
            // Leave the correction below alone until Spotify has had time to take this.
            lastModeFixRealtimeMs = SystemClock.elapsedRealtime()
            scope.launch { commands.setRepeat(state) }
        }
        armHandoff()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> {
        if (!queue.isEmpty && playWhenReady) {
            anchorPosition(currentPositionMs())
            playWhenReady = false
            runCommand { commands.pause().getOrThrow() }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        pollJob?.cancel()
        commandJob?.cancel()
        handoffJob?.cancel()
        upcomingJob?.cancel()
        isSource = false
        return Futures.immediateVoidFuture()
    }

    private fun startPolling(firstDelayMs: Long = POLL_PLAYING_MS) {
        pollJob?.cancel()
        pollJob = scope.launch {
            var wait = firstDelayMs
            while (isActive && isSource) {
                delay(wait)
                wait = if (playWhenReady) POLL_PLAYING_MS else POLL_PAUSED_MS
                val requestedAt = SystemClock.elapsedRealtime()
                val snapshot = commands.playbackState().getOrNull() ?: continue
                // Ignore a reply that raced a command: it may describe the state before it.
                if (requestedAt < ignoreSnapshotsUntilRealtimeMs) continue
                applySnapshot(snapshot)
            }
        }
    }

    private fun applySnapshot(snapshot: SpotifyPlaybackSnapshot) {
        if (!isSource) return
        when (val change = queue.onRemoteTrack(snapshot.trackUri) { snapshot.track?.let(entryFor) }) {
            is RemoteTrackChange.Misplaced -> {
                // The handoff was missed and Spotify went its own way; put it right.
                val wanted = change.wantedIndex
                if (wanted != null) beginTrack(wanted, 0L) else stopAtQueueEnd()
                return
            }
            RemoteTrackChange.Adopted, RemoteTrackChange.Moved -> if (queue.isFollowing) refreshUpcoming()
            RemoteTrackChange.None -> Unit
        }
        if (queue.isEmpty) return

        isBuffering = false
        playWhenReady = snapshot.isPlaying
        anchorPosition(snapshot.progressMs)
        reconcileModes(snapshot)
        invalidateState()
        armHandoff()
    }

    /**
     * Keeps Spotify's own shuffle and repeat from fighting the queue. While the queue is in
     * charge, Spotify must not shuffle the list it was sent or loop it; while following, the
     * repeat button shows what Spotify is doing.
     */
    private fun reconcileModes(snapshot: SpotifyPlaybackSnapshot) {
        if (queue.isFollowing) {
            repeatMode = when (snapshot.repeatState) {
                "track" -> REPEAT_MODE_ONE
                "context" -> REPEAT_MODE_ALL
                else -> REPEAT_MODE_OFF
            }
            queue.repeatAll = repeatMode == REPEAT_MODE_ALL
            queue.repeatOne = repeatMode == REPEAT_MODE_ONE
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastModeFixRealtimeMs < MODE_FIX_INTERVAL_MS) return
        val wantedRepeat = spotifyRepeatState(repeatMode, following = false)
        val fixShuffle = snapshot.shuffle
        val fixRepeat = snapshot.repeatState != wantedRepeat
        if (!fixShuffle && !fixRepeat) return
        lastModeFixRealtimeMs = now
        scope.launch {
            if (fixShuffle) commands.setShuffle(false)
            if (fixRepeat) commands.setRepeat(wantedRepeat)
        }
    }

    /** While following, lists what Spotify says it will play next after the playing track. */
    private fun refreshUpcoming() {
        upcomingJob?.cancel()
        upcomingJob = scope.launch {
            val tracks = commands.upcoming().getOrNull() ?: return@launch
            if (!isSource || !queue.isFollowing) return@launch
            queue.setUpcoming(tracks.mapNotNull(entryFor))
            invalidateState()
        }
    }

    /**
     * Arranges for Spotify to be told what to play as the current track ends, if left to itself
     * it would play something other than the queue's next entry. Waiting for the end, rather
     * than resending the queue the moment it is edited, keeps the playing track uninterrupted.
     */
    private fun armHandoff() {
        handoffJob?.cancel()
        if (!isSource || !isAdvancing || !queue.needsHandoff()) return
        val duration = queue.current?.durationMs ?: 0L
        if (duration <= 0L) return
        val remaining = duration - currentPositionMs()
        handoffJob = scope.launch {
            delay((remaining - HANDOFF_LEAD_MS).coerceAtLeast(0L))
            if (!isSource || !isAdvancing || !queue.needsHandoff()) return@launch
            val next = queue.nextIndex()
            if (next != null) beginTrack(next, 0L) else stopAtQueueEnd()
        }
    }

    /** The queue has ended but Spotify has more lined up: stop it there. */
    private fun stopAtQueueEnd() {
        anchorPosition(currentPositionMs())
        playWhenReady = false
        runCommand { commands.pause().getOrThrow() }
    }

    private class NoSpotifyDeviceException : Exception("No Spotify device available")

    private companion object {
        const val TAG = "SpotifyRemotePlayer"
        const val POLL_PLAYING_MS = 2_000L
        const val POLL_PAUSED_MS = 8_000L
        const val POLL_AFTER_COMMAND_MS = 250L

        /** How long Spotify's reported state can lag behind a command it just accepted. */
        const val SNAPSHOT_SETTLE_MS = 1_500L

        /**
         * How long before a track's end a handoff is sent. It has to arrive before Spotify
         * moves on by itself, and the position here is an estimate that can run a little late.
         */
        const val HANDOFF_LEAD_MS = 1_000L

        const val MODE_FIX_INTERVAL_MS = 10_000L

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
                COMMAND_SET_REPEAT_MODE,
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

/**
 * Spotify's word for a repeat mode. A queue the app lines up repeats itself by handing Spotify
 * its first track again, so Spotify is only ever asked to repeat a single track; while
 * following, repeating everything is Spotify's to do.
 */
internal fun spotifyRepeatState(repeatMode: Int, following: Boolean): String = when {
    repeatMode == Player.REPEAT_MODE_ONE -> "track"
    following && repeatMode == Player.REPEAT_MODE_ALL -> "context"
    else -> "off"
}
