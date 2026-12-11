package com.lostf1sh.pixelplayeross.presentation.spotify.dashboard

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.navigation.NavController
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.spotify.toSong
import com.lostf1sh.pixelplayeross.presentation.components.PlaylistBottomSheet
import com.lostf1sh.pixelplayeross.presentation.components.SongInfoBottomSheet
import com.lostf1sh.pixelplayeross.presentation.components.rememberSwipeToQueue
import com.lostf1sh.pixelplayeross.presentation.components.subcomps.EnhancedSongListItem
import com.lostf1sh.pixelplayeross.presentation.navigation.Screen
import com.lostf1sh.pixelplayeross.presentation.navigation.navigateSafely
import com.lostf1sh.pixelplayeross.presentation.viewmodel.PlayerViewModel
import com.lostf1sh.pixelplayeross.presentation.viewmodel.PlaylistViewModel
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.lostf1sh.pixelplayeross.data.database.SpotifyPlaylistEntity
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyPlaybackEvent
import com.lostf1sh.pixelplayeross.data.spotify.SpotifySyncStage
import com.lostf1sh.pixelplayeross.data.spotify.SpotifySyncState
import com.lostf1sh.pixelplayeross.presentation.components.CreatePlaylistDialogRedesigned
import com.lostf1sh.pixelplayeross.presentation.components.DeletePlaylistsConfirmationDialog
import com.lostf1sh.pixelplayeross.presentation.components.SmartImage
import com.lostf1sh.pixelplayeross.presentation.components.subcomps.TightWrapText
import com.lostf1sh.pixelplayeross.presentation.screens.RenamePlaylistDialog
import com.lostf1sh.pixelplayeross.presentation.spotify.SpotifyLinks
import com.lostf1sh.pixelplayeross.presentation.spotify.auth.SpotifyGreen
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans
import kotlinx.collections.immutable.ImmutableList
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyDashboardScreen(
    playerViewModel: PlayerViewModel,
    navController: NavController,
    viewModel: SpotifyDashboardViewModel = hiltViewModel(),
    playlistViewModel: PlaylistViewModel = hiltViewModel(),
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val likedSongCount by viewModel.likedSongCount.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val openCollection by viewModel.openCollection.collectAsStateWithLifecycle()
    val openPlaylist by viewModel.openPlaylist.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val editMessage by viewModel.editMessage.collectAsStateWithLifecycle()
    val editBusyKeys by viewModel.editBusyKeys.collectAsStateWithLifecycle()

    val currentSongId by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.currentSong?.id }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val isPlaying by remember(playerViewModel.stablePlayerState) {
        playerViewModel.stablePlayerState.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val favoriteSongIds by playerViewModel.favoriteSongIds.collectAsStateWithLifecycle()
    val selectedSongForInfo by playerViewModel.selectedSongForInfo.collectAsStateWithLifecycle()
    val playlistUiState by playlistViewModel.uiState.collectAsStateWithLifecycle()
    val swipeToQueue = rememberSwipeToQueue(playerViewModel)
    val bottomBarHeightDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // Disconnecting, here or from Accounts, leaves nothing for this screen to show.
    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) onBack()
    }

    BackHandler(enabled = openCollection != null) { viewModel.closeCollection() }

    // As on the app's own playlist screen: a mode in which each song shows a remove button.
    var isRemoveModeEnabled by remember(openCollection) { mutableStateOf(false) }
    BackHandler(enabled = isRemoveModeEnabled) { isRemoveModeEnabled = false }
    var showSongInfoBottomSheet by remember { mutableStateOf(false) }
    var showPlaylistBottomSheet by remember { mutableStateOf(false) }

    // Shown as a card at the top: the app's floating navigation bar covers the bottom of the
    // screen, where a snackbar would sit.
    var playbackProblem by remember { mutableStateOf<SpotifyPlaybackEvent?>(null) }
    LaunchedEffect(Unit) {
        viewModel.playbackEvents.collect { playbackProblem = it }
    }

    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showRenamePlaylistDialog by remember { mutableStateOf(false) }
    var showDeletePlaylistDialog by remember { mutableStateOf(false) }
    var playlistMenuExpanded by remember { mutableStateOf(false) }

    val openInSpotify: (String) -> Unit = { uri ->
        if (!SpotifyLinks.open(context, uri)) {
            Toast.makeText(context, R.string.spotify_dash_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    val cardShape = AbsoluteSmoothCornerShape(20.dp, 60)
    val collection = openCollection
    val title = when (collection) {
        null -> stringResource(R.string.spotify_title)
        SpotifyCollection.LikedSongs -> stringResource(R.string.spotify_dash_liked_songs)
        is SpotifyCollection.Playlist -> openPlaylist?.name.orEmpty()
    }
    val ownedPlaylist = if (collection is SpotifyCollection.Playlist) {
        openPlaylist?.takeIf { it.ownerId != null && it.ownerId == viewModel.userId }
    } else {
        null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = title,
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
                        onClick = { if (collection != null) viewModel.closeCollection() else onBack() },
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
                },
                actions = {
                    if (ownedPlaylist != null) {
                        Box {
                            IconButton(
                                onClick = { playlistMenuExpanded = true },
                                enabled = !editBusyKeys.contains("deletePlaylist:${ownedPlaylist.id}")
                            ) {
                                Icon(
                                    Icons.Rounded.MoreVert,
                                    contentDescription = stringResource(R.string.spotify_playlist_more_options)
                                )
                            }
                            DropdownMenu(
                                expanded = playlistMenuExpanded,
                                onDismissRequest = { playlistMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (isRemoveModeEnabled) R.string.spotify_playlist_remove_done
                                                else R.string.spotify_playlist_remove_songs
                                            )
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.RemoveCircleOutline, contentDescription = null)
                                    },
                                    onClick = {
                                        playlistMenuExpanded = false
                                        isRemoveModeEnabled = !isRemoveModeEnabled
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.spotify_playlist_rename)) },
                                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                    onClick = {
                                        playlistMenuExpanded = false
                                        showRenamePlaylistDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.spotify_playlist_delete)) },
                                    leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                    onClick = {
                                        playlistMenuExpanded = false
                                        showDeletePlaylistDialog = true
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { scaffoldPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(scaffoldPadding)) {
            playbackProblem?.let { problem ->
                PlaybackProblemCard(
                    problem = problem,
                    onOpenSpotify = { SpotifyLinks.openApp(context) },
                    onDismiss = { playbackProblem = null },
                    cardShape = cardShape
                )
            }
            editMessage?.let { message ->
                EditProblemCard(
                    message = message,
                    onDismiss = viewModel::dismissEditMessage,
                    cardShape = cardShape
                )
            }
            val paddingValues = PaddingValues(0.dp)
            if (collection == null) {
                LibraryOverview(
                    displayName = viewModel.displayName,
                    likedSongCount = likedSongCount,
                    playlists = playlists,
                    syncState = syncState,
                    isCreateBusy = editBusyKeys.contains("createPlaylist"),
                    onSync = viewModel::sync,
                    onDismissSyncResult = viewModel::dismissSyncResult,
                    onLogout = viewModel::logout,
                    onOpen = viewModel::open,
                    onCreatePlaylist = { showCreatePlaylistDialog = true },
                    cardShape = cardShape,
                    paddingValues = paddingValues
                )
            } else {
                val playlist = openPlaylist
                CollectionTracks(
                    collection = collection,
                    tracks = tracks,
                    isReadable = collection is SpotifyCollection.LikedSongs || playlist?.isReadable != false,
                    isOwnedPlaylist = ownedPlaylist != null,
                    busyKeys = editBusyKeys,
                    onOpenCollectionInSpotify = {
                        openInSpotify(
                            when (collection) {
                                SpotifyCollection.LikedSongs -> SpotifyLinks.LIKED_SONGS_URI
                                is SpotifyCollection.Playlist -> SpotifyLinks.playlistUri(collection.id)
                            }
                        )
                    },
                    onPlayCollectionInApp = {
                        if (collection is SpotifyCollection.Playlist) {
                            viewModel.playContext(SpotifyLinks.playlistUri(collection.id))
                        }
                    },
                    onPlayFromStart = {
                        playbackProblem = null
                        viewModel.playFromStart()
                    },
                    onShuffle = {
                        playbackProblem = null
                        viewModel.shufflePlay()
                    },
                    onOpenTrack = { track ->
                        playbackProblem = null
                        viewModel.play(track)
                    },
                    currentSongId = currentSongId,
                    isPlaying = isPlaying,
                    isRemoveMode = isRemoveModeEnabled && ownedPlaylist != null,
                    onSongMenu = { song ->
                        playerViewModel.selectSongForInfo(song)
                        showSongInfoBottomSheet = true
                    },
                    onSwipeToQueue = swipeToQueue,
                    onRemoveFromPlaylist = { track ->
                        if (collection is SpotifyCollection.Playlist) {
                            viewModel.removeFromPlaylist(collection.id, track.uri)
                        }
                    },
                    cardShape = cardShape,
                    paddingValues = paddingValues
                )
            }
        }
    }

    if (showCreatePlaylistDialog) {
        CreatePlaylistDialogRedesigned(
            onDismiss = { showCreatePlaylistDialog = false },
            onCreate = { name ->
                viewModel.createPlaylist(name) { showCreatePlaylistDialog = false }
            }
        )
    }

    val playlistForDialogs = ownedPlaylist
    if (showRenamePlaylistDialog && playlistForDialogs != null) {
        RenamePlaylistDialog(
            currentName = playlistForDialogs.name,
            onDismiss = { showRenamePlaylistDialog = false },
            onRename = { name ->
                viewModel.renamePlaylist(playlistForDialogs.id, name) { showRenamePlaylistDialog = false }
            }
        )
    }

    if (showDeletePlaylistDialog && playlistForDialogs != null) {
        DeletePlaylistsConfirmationDialog(
            count = 1,
            onConfirm = {
                viewModel.deletePlaylist(playlistForDialogs.id) {
                    showDeletePlaylistDialog = false
                }
            },
            onDismiss = { showDeletePlaylistDialog = false }
        )
    }

    // The same song menu and add-to-playlist sheet as on every other list of songs.
    val songForInfo = selectedSongForInfo
    if (showSongInfoBottomSheet && songForInfo != null) {
        SongInfoBottomSheet(
            song = songForInfo,
            isFavorite = favoriteSongIds.contains(songForInfo.id),
            onToggleFavorite = { playerViewModel.toggleFavoriteSpecificSong(songForInfo) },
            onDismiss = {
                showSongInfoBottomSheet = false
                showPlaylistBottomSheet = false
            },
            onPlaySong = {
                tracks.firstOrNull { it.uri == songForInfo.id }?.let { track ->
                    playbackProblem = null
                    viewModel.play(track)
                }
                showSongInfoBottomSheet = false
            },
            onAddToQueue = {
                playerViewModel.addSongToQueue(songForInfo)
                showSongInfoBottomSheet = false
            },
            onAddNextToQueue = {
                playerViewModel.addSongNextToQueue(songForInfo)
                showSongInfoBottomSheet = false
            },
            onAddToPlayList = { showPlaylistBottomSheet = true },
            onDeleteFromDevice = playerViewModel::deleteFromDevice,
            onNavigateToAlbum = {
                navController.navigateSafely(Screen.AlbumDetail.routeFor(songForInfo))
                showSongInfoBottomSheet = false
            },
            onNavigateToArtist = {
                navController.navigateSafely(Screen.ArtistDetail.routeFor(songForInfo))
                showSongInfoBottomSheet = false
            },
            onNavigateToGenre = { showSongInfoBottomSheet = false },
            onEditSong = { newTitle, newArtist, newAlbum, newAlbumArtist, newComposer, newGenre, newLyrics,
                           newTrackNumber, newDiscNumber, replayGainTrackGainDb, replayGainAlbumGainDb,
                           coverArtUpdate, customMetadataChanges ->
                playerViewModel.editSongMetadata(
                    songForInfo,
                    newTitle,
                    newArtist,
                    newAlbum,
                    newAlbumArtist,
                    newComposer,
                    newGenre,
                    newLyrics,
                    newTrackNumber,
                    newDiscNumber,
                    replayGainTrackGainDb,
                    replayGainAlbumGainDb,
                    coverArtUpdate,
                    customMetadataChanges
                )
            },
            removeFromListTrigger = {}
        )

        if (showPlaylistBottomSheet) {
            PlaylistBottomSheet(
                playlistUiState = playlistUiState,
                songs = persistentListOf(songForInfo),
                onDismiss = { showPlaylistBottomSheet = false },
                bottomBarHeight = bottomBarHeightDp,
                playerViewModel = playerViewModel,
            )
        }
    }
}

