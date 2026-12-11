package com.lostf1sh.pixelplayeross.presentation.spotify.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyCatalog
import com.lostf1sh.pixelplayeross.presentation.navigation.Screen
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyArtist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

sealed interface SpotifyArtistUiState {
    data object Loading : SpotifyArtistUiState

    data class Loaded(
        val artist: SpotifyArtist,
        val albums: ImmutableList<SpotifyAlbum>
    ) : SpotifyArtistUiState

    data object Failed : SpotifyArtistUiState
}

/**
 * An artist from Spotify's catalogue with the albums and singles they have released. Spotify
 * no longer says which of an artist's tracks are popular, so there is no track list.
 */
@HiltViewModel
class SpotifyArtistViewModel @Inject constructor(
    private val catalog: SpotifyCatalog
) : ViewModel() {

    private val _uiState = MutableStateFlow<SpotifyArtistUiState>(SpotifyArtistUiState.Loading)
    val uiState: StateFlow<SpotifyArtistUiState> = _uiState.asStateFlow()

    private var artistId: String? = null
    private var loadJob: Job? = null

    /** Loads [artistId] unless it is already the artist shown or being loaded. */
    fun load(artistId: String) {
        if (this.artistId == artistId) return
        this.artistId = artistId
        fetch(artistId)
    }

    fun retry() {
        artistId?.let(::fetch)
    }

    private fun fetch(artistId: String) {
        // A load still running for another artist must not land on top of this one.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = SpotifyArtistUiState.Loading
            // Reached from a song, the route names the song: a song has no id for its artist.
            val trackId = Screen.SpotifyArtist.trackId(artistId)
            val id = if (trackId == null) {
                artistId
            } else {
                val track = catalog.track(trackId).getOrElse { error ->
                    showFailure(error)
                    return@launch
                }
                track.artistId ?: run {
                    showFailure(IllegalStateException("Spotify named no artist for track $trackId"))
                    return@launch
                }
            }
            val artist = catalog.artist(id).getOrElse { error ->
                showFailure(error)
                return@launch
            }
            val albums = catalog.artistAlbums(id).getOrElse { error ->
                showFailure(error)
                return@launch
            }
            _uiState.value = SpotifyArtistUiState.Loaded(artist, albums.toImmutableList())
        }
    }

    private fun showFailure(error: Throwable) {
        Timber.w(error, "Could not load an artist from Spotify")
        _uiState.value = SpotifyArtistUiState.Failed
    }
}
