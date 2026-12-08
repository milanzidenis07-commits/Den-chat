package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.AuthScreen
import com.example.auth.signOut
import com.example.autoreply.AutoReplyPreferences
import com.example.data.DenChatAiService
import com.example.data.DenChatRepository
import com.example.data.UserProfile
import com.example.ui.ActivationScreen
import com.example.ui.AutoReplyScreen
import com.example.ui.ChatScreen
import com.example.ui.CodeAccessState
import com.example.ui.DenChatViewModel
import com.example.ui.InviteCodesScreen
import com.example.ui.PersonaStudioScreen
import com.example.ui.RevokedAccessScreen
import com.example.ui.UiState
import com.example.ui.theme.DenChatTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

private enum class DenChatTab(
    val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    CHAT(R.string.nav_chat, Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline),
    AUTO_REPLY(R.string.nav_autoreply, Icons.Rounded.MarkChatUnread, Icons.Outlined.MarkChatUnread),
    PERSONA(R.string.nav_persona, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome),
    CODES(R.string.nav_codes, Icons.Rounded.Key, Icons.Outlined.Key),
}

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        setContent {
            DenChatTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    DenChatAppRoot()
                }
            }
        }
    }
}

@Composable
fun DenChatAppRoot(auth: FirebaseAuth = Firebase.auth) {
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser
    val rootContext = LocalContext.current

    if (user == null) {
        LaunchedEffect(Unit) {
            AutoReplyPreferences.setAccessRevoked(rootContext, false)
        }
        AuthScreen(onAuthSuccess = { /* AuthStateListener updates automatically */ })
    } else {
        val uid = user.uid
        val isVerifiedOwner = user.email.equals(DenChatRepository.OWNER_EMAIL, ignoreCase = true) &&
            user.isEmailVerified
        val nameHint = user.displayName.orEmpty()

        key(uid) {
            val viewModel: DenChatViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        DenChatViewModel(
                            repository = DenChatRepository(db),
                            aiService = DenChatAiService(),
                            currentUserId = uid,
                            userDisplayNameHint = nameHint,
                            isVerifiedOwner = isVerifiedOwner,
                        )
                    }
                }
            )
            AuthenticatedDenChatHost(viewModel = viewModel)
        }
    }
}

@Composable
private fun AuthenticatedDenChatHost(viewModel: DenChatViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val accessState by viewModel.accessState.collectAsStateWithLifecycle()
    var enterNewCodeWhileRevoked by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(accessState) {
        if (accessState == CodeAccessState.ALLOWED) {
            enterNewCodeWhileRevoked = false
        }
        if (accessState != CodeAccessState.CHECKING) {
            AutoReplyPreferences.setAccessRevoked(context, accessState == CodeAccessState.REVOKED)
        }
    }

    val handleSignOut: () -> Unit = {
        signOut(credentialManager = credentialManager, scope = scope)
    }

    when (val state = profileState) {
        is UiState.Loading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        is UiState.Error -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        is UiState.Success -> {
            val profile = state.data
            if (profile == null) {
                ActivationScreen(
                    viewModel = viewModel,
                    onSignOutClick = handleSignOut,
                    profileExists = false,
                )
            } else {
                when (accessState) {
                    CodeAccessState.CHECKING -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }

                    CodeAccessState.REVOKED -> {
                        if (enterNewCodeWhileRevoked) {
                            BackHandler { enterNewCodeWhileRevoked = false }
                            ActivationScreen(
                                viewModel = viewModel,
                                onSignOutClick = handleSignOut,
                                profileExists = true,
                            )
                        } else {
                            RevokedAccessScreen(
                                activatedCode = profile.activatedCode,
                                onEnterNewCode = { enterNewCodeWhileRevoked = true },
                                onSignOutClick = handleSignOut,
                            )
                        }
                    }

                    CodeAccessState.ALLOWED -> {
                        DenChatMainScaffold(
                            viewModel = viewModel,
                            profile = profile,
                            onSignOutClick = handleSignOut,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DenChatMainScaffold(
    viewModel: DenChatViewModel,
    profile: UserProfile,
    onSignOutClick: () -> Unit,
) {
    var activeTab by rememberSaveable { mutableStateOf(DenChatTab.CHAT) }
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(profile) {
        AutoReplyPreferences.saveActiveProfile(context, profile)
    }

    val availableTabs = remember(viewModel.isVerifiedOwner, profile.role) {
        if (viewModel.canManageCodes(profile)) {
            listOf(DenChatTab.CHAT, DenChatTab.AUTO_REPLY, DenChatTab.PERSONA, DenChatTab.CODES)
        } else {
            listOf(DenChatTab.CHAT, DenChatTab.AUTO_REPLY, DenChatTab.PERSONA)
        }
    }

    LaunchedEffect(statusBanner) {
        val message = statusBanner
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.dismissBanner()
        }
    }

    if (activeTab != DenChatTab.CHAT) {
        BackHandler { activeTab = DenChatTab.CHAT }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar {
                        availableTabs.forEach { tab ->
                            val selected = tab == activeTab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(id = tab.titleRes),
                                    )
                                },
                                label = { Text(stringResource(id = tab.titleRes)) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useNavigationRail) {
                    NavigationRail {
                        availableTabs.forEach { tab ->
                            val selected = tab == activeTab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(id = tab.titleRes),
                                    )
                                },
                                label = { Text(stringResource(id = tab.titleRes)) },
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (activeTab) {
                        DenChatTab.CHAT -> ChatScreen(
                            viewModel = viewModel,
                            profile = profile,
                            onOpenPersona = { activeTab = DenChatTab.PERSONA },
                        )
                        DenChatTab.AUTO_REPLY -> AutoReplyScreen(
                            profile = profile,
                            onShowMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            },
                        )
                        DenChatTab.PERSONA -> PersonaStudioScreen(
                            viewModel = viewModel,
                            profile = profile,
                            onSignOutClick = onSignOutClick,
                        )
                        DenChatTab.CODES -> InviteCodesScreen(
                            viewModel = viewModel,
                            onCodeCopied = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            },
                        )
                    }
                }
            }
        }
    }
}