@Composable
private fun PlaybackProblemCard(
    problem: SpotifyPlaybackEvent,
    onOpenSpotify: () -> Unit,
    onDismiss: () -> Unit,
    cardShape: AbsoluteSmoothCornerShape
) {
    val message = when (problem) {
        SpotifyPlaybackEvent.NoDevice -> stringResource(R.string.spotify_play_no_device)
        SpotifyPlaybackEvent.NeedsReconnect -> stringResource(R.string.spotify_play_needs_reconnect)
        SpotifyPlaybackEvent.PremiumRequired -> stringResource(R.string.spotify_play_premium_required)
        SpotifyPlaybackEvent.NothingPlayable -> stringResource(R.string.spotify_play_nothing_playable)
        is SpotifyPlaybackEvent.Failed -> stringResource(R.string.spotify_play_failed, problem.message)
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = RoundedSans,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                // Only a missing device has a one-tap remedy: start the Spotify app.
                if (problem == SpotifyPlaybackEvent.NoDevice) {
                    TextButton(onClick = onOpenSpotify) {
                        Text(stringResource(R.string.spotify_play_open_spotify), fontFamily = RoundedSans)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.spotify_dash_dismiss), fontFamily = RoundedSans)
                }
            }
        }
    }
}

@Composable
private fun EditProblemCard(
    message: SpotifyEditMessage,
    onDismiss: () -> Unit,
    cardShape: AbsoluteSmoothCornerShape
) {
    val text = when (message) {
        SpotifyEditMessage.NeedsReconnect -> stringResource(R.string.spotify_like_needs_reconnect)
        is SpotifyEditMessage.Failed -> {
            val detail = message.message
            if (detail != null) stringResource(R.string.spotify_playlist_edit_failed, detail)
            else stringResource(R.string.spotify_playlist_edit_failed_generic)
        }
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = RoundedSans,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.spotify_dash_dismiss), fontFamily = RoundedSans)
                }
            }
        }
    }
}

