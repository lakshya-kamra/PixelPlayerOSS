package com.lostf1sh.pixelplayeross.presentation.viewmodel

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lostf1sh.pixelplayeross.data.model.Album
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.repository.MusicRepository
import com.lostf1sh.pixelplayeross.data.offline.CloudOfflineRepository
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyAlbumIds
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyCatalog
import com.lostf1sh.pixelplayeross.data.spotify.toAlbum
import com.lostf1sh.pixelplayeross.data.spotify.toSong
import com.lostf1sh.pixelplayeross.presentation.navigation.Screen
import timber.log.Timber
import com.lostf1sh.pixelplayeross.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AlbumDetailUiState(
    val album: Album? = null,
    val songs: List<Song> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class AlbumDetailViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val musicRepository: MusicRepository,
    private val cloudOfflineRepository: CloudOfflineRepository,
    private val spotifyCatalog: SpotifyCatalog,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val _uiState = MutableStateFlow(AlbumDetailUiState())
    val uiState: StateFlow<AlbumDetailUiState> = _uiState.asStateFlow()
    val completedOfflineUris: StateFlow<Set<String>> = cloudOfflineRepository.observeCompleted()
        .map { downloads -> downloads.mapTo(mutableSetOf()) { it.sourceUri } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private var loadedAlbumId: Long? = null
    private var loadedSpotifyAlbumId: String? = null
    private var loadedSpotifyTrackId: String? = null

    init {
        val albumIdString: String? = savedStateHandle.get("albumId")
        val spotifyAlbumId = Screen.AlbumDetail.spotifyAlbumId(albumIdString)
        val spotifyTrackId = Screen.AlbumDetail.spotifyTrackId(albumIdString)
        if (spotifyAlbumId != null) {
            loadedSpotifyAlbumId = spotifyAlbumId
            loadSpotifyAlbum(spotifyAlbumId)
        } else if (spotifyTrackId != null) {
            loadedSpotifyTrackId = spotifyTrackId
            loadSpotifyAlbumOfTrack(spotifyTrackId)
        } else if (albumIdString != null) {
            val albumId = albumIdString.toLongOrNull()
            if (albumId != null) {
                loadedAlbumId = albumId
                loadAlbumData(albumId)
            } else {
                _uiState.update { it.copy(error = context.getString(R.string.invalid_album_id), isLoading = false) }
            }
        } else {
            _uiState.update { it.copy(error = context.getString(R.string.album_id_not_found), isLoading = false) }
        }
    }

    private fun loadAlbumData(id: Long) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val albumDetailsFlow = musicRepository.getAlbumById(id)
                val albumSongsFlow = musicRepository.getSongsForAlbum(id)

                combine(albumDetailsFlow, albumSongsFlow) { album, songs ->
                    if (album != null) {
                        AlbumDetailUiState(
                            album = album,
                            songs = songs.sortedWith(
                                compareBy<Song> { it.discNumber ?: 1 }
                                    .thenBy { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE }
                                    .thenBy { it.title.lowercase() }
                            ),
                            isLoading = false
                        )
                    } else {
                        AlbumDetailUiState(
                            error = context.getString(R.string.album_not_found),
                            isLoading = false
                        )
                    }
                }
                    .catch { e ->
                        emit(
                            AlbumDetailUiState(
                                error = context.getString(R.string.error_loading_album, e.localizedMessage ?: ""),
                                isLoading = false
                            )
                        )
                    }
                    .collect { newState ->
                        _uiState.value = newState
                    }

            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        error = context.getString(R.string.error_loading_album, e.localizedMessage ?: ""),
                        isLoading = false
                    )
                }
            }
        }
    }

    /** Re-attempts loading the album after a failure (wired to the error-state retry button). */
    fun retry() {
        val spotifyAlbumId = loadedSpotifyAlbumId
        val spotifyTrackId = loadedSpotifyTrackId
        when {
            spotifyAlbumId != null -> loadSpotifyAlbum(spotifyAlbumId)
            spotifyTrackId != null -> loadSpotifyAlbumOfTrack(spotifyTrackId)
            else -> loadedAlbumId?.let { loadAlbumData(it) }
        }
    }

    /**
     * Loads an album from Spotify's catalogue and shows it as one of the app's own, so the
     * screen needs no second version. Tracks Spotify will not play here are left out.
     */
    private fun loadSpotifyAlbum(spotifyAlbumId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val album = spotifyCatalog.album(spotifyAlbumId).getOrElse { error ->
                showSpotifyAlbumFailure(error)
                return@launch
            }
            val tracks = spotifyCatalog.albumTracks(album).getOrElse { error ->
                showSpotifyAlbumFailure(error)
                return@launch
            }
            _uiState.value = AlbumDetailUiState(
                album = album.toAlbum(),
                songs = tracks.filter { it.isPlayable }.map { it.toSong() },
                isLoading = false
            )
        }
    }

    /**
     * Shows the album a Spotify track is on, for a song whose album the app has not seen
     * since it started: one restored with the queue or listed in the play history.
     */
    private fun loadSpotifyAlbumOfTrack(spotifyTrackId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val track = spotifyCatalog.track(spotifyTrackId).getOrElse { error ->
                showSpotifyAlbumFailure(error)
                return@launch
            }
            val albumId = track.albumId
            if (albumId == null) {
                showSpotifyAlbumFailure(IllegalStateException("Spotify named no album for track $spotifyTrackId"))
                return@launch
            }
            SpotifyAlbumIds.remember(track.uri, albumId)
            loadedSpotifyAlbumId = albumId
            loadSpotifyAlbum(albumId)
        }
    }

    private fun showSpotifyAlbumFailure(error: Throwable) {
        Timber.w(error, "Could not load an album from Spotify")
        _uiState.value = AlbumDetailUiState(
            error = context.getString(R.string.spotify_album_load_failed),
            isLoading = false
        )
    }

    fun update(songs: List<Song>) {
        _uiState.update {
            it.copy(
                isLoading = false,
                songs = songs
            )
        }
    }

    fun downloadAlbum(songs: List<Song>) {
        viewModelScope.launch { cloudOfflineRepository.enqueueAll(songs) }
    }

    fun removeAlbumDownloads(songs: List<Song>) {
        viewModelScope.launch {
            songs.filter(CloudOfflineRepository::isCloudSong)
                .forEach { cloudOfflineRepository.remove(it) }
        }
    }
}
