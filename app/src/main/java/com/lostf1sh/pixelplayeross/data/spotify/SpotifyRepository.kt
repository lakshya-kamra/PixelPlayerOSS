package com.lostf1sh.pixelplayeross.data.spotify

import com.lostf1sh.pixelplayeross.data.database.SpotifyDao
import com.lostf1sh.pixelplayeross.data.database.SpotifyPlaylistEntity
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity
import com.lostf1sh.pixelplayeross.data.database.SpotifyTrackEntity.Companion.LIKED_COLLECTION_ID
import com.lostf1sh.pixelplayeross.data.database.toEntity
import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyApiResult
import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyApiService
import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyResponseParser
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPage
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyPlaylist
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTrack
import com.lostf1sh.pixelplayeross.di.AppScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's Spotify library, cached locally: Liked Songs and playlists.
 *
 * Read-only for now, and kept apart from the unified song library: these tracks have no audio
 * stream the player engine could open, so they must not be queueable until playback exists.
 */
@Singleton
class SpotifyRepository @Inject constructor(
    private val api: SpotifyApiService,
    private val auth: SpotifyAuthManager,
    private val dao: SpotifyDao,
    @AppScope private val appScope: CoroutineScope
) : SpotifySession {
    private companion object {
        private const val TAG = "SpotifyRepo"
        private const val PAGE_SIZE = 50
        private const val MAX_RATE_LIMIT_RETRIES = 3

        /** Longer waits than this are a quota lockout, not a burst limit; report them instead. */
        private const val MAX_RATE_LIMIT_WAIT_SECONDS = 30L
        private const val DEFAULT_RATE_LIMIT_WAIT_SECONDS = 2L
    }

    val isLoggedInFlow: StateFlow<Boolean> = auth.isLoggedInFlow
    val isLoggedIn: Boolean get() = auth.isLoggedIn
    override val displayName: String? get() = auth.displayName
    override val userId: String? get() = auth.userId
    val savedClientId: String? get() = auth.clientId
    val hasPlaybackScopes: Boolean get() = auth.hasPlaybackScopes
    override val hasLibraryEditScopes: Boolean get() = auth.hasLibraryEditScopes

    val isSyncDue: Boolean
        get() = isSpotifySyncDue(auth.lastFullSyncTime, System.currentTimeMillis())

    private val _syncState = MutableStateFlow<SpotifySyncState>(SpotifySyncState.Idle)
    val syncState: StateFlow<SpotifySyncState> = _syncState.asStateFlow()

    /** Guarded by `this`; the sync outlives whichever screen asked for it. */
    private var syncJob: Job? = null

    fun getPlaylists(): Flow<List<SpotifyPlaylistEntity>> = dao.getPlaylists()

    fun getPlaylist(playlistId: String): Flow<SpotifyPlaylistEntity?> = dao.getPlaylist(playlistId)

    fun getTracks(collectionId: String): Flow<List<SpotifyTrackEntity>> = dao.getTracks(collectionId)

    fun getLikedTrackCount(): Flow<Int> = dao.getTrackCount(LIKED_COLLECTION_ID)

    /** Starts a sign-in; the result names the Spotify page to open in a browser. */
    fun beginLogin(clientId: String): SpotifyAuthorizationRequest = auth.beginAuthorization(clientId)

    fun cancelLogin() = auth.cancelAuthorization()

    /** Finishes a sign-in from Spotify's redirect and starts the first sync. */
    suspend fun completeLogin(callback: SpotifyAuthCallback): Result<String> {
        auth.completeAuthorization(callback).onFailure { return Result.failure(it) }
        // A previous account's cache must not show up under the new one.
        dao.clearAll()
        val name = refreshProfile().getOrNull()
        requestSync()
        return Result.success(name ?: "Spotify")
    }

    suspend fun logout() {
        Timber.d("$TAG: Logging out")
        val running = synchronized(this) { syncJob }
        running?.cancelAndJoin()
        auth.clearSession()
        dao.clearAll()
        _syncState.value = SpotifySyncState.Idle
    }

    /** Starts a library sync unless one is already running. */
    fun requestSync() {
        synchronized(this) {
            if (syncJob?.isActive == true) return
            syncJob = appScope.launch {
                _syncState.value = SpotifySyncState.Running(SpotifySyncStage.LIKED_SONGS)
                _syncState.value = try {
                    syncAll().fold(
                        onSuccess = { SpotifySyncState.Finished(it) },
                        onFailure = { SpotifySyncState.Failed(it.message ?: "Spotify sync failed") }
                    )
                } catch (e: CancellationException) {
                    _syncState.value = SpotifySyncState.Idle
                    throw e
                }
            }
        }
    }

    fun clearSyncResult() {
        val state = _syncState.value
        if (state is SpotifySyncState.Finished || state is SpotifySyncState.Failed) {
            _syncState.value = SpotifySyncState.Idle
        }
    }

    private suspend fun refreshProfile(): Result<String?> =
        authorizedGet("${SpotifyAuthConfig.API_BASE_URL}/me").mapCatching { json ->
            val profile = SpotifyResponseParser.parseProfile(json)
                ?: throw SpotifyApiException(0, "Spotify returned no profile")
            auth.setProfile(profile.id, profile.displayName)
            profile.displayName ?: profile.id
        }

    private suspend fun syncAll(): Result<SpotifySyncSummary> {
        if (!isLoggedIn) return Result.failure(SpotifyAuthException("Not signed in to Spotify", requiresLogin = true))

        // Playlist ownership is judged against the user id, so it has to be known first.
        if (auth.userId.isNullOrBlank()) {
            refreshProfile().onFailure { return Result.failure(it) }
        }

        val likedCount = syncLikedSongs().getOrElse { return Result.failure(it) }

        _syncState.value = SpotifySyncState.Running(SpotifySyncStage.PLAYLISTS)
        val playlists = syncPlaylistList().getOrElse { return Result.failure(it) }

        val readable = playlists.filter { it.isReadable }
        var failedPlaylists = 0
        var unreadablePlaylists = playlists.size - readable.size
        readable.forEachIndexed { index, playlist ->
            _syncState.value = SpotifySyncState.Running(
                stage = SpotifySyncStage.PLAYLIST_TRACKS,
                done = index,
                total = readable.size
            )
            if (playlist.snapshotId != null && playlist.snapshotId == playlist.syncedSnapshotId) {
                return@forEachIndexed
            }
            syncPlaylistTracks(playlist).onFailure { error ->
                when (error) {
                    is SpotifyForbiddenException -> {
                        dao.markPlaylistUnreadable(playlist.id)
                        dao.deleteTracks(playlist.id)
                        unreadablePlaylists += 1
                    }
                    // Carrying on would only burn more of a quota that is already spent.
                    is SpotifyRateLimitException, is SpotifyAuthException -> return Result.failure(error)
                    else -> {
                        failedPlaylists += 1
                        Timber.w(error, "$TAG: Failed syncing playlist ${playlist.id}")
                    }
                }
            }
        }

        if (failedPlaylists == 0) {
            auth.lastFullSyncTime = System.currentTimeMillis()
        }
        return Result.success(
            SpotifySyncSummary(
                likedSongCount = likedCount,
                playlistCount = playlists.size,
                unreadablePlaylistCount = unreadablePlaylists,
                failedPlaylistCount = failedPlaylists
            )
        )
    }

    /** Returns how many saved tracks the library holds after the sync. */
    private suspend fun syncLikedSongs(): Result<Int> {
        val firstUrl = "${SpotifyAuthConfig.API_BASE_URL}/me/tracks?limit=$PAGE_SIZE&offset=0"
        val firstPage = authorizedGet(firstUrl)
            .map(SpotifyResponseParser::parseSavedTracksPage)
            .getOrElse { return Result.failure(it) }

        // Saved tracks come newest first, so an unchanged count and an unchanged first page
        // mean nothing was added or removed, and the remaining pages need not be fetched.
        val cachedCount = dao.getTrackCountOnce(LIKED_COLLECTION_ID)
        val cachedLeadingIds = dao.getLeadingTrackIds(LIKED_COLLECTION_ID, firstPage.items.size)
        if (
            isSavedTracksCacheCurrent(
                cachedCount = cachedCount,
                cachedLeadingIds = cachedLeadingIds,
                firstPage = firstPage
            )
        ) {
            Timber.d("$TAG: Liked Songs unchanged ($cachedCount tracks)")
            return Result.success(cachedCount)
        }

        val tracks = collectRemainingPages(firstPage, SpotifyResponseParser::parseSavedTracksPage)
            .getOrElse { return Result.failure(it) }
        dao.replaceTracks(
            LIKED_COLLECTION_ID,
            tracks.mapIndexed { index, track -> track.toEntity(LIKED_COLLECTION_ID, index) }
        )
        Timber.d("$TAG: Synced ${tracks.size} liked songs")
        return Result.success(tracks.size)
    }

    private suspend fun syncPlaylistList(): Result<List<SpotifyPlaylistEntity>> {
        val firstUrl = "${SpotifyAuthConfig.API_BASE_URL}/me/playlists?limit=$PAGE_SIZE&offset=0"
        val firstPage = authorizedGet(firstUrl)
            .map(SpotifyResponseParser::parsePlaylistsPage)
            .getOrElse { return Result.failure(it) }
        val remote = collectRemainingPages(firstPage, SpotifyResponseParser::parsePlaylistsPage)
            .getOrElse { return Result.failure(it) }
            .distinctBy { it.id }

        val userId = auth.userId
        val existing = dao.getPlaylistsOnce().associateBy { it.id }
        val now = System.currentTimeMillis()
        val entities = remote.mapIndexed { index, playlist ->
            val previous = existing[playlist.id]
            val readable = isSpotifyPlaylistReadable(playlist, userId)
            SpotifyPlaylistEntity(
                id = playlist.id,
                name = playlist.name,
                description = playlist.description,
                ownerId = playlist.ownerId,
                ownerName = playlist.ownerName,
                imageUrl = playlist.imageUrl,
                trackCount = playlist.trackCount,
                snapshotId = playlist.snapshotId,
                syncedSnapshotId = previous?.syncedSnapshotId?.takeIf { readable },
                isReadable = readable,
                sortIndex = index,
                lastSyncTime = previous?.lastSyncTime ?: now
            )
        }
        dao.replacePlaylists(entities)
        // Tracks cached while a playlist was still readable are of no use once it is not.
        entities.filter { !it.isReadable && existing[it.id]?.isReadable == true }
            .forEach { dao.deleteTracks(it.id) }
        Timber.d("$TAG: Synced ${entities.size} playlists")
        return Result.success(entities)
    }

    private suspend fun syncPlaylistTracks(playlist: SpotifyPlaylistEntity): Result<Int> {
        val firstUrl = "${SpotifyAuthConfig.API_BASE_URL}/playlists/${playlist.id}/items" +
            "?limit=$PAGE_SIZE&offset=0&additional_types=track"
        val firstPage = authorizedGet(firstUrl)
            .map(SpotifyResponseParser::parsePlaylistItemsPage)
            .getOrElse { return Result.failure(it) }
        val tracks = collectRemainingPages(firstPage, SpotifyResponseParser::parsePlaylistItemsPage)
            .getOrElse { return Result.failure(it) }

        dao.replaceTracks(
            playlist.id,
            tracks.mapIndexed { index, track -> track.toEntity(playlist.id, index) }
        )
        dao.markPlaylistTracksSynced(playlist.id, playlist.snapshotId, System.currentTimeMillis())
        return Result.success(tracks.size)
    }

    /** Follows `next` links from [firstPage] to the end and returns every item, first page included. */
    private suspend fun <T> collectRemainingPages(
        firstPage: SpotifyPage<T>,
        parse: (JSONObject) -> SpotifyPage<T>
    ): Result<List<T>> {
        val all = ArrayList<T>(firstPage.total.coerceAtLeast(firstPage.items.size))
        all.addAll(firstPage.items)
        var nextUrl = firstPage.nextUrl
        // A page that comes back empty ends the walk even if it still names a successor.
        var lastRawCount = firstPage.rawItemCount
        while (nextUrl != null && lastRawCount > 0) {
            val page = authorizedGet(nextUrl).map(parse).getOrElse { return Result.failure(it) }
            all.addAll(page.items)
            lastRawCount = page.rawItemCount
            nextUrl = page.nextUrl
        }
        return Result.success(all)
    }

    /**
     * GET with the stored sign-in. A rejected access token is refreshed once and the request
     * repeated; short rate-limit waits are honoured, long ones surface as an error.
     */
    private suspend fun authorizedGet(url: String): Result<JSONObject> = authorizedRequest("GET", url)

    /**
     * Any Web API call with the stored sign-in; see [authorizedGet] for how rejected tokens and
     * rate limits are handled. Replies without a body come back as an empty object.
     */
    override suspend fun authorizedRequest(
        method: String,
        url: String,
        jsonBody: JSONObject?
    ): Result<JSONObject> {
        var token = auth.getAccessToken().getOrElse { return Result.failure(it) }
        var tokenRefreshed = false
        var rateLimitRetries = 0
        while (true) {
            when (val result = api.request(method, url, token, jsonBody)) {
                is SpotifyApiResult.Success -> return Result.success(result.json)
                SpotifyApiResult.Unauthorized -> {
                    if (tokenRefreshed) {
                        return Result.failure(SpotifyAuthException("Spotify rejected the sign-in"))
                    }
                    token = auth.getAccessToken(forceRefresh = true, rejectedToken = token)
                        .getOrElse { return Result.failure(it) }
                    tokenRefreshed = true
                }
                is SpotifyApiResult.Forbidden ->
                    return Result.failure(SpotifyForbiddenException(result.reason, result.message))
                is SpotifyApiResult.NotFound ->
                    return Result.failure(SpotifyNotFoundException(result.reason))
                is SpotifyApiResult.RateLimited -> {
                    val waitSeconds = result.retryAfterSeconds ?: DEFAULT_RATE_LIMIT_WAIT_SECONDS
                    if (rateLimitRetries >= MAX_RATE_LIMIT_RETRIES || waitSeconds > MAX_RATE_LIMIT_WAIT_SECONDS) {
                        return Result.failure(SpotifyRateLimitException(waitSeconds))
                    }
                    rateLimitRetries += 1
                    delay(waitSeconds * 1000L + 250L)
                }
                is SpotifyApiResult.Failure ->
                    return Result.failure(SpotifyApiException(result.code, result.message))
            }
        }
    }
}

