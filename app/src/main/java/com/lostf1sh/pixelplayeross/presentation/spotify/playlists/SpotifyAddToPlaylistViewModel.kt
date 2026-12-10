package com.lostf1sh.pixelplayeross.presentation.spotify.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lostf1sh.pixelplayeross.data.database.SpotifyPlaylistEntity
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyEditNotAllowedException
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyLibraryEditor
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyRepository
import com.lostf1sh.pixelplayeross.data.spotify.toSpotifyTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface SpotifyAddToPlaylistMessage {
    data class Added(val playlistName: String, val addedCount: Int) : SpotifyAddToPlaylistMessage
    /** [message] is what went wrong in Spotify's or the system's words, when it gave any. */
    data class Failed(val message: String?, val needsReconnect: Boolean = false) : SpotifyAddToPlaylistMessage
}

@HiltViewModel
class SpotifyAddToPlaylistViewModel @Inject constructor(
    private val repository: SpotifyRepository,
    private val editor: SpotifyLibraryEditor
) : ViewModel() {

    /** Playlists the signed-in user can add songs to. */
    val playlists: StateFlow<ImmutableList<SpotifyPlaylistEntity>> = repository.getPlaylists()
        .map { list ->
            val userId = repository.userId
            list.filter { playlist -> playlist.ownerId != null && playlist.ownerId == userId }
                .toImmutableList()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), persistentListOf())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<SpotifyAddToPlaylistMessage?>(null)
    val message: StateFlow<SpotifyAddToPlaylistMessage?> = _message.asStateFlow()

    fun dismissMessage() {
        _message.value = null
    }

    fun addToPlaylist(playlist: SpotifyPlaylistEntity, songs: List<Song>) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val result = editor.addToPlaylist(playlist.id, songs.map { it.toSpotifyTrack() })
            _busy.value = false
            result.onSuccess { count ->
                _message.value = SpotifyAddToPlaylistMessage.Added(playlist.name, count)
            }.onFailure { error ->
                _message.value = error.toAddMessage()
            }
        }
    }

    fun createPlaylistAndAdd(name: String, songs: List<Song>) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val createResult = editor.createPlaylist(name)
            val created = createResult.getOrElse { error ->
                _busy.value = false
                _message.value = error.toAddMessage()
                return@launch
            }
            val addResult = editor.addToPlaylist(created.id, songs.map { it.toSpotifyTrack() })
            _busy.value = false
            addResult.onSuccess { count ->
                _message.value = SpotifyAddToPlaylistMessage.Added(created.name, count)
            }.onFailure { error ->
                _message.value = error.toAddMessage()
            }
        }
    }

    private fun Throwable.toAddMessage(): SpotifyAddToPlaylistMessage {
        return if (this is SpotifyEditNotAllowedException) {
            SpotifyAddToPlaylistMessage.Failed(message = null, needsReconnect = true)
        } else {
            SpotifyAddToPlaylistMessage.Failed(message)
        }
    }
}
