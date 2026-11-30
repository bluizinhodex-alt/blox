package com.example.data

import android.content.Context
import com.example.R
import com.example.data.model.ChatMessage
import com.example.data.model.ChatRoom
import com.example.data.model.ChatType
import com.example.data.model.FriendCodeEntry
import com.example.data.model.FriendRequest
import com.example.data.model.FriendRequestStatus
import com.example.data.model.Friendship
import com.example.data.model.GroupInvite
import com.example.data.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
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
import java.security.MessageDigest

class ChatRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Usuário deve estar autenticado com Google.")
    }

    private fun generateFriendCode(uid: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(uid.toByteArray())
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(8) {
            for (i in 0 until 8) {
                val idx = (digest[i].toInt() and 0xFF) % alphabet.length
                append(alphabet[idx])
            }
        }
    }

    private fun generateInviteCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(7) {
            repeat(7) {
                append(alphabet.random())
            }
        }
    }

    suspend fun ensureUserProfile(user: FirebaseUser): Result<UserProfile> {
        val uid = user.uid
        val publicPath = "public_profiles/$uid"
        return try {
            require(uid.isNotBlank()) { "UID inválido" }
            val userDocRef = db.collection("users").document(uid)
            val publicDocRef = db.collection("public_profiles").document(uid)

            val existingPublicSnap = publicDocRef.get().await()
            if (existingPublicSnap.exists()) {
                val existing = existingPublicSnap.toObject(
                    UserProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                if (existing != null) {
                    publicDocRef.update(
                        mapOf(
                            "online" to true,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    return Result.success(existing.copy(online = true))
                }
            }

            val displayName = (user.displayName?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore("@")
                ?: "Amigo Papo").take(60)
            val email = (user.email ?: "").take(254)
            val photoUrl = user.photoUrl?.toString()?.take(500)
            val friendCode = generateFriendCode(uid)

            val userPayload = mapOf(
                "userId" to uid,
                "email" to email,
                "displayName" to displayName,
                "photoUrl" to photoUrl,
                "friendCode" to friendCode,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            val publicPayload = mapOf(
                "userId" to uid,
                "displayName" to displayName,
                "friendCode" to friendCode,
                "bio" to "Disponível no Papo",
                "photoUrl" to photoUrl,
                "online" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            val codePayload = mapOf(
                "userId" to uid,
                "displayName" to displayName,
                "photoUrl" to photoUrl,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            val batch = db.batch()
            batch.set(userDocRef, userPayload)
            batch.set(publicDocRef, publicPayload)
            batch.set(db.collection("friend_codes").document(friendCode), codePayload)
            batch.commit().await()

            val created = UserProfile(
                id = uid,
                userId = uid,
                displayName = displayName,
                friendCode = friendCode,
                bio = "Disponível no Papo",
                photoUrl = photoUrl,
                online = true
            )
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, publicPath)
            Result.failure(e)
        }
    }

    fun observeMyProfile(userId: String): Flow<UserProfile?> = flow {
        if (userId.isBlank()) {
            emit(null)
            return@flow
        }
        val path = "public_profiles/$userId"
        emitAll(
            db.collection("public_profiles").document(userId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeChats(userId: String): Flow<List<ChatRoom>> = flow {
        if (userId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "chats"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatRoom::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.lastMessageAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeChat(chatId: String, userId: String): Flow<ChatRoom?> = flow {
        if (chatId.isBlank() || userId.isBlank()) {
            emit(null)
            return@flow
        }
        val path = "chats/$chatId"
        emitAll(
            db.collection("chats").document(chatId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            ChatRoom::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeMessages(chatId: String, userId: String): Flow<List<ChatMessage>> = flow {
        if (chatId.isBlank() || userId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "chats/$chatId/messages"
        emitAll(
            db.collection("chats").document(chatId).collection("messages")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareBy<ChatMessage> { it.createdAt?.seconds ?: Long.MAX_VALUE }
                            .thenBy { it.createdAt?.nanoseconds ?: Int.MAX_VALUE }
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeFriendRequests(userId: String): Flow<List<FriendRequest>> = flow {
        if (userId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "friend_requests"
        emitAll(
            db.collection(path)
                .whereArrayContains("participantUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FriendRequest::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeFriendships(userId: String): Flow<List<Friendship>> = flow {
        if (userId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "friendships"
        emitAll(
            db.collection(path)
                .whereArrayContains("participantUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Friendship::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.peerName(userId).lowercase() }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun updateProfile(
        currentProfile: UserProfile,
        displayName: String,
        bio: String,
        online: Boolean
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val path = "public_profiles/$uid"
        return try {
            val authedUid = requireUserId()
            check(authedUid == currentProfile.userId) { "Sessão alterada." }
            val cleanName = displayName.trim().take(60)
            require(cleanName.isNotEmpty()) { "O nome não pode ficar vazio." }
            val cleanBio = bio.trim().take(160)

            val batch = db.batch()
            batch.update(
                db.collection("public_profiles").document(authedUid),
                mapOf(
                    "displayName" to cleanName,
                    "bio" to cleanBio,
                    "online" to online,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                db.collection("users").document(authedUid),
                mapOf(
                    "displayName" to cleanName,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (currentProfile.friendCode.isNotBlank()) {
                batch.update(
                    db.collection("friend_codes").document(currentProfile.friendCode),
                    mapOf(
                        "displayName" to cleanName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun setOnlineStatus(online: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.success(Unit)
        val path = "public_profiles/$uid"
        return try {
            db.collection("public_profiles").document(uid)
                .update(
                    mapOf(
                        "online" to online,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendFriendRequestByCode(
        codeInput: String,
        myProfile: UserProfile
    ): Result<String> {
        val cleanCode = codeInput.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
        val lookupPath = "friend_codes/$cleanCode"
        return try {
            val myUid = requireUserId()
            require(cleanCode.length in 4..20) { "Código inválido. Verifique os caracteres." }

            val codeSnap = db.collection("friend_codes").document(cleanCode).get().await()
            if (!codeSnap.exists()) {
                return Result.failure(IllegalArgumentException("Nenhum amigo encontrado com o código $cleanCode."))
            }
            val codeEntry = codeSnap.toObject(FriendCodeEntry::class.java)
                ?: return Result.failure(IllegalStateException("Perfil do código indisponível."))

            if (codeEntry.userId == myUid) {
                return Result.failure(IllegalArgumentException("Esse é o seu próprio código de amigo!"))
            }

            val sortedUids = listOf(myUid, codeEntry.userId).sorted()
            val friendshipId = "${sortedUids[0]}_${sortedUids[1]}"
            val existingFriendship = db.collection("friendships").document(friendshipId).get().await()
            if (existingFriendship.exists()) {
                return Result.failure(IllegalStateException("Vocês já são amigos!"))
            }

            val requestId = "${myUid}_${codeEntry.userId}"
            val reqRef = db.collection("friend_requests").document(requestId)
            val existingReq = reqRef.get().await()
            if (existingReq.exists() && existingReq.getString("status") == FriendRequestStatus.PENDING.value) {
                return Result.failure(IllegalStateException("Você já enviou um pedido para ${codeEntry.displayName}."))
            }

            val payload = mapOf(
                "fromUid" to myUid,
                "fromName" to myProfile.displayName.ifBlank { "Amigo" }.take(60),
                "fromPhotoUrl" to myProfile.photoUrl?.take(500),
                "toUid" to codeEntry.userId,
                "toName" to codeEntry.displayName.ifBlank { "Amigo" }.take(60),
                "toPhotoUrl" to codeEntry.photoUrl?.take(500),
                "participantUids" to listOf(myUid, codeEntry.userId),
                "status" to FriendRequestStatus.PENDING.value,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            reqRef.set(payload).await()
            Result.success(codeEntry.displayName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, lookupPath)
            Result.failure(e)
        }
    }

    suspend fun respondToFriendRequest(
        request: FriendRequest,
        accept: Boolean
    ): Result<String?> {
        val path = "friend_requests/${request.id}"
        return try {
            val myUid = requireUserId()
            require(request.id.isNotBlank()) { "ID do pedido inválido" }

            val reqRef = db.collection("friend_requests").document(request.id)
            if (!accept) {
                reqRef.update(
                    mapOf(
                        "status" to FriendRequestStatus.DECLINED.value,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                return Result.success(null)
            }

            val sortedUids = listOf(request.fromUid, request.toUid).sorted()
            val friendshipId = "${sortedUids[0]}_${sortedUids[1]}"
            val chatId = "dm_${sortedUids[0]}_${sortedUids[1]}"

            val memberNames = mapOf(
                request.fromUid to request.fromName.take(60),
                request.toUid to request.toName.take(60)
            )
            val memberPhotos = buildMap<String, String> {
                request.fromPhotoUrl?.takeIf { it.isNotBlank() }?.let { put(request.fromUid, it.take(500)) }
                request.toPhotoUrl?.takeIf { it.isNotBlank() }?.let { put(request.toUid, it.take(500)) }
            }

            val batch = db.batch()
            batch.update(
                reqRef,
                mapOf(
                    "status" to FriendRequestStatus.ACCEPTED.value,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            val friendshipPayload = mapOf(
                "userAId" to request.fromUid,
                "userAName" to request.fromName.take(60),
                "userAPhotoUrl" to request.fromPhotoUrl?.take(500),
                "userBId" to request.toUid,
                "userBName" to request.toName.take(60),
                "userBPhotoUrl" to request.toPhotoUrl?.take(500),
                "participantUids" to sortedUids,
                "chatId" to chatId,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            batch.set(db.collection("friendships").document(friendshipId), friendshipPayload)

            val chatRef = db.collection("chats").document(chatId)
            val existingChat = chatRef.get().await()
            if (!existingChat.exists()) {
                val chatPayload = mapOf(
                    "type" to ChatType.DIRECT.value,
                    "title" to "",
                    "createdBy" to myUid,
                    "memberUids" to sortedUids,
                    "memberNames" to memberNames,
                    "memberPhotos" to memberPhotos,
                    "lastMessageText" to "Amizade aceita! Mande um oi.",
                    "lastMessageSenderId" to myUid,
                    "lastMessageSenderName" to request.toName.take(60),
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                batch.set(chatRef, chatPayload)
            }

            batch.commit().await()
            Result.success(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun createGroupChat(
        title: String,
        selectedFriends: List<Friendship>,
        myProfile: UserProfile
    ): Result<String> {
        val path = "chats"
        return try {
            val myUid = requireUserId()
            val cleanTitle = title.trim().take(80)
            require(cleanTitle.isNotEmpty()) { "Digite um nome para o grupo." }

            val limitedFriends = selectedFriends.take(19)
            val memberUids = (listOf(myUid) + limitedFriends.map { it.peerUid(myUid) }).distinct()
            val memberNames = buildMap {
                put(myUid, myProfile.displayName.ifBlank { "Você" }.take(60))
                limitedFriends.forEach { f ->
                    put(f.peerUid(myUid), f.peerName(myUid).ifBlank { "Amigo" }.take(60))
                }
            }
            val memberPhotos = buildMap {
                myProfile.photoUrl?.takeIf { it.isNotBlank() }?.let { put(myUid, it.take(500)) }
                limitedFriends.forEach { f ->
                    f.peerPhotoUrl(myUid)?.takeIf { it.isNotBlank() }?.let { put(f.peerUid(myUid), it.take(500)) }
                }
            }

            val chatDoc = db.collection("chats").document()
            val inviteCode = generateInviteCode()

            val chatPayload = mapOf(
                "type" to ChatType.GROUP.value,
                "title" to cleanTitle,
                "createdBy" to myUid,
                "inviteCode" to inviteCode,
                "memberUids" to memberUids,
                "memberNames" to memberNames,
                "memberPhotos" to memberPhotos,
                "lastMessageText" to "Grupo criado por ${myProfile.displayName.take(30)}",
                "lastMessageSenderId" to myUid,
                "lastMessageSenderName" to myProfile.displayName.ifBlank { "Você" }.take(60),
                "lastMessageAt" to FieldValue.serverTimestamp(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val invitePayload = mapOf(
                "chatId" to chatDoc.id,
                "title" to cleanTitle,
                "createdBy" to myUid,
                "createdAt" to FieldValue.serverTimestamp()
            )

            val batch = db.batch()
            batch.set(chatDoc, chatPayload)
            batch.set(db.collection("group_invites").document(inviteCode), invitePayload)
            batch.commit().await()

            Result.success(chatDoc.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinGroupByInviteCode(
        codeInput: String,
        myProfile: UserProfile
    ): Result<String> {
        val cleanCode = codeInput.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
        val path = "group_invites/$cleanCode"
        return try {
            val myUid = requireUserId()
            require(cleanCode.length in 4..20) { "Código de convite inválido." }

            val inviteSnap = db.collection("group_invites").document(cleanCode).get().await()
            if (!inviteSnap.exists()) {
                return Result.failure(IllegalArgumentException("Convite não encontrado."))
            }
            val invite = inviteSnap.toObject(GroupInvite::class.java)
                ?: return Result.failure(IllegalStateException("Dados do convite inválidos."))

            val chatRef = db.collection("chats").document(invite.chatId)
            val chatSnap = chatRef.get().await()
            val chat = chatSnap.toObject(ChatRoom::class.java)
                ?: return Result.failure(IllegalStateException("Grupo não encontrado."))

            if (myUid in chat.memberUids) {
                return Result.success(chat.id)
            }
            if (chat.memberUids.size >= 20) {
                return Result.failure(IllegalStateException("Este grupo atingiu o limite de 20 participantes."))
            }

            val updatedUids = chat.memberUids + myUid
            val updatedNames = chat.memberNames.toMutableMap().apply {
                put(myUid, myProfile.displayName.ifBlank { "Amigo" }.take(60))
            }
            val updatedPhotos = (chat.memberPhotos ?: emptyMap()).toMutableMap().apply {
                myProfile.photoUrl?.takeIf { it.isNotBlank() }?.let { put(myUid, it.take(500)) }
            }

            chatRef.update(
                mapOf(
                    "memberUids" to updatedUids,
                    "memberNames" to updatedNames,
                    "memberPhotos" to updatedPhotos,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(chat.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun leaveGroupChat(chat: ChatRoom): Result<Unit> {
        val path = "chats/${chat.id}"
        return try {
            val myUid = requireUserId()
            require(chat.parsedType() == ChatType.GROUP) { "Só é possível sair de grupos." }
            val updatedUids = chat.memberUids.filter { it != myUid }
            val updatedNames = chat.memberNames.toMutableMap().apply { remove(myUid) }
            val updatedPhotos = (chat.memberPhotos ?: emptyMap()).toMutableMap().apply { remove(myUid) }

            db.collection("chats").document(chat.id).update(
                mapOf(
                    "memberUids" to updatedUids,
                    "memberNames" to updatedNames,
                    "memberPhotos" to updatedPhotos,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendMessage(
        chat: ChatRoom,
        sender: UserProfile,
        text: String,
        replyTo: ChatMessage? = null
    ): Result<Unit> {
        val path = "chats/${chat.id}/messages"
        return try {
            val myUid = requireUserId()
            val cleanText = text.trim()
            require(cleanText.isNotEmpty() && cleanText.length <= 2000) {
                "A mensagem deve ter entre 1 e 2000 caracteres."
            }
            require(chat.id.isNotBlank()) { "Chat inválido." }
            val senderName = sender.displayName.ifBlank { "Você" }.take(60)

            val msgRef = db.collection("chats").document(chat.id).collection("messages").document()
            val msgPayload = mapOf(
                "chatId" to chat.id,
                "senderId" to myUid,
                "senderName" to senderName,
                "senderPhotoUrl" to sender.photoUrl?.take(500),
                "text" to cleanText,
                "replyToMessageId" to replyTo?.id?.takeIf { it.isNotBlank() },
                "replyToSenderName" to replyTo?.senderName?.take(60)?.takeIf { it.isNotBlank() },
                "replyToText" to replyTo?.text?.take(200)?.takeIf { it.isNotBlank() },
                "memberUids" to chat.memberUids.take(20),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            val batch = db.batch()
            batch.set(msgRef, msgPayload)
            batch.update(
                db.collection("chats").document(chat.id),
                mapOf(
                    "lastMessageText" to cleanText.take(500),
                    "lastMessageSenderId" to myUid,
                    "lastMessageSenderName" to senderName,
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun editMessage(chatId: String, messageId: String, newText: String): Result<Unit> {
        val path = "chats/$chatId/messages/$messageId"
        return try {
            requireUserId()
            val cleanText = newText.trim()
            require(cleanText.isNotEmpty() && cleanText.length <= 2000) {
                "A mensagem deve ter entre 1 e 2000 caracteres."
            }
            db.collection("chats").document(chatId)
                .collection("messages").document(messageId)
                .update(
                    mapOf(
                        "text" to cleanText,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteMessage(chatId: String, messageId: String): Result<Unit> {
        val path = "chats/$chatId/messages/$messageId"
        return try {
            requireUserId()
            db.collection("chats").document(chatId)
                .collection("messages").document(messageId)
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

    suspend fun toggleReaction(
        chatId: String,
        message: ChatMessage,
        emoji: String
    ): Result<Unit> {
        val path = "chats/$chatId/messages/${message.id}"
        return try {
            val myUid = requireUserId()
            val updatedReactions = (message.reactions ?: emptyMap()).toMutableMap()
            if (updatedReactions[myUid] == emoji) {
                updatedReactions.remove(myUid)
            } else {
                updatedReactions[myUid] = emoji
            }
            db.collection("chats").document(chatId)
                .collection("messages").document(message.id)
                .update(
                    mapOf(
                        "reactions" to updatedReactions,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