enum class SpotifySyncStage { LIKED_SONGS, PLAYLISTS, PLAYLIST_TRACKS }

sealed interface SpotifySyncState {
    data object Idle : SpotifySyncState

    /** [done] of [total] playlists handled; both 0 outside [SpotifySyncStage.PLAYLIST_TRACKS]. */
    data class Running(
        val stage: SpotifySyncStage,
        val done: Int = 0,
        val total: Int = 0
    ) : SpotifySyncState

    data class Finished(val summary: SpotifySyncSummary) : SpotifySyncState
    data class Failed(val message: String) : SpotifySyncState
}

data class SpotifySyncSummary(
    val likedSongCount: Int,
    val playlistCount: Int,
    /** Playlists Spotify lists but will not hand the tracks of (followed, not owned). */
    val unreadablePlaylistCount: Int,
    val failedPlaylistCount: Int
)

class SpotifyApiException(val code: Int, message: String) : Exception(message)

class SpotifyForbiddenException(
    /** Spotify's machine-readable cause, e.g. `PREMIUM_REQUIRED`. */
    val reason: String? = null,
    message: String? = null
) : Exception(message ?: "Spotify does not allow access to this item")

class SpotifyNotFoundException(
    /** `NO_ACTIVE_DEVICE` when a player command found nothing to play on. */
    val reason: String?
) : Exception("Spotify could not find what was asked for")

