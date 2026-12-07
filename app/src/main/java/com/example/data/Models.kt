package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.IgnoreExtraProperties

object SchemaConstants {
    val HANDLE_REGEX = Regex("^[a-z0-9_]{3,32}$")
    const val MAX_DISPLAY_NAME_LENGTH = 60
    const val MAX_INLINE_MEDIA_BASE64_CHARS = 650_000
    const val MAX_MESSAGE_TEXT_CHARS = 8_000

    fun normalizeHandle(raw: String): String =
        raw.trim().removePrefix("@").lowercase()

    fun deterministicChatId(uidA: String, uidB: String): String =
        listOf(uidA, uidB).sorted().joinToString("_")
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    val uid: String = "",
    val displayName: String = "",
    val userHandle: String = "",
    val agent: Boolean = false,
    val avatarEmoji: String = "👤",
    val createdAt: Timestamp? = null
) {
    companion object {
        fun fromSnapshot(doc: DocumentSnapshot): UserProfile? {
            if (!doc.exists()) return null
            val displayName = doc.getString("display_name") ?: return null
            val userHandle = doc.getString("user_handle") ?: return null
            return UserProfile(
                uid = doc.id,
                displayName = displayName,
                userHandle = userHandle,
                agent = doc.getBoolean("is_agent") ?: false,
                avatarEmoji = doc.getString("avatar_emoji") ?: "👤",
                createdAt = doc.getTimestamp("created_at", ServerTimestampBehavior.ESTIMATE)
            )
        }
    }
}

@Keep
@IgnoreExtraProperties
data class UserSecrets(
    val agentToken: String = "",
    val updatedAt: Timestamp? = null
) {
    companion object {
        fun fromSnapshot(doc: DocumentSnapshot): UserSecrets? {
            if (!doc.exists()) return null
            val token = doc.getString("agent_token") ?: return null
            return UserSecrets(
                agentToken = token,
                updatedAt = doc.getTimestamp("updated_at", ServerTimestampBehavior.ESTIMATE)
            )
        }
    }
}

@Keep
@IgnoreExtraProperties
data class Contact(
    val contactUid: String = "",
    val displayName: String = "",
    val userHandle: String = "",
    val agent: Boolean = false,
    val addedAt: Timestamp? = null
) {
    companion object {
        fun fromSnapshot(doc: DocumentSnapshot): Contact? {
            if (!doc.exists()) return null
            val contactUid = doc.getString("contact_uid") ?: doc.id
            val displayName = doc.getString("display_name") ?: return null
            val userHandle = doc.getString("user_handle") ?: return null
            return Contact(
                contactUid = contactUid,
                displayName = displayName,
                userHandle = userHandle,
                agent = doc.getBoolean("is_agent") ?: false,
                addedAt = doc.getTimestamp("added_at", ServerTimestampBehavior.ESTIMATE)
            )
        }
    }
}

@Keep
@IgnoreExtraProperties
data class ChatRoom(
    val id: String = "",
    val participants: List<String> = emptyList(),
    val lastMessage: String = "",
    val lastMessageType: String = "text",
    val updatedAt: Timestamp? = null
) {
    fun partnerUid(myUid: String): String =
        participants.firstOrNull { it != myUid } ?: ""

    companion object {
        fun fromSnapshot(doc: DocumentSnapshot): ChatRoom? {
            if (!doc.exists()) return null
            val rawParticipants = doc.get("participants") as? List<*> ?: return null
            val participants = rawParticipants.mapNotNull { it as? String }
            if (participants.size != 2) return null
            return ChatRoom(
                id = doc.id,
                participants = participants,
                lastMessage = doc.getString("last_message") ?: "",
                lastMessageType = doc.getString("last_message_type") ?: "text",
                updatedAt = doc.getTimestamp("updated_at", ServerTimestampBehavior.ESTIMATE)
            )
        }
    }
}

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    val id: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val type: String = "text",
    val text: String? = null,
    val mediaUrl: String? = null,
    val mediaBase64: String? = null,
    val mimeType: String? = null,
    val durationSec: Int? = null,
    val cardTitle: String? = null,
    val createdAt: Timestamp? = null
) {
    companion object {
        fun fromSnapshot(doc: DocumentSnapshot): ChatMessage? {
            if (!doc.exists()) return null
            val senderUid = doc.getString("sender_uid") ?: return null
            val senderName = doc.getString("sender_name") ?: ""
            val type = doc.getString("type") ?: "text"
            val duration = (doc.get("duration_sec") as? Number)?.toInt()
            return ChatMessage(
                id = doc.id,
                senderUid = senderUid,
                senderName = senderName,
                type = type,
                text = doc.getString("text"),
                mediaUrl = doc.getString("media_url"),
                mediaBase64 = doc.getString("media_base64"),
                mimeType = doc.getString("mime_type"),
                durationSec = duration,
                cardTitle = doc.getString("card_title"),
                createdAt = doc.getTimestamp("created_at", ServerTimestampBehavior.ESTIMATE)
            )
        }
    }
}

@Keep
@IgnoreExtraProperties
data class SdpPayload(
    val type: String = "",
    val sdp: String = ""
)

@Keep
@IgnoreExtraProperties
data class CallSession(
    val id: String = "",
    val callerUid: String = "",
    val callerName: String = "",
    val targetUid: String = "",
    val targetName: String = "",
    val status: String = "ringing",
    val offer: SdpPayload? = null,
    val answer: SdpPayload? = null,
    val createdAt: Timestamp? = null
) {
    companion object {
        fun fromSnapshot(doc: DocumentSnapshot): CallSession? {
            if (!doc.exists()) return null
            val callerUid = doc.getString("caller_uid") ?: return null
            val targetUid = doc.getString("target_uid") ?: return null
            val offerMap = doc.get("offer") as? Map<*, *>
            val answerMap = doc.get("answer") as? Map<*, *>
            val offer = offerMap?.let {
                val t = it["type"] as? String ?: return@let null
                val s = it["sdp"] as? String ?: return@let null
                SdpPayload(t, s)
            }
            val answer = answerMap?.let {
                val t = it["type"] as? String ?: return@let null
                val s = it["sdp"] as? String ?: return@let null
                SdpPayload(t, s)
            }
            return CallSession(
                id = doc.id,
                callerUid = callerUid,
                callerName = doc.getString("caller_name") ?: "",
                targetUid = targetUid,
                targetName = doc.getString("target_name") ?: "",
                status = doc.getString("status") ?: "ringing",
                offer = offer,
                answer = answer,
                createdAt = doc.getTimestamp("created_at", ServerTimestampBehavior.ESTIMATE)
            )
        }
    }
}

@Keep
@IgnoreExtraProperties
data class IceCandidateData(
    val id: String = "",
    val candidate: String = "",
    val sdpMid: String? = null,
    val sdpMLineIndex: Int = 0
) {
    companion object {
        fun fromSnapshot(doc: DocumentSnapshot): IceCandidateData? {
            if (!doc.exists()) return null
            val candidate = doc.getString("candidate") ?: return null
            val index = (doc.get("sdpMLineIndex") as? Number)?.toInt() ?: 0
            return IceCandidateData(
                id = doc.id,
                candidate = candidate,
                sdpMid = doc.getString("sdpMid"),
                sdpMLineIndex = index
            )
        }
    }
}
