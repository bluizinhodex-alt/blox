package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val friendCode: String = "",
    val bio: String? = null,
    val photoUrl: String? = null,
    val online: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FriendCodeEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val photoUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

enum class FriendRequestStatus(val value: String) {
    PENDING("pending"),
    ACCEPTED("accepted"),
    DECLINED("declined");

    companion object {
        fun fromRaw(raw: String?): FriendRequestStatus =
            entries.firstOrNull { it.value == raw } ?: PENDING
    }
}

@Keep
@IgnoreExtraProperties
data class FriendRequest(
    @DocumentId val id: String = "",
    val fromUid: String = "",
    val fromName: String = "",
    val fromPhotoUrl: String? = null,
    val toUid: String = "",
    val toName: String = "",
    val toPhotoUrl: String? = null,
    val participantUids: List<String> = emptyList(),
    val status: String = FriendRequestStatus.PENDING.value,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun parsedStatus(): FriendRequestStatus = FriendRequestStatus.fromRaw(status)
}

@Keep
@IgnoreExtraProperties
data class Friendship(
    @DocumentId val id: String = "",
    val userAId: String = "",
    val userAName: String = "",
    val userAPhotoUrl: String? = null,
    val userBId: String = "",
    val userBName: String = "",
    val userBPhotoUrl: String? = null,
    val participantUids: List<String> = emptyList(),
    val chatId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun peerUid(myUid: String): String = if (userAId == myUid) userBId else userAId
    fun peerName(myUid: String): String = if (userAId == myUid) userBName else userAName
    fun peerPhotoUrl(myUid: String): String? = if (userAId == myUid) userBPhotoUrl else userAPhotoUrl
}

enum class ChatType(val value: String) {
    DIRECT("direct"),
    GROUP("group");

    companion object {
        fun fromRaw(raw: String?): ChatType =
            entries.firstOrNull { it.value == raw } ?: DIRECT
    }
}

@Keep
@IgnoreExtraProperties
data class ChatRoom(
    @DocumentId val id: String = "",
    val type: String = ChatType.DIRECT.value,
    val title: String = "",
    val createdBy: String = "",
    val inviteCode: String? = null,
    val memberUids: List<String> = emptyList(),
    val memberNames: Map<String, String> = emptyMap(),
    val memberPhotos: Map<String, String>? = null,
    val lastMessageText: String = "",
    val lastMessageSenderId: String = "",
    val lastMessageSenderName: String = "",
    @ServerTimestamp val lastMessageAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun parsedType(): ChatType = ChatType.fromRaw(type)

    fun displayTitle(myUid: String): String {
        if (parsedType() == ChatType.GROUP) {
            return title.ifBlank { "Grupo" }
        }
        val otherUid = memberUids.firstOrNull { it != myUid }
        return if (otherUid != null) {
            memberNames[otherUid]?.takeIf { it.isNotBlank() } ?: "Amigo"
        } else {
            memberNames[myUid] ?: "Conversa"
        }
    }

    fun peerUid(myUid: String): String? =
        if (parsedType() == ChatType.DIRECT) memberUids.firstOrNull { it != myUid } else null

    fun peerPhotoUrl(myUid: String): String? {
        val otherUid = peerUid(myUid) ?: return null
        return memberPhotos?.get(otherUid)?.takeIf { it.isNotBlank() }
    }
}

@Keep
@IgnoreExtraProperties
data class GroupInvite(
    @DocumentId val id: String = "",
    val chatId: String = "",
    val title: String = "",
    val createdBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val chatId: String = "",
    val senderId: String = "",
    val senderName: String = "",
    val senderPhotoUrl: String? = null,
    val text: String = "",
    val replyToMessageId: String? = null,
    val replyToSenderName: String? = null,
    val replyToText: String? = null,
    val reactions: Map<String, String>? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
