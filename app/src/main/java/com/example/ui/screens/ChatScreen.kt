package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ChatMessage
import com.example.data.UiState
import com.example.media.ImageCompressor
import com.example.media.VoicePlaybackState
import com.example.ui.ChatTarget
import com.example.ui.theme.AiCardBg
import com.example.ui.theme.CallDeclineRed
import com.example.ui.theme.IncomingBubbleBg
import com.example.ui.theme.IncomingBubbleText
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.OutgoingBubbleBg
import com.example.ui.theme.OutgoingBubbleText
import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Locale

private data class ZoomableImagePayload(
    val mediaUrl: String?,
    val bitmap: Bitmap?,
    val caption: String?
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    myUid: String,
    target: ChatTarget,
    messagesState: UiState<List<ChatMessage>>,
    isSending: Boolean,
    isRecordingVoice: Boolean,
    recordingElapsedSec: Int,
    voicePlaybackState: VoicePlaybackState,
    onBack: () -> Unit,
    onStartCall: () -> Unit,
    onSendText: (String) -> Unit,
    onSendImageUri: (Uri) -> Unit,
    onRequestStartVoiceRecording: () -> Unit,
    onStopAndSendVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onToggleVoicePlayback: (ChatMessage) -> Unit
) {
    var inputText by rememberSaveable(target.chatId) { mutableStateOf("") }
    var zoomedImage by remember { mutableStateOf<ZoomableImagePayload?>(null) }

    // Zero-permission Android Photo Picker (Google Play compliant)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onSendImageUri(uri)
        }
    }

    BackHandler {
        if (zoomedImage != null) {
            zoomedImage = null
        } else {
            onBack()
        }
    }

    val listState = rememberLazyListState()
    val messageList = (messagesState as? UiState.Success)?.data.orEmpty()

    LaunchedEffect(messageList.size) {
        if (messageList.isNotEmpty()) {
            listState.animateScrollToItem(messageList.lastIndex)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                Column {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("chat_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = stringResource(R.string.action_back),
                                    tint = MaterialTheme.colorScheme.onBackground
                                )
                            }
                        },
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                MonochromeAvatar(
                                    emoji = target.avatarEmoji,
                                    isAgent = target.agent,
                                    sizeDp = 36
                                )
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = target.displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onBackground,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (target.agent) AiBadge()
                                    }
                                    if (target.userHandle.isNotBlank()) {
                                        Text(
                                            text = "@${target.userHandle}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = onStartCall,
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("chat_voice_call_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Call,
                                    contentDescription = stringResource(R.string.chat_voice_call),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                }
            },
            bottomBar = {
                ChatComposerBar(
                    text = inputText,
                    isSending = isSending,
                    isRecordingVoice = isRecordingVoice,
                    recordingElapsedSec = recordingElapsedSec,
                    onTextChange = { inputText = it },
                    onPickImage = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onSendText = {
                        val trimmed = inputText.trim()
                        if (trimmed.isNotEmpty()) {
                            inputText = ""
                            onSendText(trimmed)
                        }
                    },
                    onStartVoice = onRequestStartVoiceRecording,
                    onStopAndSendVoice = onStopAndSendVoice,
                    onCancelVoice = onCancelVoice
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                when (messagesState) {
                    is UiState.Loading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.dp
                            )
                        }
                    }
                    is UiState.Error -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = messagesState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    is UiState.Success -> {
                        if (messageList.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.chat_empty_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 680.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(messageList, key = { it.id }) { msg ->
                                    val isOutgoing = msg.senderUid == myUid
                                    MessageBubbleRow(
                                        message = msg,
                                        isOutgoing = isOutgoing,
                                        playbackState = voicePlaybackState,
                                        onToggleVoice = { onToggleVoicePlayback(msg) },
                                        onOpenImage = { url, bitmap ->
                                            zoomedImage = ZoomableImagePayload(url, bitmap, msg.text)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Fullscreen pinch-to-zoom image viewer overlay
        if (zoomedImage != null) {
            FullscreenImageViewer(
                payload = zoomedImage!!,
                onDismiss = { zoomedImage = null }
            )
        }
    }
}

@Composable
private fun MessageBubbleRow(
    message: ChatMessage,
    isOutgoing: Boolean,
    playbackState: VoicePlaybackState,
    onToggleVoice: () -> Unit,
    onOpenImage: (url: String?, bitmap: Bitmap?) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start
    ) {
        when (message.type) {
            "card" -> AiOutputCardBubble(message = message)
            "voice" -> VoiceNoteBubble(
                message = message,
                isOutgoing = isOutgoing,
                playbackState = playbackState,
                onTogglePlay = onToggleVoice
            )
            "image" -> ImageMessageBubble(
                message = message,
                isOutgoing = isOutgoing,
                onClick = onOpenImage
            )
            else -> TextMessageBubble(
                message = message,
                isOutgoing = isOutgoing
            )
        }
    }
}

@Composable
private fun TextMessageBubble(
    message: ChatMessage,
    isOutgoing: Boolean
) {
    val bg = if (isOutgoing) OutgoingBubbleBg else IncomingBubbleBg
    val fg = if (isOutgoing) OutgoingBubbleText else IncomingBubbleText
    val shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (isOutgoing) 18.dp else 4.dp,
        bottomEnd = if (isOutgoing) 4.dp else 18.dp
    )

    Column(
        modifier = Modifier
            .widthIn(max = 300.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (!isOutgoing) Modifier.border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                else Modifier
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = message.text.orEmpty(),
            style = MaterialTheme.typography.bodyLarge,
            color = fg
        )
        Text(
            text = formatMessageTime(message.createdAt),
            style = MaterialTheme.typography.labelSmall,
            color = fg.copy(alpha = 0.55f),
            modifier = Modifier.align(Alignment.End)
        )
    }
}

@Composable
private fun VoiceNoteBubble(
    message: ChatMessage,
    isOutgoing: Boolean,
    playbackState: VoicePlaybackState,
    onTogglePlay: () -> Unit
) {
    val isThisMessage = playbackState.playingMessageId == message.id
    val isPlaying = isThisMessage && playbackState.isPlaying
    val progress = if (isThisMessage) playbackState.progress else 0f
    val totalSec = (if (isThisMessage && playbackState.totalSec > 0) playbackState.totalSec else message.durationSec ?: 0)
    val displaySec = if (isThisMessage && playbackState.currentSec > 0) playbackState.currentSec else totalSec

    val bg = if (isOutgoing) OutgoingBubbleBg else IncomingBubbleBg
    val fg = if (isOutgoing) OutgoingBubbleText else IncomingBubbleText
    val shape = RoundedCornerShape(18.dp)

    Row(
        modifier = Modifier
            .widthIn(min = 210.dp, max = 276.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (!isOutgoing) Modifier.border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(fg.copy(alpha = 0.14f))
                .clickable(onClick = onTogglePlay),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (isPlaying) "Pause voice note" else "Play voice note",
                tint = fg,
                modifier = Modifier.size(22.dp)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LinearProgressIndicator(
                progress = { progress },
                color = fg,
                trackColor = fg.copy(alpha = 0.22f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatSeconds(displaySec),
                    style = MaterialTheme.typography.labelSmall,
                    color = fg.copy(alpha = 0.78f)
                )
                Text(
                    text = formatMessageTime(message.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = fg.copy(alpha = 0.52f)
                )
            }
        }
    }
}

@Composable
private fun ImageMessageBubble(
    message: ChatMessage,
    isOutgoing: Boolean,
    onClick: (url: String?, bitmap: Bitmap?) -> Unit
) {
    val decodedBitmap = remember(message.id, message.mediaBase64) {
        message.mediaBase64?.let { ImageCompressor.decodeBase64Bitmap(it) }
    }
    val bg = if (isOutgoing) OutgoingBubbleBg else IncomingBubbleBg
    val fg = if (isOutgoing) OutgoingBubbleText else IncomingBubbleText
    val shape = RoundedCornerShape(18.dp)

    Column(
        modifier = Modifier
            .widthIn(max = 268.dp)
            .clip(shape)
            .background(bg)
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable { onClick(message.mediaUrl, decodedBitmap) }
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp, max = 260.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            when {
                decodedBitmap != null -> {
                    Image(
                        bitmap = decodedBitmap.asImageBitmap(),
                        contentDescription = message.text ?: stringResource(R.string.chat_preview_image),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                !message.mediaUrl.isNullOrBlank() -> {
                    AsyncImage(
                        model = message.mediaUrl,
                        contentDescription = message.text ?: stringResource(R.string.chat_preview_image),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                else -> {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }

        if (!message.text.isNullOrBlank()) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyMedium,
                color = fg,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }

        Text(
            text = formatMessageTime(message.createdAt),
            style = MaterialTheme.typography.labelSmall,
            color = fg.copy(alpha = 0.55f),
            modifier = Modifier
                .align(Alignment.End)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun AiOutputCardBubble(message: ChatMessage) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        shape = shape,
        color = AiCardBg,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .widthIn(max = 360.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = message.cardTitle?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.chat_preview_card),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                AiBadge()
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
            if (!message.text.isNullOrBlank()) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f)
                )
            }
            Text(
                text = "${message.senderName} · ${formatMessageTime(message.createdAt)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

@Composable
private fun ChatComposerBar(
    text: String,
    isSending: Boolean,
    isRecordingVoice: Boolean,
    recordingElapsedSec: Int,
    onTextChange: (String) -> Unit,
    onPickImage: () -> Unit,
    onSendText: () -> Unit,
    onStartVoice: () -> Unit,
    onStopAndSendVoice: () -> Unit,
    onCancelVoice: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

            AnimatedContent(
                targetState = isRecordingVoice,
                transitionSpec = {
                    fadeIn(tween(150)) togetherWith fadeOut(tween(120))
                },
                label = "composer_mode"
            ) { recording ->
                if (recording) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        IconButton(
                            onClick = onCancelVoice,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("cancel_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.chat_cancel_voice),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(CallDeclineRed)
                        )

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.chat_recording_label),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = formatSeconds(recordingElapsedSec),
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable(onClick = onStopAndSendVoice)
                                .testTag("stop_send_voice_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = stringResource(R.string.chat_stop_send_voice),
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = onPickImage,
                            enabled = !isSending,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_attach_image_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Image,
                                contentDescription = stringResource(R.string.chat_attach_image),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        OutlinedTextField(
                            value = text,
                            onValueChange = onTextChange,
                            placeholder = { Text(stringResource(R.string.chat_message_placeholder)) },
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { onSendText() }),
                            shape = RoundedCornerShape(22.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.outline,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                focusedContainerColor = MaterialTheme.colorScheme.background,
                                unfocusedContainerColor = MaterialTheme.colorScheme.background
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_message_input")
                        )

                        if (text.isBlank()) {
                            IconButton(
                                onClick = onStartVoice,
                                enabled = !isSending,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("chat_record_voice_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Mic,
                                    contentDescription = stringResource(R.string.chat_record_voice),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .clickable(enabled = !isSending, onClick = onSendText)
                                    .testTag("chat_send_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = stringResource(R.string.chat_send),
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FullscreenImageViewer(
    payload: ZoomableImagePayload,
    onDismiss: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.96f))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 4f)
                    scale = nextScale
                    offset = if (nextScale == 1f) Offset.Zero else offset + pan
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                ),
            contentAlignment = Alignment.Center
        ) {
            when {
                payload.bitmap != null -> {
                    Image(
                        bitmap = payload.bitmap.asImageBitmap(),
                        contentDescription = payload.caption ?: stringResource(R.string.chat_preview_image),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                !payload.mediaUrl.isNullOrBlank() -> {
                    AsyncImage(
                        model = payload.mediaUrl,
                        contentDescription = payload.caption ?: stringResource(R.string.chat_preview_image),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(16.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f))
                .minimumInteractiveComponentSize()
                .testTag("close_fullscreen_image_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.chat_close_viewer),
                tint = Color.White
            )
        }

        if (!payload.caption.isNullOrBlank()) {
            Text(
                text = payload.caption,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 24.dp, vertical = 24.dp)
            )
        }
    }
}

private fun formatMessageTime(timestamp: Timestamp?): String {
    val date = timestamp?.toDate() ?: return ""
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
}

fun formatSeconds(totalSeconds: Int): String {
    val clamped = totalSeconds.coerceAtLeast(0)
    val mins = clamped / 60
    val secs = clamped % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}
