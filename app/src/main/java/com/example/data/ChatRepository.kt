package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class ChatRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in before accessing Firestore.")

    private fun generateAgentToken(): String =
        "airing_" + UUID.randomUUID().toString().replace("-", "").lowercase()

    fun observeUserProfile(uid: String): Flow<UserProfile?> = flow {
        require(uid.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot -> UserProfile.fromSnapshot(snapshot) }
                .catch { error ->
                    logStreamErrorIfActive(error, uid, OperationType.GET, path)
                    throw error
                }
        )
    }

    fun observeUserSecrets(uid: String): Flow<UserSecrets?> = flow {
        require(uid.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$uid/private/secrets"
        emitAll(
            db.collection("users").document(uid)
                .collection("private").document("secrets")
                .snapshots()
                .map { snapshot -> UserSecrets.fromSnapshot(snapshot) }
                .catch { error ->
                    logStreamErrorIfActive(error, uid, OperationType.GET, path)
                    throw error
                }
        )
    }

    suspend fun completeOnboarding(
        displayName: String,
        rawHandle: String,
        avatarEmoji: String = "👤"
    ): Result<UserProfile> {
        val trimmedName = displayName.trim()
        val handle = SchemaConstants.normalizeHandle(rawHandle)
        val emoji = avatarEmoji.trim().ifEmpty { "👤" }

        if (trimmedName.isEmpty() || trimmedName.length > SchemaConstants.MAX_DISPLAY_NAME_LENGTH) {
            return Result.failure(IllegalArgumentException("Display name must be 1–60 characters."))
        }
        if (!SchemaConstants.HANDLE_REGEX.matches(handle)) {
            return Result.failure(
                IllegalArgumentException("Handle must be 3–32 lowercase letters, numbers, or underscores.")
            )
        }

        var path = "users"
        return try {
            val uid = requireUserId()
            // Check handle uniqueness using bounded query
            val existing = db.collection("users")
                .whereEqualTo("user_handle", handle)
                .limit(1)
                .get()
                .await()
            if (existing.documents.any { it.id != uid }) {
                return Result.failure(IllegalStateException("@$handle is already taken. Try another handle."))
            }

            path = "users/$uid"
            val userPayload = mapOf(
                "display_name" to trimmedName,
                "user_handle" to handle,
                "is_agent" to false,
                "avatar_emoji" to emoji,
                "created_at" to FieldValue.serverTimestamp()
            )
            db.collection("users").document(uid).set(userPayload).await()

            path = "users/$uid/private/secrets"
            val token = generateAgentToken()
            val secretPayload = mapOf(
                "agent_token" to token,
                "updated_at" to FieldValue.serverTimestamp()
            )
            db.collection("users").document(uid)
                .collection("private").document("secrets")
                .set(secretPayload)
                .await()

            Result.success(
                UserProfile(
                    uid = uid,
                    displayName = trimmedName,
                    userHandle = handle,
                    agent = false,
                    avatarEmoji = emoji,
                    createdAt = Timestamp.now()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun regenerateAgentToken(): Result<String> {
        var path = "users/unknown/private/secrets"
        return try {
            val uid = requireUserId()
            path = "users/$uid/private/secrets"
            val token = generateAgentToken()
            val docRef = db.collection("users").document(uid)
                .collection("private").document("secrets")
            val exists = docRef.get().await().exists()
            val payload = mapOf(
                "agent_token" to token,
                "updated_at" to FieldValue.serverTimestamp()
            )
            if (exists) {
                docRef.update(payload).await()
            } else {
                docRef.set(payload).await()
            }
            Result.success(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun searchUserByHandle(rawQuery: String): Result<UserProfile?> {
        val handle = SchemaConstants.normalizeHandle(rawQuery)
        if (!SchemaConstants.HANDLE_REGEX.matches(handle)) {
            return Result.failure(
                IllegalArgumentException("Enter a valid handle (3–32 lowercase letters, numbers, or _).")
            )
        }
        return try {
            requireUserId()
            val snapshot = db.collection("users")
                .whereEqualTo("user_handle", handle)
                .limit(1)
                .get()
                .await()
            val match = snapshot.documents.firstOrNull()?.let { UserProfile.fromSnapshot(it) }
            Result.success(match)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, "users")
            Result.failure(e)
        }
    }

    suspend fun getUserProfile(uid: String): Result<UserProfile?> {
        if (uid.isBlank()) return Result.success(null)
        val path = "users/$uid"
        return try {
            requireUserId()
            val snap = db.collection("users").document(uid).get().await()
            Result.success(UserProfile.fromSnapshot(snap))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    fun observeContacts(uid: String): Flow<List<Contact>> = flow {
        require(uid.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$uid/contacts"
        emitAll(
            db.collection("users").document(uid).collection("contacts")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents
                        .mapNotNull { Contact.fromSnapshot(it) }
                        .sortedWith(
                            compareByDescending<Contact> { it.agent }
                                .thenBy { it.displayName.lowercase() }
                        )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, uid, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun addContact(target: UserProfile): Result<Unit> {
        var path = "users/unknown/contacts/${target.uid}"
        return try {
            val uid = requireUserId()
            if (target.uid == uid) {
                return Result.failure(IllegalArgumentException("You cannot add yourself as a contact."))
            }
            path = "users/$uid/contacts/${target.uid}"
            val docRef = db.collection("users").document(uid)
                .collection("contacts").document(target.uid)
            val exists = docRef.get().await().exists()
            if (exists) {
                // Preserve immutable contact_uid and added_at on update
                docRef.update(
                    mapOf(
                        "display_name" to target.displayName,
                        "user_handle" to target.userHandle,
                        "is_agent" to target.agent
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "contact_uid" to target.uid,
                        "display_name" to target.displayName,
                        "user_handle" to target.userHandle,
                        "is_agent" to target.agent,
                        "added_at" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun removeContact(contactUid: String): Result<Unit> {
        var path = "users/unknown/contacts/$contactUid"
        return try {
            val uid = requireUserId()
            path = "users/$uid/contacts/$contactUid"
            db.collection("users").document(uid)
                .collection("contacts").document(contactUid)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeChats(uid: String): Flow<List<ChatRoom>> = flow {
        require(uid.isNotBlank()) { "User ID must not be blank" }
        val path = "chats"
        emitAll(
            db.collection("chats")
                .whereArrayContains("participants", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.documents
                        .mapNotNull { ChatRoom.fromSnapshot(it) }
                        .sortedByDescending { it.updatedAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, uid, OperationType.LIST, path)
                    throw error
                }
        )
    }

    fun observeMessages(uid: String, chatId: String): Flow<List<ChatMessage>> = flow {
        require(uid.isNotBlank() && chatId.isNotBlank()) { "UID and chatId must not be blank" }
        val path = "chats/$chatId/messages"
        emitAll(
            db.collection("chats").document(chatId).collection("messages")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents
                        .mapNotNull { ChatMessage.fromSnapshot(it) }
                        .sortedBy { it.createdAt ?: Timestamp(Long.MAX_VALUE / 2, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, uid, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun ensureChatExists(partnerUid: String): Result<String> {
        var path = "chats"
        return try {
            val myUid = requireUserId()
            require(partnerUid.isNotBlank() && partnerUid != myUid) { "Invalid chat partner." }
            val chatId = SchemaConstants.deterministicChatId(myUid, partnerUid)
            path = "chats/$chatId"
            val chatRef = db.collection("chats").document(chatId)
            val snap = chatRef.get().await()
            if (!snap.exists()) {
                chatRef.set(
                    mapOf(
                        "participants" to listOf(myUid, partnerUid).sorted(),
                        "last_message" to "",
                        "last_message_type" to "text",
                        "updated_at" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun sendTextMessage(
        partnerUid: String,
        senderName: String,
        text: String
    ): Result<Unit> {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > SchemaConstants.MAX_MESSAGE_TEXT_CHARS) {
            return Result.failure(IllegalArgumentException("Message text is empty or too long."))
        }
        return sendMultimodalMessage(
            partnerUid = partnerUid,
            senderName = senderName,
            type = "text",
            lastMessagePreview = trimmed.take(200),
            text = trimmed
        )
    }

    suspend fun sendVoiceMessage(
        partnerUid: String,
        senderName: String,
        base64Audio: String,
        durationSec: Int,
        mimeType: String = "audio/mp4"
    ): Result<Unit> {
        if (base64Audio.isEmpty() || base64Audio.length > SchemaConstants.MAX_INLINE_MEDIA_BASE64_CHARS) {
            return Result.failure(IllegalArgumentException("Voice note exceeds maximum 650 KB limit."))
        }
        return sendMultimodalMessage(
            partnerUid = partnerUid,
            senderName = senderName,
            type = "voice",
            lastMessagePreview = "Voice message (${durationSec}s)",
            mediaBase64 = base64Audio,
            mimeType = mimeType,
            durationSec = durationSec.coerceIn(1, 600)
        )
    }

    suspend fun sendImageMessage(
        partnerUid: String,
        senderName: String,
        base64Image: String,
        caption: String? = null,
        mimeType: String = "image/jpeg"
    ): Result<Unit> {
        if (base64Image.isEmpty() || base64Image.length > SchemaConstants.MAX_INLINE_MEDIA_BASE64_CHARS) {
            return Result.failure(IllegalArgumentException("Image exceeds maximum 650 KB limit."))
        }
        val cleanCaption = caption?.trim()?.takeIf { it.isNotEmpty() }
        return sendMultimodalMessage(
            partnerUid = partnerUid,
            senderName = senderName,
            type = "image",
            lastMessagePreview = cleanCaption?.take(120) ?: "Image",
            text = cleanCaption,
            mediaBase64 = base64Image,
            mimeType = mimeType
        )
    }

    private suspend fun sendMultimodalMessage(
        partnerUid: String,
        senderName: String,
        type: String,
        lastMessagePreview: String,
        text: String? = null,
        mediaUrl: String? = null,
        mediaBase64: String? = null,
        mimeType: String? = null,
        durationSec: Int? = null,
        cardTitle: String? = null
    ): Result<Unit> {
        var path = "chats"
        return try {
            val myUid = requireUserId()
            val safeSenderName = senderName.trim().ifEmpty { "User" }.take(60)
            val chatId = SchemaConstants.deterministicChatId(myUid, partnerUid)
            val chatRef = db.collection("chats").document(chatId)
            path = "chats/$chatId"

            // Always create or update parent chats/{chatId} BEFORE adding a message
            val chatExists = chatRef.get().await().exists()
            if (!chatExists) {
                chatRef.set(
                    mapOf(
                        "participants" to listOf(myUid, partnerUid).sorted(),
                        "last_message" to lastMessagePreview.take(500),
                        "last_message_type" to type,
                        "updated_at" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                chatRef.update(
                    mapOf(
                        "last_message" to lastMessagePreview.take(500),
                        "last_message_type" to type,
                        "updated_at" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // Build strictly schema-compliant immutable message payload (omit null keys)
            val rawMessage = mutableMapOf<String, Any?>(
                "sender_uid" to myUid,
                "sender_name" to safeSenderName,
                "type" to type,
                "text" to text,
                "media_url" to mediaUrl,
                "media_base64" to mediaBase64,
                "mime_type" to mimeType,
                "duration_sec" to durationSec,
                "card_title" to cardTitle,
                "created_at" to FieldValue.serverTimestamp()
            )
            @Suppress("UNCHECKED_CAST")
            val messagePayload = rawMessage.filterValues { it != null } as Map<String, Any>

            val msgRef = chatRef.collection("messages").document()
            path = msgRef.path
            msgRef.set(messagePayload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    private fun logStreamErrorIfActive(
        error: Throwable,
        uid: String,
        operationType: OperationType,
        path: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }
}
