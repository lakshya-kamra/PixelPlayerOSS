package com.lostf1sh.pixelplayeross.presentation.spotify.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lostf1sh.pixelplayeross.data.database.SpotifyPlaylistEntity
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackController
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackEvent
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyRepository
import com.lostf1sh.pixelplayeross.data.spotify.SpotifySyncState
import com.lostf1sh.pixelplayeross.data.spotify.toSong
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

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SpotifyDashboardViewModel @Inject constructor(
    private val repository: SpotifyRepository,
    private val playbackController: SpotifyPlaybackController
) : ViewModel() {

    /** Reasons playback could not start, for the screen to explain once each. */
    val playbackEvents: SharedFlow<SpotifyPlaybackEvent> = playbackController.events

    val isLoggedIn: StateFlow<Boolean> = repository.isLoggedInFlow
    val syncState: StateFlow<SpotifySyncState> = repository.syncState
    val displayName: String? get() = repository.displayName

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

    init {
        if (repository.isLoggedIn && repository.isSyncDue) {
            repository.requestSync()
        }
    }

    fun sync() = repository.requestSync()

    fun dismissSyncResult() = repository.clearSyncResult()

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

    fun logout() {
        viewModelScope.launch { repository.logout() }
    }
}
