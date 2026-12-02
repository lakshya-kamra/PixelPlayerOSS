package com.lostf1sh.pixelplayeross.presentation.spotify.auth

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.preferences.InterfaceAppearance
import com.lostf1sh.pixelplayeross.data.preferences.ThemePreferencesRepository
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyAuthConfig
import com.lostf1sh.pixelplayeross.data.spotify.SpotifyRepository
import com.lostf1sh.pixelplayeross.ui.theme.PixelPlayerTheme
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

/** Spotify's brand green, used for the service tile as the other providers use theirs. */
internal val SpotifyGreen = Color(0xFF1DB954)

/**
 * Sign-in for Spotify. Exported so the link on the redirect listener's confirmation page can
 * bring it back to the front; the incoming intent carries nothing that is read.
 */
@AndroidEntryPoint
class SpotifyLoginActivity : ComponentActivity() {
    @Inject
    lateinit var themePreferencesRepository: ThemePreferencesRepository

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.lostf1sh.pixelplayeross.utils.AppLocaleManager.wrapContext(newBase))
    }

    @Inject
    lateinit var spotifyRepository: SpotifyRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_VIEW && spotifyRepository.isLoggedIn) {
            // The confirmation page's link was followed after sign-in had already finished and
            // this screen had closed: there is nothing to sign in to, so just surface the app.
            if (isTaskRoot) {
                packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity)
            }
            finish()
            return
        }
        enableEdgeToEdge()
        setContent {
            val appearance by themePreferencesRepository.interfaceAppearanceFlow
                .collectAsStateWithLifecycle(initialValue = InterfaceAppearance())
            PixelPlayerTheme(interfaceAppearance = appearance) {
                SpotifyLoginScreen(onClose = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpotifyLoginScreen(
    viewModel: SpotifyLoginViewModel = hiltViewModel(),
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val loginState by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var clientId by rememberSaveable { mutableStateOf(viewModel.savedClientId) }
    var pastedRedirect by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.openBrowser.collect { url ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: ActivityNotFoundException) {
                viewModel.reportNoBrowser()
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    LaunchedEffect(loginState) {
        (loginState as? SpotifyLoginState.Success)?.let { success ->
            Toast.makeText(
                context,
                context.getString(R.string.toast_welcome_user, success.displayName),
                Toast.LENGTH_SHORT
            ).show()
            onClose()
        }
    }

    val awaiting = loginState as? SpotifyLoginState.AwaitingAuthorization
    val isExchanging = loginState is SpotifyLoginState.Exchanging
    val isIdle = loginState is SpotifyLoginState.Idle
    val inputShape = AbsoluteSmoothCornerShape(18.dp, 60)
    val cardShape = AbsoluteSmoothCornerShape(28.dp, 60)
    val connect = {
        focusManager.clearFocus()
        viewModel.connect(clientId)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.spotify_title),
                        fontFamily = RoundedSans,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    FilledIconButton(
                        modifier = Modifier.padding(start = 6.dp),
                        onClick = {
                            viewModel.cancel()
                            onClose()
                        },
                        enabled = !isExchanging,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.auth_cd_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            Surface(
                shape = CircleShape,
                color = SpotifyGreen,
                modifier = Modifier.size(64.dp),
                tonalElevation = 2.dp,
                shadowElevation = 2.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_spotify),
                        contentDescription = stringResource(R.string.spotify_title),
                        tint = Color.Black,
                        modifier = Modifier.size(40.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.spotify_title),
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = RoundedSans,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = stringResource(R.string.spotify_login_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            if (awaiting != null || isExchanging) {
                WaitingCard(
                    isListening = awaiting?.isListening ?: true,
                    isExchanging = isExchanging,
                    pastedRedirect = pastedRedirect,
                    onPastedRedirectChange = { pastedRedirect = it },
                    onSubmitPasted = {
                        focusManager.clearFocus()
                        viewModel.submitPastedRedirect(pastedRedirect)
                    },
                    onReopenBrowser = viewModel::reopenBrowser,
                    onCancel = viewModel::cancel,
                    cardShape = cardShape,
                    inputShape = inputShape
                )
            } else {
                SetupCard(cardShape = AbsoluteSmoothCornerShape(20.dp, 60), inputShape = inputShape)

                Spacer(modifier = Modifier.height(24.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        SpotifyLoginField(
                            value = clientId,
                            onValueChange = { clientId = it.trim() },
                            label = stringResource(R.string.spotify_login_client_id),
                            placeholder = stringResource(R.string.spotify_login_client_id_placeholder),
                            supportingText = stringResource(R.string.spotify_login_client_id_hint),
                            leadingIcon = Icons.Rounded.Key,
                            enabled = isIdle,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { if (clientId.isNotBlank()) connect() }
                            ),
                            shape = inputShape
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = connect,
                    enabled = isIdle && clientId.isNotBlank(),
                    shape = inputShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(
                        text = stringResource(R.string.spotify_login_connect),
                        fontFamily = RoundedSans,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.spotify_login_footer),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = RoundedSans,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SetupCard(
    cardShape: AbsoluteSmoothCornerShape,
    inputShape: AbsoluteSmoothCornerShape
) {
    val context = LocalContext.current
    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.spotify_login_setup_title),
                style = MaterialTheme.typography.titleMedium,
                fontFamily = RoundedSans,
                fontWeight = FontWeight.Bold
            )
            SetupText(stringResource(R.string.spotify_login_setup_intro))
            SetupText(stringResource(R.string.spotify_login_step_create))
            FilledTonalButton(
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(SpotifyAuthConfig.DASHBOARD_URL))
                        )
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, R.string.spotify_login_no_browser, Toast.LENGTH_SHORT).show()
                    }
                },
                shape = inputShape
            ) {
                Text(stringResource(R.string.spotify_login_open_dashboard), fontFamily = RoundedSans)
            }
            SetupText(stringResource(R.string.spotify_login_step_redirect))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SelectionContainer(modifier = Modifier.weight(1f)) {
                    Text(
                        text = SpotifyAuthConfig.REDIRECT_URI,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText("Spotify redirect URI", SpotifyAuthConfig.REDIRECT_URI)
                        )
                        Toast.makeText(context, R.string.spotify_login_redirect_copied, Toast.LENGTH_SHORT).show()
                    },
                    shape = inputShape
                ) {
                    Text(stringResource(R.string.spotify_login_copy_redirect), fontFamily = RoundedSans)
                }
            }
            SetupText(stringResource(R.string.spotify_login_step_client_id))
        }
    }
}

