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

class SignalingRepository(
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
            ?: throw IllegalStateException("User must be signed in before signaling calls.")

    fun observeIncomingRingingCalls(myUid: String): Flow<List<CallSession>> = flow {
        require(myUid.isNotBlank()) { "User ID must not be blank" }
        val path = "calls"
        emitAll(
            db.collection("calls")
                .whereEqualTo("target_uid", myUid)
                .whereEqualTo("status", "ringing")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents
                        .mapNotNull { CallSession.fromSnapshot(it) }
                        .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, myUid, OperationType.LIST, path)
                    throw error
                }
        )
    }

    fun observeCall(myUid: String, callId: String): Flow<CallSession?> = flow {
        require(myUid.isNotBlank() && callId.isNotBlank()) { "UID and callId must not be blank" }
        val path = "calls/$callId"
        emitAll(
            db.collection("calls").document(callId)
                .snapshots()
                .map { snapshot -> CallSession.fromSnapshot(snapshot) }
                .catch { error ->
                    logStreamErrorIfActive(error, myUid, OperationType.GET, path)
                    throw error
                }
        )
    }

    suspend fun createOutgoingCall(
        callerName: String,
        targetUid: String,
        targetName: String,
        offerSdp: String
    ): Result<String> {
        var path = "calls"
        return try {
            val myUid = requireUserId()
            require(targetUid.isNotBlank() && targetUid != myUid) { "Invalid call target." }
            val callRef = db.collection("calls").document()
            path = callRef.path
            val payload = mapOf(
                "caller_uid" to myUid,
                "caller_name" to callerName.trim().ifEmpty { "User" }.take(60),
                "target_uid" to targetUid,
                "target_name" to targetName.trim().ifEmpty { "Contact" }.take(60),
                "status" to "ringing",
                "offer" to mapOf(
                    "type" to "offer",
                    "sdp" to offerSdp
                ),
                "answer" to null,
                "created_at" to FieldValue.serverTimestamp()
            )
            callRef.set(payload).await()
            Result.success(callRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun acceptCall(callId: String, answerSdp: String): Result<Unit> {
        val path = "calls/$callId"
        return try {
            requireUserId()
            // Update ONLY status & answer; never touch immutable caller/target/offer/created_at
            db.collection("calls").document(callId)
                .update(
                    mapOf(
                        "status" to "accepted",
                        "answer" to mapOf(
                            "type" to "answer",
                            "sdp" to answerSdp
                        )
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun declineCall(callId: String): Result<Unit> {
        val path = "calls/$callId"
        return try {
            requireUserId()
            // Update ONLY status
            db.collection("calls").document(callId)
                .update(mapOf("status" to "declined"))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun endCall(callId: String): Result<Unit> {
        val path = "calls/$callId"
        return try {
            requireUserId()
            // Update ONLY status
            db.collection("calls").document(callId)
                .update(mapOf("status" to "ended"))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addIceCandidate(
        callId: String,
        isCaller: Boolean,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int
    ): Result<Unit> {
        val subcollection = if (isCaller) "callerCandidates" else "calleeCandidates"
        val path = "calls/$callId/$subcollection"
        return try {
            requireUserId()
            val raw = mutableMapOf<String, Any?>(
                "candidate" to candidate,
                "sdpMid" to sdpMid,
                "sdpMLineIndex" to sdpMLineIndex
            )
            @Suppress("UNCHECKED_CAST")
            val payload = raw.filterValues { it != null } as Map<String, Any>
            db.collection("calls").document(callId)
                .collection(subcollection)
                .document()
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun observeRemoteCandidates(
        myUid: String,
        callId: String,
        listenForCalleeCandidates: Boolean
    ): Flow<List<IceCandidateData>> = flow {
        require(myUid.isNotBlank() && callId.isNotBlank()) { "UID and callId must not be blank" }
        val subcollection = if (listenForCalleeCandidates) "calleeCandidates" else "callerCandidates"
        val path = "calls/$callId/$subcollection"
        emitAll(
            db.collection("calls").document(callId)
                .collection(subcollection)
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.mapNotNull { IceCandidateData.fromSnapshot(it) }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, myUid, OperationType.LIST, path)
                    throw error
                }
        )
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
