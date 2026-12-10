@file:Suppress("DEPRECATION")
package com.lostf1sh.pixelplayeross.data.spotify

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyApiService
import com.lostf1sh.pixelplayeross.data.network.spotify.SpotifyTokenException
import com.lostf1sh.pixelplayeross.data.spotify.model.SpotifyTokens
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the Spotify sign-in: the pending PKCE handshake, the stored tokens and their refresh.
 *
 * Tokens are kept in encrypted preferences. The client id is the user's own, from an app they
 * registered in the Spotify developer dashboard; there is no client secret in a PKCE flow.
 */
@Suppress("DEPRECATION")
@Singleton
class SpotifyAuthManager @Inject constructor(
    private val api: SpotifyApiService,
    @ApplicationContext private val context: Context
) {
    private companion object {
        private const val TAG = "SpotifyAuth"
        private const val PREFS_NAME = "spotify_prefs"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_GRANTED_SCOPE = "granted_scope"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_LAST_FULL_SYNC = "last_full_sync"
        private const val KEY_PENDING_CLIENT_ID = "pending_client_id"

        /** Refresh this long before the token actually lapses, so a request never races expiry. */
        private const val EXPIRY_MARGIN_MS = 60_000L
    }

    private val prefs: SharedPreferences = createCredentialPrefs()

    private fun createEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun createCredentialPrefs(): SharedPreferences = try {
        createEncryptedPrefs()
    } catch (e: Exception) {
        Timber.e(e, "$TAG: EncryptedSharedPreferences unreadable, deleting and recreating")
        context.deleteSharedPreferences(PREFS_NAME)
        try {
            createEncryptedPrefs()
        } catch (e2: Exception) {
            Timber.e(e2, "$TAG: Encrypted prefs unavailable, falling back to plain")
            context.getSharedPreferences("${PREFS_NAME}_plain", Context.MODE_PRIVATE)
        }
    }

    private val _isLoggedInFlow = MutableStateFlow(hasStoredSession())
    val isLoggedInFlow: StateFlow<Boolean> = _isLoggedInFlow.asStateFlow()

    val isLoggedIn: Boolean get() = _isLoggedInFlow.value

    /** The client id last signed in with or typed in, so the login form can prefill it. */
    val clientId: String?
        get() = prefs.getString(KEY_CLIENT_ID, null)
            ?: prefs.getString(KEY_PENDING_CLIENT_ID, null)

    val userId: String? get() = prefs.getString(KEY_USER_ID, null)

    val displayName: String? get() = prefs.getString(KEY_DISPLAY_NAME, null)

    /**
     * Whether the sign-in may control playback. Sign-ins made before playback existed were
     * granted library access only and have to be redone.
     */
    val hasPlaybackScopes: Boolean
        get() {
            val granted = prefs.getString(KEY_GRANTED_SCOPE, null)?.split(' ')?.toSet().orEmpty()
            return granted.containsAll(SpotifyAuthConfig.PLAYBACK_SCOPES)
        }

    /**
     * Whether the sign-in may like songs and edit playlists. Sign-ins made while the app only
     * read the library were not granted that and have to be redone.
     */
    val hasLibraryEditScopes: Boolean
        get() {
            val granted = prefs.getString(KEY_GRANTED_SCOPE, null)?.split(' ')?.toSet().orEmpty()
            return granted.containsAll(SpotifyAuthConfig.LIBRARY_EDIT_SCOPES)
        }

    var lastFullSyncTime: Long
        get() = prefs.getLong(KEY_LAST_FULL_SYNC, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_FULL_SYNC, value).apply()

    private val tokenMutex = Mutex()

    /** A sign-in that was started and not yet completed. Never written to disk. */
    private data class PendingAuthorization(
        val clientId: String,
        val codeVerifier: String,
        val state: String
    )

    @Volatile
    private var pendingAuthorization: PendingAuthorization? = null

    private fun hasStoredSession(): Boolean =
        !prefs.getString(KEY_CLIENT_ID, null).isNullOrBlank() &&
            !prefs.getString(KEY_REFRESH_TOKEN, null).isNullOrBlank()

    /**
     * Starts a sign-in and returns the Spotify page to open in a browser. Starting another one
     * abandons the first: only the latest verifier and state are accepted.
     */
    fun beginAuthorization(clientId: String): SpotifyAuthorizationRequest {
        val pending = PendingAuthorization(
            clientId = clientId.trim(),
            codeVerifier = SpotifyAuthConfig.generateCodeVerifier(),
            state = SpotifyAuthConfig.generateState()
        )
        pendingAuthorization = pending
        // Remembered so the form is prefilled if this attempt is abandoned.
        prefs.edit().putString(KEY_PENDING_CLIENT_ID, pending.clientId).apply()
        return SpotifyAuthorizationRequest(
            authorizeUrl = SpotifyAuthConfig.buildAuthorizeUrl(
                clientId = pending.clientId,
                codeChallenge = SpotifyAuthConfig.codeChallenge(pending.codeVerifier),
                state = pending.state
            ),
            state = pending.state
        )
    }

    fun cancelAuthorization() {
        pendingAuthorization = null
    }

    /** Trades the redirect's authorization code for tokens. */
    suspend fun completeAuthorization(callback: SpotifyAuthCallback): Result<Unit> {
        val pending = pendingAuthorization
            ?: return Result.failure(SpotifyAuthException("No Spotify sign-in is in progress"))

        val authorized = when (callback) {
            is SpotifyAuthCallback.Authorized -> callback
            is SpotifyAuthCallback.Denied -> {
                cancelAuthorization()
                return Result.failure(
                    SpotifyAuthException("Spotify did not grant access (${callback.error})")
                )
            }
            SpotifyAuthCallback.Invalid ->
                return Result.failure(SpotifyAuthException("That is not the address Spotify redirected to"))
        }

        // A redirect carrying another state was not produced by the sign-in started here.
        if (authorized.state != pending.state) {
            return Result.failure(SpotifyAuthException("Sign-in response did not match this request"))
        }

        return tokenMutex.withLock {
            api.exchangeAuthorizationCode(pending.clientId, authorized.code, pending.codeVerifier)
                .mapCatching { tokens ->
                    val refreshToken = tokens.refreshToken
                        ?: throw SpotifyAuthException("Spotify returned no refresh token")
                    prefs.edit()
                        .putString(KEY_CLIENT_ID, pending.clientId)
                        .putString(KEY_REFRESH_TOKEN, refreshToken)
                        .remove(KEY_USER_ID)
                        .remove(KEY_DISPLAY_NAME)
                        .remove(KEY_LAST_FULL_SYNC)
                        .putString(KEY_GRANTED_SCOPE, tokens.scope.orEmpty())
                        .apply()
                    storeAccessToken(tokens)
                    pendingAuthorization = null
                    _isLoggedInFlow.value = true
                }
                .onFailure {
                    // Authorization codes are single-use, so a failed exchange ends this attempt.
                    cancelAuthorization()
                }
        }
    }

    fun setProfile(userId: String, displayName: String?) {
        prefs.edit()
            .putString(KEY_USER_ID, userId)
            .putString(KEY_DISPLAY_NAME, displayName)
            .apply()
    }

    /**
     * A usable access token, refreshed first if it has lapsed or [forceRefresh] is set (the
     * API rejected the current one). Fails with [SpotifyAuthException.requiresLogin] set when
     * Spotify no longer honours the stored sign-in; the session is cleared in that case.
     */
    suspend fun getAccessToken(forceRefresh: Boolean = false, rejectedToken: String? = null): Result<String> =
        tokenMutex.withLock {
            val clientId = prefs.getString(KEY_CLIENT_ID, null)
            val refreshToken = prefs.getString(KEY_REFRESH_TOKEN, null)
            if (clientId.isNullOrBlank() || refreshToken.isNullOrBlank()) {
                return@withLock Result.failure(
                    SpotifyAuthException("Not signed in to Spotify", requiresLogin = true)
                )
            }

            val current = prefs.getString(KEY_ACCESS_TOKEN, null)
            val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
            val stillValid = !current.isNullOrBlank() &&
                System.currentTimeMillis() < expiresAt - EXPIRY_MARGIN_MS
            // Another caller may have refreshed while this one waited for the lock.
            val alreadyReplaced = rejectedToken != null && current != rejectedToken
            if (stillValid && (!forceRefresh || alreadyReplaced)) {
                return@withLock Result.success(current)
            }

            api.refreshAccessToken(clientId, refreshToken).fold(
                onSuccess = { tokens ->
                    tokens.refreshToken?.let { prefs.edit().putString(KEY_REFRESH_TOKEN, it).apply() }
                    storeAccessToken(tokens)
                    Result.success(tokens.accessToken)
                },
                onFailure = { error ->
                    if (error is SpotifyTokenException && error.requiresReauthorization) {
                        Timber.w("$TAG: Refresh token rejected, signing out")
                        clearSession()
                        Result.failure(
                            SpotifyAuthException(
                                "Spotify sign-in expired. Connect again.",
                                requiresLogin = true
                            )
                        )
                    } else {
                        Result.failure(error)
                    }
                }
            )
        }

    private fun storeAccessToken(tokens: SpotifyTokens) {
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN, tokens.accessToken)
            .putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + tokens.expiresInSeconds * 1000L)
            .apply()
    }

    /** Forgets the tokens and profile but keeps the client id for the next sign-in. */
    fun clearSession() {
        val keptClientId = prefs.getString(KEY_CLIENT_ID, null)
            ?: prefs.getString(KEY_PENDING_CLIENT_ID, null)
        // clear() is applied before the put, whatever order they are called in.
        prefs.edit().clear().apply {
            if (!keptClientId.isNullOrBlank()) putString(KEY_PENDING_CLIENT_ID, keptClientId)
        }.apply()
        _isLoggedInFlow.value = false
    }
}

/**
 * A sign-in in progress.
 *
 * @property state the value Spotify echoes back on the redirect; a redirect carrying any other
 *   value did not come from this request
 */
data class SpotifyAuthorizationRequest(
    val authorizeUrl: String,
    val state: String
)

class SpotifyAuthException(
    message: String,
    /** The stored sign-in is gone or was revoked; the user has to connect again. */
    val requiresLogin: Boolean = false
) : Exception(message)
