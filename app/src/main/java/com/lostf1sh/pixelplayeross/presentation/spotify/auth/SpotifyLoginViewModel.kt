package com.lostf1sh.pixelplayeross.presentation.spotify.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyAuthCallback
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyAuthConfig
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyLoopbackServer
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

sealed interface SpotifyLoginState {
    data object Idle : SpotifyLoginState

    /**
     * The user is on Spotify's page in a browser.
     *
     * @property isListening false when the app could not open its local listener, which leaves
     *   pasting the redirected address as the only way to finish
     */
    data class AwaitingAuthorization(
        val authorizeUrl: String,
        val isListening: Boolean
    ) : SpotifyLoginState

    data object Exchanging : SpotifyLoginState
    data class Success(val displayName: String) : SpotifyLoginState
}

@HiltViewModel
class SpotifyLoginViewModel @Inject constructor(
    private val repository: SpotifyRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _state = MutableStateFlow<SpotifyLoginState>(SpotifyLoginState.Idle)
    val state: StateFlow<SpotifyLoginState> = _state.asStateFlow()

    /** Authorization pages to open in a browser; consumed once each. */
    private val _openBrowser = Channel<String>(Channel.BUFFERED)
    val openBrowser: Flow<String> = _openBrowser.receiveAsFlow()

    /** One-off errors for a snackbar. */
    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    val savedClientId: String get() = repository.savedClientId.orEmpty()

    private var listenJob: Job? = null

    /** `state` of the sign-in being waited on, to tell its redirect from any other address. */
    private var expectedState: String? = null

    fun connect(clientId: String) {
        if (_state.value != SpotifyLoginState.Idle) return
        val trimmed = clientId.trim()
        if (!SpotifyAuthConfig.isValidClientId(trimmed)) {
            _messages.trySend(context.getString(R.string.spotify_login_client_id_invalid))
            return
        }

        val request = repository.beginLogin(trimmed)
        val authorizeUrl = request.authorizeUrl
        expectedState = request.state
        // Until the listener is known to be up, the screen shows the same waiting state.
        _state.value = SpotifyLoginState.AwaitingAuthorization(authorizeUrl, isListening = true)
        listenJob = viewModelScope.launch {
            val server = withContext(Dispatchers.IO) {
                runCatching { SpotifyLoopbackServer(returnToAppUrl(), request.state) }
                    .onFailure { Timber.w(it, "Spotify redirect listener could not start") }
                    .getOrNull()
            }
            if (server == null) {
                _state.value = SpotifyLoginState.AwaitingAuthorization(authorizeUrl, isListening = false)
                _openBrowser.send(authorizeUrl)
                return@launch
            }
            try {
                _openBrowser.send(authorizeUrl)
                complete(server.awaitCallback())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Spotify redirect listener stopped")
                _state.value = SpotifyLoginState.AwaitingAuthorization(authorizeUrl, isListening = false)
            } finally {
                server.close()
            }
        }
    }

    /** Finishes the sign-in from an address the user copied out of the browser. */
    fun submitPastedRedirect(text: String) {
        if (_state.value !is SpotifyLoginState.AwaitingAuthorization) return
        val callback = SpotifyAuthConfig.parseCallback(text)
        val state = when (callback) {
            is SpotifyAuthCallback.Authorized -> callback.state
            is SpotifyAuthCallback.Denied -> callback.state
            SpotifyAuthCallback.Invalid -> null
        }
        // An address from an earlier attempt carries that attempt's state; keep waiting on it.
        if (state == null || state != expectedState) {
            _messages.trySend(context.getString(R.string.spotify_login_paste_invalid))
            return
        }
        listenJob?.cancel()
        listenJob = viewModelScope.launch { complete(callback) }
    }

    private suspend fun complete(callback: SpotifyAuthCallback) {
        _state.value = SpotifyLoginState.Exchanging
        repository.completeLogin(callback).fold(
            onSuccess = { displayName -> _state.value = SpotifyLoginState.Success(displayName) },
            onFailure = { error ->
                _state.value = SpotifyLoginState.Idle
                _messages.send(error.message ?: "Spotify sign-in failed")
            }
        )
    }

    fun reopenBrowser() {
        (_state.value as? SpotifyLoginState.AwaitingAuthorization)?.let {
            _openBrowser.trySend(it.authorizeUrl)
        }
    }

    fun reportNoBrowser() {
        cancel()
        _messages.trySend(context.getString(R.string.spotify_login_no_browser))
    }

    fun cancel() {
        if (_state.value !is SpotifyLoginState.AwaitingAuthorization) return
        listenJob?.cancel()
        listenJob = null
        expectedState = null
        repository.cancelLogin()
        _state.value = SpotifyLoginState.Idle
    }

    /** Link on the listener's confirmation page that brings [SpotifyLoginActivity] forward. */
    private fun returnToAppUrl(): String =
        "intent://$RETURN_HOST#Intent;scheme=$RETURN_SCHEME;package=${context.packageName};end"

    companion object {
        const val RETURN_SCHEME = "pixelplayeross"
        const val RETURN_HOST = "spotify-auth"
    }
}