@Composable
private fun LibraryOverview(
    displayName: String?,
    likedSongCount: Int,
    playlists: ImmutableList<SpotifyPlaylistEntity>,
    syncState: SpotifySyncState,
    isCreateBusy: Boolean,
    onSync: () -> Unit,
    onDismissSyncResult: () -> Unit,
    onLogout: () -> Unit,
    onOpen: (SpotifyCollection) -> Unit,
    onCreatePlaylist: () -> Unit,
    cardShape: AbsoluteSmoothCornerShape,
    paddingValues: PaddingValues
) {
    val isSyncing = syncState is SpotifySyncState.Running
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 168.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (syncState != SpotifySyncState.Idle) {
            item(key = "sync-status") {
                SyncStatusCard(syncState = syncState, onDismiss = onDismissSyncResult, cardShape = cardShape)
            }
        }

        item(key = "account") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(SpotifyGreen),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_spotify),
                                contentDescription = null,
                                modifier = Modifier.size(30.dp),
                                tint = Color.Black
                            )
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayName ?: stringResource(R.string.spotify_dash_account_fallback),
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = RoundedSans,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(
                                    R.string.spotify_dash_library_summary,
                                    likedSongCount,
                                    playlists.size
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = RoundedSans,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onSync, enabled = !isSyncing) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.spotify_dash_sync_now), fontFamily = RoundedSans)
                        }
                        OutlinedButton(onClick = onLogout) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Logout,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.spotify_dash_disconnect), fontFamily = RoundedSans)
                        }
                    }
                }
            }
        }

        item(key = "liked") {
            CollectionRow(
                title = stringResource(R.string.spotify_dash_liked_songs),
                subtitle = stringResource(R.string.spotify_dash_song_count, likedSongCount),
                imageUrl = null,
                isLikedSongs = true,
                isReadable = true,
                onClick = { onOpen(SpotifyCollection.LikedSongs) },
                cardShape = cardShape
            )
        }

        item(key = "playlists-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.dash_title_playlists),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = RoundedSans,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalIconButton(
                    onClick = onCreatePlaylist,
                    enabled = !isCreateBusy,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.spotify_playlist_new)
                    )
                }
            }
        }

        if (playlists.isEmpty()) {
            item(key = "playlists-empty") {
                Text(
                    text = stringResource(R.string.spotify_dash_playlists_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = RoundedSans,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp)
                )
            }
        }

        items(playlists, key = { "playlist-${it.id}" }) { playlist ->
            val owner = playlist.ownerName ?: stringResource(R.string.spotify_dash_unknown_owner)
            CollectionRow(
                title = playlist.name,
                subtitle = if (playlist.isReadable) {
                    stringResource(R.string.spotify_dash_playlist_subtitle, owner, playlist.trackCount)
                } else {
                    stringResource(R.string.spotify_dash_playlist_unreadable, owner)
                },
                imageUrl = playlist.imageUrl,
                isLikedSongs = false,
                isReadable = playlist.isReadable,
                onClick = { onOpen(SpotifyCollection.Playlist(playlist.id)) },
                cardShape = cardShape
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SyncStatusCard(
    syncState: SpotifySyncState,
    onDismiss: () -> Unit,
    cardShape: AbsoluteSmoothCornerShape
) {
    val message = when (syncState) {
        SpotifySyncState.Idle -> return
        is SpotifySyncState.Running -> when (syncState.stage) {
            SpotifySyncStage.LIKED_SONGS -> stringResource(R.string.spotify_dash_sync_liked)
            SpotifySyncStage.PLAYLISTS -> stringResource(R.string.spotify_dash_sync_playlists)
            SpotifySyncStage.PLAYLIST_TRACKS -> stringResource(
                R.string.spotify_dash_sync_playlist_tracks,
                (syncState.done + 1).coerceAtMost(syncState.total),
                syncState.total
            )
        }
        is SpotifySyncState.Finished -> with(syncState.summary) {
            if (failedPlaylistCount == 0) {
                stringResource(R.string.spotify_dash_sync_done, likedSongCount, playlistCount)
            } else {
                stringResource(
                    R.string.spotify_dash_sync_done_partial,
                    likedSongCount,
                    playlistCount,
                    failedPlaylistCount
                )
            }
        }
        is SpotifySyncState.Failed -> stringResource(R.string.spotify_dash_sync_failed, syncState.message)
    }
    val isRunning = syncState is SpotifySyncState.Running
    val isFailure = syncState is SpotifySyncState.Failed

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = if (isFailure) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isRunning) {
                LoadingIndicator(
                    modifier = Modifier.size(20.dp),
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(12.dp))
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = RoundedSans,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 10.dp)
            )
            if (!isRunning) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.spotify_dash_dismiss)
                    )
                }
            }
        }
    }
}

