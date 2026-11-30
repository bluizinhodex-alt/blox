package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChatRepository
import com.example.data.model.ChatRoom
import com.example.data.model.FriendRequest
import com.example.data.model.Friendship
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(
    private val repository: ChatRepository,
    private val currentUserId: String
) : ViewModel() {

    val myProfileState: StateFlow<UiState<UserProfile?>> = repository.observeMyProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreError(error)
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing profile", root)
            emit(UiState.Error(root.message ?: "Erro ao carregar perfil"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val chatsState: StateFlow<UiState<List<ChatRoom>>> = repository.observeChats(currentUserId)
        .map<List<ChatRoom>, UiState<List<ChatRoom>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreError(error)
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing chats", root)
            emit(UiState.Error(root.message ?: "Erro ao carregar conversas"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val friendshipsState: StateFlow<UiState<List<Friendship>>> = repository.observeFriendships(currentUserId)
        .map<List<Friendship>, UiState<List<Friendship>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreError(error)
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing friendships", root)
            emit(UiState.Error(root.message ?: "Erro ao carregar amigos"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val friendRequestsState: StateFlow<UiState<List<FriendRequest>>> = repository.observeFriendRequests(currentUserId)
        .map<List<FriendRequest>, UiState<List<FriendRequest>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreError(error)
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing friend requests", root)
            emit(UiState.Error(root.message ?: "Erro ao carregar pedidos"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    fun bootstrapProfile(user: FirebaseUser) {
        viewModelScope.launch {
            repository.ensureUserProfile(user).onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Falha ao sincronizar perfil"
            }
        }
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun sendFriendRequest(codeInput: String, myProfile: UserProfile) {
        viewModelScope.launch {
            _isBusy.value = true
            repository.sendFriendRequestByCode(codeInput, myProfile)
                .onSuccess { friendName ->
                    _actionMessage.value = "Pedido de amizade enviado para $friendName!"
                }
                .onFailure { err ->
                    _actionMessage.value = err.localizedMessage ?: "Não foi possível enviar o pedido."
                }
            _isBusy.value = false
        }
    }

    fun respondToRequest(request: FriendRequest, accept: Boolean, onChatReady: (String) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            repository.respondToFriendRequest(request, accept)
                .onSuccess { chatId ->
                    if (accept && chatId != null) {
                        _actionMessage.value = "Agora vocês são amigos!"
                        onChatReady(chatId)
                    } else {
                        _actionMessage.value = "Pedido recusado."
                    }
                }
                .onFailure { err ->
                    _actionMessage.value = err.localizedMessage ?: "Erro ao responder pedido."
                }
            _isBusy.value = false
        }
    }

    fun createGroupChat(
        title: String,
        selectedFriends: List<Friendship>,
        myProfile: UserProfile,
        onCreated: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            repository.createGroupChat(title, selectedFriends, myProfile)
                .onSuccess { chatId ->
                    _isBusy.value = false
                    onCreated(chatId)
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _actionMessage.value = err.localizedMessage ?: "Erro ao criar grupo."
                }
        }
    }

    fun joinGroupByCode(
        codeInput: String,
        myProfile: UserProfile,
        onJoined: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            repository.joinGroupByInviteCode(codeInput, myProfile)
                .onSuccess { chatId ->
                    _isBusy.value = false
                    onJoined(chatId)
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _actionMessage.value = err.localizedMessage ?: "Não foi possível entrar no grupo."
                }
        }
    }

    fun updateProfile(
        currentProfile: UserProfile,
        displayName: String,
        bio: String,
        online: Boolean
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            repository.updateProfile(currentProfile, displayName, bio, online)
                .onSuccess {
                    _actionMessage.value = "Perfil atualizado!"
                }
                .onFailure { err ->
                    _actionMessage.value = err.localizedMessage ?: "Erro ao atualizar perfil."
                }
            _isBusy.value = false
        }
    }

    suspend fun markOfflineBeforeSignOut() {
        repository.setOnlineStatus(false)
    }

    private fun unwrapFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    private companion object {
        const val TAG = "MainVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
