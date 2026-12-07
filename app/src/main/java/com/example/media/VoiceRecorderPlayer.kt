package com.example.media

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.util.Base64
import android.util.Log
import com.example.data.SchemaConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class VoicePlaybackState(
    val playingMessageId: String? = null,
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val currentSec: Int = 0,
    val totalSec: Int = 0
)

data class RecordedVoiceNote(
    val base64: String,
    val durationSec: Int,
    val mimeType: String = "audio/mp4"
)

class VoiceRecorderPlayer(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingStartMs: Long = 0L

    private var player: MediaPlayer? = null
    private var tempPlaybackFile: File? = null
    private var progressJob: Job? = null

    private val _playbackState = MutableStateFlow(VoicePlaybackState())
    val playbackState: StateFlow<VoicePlaybackState> = _playbackState.asStateFlow()

    companion object {
        private const val TAG = "VoiceRecorderPlayer"
        private const val MAX_RECORD_DURATION_MS = 90_000
    }

    fun startRecording(): Result<Unit> {
        stopPlayback()
        cancelRecording()
        return try {
            val outFile = File(appContext.cacheDir, "airing_voice_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16_000)
                setAudioEncodingBitRate(24_000)
                setAudioChannels(1)
                setMaxDuration(MAX_RECORD_DURATION_MS)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            recorder = mr
            recordingFile = outFile
            recordingStartMs = System.currentTimeMillis()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start voice recording", e)
            cancelRecording()
            Result.failure(e)
        }
    }

    suspend fun stopRecordingAndEncode(): Result<RecordedVoiceNote> = withContext(Dispatchers.IO) {
        val mr = recorder ?: return@withContext Result.failure(IllegalStateException("Not recording"))
        val file = recordingFile ?: return@withContext Result.failure(IllegalStateException("No output file"))
        val elapsedSec = (((System.currentTimeMillis() - recordingStartMs) + 500L) / 1000L)
            .toInt()
            .coerceAtLeast(1)

        recorder = null
        recordingFile = null

        return@withContext try {
            try {
                mr.stop()
            } finally {
                mr.reset()
                mr.release()
            }

            if (!file.exists() || file.length() == 0L) {
                file.delete()
                return@withContext Result.failure(IllegalStateException("Recording was too short."))
            }

            val bytes = file.readBytes()
            file.delete()

            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            if (encoded.length > SchemaConstants.MAX_INLINE_MEDIA_BASE64_CHARS) {
                return@withContext Result.failure(
                    IllegalStateException("Voice note is too long (over 650 KB encoded). Try a shorter clip.")
                )
            }

            Result.success(
                RecordedVoiceNote(
                    base64 = encoded,
                    durationSec = elapsedSec,
                    mimeType = "audio/mp4"
                )
            )
        } catch (e: Exception) {
            file.delete()
            Log.e(TAG, "Failed to finish recording", e)
            Result.failure(e)
        }
    }

    fun cancelRecording() {
        try {
            recorder?.apply {
                try {
                    stop()
                } catch (_: Exception) {
                }
                reset()
                release()
            }
        } catch (_: Exception) {
        } finally {
            recorder = null
        }
        recordingFile?.delete()
        recordingFile = null
    }

    fun togglePlayback(
        messageId: String,
        mediaUrl: String?,
        mediaBase64: String?,
        fallbackDurationSec: Int
    ) {
        val current = _playbackState.value
        if (current.playingMessageId == messageId && player != null) {
            if (current.isPlaying) {
                try {
                    player?.pause()
                } catch (_: Exception) {
                }
                _playbackState.value = current.copy(isPlaying = false)
            } else {
                try {
                    player?.start()
                    _playbackState.value = current.copy(isPlaying = true)
                    startProgressPolling(messageId, fallbackDurationSec)
                } catch (e: Exception) {
                    Log.e(TAG, "Resume playback failed", e)
                    stopPlayback()
                }
            }
            return
        }

        stopPlayback()
        scope.launch {
            try {
                val dataSource = withContext(Dispatchers.IO) {
                    when {
                        !mediaBase64.isNullOrBlank() -> {
                            val bytes = Base64.decode(mediaBase64, Base64.DEFAULT)
                            val tmp = File(appContext.cacheDir, "airing_play_${messageId.hashCode()}.m4a")
                            tmp.writeBytes(bytes)
                            tempPlaybackFile = tmp
                            tmp.absolutePath
                        }
                        !mediaUrl.isNullOrBlank() -> mediaUrl
                        else -> null
                    }
                } ?: return@launch

                val mp = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(dataSource)
                    setOnCompletionListener {
                        stopPlayback()
                    }
                    setOnErrorListener { _, what, extra ->
                        Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                        stopPlayback()
                        true
                    }
                }

                withContext(Dispatchers.IO) {
                    mp.prepare()
                }
                player = mp
                val totalSec = (mp.duration / 1000).coerceAtLeast(fallbackDurationSec.coerceAtLeast(1))
                mp.start()
                _playbackState.value = VoicePlaybackState(
                    playingMessageId = messageId,
                    isPlaying = true,
                    progress = 0f,
                    currentSec = 0,
                    totalSec = totalSec
                )
                startProgressPolling(messageId, totalSec)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to play voice note", e)
                stopPlayback()
            }
        }
    }

    private fun startProgressPolling(messageId: String, fallbackTotalSec: Int) {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val mp = player ?: break
                val playing = try {
                    mp.isPlaying
                } catch (_: Exception) {
                    false
                }
                if (!playing) break
                val durationMs = try {
                    mp.duration
                } catch (_: Exception) {
                    fallbackTotalSec * 1000
                }.coerceAtLeast(1)
                val posMs = try {
                    mp.currentPosition
                } catch (_: Exception) {
                    0
                }
                _playbackState.value = VoicePlaybackState(
                    playingMessageId = messageId,
                    isPlaying = true,
                    progress = (posMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
                    currentSec = posMs / 1000,
                    totalSec = (durationMs / 1000).coerceAtLeast(fallbackTotalSec)
                )
                delay(120L)
            }
        }
    }

    fun stopPlayback() {
        progressJob?.cancel()
        progressJob = null
        try {
            player?.apply {
                try {
                    if (isPlaying) stop()
                } catch (_: Exception) {
                }
                reset()
                release()
            }
        } catch (_: Exception) {
        } finally {
            player = null
        }
        tempPlaybackFile?.delete()
        tempPlaybackFile = null
        _playbackState.value = VoicePlaybackState()
    }

    fun release() {
        cancelRecording()
        stopPlayback()
    }
}