class SpotifyRateLimitException(val retryAfterSeconds: Long) : Exception(
    if (retryAfterSeconds >= 120) {
        "Spotify is rate-limiting this app. Try again in about ${(retryAfterSeconds + 59) / 60} minutes."
    } else {
        "Spotify is rate-limiting this app. Try again in a minute."
    }
)

internal const val SPOTIFY_SYNC_THRESHOLD_MS = 6 * 60 * 60 * 1000L

/** Whether opening the Spotify dashboard should sync again by itself. */
internal fun isSpotifySyncDue(lastFullSyncMs: Long, nowMs: Long): Boolean =
    nowMs - lastFullSyncMs > SPOTIFY_SYNC_THRESHOLD_MS

/**
 * Spotify only serves the tracks of playlists the user owns or collaborates on, so anything
 * else is listed without contents rather than requested and refused on every sync.
 */
internal fun isSpotifyPlaylistReadable(playlist: SpotifyPlaylist, userId: String?): Boolean =
    playlist.isCollaborative || (!userId.isNullOrBlank() && playlist.ownerId == userId)

/**
 * Whether the cached saved tracks still match Spotify, judged from the first page alone: the
 * list is newest-first, so an addition changes its head and a removal changes the total.
 */
internal fun isSavedTracksCacheCurrent(
    cachedCount: Int,
    cachedLeadingIds: List<String>,
    firstPage: SpotifyPage<SpotifyTrack>
): Boolean {
    if (cachedCount == 0 || firstPage.items.isEmpty()) return false
    // Entries dropped by the parser make the total differ from what is cached; refetch then.
    if (firstPage.rawItemCount != firstPage.items.size) return false
    return firstPage.total == cachedCount && firstPage.items.map { it.id } == cachedLeadingIds
}
