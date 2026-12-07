package com.messaging.presentation.screen.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.messaging.data.mapper.toDomain
import com.messaging.domain.entity.User
import com.messaging.domain.repository.ChatRepository
import com.messaging.domain.repository.UserRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import javax.inject.Inject

/**
 * SearchViewModel - Coordinates search queries, contact lists, and contact syncing
 */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val userRepository: UserRepository
) : ViewModel() {

    private val _contacts = MutableStateFlow<List<User>>(emptyList())
    val contacts: StateFlow<List<User>> = _contacts

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage

    private val _chatCreatedChannel = Channel<Long>(Channel.BUFFERED)
    val chatCreatedEvent: Flow<Long> = _chatCreatedChannel.receiveAsFlow()

    private var searchJob: Job? = null
    private var openingChat = false

    init { loadContacts() }

    fun loadContacts() = searchContacts("")

    fun searchContacts(query: String) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            try {
                if (query.isNotBlank()) delay(300)
                val result = if (query.isBlank()) chatRepository.getContacts()
                    else chatRepository.searchContacts(query.trim())
                // Repositories may wrap cancellation in Result; never publish a stale response.
                ensureActive()
                result.onSuccess { _contacts.value = it }.onFailure {
                    _errorMessage.value = "Couldn't load contacts. Please try again."
                }
            } finally {
                if (coroutineContext[Job]?.isActive == true) _isLoading.value = false
            }
        }
    }

    fun syncPhoneContacts(phoneNumbers: List<String>) {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            userRepository.syncContacts(phoneNumbers).onSuccess { userResponses ->
                _contacts.value = userResponses.map { it.toDomain() }
            }.onFailure {
                _errorMessage.value = it.localizedMessage ?: "Contact sync failed"
            }
            _isLoading.value = false
        }
    }

    fun startChat(recipientId: Long) {
        if (openingChat) return
        openingChat = true
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            chatRepository.getOrCreateChat(recipientId).onSuccess { chat ->
                _chatCreatedChannel.send(chat.id)
            }.onFailure {
                _errorMessage.value = it.localizedMessage ?: "Failed to start chat"
            }
            _isLoading.value = false
            openingChat = false
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }
}