@Composable
private fun CollectionRow(
    title: String,
    subtitle: String,
    imageUrl: String?,
    isLikedSongs: Boolean,
    isReadable: Boolean,
    onClick: () -> Unit,
    cardShape: AbsoluteSmoothCornerShape
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .clickable(onClick = onClick),
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val artShape = RoundedCornerShape(12.dp)
            if (isLikedSongs) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(artShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            } else {
                SmartImage(
                    model = imageUrl,
                    contentDescription = null,
                    modifier = Modifier.size(52.dp),
                    shape = artShape
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontFamily = RoundedSans,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = RoundedSans,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!isReadable) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Rounded.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CollectionTracks(
    collection: SpotifyCollection,
    tracks: ImmutableList<SpotifyTrackEntity>,
    isReadable: Boolean,
    isOwnedPlaylist: Boolean,
    busyKeys: Set<String>,
    onOpenCollectionInSpotify: () -> Unit,
    onPlayCollectionInApp: () -> Unit,
    onPlayFromStart: () -> Unit,
    onShuffle: () -> Unit,
    onOpenTrack: (SpotifyTrackEntity) -> Unit,
    currentSongId: String?,
    isPlaying: Boolean,
    isRemoveMode: Boolean,
    onSongMenu: (Song) -> Unit,
    onSwipeToQueue: ((Song) -> Unit)?,
    onRemoveFromPlaylist: (SpotifyTrackEntity) -> Unit,
    cardShape: AbsoluteSmoothCornerShape,
    paddingValues: PaddingValues
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 168.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (tracks.isNotEmpty()) {
            item(key = "playback-actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onPlayFromStart,
                        modifier = Modifier
                            .weight(1f)
                            .height(76.dp),
                        enabled = tracks.isNotEmpty(),
                        shape = AbsoluteSmoothCornerShape(
                            cornerRadiusTL = 60.dp,
                            smoothnessAsPercentTR = 60,
                            cornerRadiusTR = 14.dp,
                            smoothnessAsPercentTL = 60,
                            cornerRadiusBL = 60.dp,
                            smoothnessAsPercentBR = 60,
                            cornerRadiusBR = 14.dp,
                            smoothnessAsPercentBL = 60
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.spotify_playlist_play),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                        TightWrapText(
                            text = stringResource(R.string.spotify_playlist_play),
                            modifier = Modifier.padding(end = 4.dp),
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 2,
                            lineHeight = 20.sp
                        )
                    }
                    FilledTonalButton(
                        onClick = onShuffle,
                        modifier = Modifier
                            .weight(1f)
                            .height(76.dp),
                        enabled = tracks.isNotEmpty(),
                        shape = AbsoluteSmoothCornerShape(
                            cornerRadiusTL = 14.dp,
                            smoothnessAsPercentTR = 60,
                            cornerRadiusTR = 60.dp,
                            smoothnessAsPercentTL = 60,
                            cornerRadiusBL = 14.dp,
                            smoothnessAsPercentBR = 60,
                            cornerRadiusBR = 60.dp,
                            smoothnessAsPercentBL = 60
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Shuffle,
                            contentDescription = stringResource(R.string.spotify_playlist_shuffle),
                            modifier = Modifier.size(ButtonDefaults.IconSize)
                        )
                        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                        TightWrapText(
                            text = stringResource(R.string.spotify_playlist_shuffle),
                            modifier = Modifier.padding(end = 4.dp),
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 2,
                            lineHeight = 20.sp
                        )
                    }
                }
            }
        }

        item(key = "collection-header") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(
                            if (isReadable) R.string.spotify_dash_playback_note
                            else R.string.spotify_dash_tracks_unreadable
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = RoundedSans,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isReadable && collection is SpotifyCollection.Playlist) {
                            FilledTonalButton(onClick = onPlayCollectionInApp) {
                                Icon(
                                    Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.spotify_playlist_play), fontFamily = RoundedSans)
                            }
                        }
                        FilledTonalButton(onClick = onOpenCollectionInSpotify) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.spotify_dash_open_in_spotify), fontFamily = RoundedSans)
                        }
                    }
                }
            }
        }

        if (tracks.isEmpty() && isReadable) {
            item(key = "tracks-empty") {
                Text(
                    text = stringResource(R.string.spotify_dash_tracks_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = RoundedSans,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 24.dp)
                )
            }
        }

        items(tracks, key = { it.position }) { track ->
            // The app's own song row, so playing, queueing, liking and the song menu work here
            // as they do everywhere else.
            val song = remember(track) { track.toSong() }
            val isCurrentSong = currentSongId == song.id
            Row(verticalAlignment = Alignment.CenterVertically) {
                EnhancedSongListItem(
                    modifier = Modifier.weight(1f),
                    song = song,
                    isPlaying = isCurrentSong && isPlaying,
                    isCurrentSong = isCurrentSong,
                    showMoreOptionsButton = !isRemoveMode,
                    onSwipeToQueue = onSwipeToQueue?.takeUnless { isRemoveMode }?.let { queue -> { queue(song) } },
                    onMoreOptionsClick = onSongMenu,
                    onClick = { onOpenTrack(track) }
                )
                AnimatedVisibility(visible = isRemoveMode) {
                    FilledTonalIconButton(
                        onClick = { onRemoveFromPlaylist(track) },
                        enabled = !busyKeys.contains("removeFromPlaylist:${collection.id}:${track.uri}"),
                        modifier = Modifier.padding(start = 8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.RemoveCircleOutline,
                            contentDescription = stringResource(R.string.spotify_playlist_remove_song)
                        )
                    }
                }
            }
        }
    }
}
