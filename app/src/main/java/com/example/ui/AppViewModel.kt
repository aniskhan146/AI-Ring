package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CallSession
import com.example.data.ChatMessage
import com.example.data.ChatRepository
import com.example.data.ChatRoom
import com.example.data.Contact
import com.example.data.SchemaConstants
import com.example.data.SignalingRepository
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.data.UserSecrets
import com.example.media.ImageCompressor
import com.example.media.RingtoneController
import com.example.media.VoicePlaybackState
import com.example.media.VoiceRecorderPlayer
import com.example.media.WebRtcAudioClient
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.webrtc.PeerConnection

sealed interface ProfileGateState {
    data object Loading : ProfileGateState
    data object NeedsOnboarding : ProfileGateState
    data class Ready(val profile: UserProfile) : ProfileGateState
    data class Error(val message: String) : ProfileGateState
}

data class ContactSearchState(
    val query: String = "",
    val isSearching: Boolean = false,
    val result: UserProfile? = null,
    val searched: Boolean = false,
    val error: String? = null
)

data class ChatTarget(
    val partnerUid: String,
    val displayName: String,
    val userHandle: String,
    val agent: Boolean,
    val avatarEmoji: String = "👤",
    val chatId: String
)

enum class CallPhase {
    CALLING,
    CONNECTING,
    CONNECTED,
    ENDING
}