@Composable
private fun SetupText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = RoundedSans,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WaitingCard(
    isListening: Boolean,
    isExchanging: Boolean,
    pastedRedirect: String,
    onPastedRedirectChange: (String) -> Unit,
    onSubmitPasted: () -> Unit,
    onReopenBrowser: () -> Unit,
    onCancel: () -> Unit,
    cardShape: AbsoluteSmoothCornerShape,
    inputShape: AbsoluteSmoothCornerShape
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LoadingIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(
                        if (isExchanging) R.string.spotify_login_finishing
                        else R.string.spotify_login_waiting_title
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = RoundedSans,
                    fontWeight = FontWeight.Bold
                )
            }

            if (isExchanging) return@Column

            Spacer(modifier = Modifier.height(8.dp))
            SetupText(
                stringResource(
                    if (isListening) R.string.spotify_login_waiting_body
                    else R.string.spotify_login_waiting_no_listener
                )
            )
            Spacer(modifier = Modifier.height(16.dp))
            SetupText(stringResource(R.string.spotify_login_paste_help))
            Spacer(modifier = Modifier.height(10.dp))

            SpotifyLoginField(
                value = pastedRedirect,
                onValueChange = onPastedRedirectChange,
                label = stringResource(R.string.spotify_login_paste_label),
                placeholder = SpotifyAuthConfig.REDIRECT_URI,
                supportingText = null,
                leadingIcon = Icons.Rounded.Link,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (pastedRedirect.isNotBlank()) onSubmitPasted() }
                ),
                shape = inputShape
            )

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = onSubmitPasted,
                enabled = pastedRedirect.isNotBlank(),
                shape = inputShape,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.spotify_login_paste_submit), fontFamily = RoundedSans)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onReopenBrowser) {
                    Text(stringResource(R.string.spotify_login_open_browser_again), fontFamily = RoundedSans)
                }
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.spotify_login_cancel), fontFamily = RoundedSans)
                }
            }
        }
    }
}

@Composable
private fun SpotifyLoginField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    supportingText: String?,
    leadingIcon: ImageVector,
    shape: AbsoluteSmoothCornerShape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        shape = shape,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = RoundedSans),
        label = { Text(text = label, fontFamily = RoundedSans) },
        placeholder = { Text(text = placeholder, fontFamily = RoundedSans, maxLines = 1) },
        supportingText = supportingText?.let { { Text(text = it, fontFamily = RoundedSans) } },
        leadingIcon = {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = Color.Transparent,
            disabledBorderColor = Color.Transparent
        )
    )
}
