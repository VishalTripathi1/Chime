package com.messaging.presentation.screen.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.messaging.domain.entity.Chat
import com.messaging.domain.repository.ChatRepository
import com.messaging.util.TokenManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ChatListViewModel - Manages the Chat Dashboard and connects WebSocket
 */
@HiltViewModel
class ChatListViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val webSocketClient: com.messaging.data.datasource.remote.WebSocketClient,
    private val tokenManager: TokenManager
) : ViewModel() {

    val chats: StateFlow<List<Chat>> = chatRepository.getChatsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isConnected: StateFlow<Boolean> = chatRepository.observeWebSocketConnection()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val connectionError = webSocketClient.connectionError

    val currentUserId: StateFlow<Long> = tokenManager.userId
        .map { it ?: 0L }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage

    private var dismissedSyncError: String? = null
    private var lastSyncError: String? = null

    fun clearError(message: String? = _errorMessage.value) {
        if (_errorMessage.value != message) return
        if (message == lastSyncError) dismissedSyncError = message
        _errorMessage.value = null
    }

    init {
        connectWebSocket()
        syncChats()
    }

    fun syncChats(userInitiated: Boolean = false) {
        if (_isSyncing.value) return
        if (userInitiated) dismissedSyncError = null
        _isSyncing.value = true
        viewModelScope.launch {
            try {
                chatRepository.syncChats().onSuccess {
                    if (_errorMessage.value == lastSyncError) _errorMessage.value = null
                    lastSyncError = null
                    dismissedSyncError = null
                }.onFailure {
                    val message = com.messaging.data.repository.conversationSyncError(it)
                    lastSyncError = message
                    if (message != dismissedSyncError) _errorMessage.value = message
                }
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun connectWebSocket() {
        chatRepository.connectWebSocket()
    }

    fun pinChat(chatId: Long, pinned: Boolean) {
        viewModelScope.launch {
            chatRepository.togglePinChat(chatId, pinned).onFailure {
                _errorMessage.value = "Couldn’t update pinned conversation. Please try again."
            }
        }
    }

    fun archiveChat(chatId: Long, archived: Boolean) {
        viewModelScope.launch {
            chatRepository.toggleArchiveChat(chatId, archived).onFailure {
                _errorMessage.value = "Couldn’t update archived conversation. Please try again."
            }
        }
    }

    fun deleteChat(chatId: Long) {
        viewModelScope.launch {
            chatRepository.deleteChat(chatId).onFailure {
                _errorMessage.value = "Couldn’t delete conversation. Please try again."
            }
        }
    }
}
