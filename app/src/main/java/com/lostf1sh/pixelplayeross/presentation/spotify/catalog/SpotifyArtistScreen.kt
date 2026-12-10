package com.lostf1sh.pixelplayeross.presentation.spotify.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyAlbum
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyArtist
import com.lostf1sh.pixelplayeross.presentation.components.SmartImage
import com.lostf1sh.pixelplayeross.presentation.screens.SearchResultSpotifyAlbumItem
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans
import com.lostf1sh.pixelplayeross.ui.theme.ShapeCache
import kotlinx.collections.immutable.ImmutableList

/**
 * An artist from Spotify's catalogue: who they are and what they have released. Each release
 * is the same card search shows for a Spotify album, and opens the app's album screen.
 *
 * @param onPlay asked to play an artist or album by its Spotify URI
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpotifyArtistScreen(
    artistId: String,
    onBack: () -> Unit,
    onAlbumClick: (albumId: String) -> Unit,
    onPlay: (spotifyUri: String) -> Unit,
    viewModel: SpotifyArtistViewModel = hiltViewModel()
) {
    LaunchedEffect(artistId) { viewModel.load(artistId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = (uiState as? SpotifyArtistUiState.Loaded)?.artist?.name.orEmpty(),
                        fontFamily = RoundedSans,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                navigationIcon = {
                    FilledTonalIconButton(
                        onClick = onBack,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.auth_cd_back)
                        )
                    }
                }
            )
        }
    ) { scaffoldPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(scaffoldPadding)) {
            when (val state = uiState) {
                SpotifyArtistUiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ContainedLoadingIndicator()
                    }
                }

                SpotifyArtistUiState.Failed -> {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.spotify_artist_load_failed),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.Center
                            )
                            FilledTonalButton(onClick = viewModel::retry) {
                                Text(stringResource(R.string.library_retry))
                            }
                        }
                    }
                }

                is SpotifyArtistUiState.Loaded -> ArtistReleases(
                    artist = state.artist,
                    albums = state.albums,
                    onAlbumClick = onAlbumClick,
                    onPlay = onPlay
                )
            }
        }
    }
}

@Composable
private fun ArtistReleases(
    artist: SpotifyArtist,
    albums: ImmutableList<SpotifyAlbum>,
    onAlbumClick: (albumId: String) -> Unit,
    onPlay: (spotifyUri: String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // The bottom leaves room for the mini player and the navigation bar.
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 168.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "artist-header") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SmartImage(
                    model = artist.imageUrl,
                    contentDescription = stringResource(R.string.cd_artist_format, artist.name),
                    modifier = Modifier.size(168.dp),
                    placeholderResId = R.drawable.rounded_artist_24,
                    errorResId = R.drawable.rounded_artist_24,
                    shape = ShapeCache.expressiveAvatar
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = RoundedSans,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (artist.genres.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = artist.genres.joinToString(", "),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = RoundedSans,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(16.dp))
                Button(onClick = { onPlay(artist.uri) }) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.spotify_playlist_play), fontFamily = RoundedSans)
                }
            }
        }

        item(key = "releases-title") {
            Text(
                text = stringResource(
                    if (albums.isEmpty()) R.string.spotify_artist_no_releases else R.string.spotify_artist_releases
                ),
                style = MaterialTheme.typography.titleMedium,
                fontFamily = RoundedSans,
                fontWeight = FontWeight.Bold,
                color = if (albums.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)
            )
        }

        items(albums, key = { it.id }) { album ->
            SearchResultSpotifyAlbumItem(
                album = album,
                onOpenClick = { onAlbumClick(album.id) },
                onPlayClick = { onPlay(album.uri) }
            )
        }
    }
}
