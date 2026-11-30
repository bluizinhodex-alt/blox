package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChatRepository
import com.example.data.model.ChatMessage
import com.example.data.model.ChatRoom
import com.example.data.model.UiState
import com.example.data.model.UserProfile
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

class ChatDetailViewModel(
    private val repository: ChatRepository,
    private val chatId: String,
    private val currentUserId: String
) : ViewModel() {

    val chatState: StateFlow<UiState<ChatRoom?>> = repository.observeChat(chatId, currentUserId)
        .map<ChatRoom?, UiState<ChatRoom?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreError(error)
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing chat $chatId", root)
            emit(UiState.Error(root.message ?: "Erro ao carregar conversa"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val messagesState: StateFlow<UiState<List<ChatMessage>>> = repository.observeMessages(chatId, currentUserId)
        .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = unwrapFirestoreError(error)
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            Log.w(TAG, "Error observing messages for $chatId", root)
            emit(UiState.Error(root.message ?: "Erro ao carregar mensagens"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val _replyingTo = MutableStateFlow<ChatMessage?>(null)
    val replyingTo: StateFlow<ChatMessage?> = _replyingTo.asStateFlow()

    private val _editingMessage = MutableStateFlow<ChatMessage?>(null)
    val editingMessage: StateFlow<ChatMessage?> = _editingMessage.asStateFlow()

    private val _errorToast = MutableStateFlow<String?>(null)
    val errorToast: StateFlow<String?> = _errorToast.asStateFlow()

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    fun setReplyTo(message: ChatMessage?) {
        _editingMessage.value = null
        _replyingTo.value = message
    }

    fun startEditing(message: ChatMessage) {
        _replyingTo.value = null
        _editingMessage.value = message
    }

    fun clearEditAndReply() {
        _replyingTo.value = null
        _editingMessage.value = null
    }

    fun clearErrorToast() {
        _errorToast.value = null
    }

    fun submitText(chat: ChatRoom, sender: UserProfile, text: String, onCleared: () -> Unit) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        val editTarget = _editingMessage.value
        val replyTarget = _replyingTo.value

        viewModelScope.launch {
            _isSending.value = true
            val result = if (editTarget != null) {
                repository.editMessage(chat.id, editTarget.id, trimmed)
            } else {
                repository.sendMessage(chat, sender, trimmed, replyTarget)
            }
            result
                .onSuccess {
                    clearEditAndReply()
                    onCleared()
                }
                .onFailure { err ->
                    _errorToast.value = err.localizedMessage ?: "Falha ao enviar mensagem."
                }
            _isSending.value = false
        }
    }

    fun deleteMessage(messageId: String) {
        viewModelScope.launch {
            repository.deleteMessage(chatId, messageId).onFailure { err ->
                _errorToast.value = err.localizedMessage ?: "Não foi possível apagar."
            }
        }
    }

    fun toggleReaction(message: ChatMessage, emoji: String) {
        viewModelScope.launch {
            repository.toggleReaction(chatId, message, emoji).onFailure { err ->
                _errorToast.value = err.localizedMessage ?: "Não foi possível reagir."
            }
        }
    }

    fun leaveGroup(chat: ChatRoom, onLeft: () -> Unit) {
        viewModelScope.launch {
            repository.leaveGroupChat(chat)
                .onSuccess { onLeft() }
                .onFailure { err ->
                    _errorToast.value = err.localizedMessage ?: "Não foi possível sair do grupo."
                }
        }
    }

    private fun unwrapFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    private companion object {
        const val TAG = "ChatDetailVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