data class ActiveCallUiState(
    val callId: String,
    val peerUid: String,
    val peerName: String,
    val peerIsAgent: Boolean,
    val isOutgoing: Boolean,
    val phase: CallPhase,
    val elapsedSeconds: Int = 0,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(
    appContext: Context,
    private val chatRepository: ChatRepository,
    private val signalingRepository: SignalingRepository,
    val currentUserId: String
) : ViewModel() {

    private val context = appContext.applicationContext
    private val voiceRecorderPlayer = VoiceRecorderPlayer(context, viewModelScope)
    private val ringtoneController = RingtoneController(context)

    val voicePlaybackState: StateFlow<VoicePlaybackState> = voiceRecorderPlayer.playbackState

    // --- PROFILE & SECRETS ---
    val profileState: StateFlow<ProfileGateState> = chatRepository.observeUserProfile(currentUserId)
        .map { profile ->
            if (profile == null) ProfileGateState.NeedsOnboarding
            else ProfileGateState.Ready(profile)
        }
        .catch { error ->
            val root = unwrapOrThrowCancellation(error)
            Log.w(TAG, "Error observing profile", root)
            emit(ProfileGateState.Error(root.message ?: "Failed to load profile"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), ProfileGateState.Loading)

    val secretsState: StateFlow<UserSecrets?> = chatRepository.observeUserSecrets(currentUserId)
        .catch { error ->
            val root = unwrapOrThrowCancellation(error)
            Log.w(TAG, "Error observing secrets", root)
            emit(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    // --- CONTACTS & CHATS ---
    val contactsState: StateFlow<UiState<List<Contact>>> = chatRepository.observeContacts(currentUserId)
        .map<List<Contact>, UiState<List<Contact>>> { UiState.Success(it) }
        .catch { error ->
            val root = unwrapOrThrowCancellation(error)
            Log.w(TAG, "Error observing contacts", root)
            emit(UiState.Error(root.message ?: "Failed to load contacts"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val chatsState: StateFlow<UiState<List<ChatRoom>>> = chatRepository.observeChats(currentUserId)
        .map<List<ChatRoom>, UiState<List<ChatRoom>>> { UiState.Success(it) }
        .catch { error ->
            val root = unwrapOrThrowCancellation(error)
            Log.w(TAG, "Error observing chats", root)
            emit(UiState.Error(root.message ?: "Failed to load chats"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    private val _partnerProfiles = MutableStateFlow<Map<String, UserProfile>>(emptyMap())
    val partnerProfiles: StateFlow<Map<String, UserProfile>> = _partnerProfiles.asStateFlow()

    private val _onboardingBusy = MutableStateFlow(false)
    val onboardingBusy: StateFlow<Boolean> = _onboardingBusy.asStateFlow()

    private val _onboardingError = MutableStateFlow<String?>(null)
    val onboardingError: StateFlow<String?> = _onboardingError.asStateFlow()

    private val _searchState = MutableStateFlow(ContactSearchState())
    val searchState: StateFlow<ContactSearchState> = _searchState.asStateFlow()

    private val _regeneratingToken = MutableStateFlow(false)
    val regeneratingToken: StateFlow<Boolean> = _regeneratingToken.asStateFlow()

    // --- ACTIVE CHAT ---
    private val _activeChatTarget = MutableStateFlow<ChatTarget?>(null)
    val activeChatTarget: StateFlow<ChatTarget?> = _activeChatTarget.asStateFlow()

    private val _chatRoomReadyId = MutableStateFlow<String?>(null)

    val activeMessagesState: StateFlow<UiState<List<ChatMessage>>> = _chatRoomReadyId
        .flatMapLatest { chatId ->
            if (chatId.isNullOrBlank()) {
                flowOf(UiState.Loading)
            } else {
                chatRepository.observeMessages(currentUserId, chatId)
                    .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                    .catch { error ->
                        val root = unwrapOrThrowCancellation(error)
                        Log.w(TAG, "Error observing messages", root)
                        emit(UiState.Error(root.message ?: "Failed to load messages"))
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    private val _isSendingMessage = MutableStateFlow(false)
    val isSendingMessage: StateFlow<Boolean> = _isSendingMessage.asStateFlow()

    private val _isRecordingVoice = MutableStateFlow(false)
    val isRecordingVoice: StateFlow<Boolean> = _isRecordingVoice.asStateFlow()

    private val _recordingElapsedSec = MutableStateFlow(0)
    val recordingElapsedSec: StateFlow<Int> = _recordingElapsedSec.asStateFlow()
    private var recordingTimerJob: Job? = null

    // --- WEBRTC CALLING ---
    private val _incomingCall = MutableStateFlow<CallSession?>(null)
    val incomingCall: StateFlow<CallSession?> = _incomingCall.asStateFlow()

    private val _activeCallState = MutableStateFlow<ActiveCallUiState?>(null)
    val activeCallState: StateFlow<ActiveCallUiState?> = _activeCallState.asStateFlow()

    private var webRtcClient: WebRtcAudioClient? = null
    private var callDocJob: Job? = null
    private var remoteIceJob: Job? = null
    private var callTimerJob: Job? = null
    private val addedRemoteCandidateIds = mutableSetOf<String>()
    private var remoteAnswerApplied = false

    // --- TRANSIENT FEEDBACK ---
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    init {
        observeIncomingCallsGlobally()
        observeChatsForPartnerResolution()
    }

    private fun observeChatsForPartnerResolution() {
        viewModelScope.launch {
            chatsState.collect { state ->
                if (state is UiState.Success) {
                    val missingUids = state.data
                        .map { it.partnerUid(currentUserId) }
                        .filter { it.isNotBlank() && !_partnerProfiles.value.containsKey(it) }
                        .distinct()
                    for (partnerUid in missingUids) {
                        launch {
                            chatRepository.getUserProfile(partnerUid).onSuccess { profile ->
                                if (profile != null) {
                                    _partnerProfiles.update { it + (partnerUid to profile) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun observeIncomingCallsGlobally() {
        viewModelScope.launch {
            signalingRepository.observeIncomingRingingCalls(currentUserId)
                .catch { error ->
                    val root = unwrapOrThrowCancellation(error)
                    Log.w(TAG, "Incoming call listener error", root)
                }
                .collect { ringingCalls ->
                    val currentActive = _activeCallState.value
                    val nextIncoming = ringingCalls.firstOrNull { call ->
                        currentActive == null || currentActive.callId != call.id
                    }
                    if (currentActive == null && nextIncoming != null) {
                        _incomingCall.value = nextIncoming
                        ringtoneController.startRinging()
                    } else if (nextIncoming == null) {
                        _incomingCall.value = null
                        ringtoneController.stopRinging()
                    }
                }
        }
    }

    // --- ONBOARDING & PROFILE ---
    fun submitOnboarding(displayName: String, handle: String, avatarEmoji: String) {
        if (_onboardingBusy.value) return
        viewModelScope.launch {
            _onboardingBusy.value = true
            _onboardingError.value = null
            chatRepository.completeOnboarding(displayName, handle, avatarEmoji)
                .onFailure { err ->
                    _onboardingError.value = err.message ?: "Failed to create profile."
                }
            _onboardingBusy.value = false
        }
    }

    fun regenerateAgentToken() {
        if (_regeneratingToken.value) return
        viewModelScope.launch {
            _regeneratingToken.value = true
            chatRepository.regenerateAgentToken()
                .onSuccess { showSnackbar("Agent token regenerated") }
                .onFailure { err -> showSnackbar(err.message ?: "Could not regenerate token") }
            _regeneratingToken.value = false
        }
    }

    // --- CONTACTS SEARCH & MANAGEMENT ---
    fun updateSearchQuery(query: String) {
        _searchState.update { it.copy(query = query, error = null) }
    }

    fun searchByHandle() {
        val raw = _searchState.value.query
        if (raw.isBlank()) return
        viewModelScope.launch {
            _searchState.update { it.copy(isSearching = true, error = null, searched = false) }
            chatRepository.searchUserByHandle(raw)
                .onSuccess { user ->
                    _searchState.update {
                        it.copy(
                            isSearching = false,
                            result = user,
                            searched = true,
                            error = null
                        )
                    }
                }
                .onFailure { err ->
                    _searchState.update {
                        it.copy(
                            isSearching = false,
                            result = null,
                            searched = true,
                            error = err.message ?: "Search failed"
                        )
                    }
                }
        }
    }

    fun saveContact(target: UserProfile) {
        viewModelScope.launch {
            chatRepository.addContact(target)
                .onSuccess {
                    _partnerProfiles.update { it + (target.uid to target) }
                    showSnackbar("Saved ${target.displayName} (@${target.userHandle})")
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Could not save contact")
                }
        }
    }

    fun removeContact(contactUid: String) {
        viewModelScope.launch {
            chatRepository.removeContact(contactUid)
                .onFailure { err ->
                    showSnackbar(err.message ?: "Could not remove contact")
                }
        }
    }

    // --- CHAT OPENING & MULTIMODAL MESSAGING ---
    fun openChat(
        partnerUid: String,
        displayName: String,
        userHandle: String,
        agent: Boolean,
        avatarEmoji: String = "👤"
    ) {
        val chatId = SchemaConstants.deterministicChatId(currentUserId, partnerUid)
        _activeChatTarget.value = ChatTarget(
            partnerUid = partnerUid,
            displayName = displayName,
            userHandle = userHandle,
            agent = agent,
            avatarEmoji = avatarEmoji,
            chatId = chatId
        )
        _chatRoomReadyId.value = null
        viewModelScope.launch {
            chatRepository.ensureChatExists(partnerUid)
                .onSuccess { resolvedChatId ->
                    if (_activeChatTarget.value?.chatId == resolvedChatId) {
                        _chatRoomReadyId.value = resolvedChatId
                    }
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Unable to open chat room")
                }
        }
    }

    fun closeChat() {
        cancelVoiceRecording()
        voiceRecorderPlayer.stopPlayback()
        _activeChatTarget.value = null
        _chatRoomReadyId.value = null
    }

    fun sendTextMessage(text: String) {
        val target = _activeChatTarget.value ?: return
        val senderName = (profileState.value as? ProfileGateState.Ready)?.profile?.displayName ?: "User"
        viewModelScope.launch {
            _isSendingMessage.value = true
            chatRepository.sendTextMessage(target.partnerUid, senderName, text)
                .onFailure { err -> showSnackbar(err.message ?: "Failed to send message") }
            _isSendingMessage.value = false
        }
    }

    fun sendImageFromUri(uri: Uri) {
        val target = _activeChatTarget.value ?: return
        val senderName = (profileState.value as? ProfileGateState.Ready)?.profile?.displayName ?: "User"
        viewModelScope.launch {
            _isSendingMessage.value = true
            ImageCompressor.compressUriToBase64(context, uri)
                .onSuccess { base64 ->
                    chatRepository.sendImageMessage(
                        partnerUid = target.partnerUid,
                        senderName = senderName,
                        base64Image = base64
                    ).onFailure { err ->
                        showSnackbar(err.message ?: "Failed to send image")
                    }
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Unable to process image")
                }
            _isSendingMessage.value = false
        }
    }

    fun startVoiceRecording() {
        if (_isRecordingVoice.value) return
        voiceRecorderPlayer.startRecording()
            .onSuccess {
                _isRecordingVoice.value = true
                _recordingElapsedSec.value = 0
                recordingTimerJob?.cancel()
                recordingTimerJob = viewModelScope.launch {
                    while (isActive && _isRecordingVoice.value) {
                        delay(1000L)
                        _recordingElapsedSec.update { it + 1 }
                        if (_recordingElapsedSec.value >= 90) {
                            stopAndSendVoiceNote()
                            break
                        }
                    }
                }
            }
            .onFailure { err ->
                showSnackbar(err.message ?: "Could not start recording")
            }
    }

    fun stopAndSendVoiceNote() {
        if (!_isRecordingVoice.value) return
        val target = _activeChatTarget.value ?: run {
            cancelVoiceRecording()
            return
        }
        val senderName = (profileState.value as? ProfileGateState.Ready)?.profile?.displayName ?: "User"
        _isRecordingVoice.value = false
        recordingTimerJob?.cancel()
        recordingTimerJob = null

        viewModelScope.launch {
            _isSendingMessage.value = true
            voiceRecorderPlayer.stopRecordingAndEncode()
                .onSuccess { clip ->
                    chatRepository.sendVoiceMessage(
                        partnerUid = target.partnerUid,
                        senderName = senderName,
                        base64Audio = clip.base64,
                        durationSec = clip.durationSec,
                        mimeType = clip.mimeType
                    ).onFailure { err ->
                        showSnackbar(err.message ?: "Failed to send voice note")
                    }
                }
                .onFailure { err ->
                    showSnackbar(err.message ?: "Voice note could not be recorded")
                }
            _isSendingMessage.value = false
        }
    }

    fun cancelVoiceRecording() {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        _isRecordingVoice.value = false
        _recordingElapsedSec.value = 0
        voiceRecorderPlayer.cancelRecording()
    }

    fun toggleVoicePlayback(message: ChatMessage) {
        voiceRecorderPlayer.togglePlayback(
            messageId = message.id,
            mediaUrl = message.mediaUrl,
            mediaBase64 = message.mediaBase64,
            fallbackDurationSec = message.durationSec ?: 1
        )
    }

    // --- TWO-WAY P2P WEBRTC CALLING ---
    fun startOutgoingCall(targetUid: String, targetName: String, targetIsAgent: Boolean) {
        if (_activeCallState.value != null) return
        val callerName = (profileState.value as? ProfileGateState.Ready)?.profile?.displayName ?: "User"
        voiceRecorderPlayer.stopPlayback()
        cancelVoiceRecording()
        ringtoneController.stopRinging()

        viewModelScope.launch {
            val pendingCallIdRef = arrayOf<String?>(null)
            val bufferedLocalIce = mutableListOf<Triple<String, String?, Int>>()

            val client = WebRtcAudioClient(
                context = context,
                onLocalIceCandidate = { cand, mid, idx ->
                    val cid = pendingCallIdRef[0]
                    if (cid != null) {
                        viewModelScope.launch {
                            signalingRepository.addIceCandidate(cid, isCaller = true, cand, mid, idx)
                        }
                    } else {
                        synchronized(bufferedLocalIce) {
                            bufferedLocalIce.add(Triple(cand, mid, idx))
                        }
                    }
                },
                onConnectionStateChanged = { state ->
                    handlePeerConnectionStateChange(state)
                }
            )
            webRtcClient = client
            addedRemoteCandidateIds.clear()
            remoteAnswerApplied = false

            _activeCallState.value = ActiveCallUiState(
                callId = "",
                peerUid = targetUid,
                peerName = targetName,
                peerIsAgent = targetIsAgent,
                isOutgoing = true,
                phase = CallPhase.CALLING
            )

            try {
                val offerSdp = withContext(Dispatchers.Default) {
                    client.initialize()
                    client.createOfferSdp()
                }

                val callIdResult = signalingRepository.createOutgoingCall(
                    callerName = callerName,
                    targetUid = targetUid,
                    targetName = targetName,
                    offerSdp = offerSdp
                )

                val callId = callIdResult.getOrElse { err ->
                    teardownCallLocally()
                    showSnackbar(err.message ?: "Failed to start call")
                    return@launch
                }

                pendingCallIdRef[0] = callId
                _activeCallState.update { it?.copy(callId = callId) }

                val toFlush = synchronized(bufferedLocalIce) {
                    val copy = bufferedLocalIce.toList()
                    bufferedLocalIce.clear()
                    copy
                }
                toFlush.forEach { (cand, mid, idx) ->
                    signalingRepository.addIceCandidate(callId, isCaller = true, cand, mid, idx)
                }

                attachActiveCallListeners(callId, isCaller = true)
            } catch (e: CancellationException) {
                teardownCallLocally()
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Outgoing call failed", e)
                teardownCallLocally()
                showSnackbar(e.message ?: "Could not initialize WebRTC audio")
            }
        }
    }

    fun acceptIncomingCall(call: CallSession) {
        val remoteOffer = call.offer?.sdp
        if (remoteOffer.isNullOrBlank()) {
            declineIncomingCall(call)
            showSnackbar("Incoming call missing SDP offer")
            return
        }
        ringtoneController.stopRinging()
        _incomingCall.value = null
        voiceRecorderPlayer.stopPlayback()
        cancelVoiceRecording()

        val peerIsAgent = _partnerProfiles.value[call.callerUid]?.agent
            ?: (contactsState.value as? UiState.Success)?.data
                ?.firstOrNull { it.contactUid == call.callerUid }?.agent
            ?: false

        viewModelScope.launch {
            val client = WebRtcAudioClient(
                context = context,
                onLocalIceCandidate = { cand, mid, idx ->
                    viewModelScope.launch {
                        signalingRepository.addIceCandidate(call.id, isCaller = false, cand, mid, idx)
                    }
                },
                onConnectionStateChanged = { state ->
                    handlePeerConnectionStateChange(state)
                }
            )
            webRtcClient = client
            addedRemoteCandidateIds.clear()
            remoteAnswerApplied = true

            _activeCallState.value = ActiveCallUiState(
                callId = call.id,
                peerUid = call.callerUid,
                peerName = call.callerName,
                peerIsAgent = peerIsAgent,
                isOutgoing = false,
                phase = CallPhase.CONNECTING
            )

            try {
                val answerSdp = withContext(Dispatchers.Default) {
                    client.initialize()
                    client.acceptOfferAndCreateAnswerSdp(remoteOffer)
                }

                signalingRepository.acceptCall(call.id, answerSdp)
                    .onFailure { err ->
                        teardownCallLocally()
                        showSnackbar(err.message ?: "Could not accept call")
                        return@launch
                    }

                attachActiveCallListeners(call.id, isCaller = false)
            } catch (e: CancellationException) {
                teardownCallLocally()
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Accept call failed", e)
                teardownCallLocally()
                showSnackbar(e.message ?: "Failed to connect audio call")
            }
        }
    }

    fun declineIncomingCall(call: CallSession) {
        ringtoneController.stopRinging()
        _incomingCall.value = null
        viewModelScope.launch {
            signalingRepository.declineCall(call.id)
        }
    }

    fun endActiveCall() {
        val current = _activeCallState.value ?: return
        _activeCallState.update { it?.copy(phase = CallPhase.ENDING) }
        val callId = current.callId
        teardownCallLocally()
        if (callId.isNotBlank()) {
            viewModelScope.launch {
                signalingRepository.endCall(callId)
            }
        }
    }

    fun toggleMute() {
        val next = !(_activeCallState.value?.isMuted ?: false)
        webRtcClient?.setMuted(next)
        _activeCallState.update { it?.copy(isMuted = next) }
    }

    fun toggleSpeaker() {
        val next = !(_activeCallState.value?.isSpeakerOn ?: false)
        webRtcClient?.setSpeakerphoneEnabled(next)
        _activeCallState.update { it?.copy(isSpeakerOn = next) }
    }

    private fun attachActiveCallListeners(callId: String, isCaller: Boolean) {
        callDocJob?.cancel()
        callDocJob = viewModelScope.launch {
            signalingRepository.observeCall(currentUserId, callId)
                .catch { error ->
                    val root = unwrapOrThrowCancellation(error)
                    Log.w(TAG, "Active call listener error", root)
                }
                .collect { session ->
                    if (session == null) return@collect
                    when (session.status) {
                        "accepted" -> {
                            val answerSdp = session.answer?.sdp
                            if (isCaller && !remoteAnswerApplied && !answerSdp.isNullOrBlank()) {
                                remoteAnswerApplied = true
                                _activeCallState.update { it?.copy(phase = CallPhase.CONNECTING) }
                                try {
                                    withContext(Dispatchers.Default) {
                                        webRtcClient?.setRemoteAnswerSdp(answerSdp)
                                    }
                                } catch (e: Exception) {
                                    Log.e(TAG, "Failed to apply remote SDP answer", e)
                                }
                            }
                        }
                        "declined" -> {
                            showSnackbar("${session.targetName} declined the call")
                            teardownCallLocally()
                        }
                        "ended" -> {
                            teardownCallLocally()
                        }
                    }
                }
        }

        remoteIceJob?.cancel()
        remoteIceJob = viewModelScope.launch {
            signalingRepository.observeRemoteCandidates(
                myUid = currentUserId,
                callId = callId,
                listenForCalleeCandidates = isCaller
            )
                .catch { error ->
                    val root = unwrapOrThrowCancellation(error)
                    Log.w(TAG, "Remote ICE listener error", root)
                }
                .collect { candidates ->
                    for (ice in candidates) {
                        if (addedRemoteCandidateIds.add(ice.id)) {
                            webRtcClient?.addRemoteIceCandidate(
                                candidate = ice.candidate,
                                sdpMid = ice.sdpMid,
                                sdpMLineIndex = ice.sdpMLineIndex
                            )
                        }
                    }
                }
        }
    }

    private fun handlePeerConnectionStateChange(state: PeerConnection.PeerConnectionState) {
        viewModelScope.launch {
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    _activeCallState.update { it?.copy(phase = CallPhase.CONNECTED) }
                    startCallDurationTimer()
                }
                PeerConnection.PeerConnectionState.FAILED,
                PeerConnection.PeerConnectionState.DISCONNECTED,
                PeerConnection.PeerConnectionState.CLOSED -> {
                    if (_activeCallState.value != null) {
                        endActiveCall()
                    }
                }
                else -> Unit
            }
        }
    }

    private fun startCallDurationTimer() {
        if (callTimerJob != null) return
        callTimerJob = viewModelScope.launch {
            while (isActive && _activeCallState.value != null) {
                delay(1000L)
                _activeCallState.update { state ->
                    state?.copy(elapsedSeconds = state.elapsedSeconds + 1)
                }
            }
        }
    }

    private fun teardownCallLocally() {
        callDocJob?.cancel()
        callDocJob = null
        remoteIceJob?.cancel()
        remoteIceJob = null
        callTimerJob?.cancel()
        callTimerJob = null
        ringtoneController.stopRinging()
        addedRemoteCandidateIds.clear()
        remoteAnswerApplied = false
        webRtcClient?.close()
        webRtcClient = null
        _activeCallState.value = null
    }

    fun cleanupBeforeSignOut() {
        val activeId = _activeCallState.value?.callId
        teardownCallLocally()
        if (!activeId.isNullOrBlank()) {
            viewModelScope.launch { signalingRepository.endCall(activeId) }
        }
        voiceRecorderPlayer.release()
    }

    fun showSnackbar(message: String) {
        _snackbarMessage.value = message
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    private fun unwrapOrThrowCancellation(error: Throwable): Throwable {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        return firestoreError ?: error
    }

    override fun onCleared() {
        super.onCleared()
        teardownCallLocally()
        voiceRecorderPlayer.release()
    }

    private companion object {
        const val TAG = "AppViewModel"
    }
}
