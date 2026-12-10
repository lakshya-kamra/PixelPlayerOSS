package com.lostf1sh.pixelplayeross.presentation.spotify.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lostf1sh.pixelplayeross.data.database.SpotifyPlaylistEntity
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyEditNotAllowedException
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyLibraryEditor
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackController
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackEvent
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyRepository
import com.lostf1sh.pixelplayeross.data.spotify.SpotifySyncState
import com.lostf1sh.pixelplayeross.data.spotify.toSong
import com.lostf1sh.pixelplayeross.data.spotify.toTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The collection whose songs the dashboard is showing. */
sealed interface SpotifyCollection {
    val id: String

    data object LikedSongs : SpotifyCollection {
        override val id: String = SpotifyTrackEntity.LIKED_COLLECTION_ID
    }

    data class Playlist(override val id: String) : SpotifyCollection
}

/** A library edit that Spotify refused or could not be carried out. */
sealed interface SpotifyEditMessage {
    /** The sign-in is missing the scopes for editing; reconnecting fixes it. */
    data object NeedsReconnect : SpotifyEditMessage
    /** [message] is what went wrong in Spotify's or the system's words, when it gave any. */
    data class Failed(val message: String?) : SpotifyEditMessage
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SpotifyDashboardViewModel @Inject constructor(
    private val repository: SpotifyRepository,
    private val playbackController: SpotifyPlaybackController,
    private val editor: SpotifyLibraryEditor
) : ViewModel() {

    /** Reasons playback could not start, for the screen to explain once each. */
    val playbackEvents: SharedFlow<SpotifyPlaybackEvent> = playbackController.events

    val isLoggedIn: StateFlow<Boolean> = repository.isLoggedInFlow
    val syncState: StateFlow<SpotifySyncState> = repository.syncState
    val displayName: String? get() = repository.displayName
    val userId: String? get() = repository.userId
    val canEdit: Boolean get() = editor.canEdit

    val playlists: StateFlow<ImmutableList<SpotifyPlaylistEntity>> = repository.getPlaylists()
        .map { it.toImmutableList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), persistentListOf())

    val likedSongCount: StateFlow<Int> = repository.getLikedTrackCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _openCollection = MutableStateFlow<SpotifyCollection?>(null)
    val openCollection: StateFlow<SpotifyCollection?> = _openCollection.asStateFlow()

    /** The open playlist's row, or null while Liked Songs or nothing is open. */
    val openPlaylist: StateFlow<SpotifyPlaylistEntity?> = _openCollection
        .flatMapLatest { collection ->
            if (collection is SpotifyCollection.Playlist) repository.getPlaylist(collection.id) else flowOf(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val tracks: StateFlow<ImmutableList<SpotifyTrackEntity>> = _openCollection
        .flatMapLatest { collection ->
            if (collection == null) flowOf(emptyList()) else repository.getTracks(collection.id)
        }
        .map { it.toImmutableList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), persistentListOf())

    private val _editMessage = MutableStateFlow<SpotifyEditMessage?>(null)
    val editMessage: StateFlow<SpotifyEditMessage?> = _editMessage.asStateFlow()

    private val _editBusyKeys = MutableStateFlow<Set<String>>(emptySet())
    val editBusyKeys: StateFlow<Set<String>> = _editBusyKeys.asStateFlow()

    init {
        if (repository.isLoggedIn && repository.isSyncDue) {
            repository.requestSync()
        }
    }

    fun sync() = repository.requestSync()

    fun dismissSyncResult() = repository.clearSyncResult()

    fun dismissEditMessage() {
        _editMessage.value = null
    }

    fun open(collection: SpotifyCollection) {
        _openCollection.value = collection
    }

    fun closeCollection() {
        _openCollection.value = null
    }

    /** Plays the open collection through Spotify, starting at [track]. */
    fun play(track: SpotifyTrackEntity) {
        val shown = tracks.value
        playbackController.play(shown.map { it.toSong() }, shown.indexOf(track).coerceAtLeast(0))
    }

    /** Plays the open collection in order from the start. */
    fun playFromStart() {
        val shown = tracks.value
        if (shown.isEmpty()) return
        playbackController.play(shown.map { it.toSong() }, 0)
    }

    /** Plays the open collection in a random order. */
    fun shufflePlay() {
        val shown = tracks.value
        if (shown.isEmpty()) return
        playbackController.play(shown.shuffled().map { it.toSong() }, 0)
    }

    /** Plays a Spotify context (album/playlist/artist) in Spotify's own order. */
    fun playContext(contextUri: String) {
        playbackController.playContext(contextUri)
    }

    fun logout() {
        viewModelScope.launch { repository.logout() }
    }

    fun createPlaylist(name: String, onSuccess: () -> Unit = {}) {
        launchEdit("createPlaylist", onSuccess = onSuccess) { editor.createPlaylist(name).map { } }
    }

    fun renamePlaylist(playlistId: String, name: String, onSuccess: () -> Unit = {}) {
        launchEdit("renamePlaylist:$playlistId", onSuccess = onSuccess) {
            editor.renamePlaylist(playlistId, name)
        }
    }

    fun deletePlaylist(playlistId: String, onSuccess: () -> Unit = {}) {
        launchEdit("deletePlaylist:$playlistId", onSuccess = {
            closeCollection()
            onSuccess()
        }) {
            editor.deletePlaylist(playlistId)
        }
    }

    fun removeFromPlaylist(playlistId: String, uri: String) {
        launchEdit("removeFromPlaylist:$playlistId:$uri") {
            editor.removeFromPlaylist(playlistId, uri)
        }
    }

    fun unlike(track: SpotifyTrackEntity) {
        launchEdit("unlike:${track.uri}") {
            editor.setLiked(track.toTrack(), liked = false)
        }
    }

    private fun launchEdit(
        key: String,
        onSuccess: () -> Unit = {},
        block: suspend () -> Result<Unit>
    ) {
        if (!tryStartEdit(key)) return
        viewModelScope.launch {
            val result = block()
            finishEdit(key)
            result.onSuccess { onSuccess() }
                .onFailure { _editMessage.value = it.toEditMessage() }
        }
    }

    private fun tryStartEdit(key: String): Boolean {
        val current = _editBusyKeys.value
        if (key in current) return false
        _editBusyKeys.value = current + key
        return true
    }

    private fun finishEdit(key: String) {
        _editBusyKeys.value = _editBusyKeys.value - key
    }

    private fun Throwable.toEditMessage(): SpotifyEditMessage = when (this) {
        is SpotifyEditNotAllowedException -> SpotifyEditMessage.NeedsReconnect
        else -> SpotifyEditMessage.Failed(message)
    }
}

