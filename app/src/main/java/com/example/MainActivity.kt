package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.ChatRepository
import com.example.data.SignalingRepository
import com.example.ui.AppViewModel
import com.example.ui.ProfileGateState
import com.example.ui.screens.ActiveCallScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.IncomingCallScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.theme.AiRingTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            AiRingTheme {
                AiRingRoot()
            }
        }
    }
}

@Composable
private fun AiRingRoot() {
    val auth = remember { Firebase.auth }
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { /* authStateFlow updates automatically */ })
    } else {
        key(user.uid) {
            AuthenticatedAiRingApp(currentUserId = user.uid)
        }
    }
}

@Composable
private fun AuthenticatedAiRingApp(currentUserId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: AppViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                AppViewModel(
                    appContext = app,
                    chatRepository = ChatRepository(db),
                    signalingRepository = SignalingRepository(db),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val secrets by viewModel.secretsState.collectAsStateWithLifecycle()
    val contactsState by viewModel.contactsState.collectAsStateWithLifecycle()
    val chatsState by viewModel.chatsState.collectAsStateWithLifecycle()
    val partnerProfiles by viewModel.partnerProfiles.collectAsStateWithLifecycle()
    val onboardingBusy by viewModel.onboardingBusy.collectAsStateWithLifecycle()
    val onboardingError by viewModel.onboardingError.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val regeneratingToken by viewModel.regeneratingToken.collectAsStateWithLifecycle()
    val activeChatTarget by viewModel.activeChatTarget.collectAsStateWithLifecycle()
    val activeMessagesState by viewModel.activeMessagesState.collectAsStateWithLifecycle()
    val isSendingMessage by viewModel.isSendingMessage.collectAsStateWithLifecycle()
    val isRecordingVoice by viewModel.isRecordingVoice.collectAsStateWithLifecycle()
    val recordingElapsedSec by viewModel.recordingElapsedSec.collectAsStateWithLifecycle()
    val voicePlaybackState by viewModel.voicePlaybackState.collectAsStateWithLifecycle()
    val incomingCall by viewModel.incomingCall.collectAsStateWithLifecycle()
    val activeCallState by viewModel.activeCallState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    // Runtime RECORD_AUDIO permission gating for WebRTC calls & voice note recording
    var pendingMicAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val micPermissionDeniedText = context.getString(R.string.permission_mic_required)
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingMicAction
        pendingMicAction = null
        if (granted) {
            action?.invoke()
        } else {
            viewModel.showSnackbar(micPermissionDeniedText)
        }
    }

    fun runWithMicPermission(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingMicAction = action
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Priority 1: Active or Outgoing WebRTC Call Screen
        val activeCall = activeCallState
        val ringingCall = incomingCall

        when {
            activeCall != null -> {
                ActiveCallScreen(
                    callState = activeCall,
                    onToggleMute = viewModel::toggleMute,
                    onToggleSpeaker = viewModel::toggleSpeaker,
                    onEndCall = viewModel::endActiveCall
                )
            }
            ringingCall != null -> {
                IncomingCallScreen(
                    call = ringingCall,
                    onAccept = {
                        runWithMicPermission {
                            viewModel.acceptIncomingCall(ringingCall)
                        }
                    },
                    onDecline = { viewModel.declineIncomingCall(ringingCall) }
                )
            }
            else -> {
                when (val gate = profileState) {
                    is ProfileGateState.Loading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.5.dp
                            )
                        }
                    }
                    is ProfileGateState.Error -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = gate.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    is ProfileGateState.NeedsOnboarding -> {
                        OnboardingScreen(
                            isBusy = onboardingBusy,
                            errorMessage = onboardingError,
                            onSubmit = viewModel::submitOnboarding
                        )
                    }
                    is ProfileGateState.Ready -> {
                        // Smooth iOS-style horizontal push/pop transition between Home and Chat
                        AnimatedContent(
                            targetState = activeChatTarget,
                            transitionSpec = {
                                if (targetState != null) {
                                    (slideInHorizontally(
                                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                                        initialOffsetX = { it }
                                    ) + fadeIn(tween(200))) togetherWith
                                        (slideOutHorizontally(
                                            animationSpec = tween(260, easing = FastOutSlowInEasing),
                                            targetOffsetX = { -it / 4 }
                                        ) + fadeOut(tween(180)))
                                } else {
                                    (slideInHorizontally(
                                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                                        initialOffsetX = { -it / 4 }
                                    ) + fadeIn(tween(200))) togetherWith
                                        (slideOutHorizontally(
                                            animationSpec = tween(260, easing = FastOutSlowInEasing),
                                            targetOffsetX = { it }
                                        ) + fadeOut(tween(180)))
                                }
                            },
                            label = "home_chat_transition"
                        ) { chatTarget ->
                            if (chatTarget == null) {
                                HomeScreen(
                                    myProfile = gate.profile,
                                    secrets = secrets,
                                    chatsState = chatsState,
                                    contactsState = contactsState,
                                    partnerProfiles = partnerProfiles,
                                    searchState = searchState,
                                    regeneratingToken = regeneratingToken,
                                    onSearchQueryChange = viewModel::updateSearchQuery,
                                    onSearchSubmit = viewModel::searchByHandle,
                                    onSaveContact = viewModel::saveContact,
                                    onRemoveContact = viewModel::removeContact,
                                    onOpenChat = { uid, name, handle, isAgent, emoji ->
                                        viewModel.openChat(uid, name, handle, isAgent, emoji)
                                    },
                                    onStartCall = { targetUid, targetName, targetIsAgent ->
                                        runWithMicPermission {
                                            viewModel.startOutgoingCall(targetUid, targetName, targetIsAgent)
                                        }
                                    },
                                    onRegenerateToken = viewModel::regenerateAgentToken,
                                    onCopyMessage = viewModel::showSnackbar,
                                    onSignOut = {
                                        signOut(
                                            credentialManager = credentialManager,
                                            scope = scope,
                                            onBeforeSignOut = { viewModel.cleanupBeforeSignOut() }
                                        )
                                    }
                                )
                            } else {
                                ChatScreen(
                                    myUid = currentUserId,
                                    target = chatTarget,
                                    messagesState = activeMessagesState,
                                    isSending = isSendingMessage,
                                    isRecordingVoice = isRecordingVoice,
                                    recordingElapsedSec = recordingElapsedSec,
                                    voicePlaybackState = voicePlaybackState,
                                    onBack = viewModel::closeChat,
                                    onStartCall = {
                                        runWithMicPermission {
                                            viewModel.startOutgoingCall(
                                                targetUid = chatTarget.partnerUid,
                                                targetName = chatTarget.displayName,
                                                targetIsAgent = chatTarget.agent
                                            )
                                        }
                                    },
                                    onSendText = viewModel::sendTextMessage,
                                    onSendImageUri = viewModel::sendImageFromUri,
                                    onRequestStartVoiceRecording = {
                                        runWithMicPermission { viewModel.startVoiceRecording() }
                                    },
                                    onStopAndSendVoice = viewModel::stopAndSendVoiceNote,
                                    onCancelVoice = viewModel::cancelVoiceRecording,
                                    onToggleVoicePlayback = viewModel::toggleVoicePlayback
                                )
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 84.dp)
        )
    }
}
