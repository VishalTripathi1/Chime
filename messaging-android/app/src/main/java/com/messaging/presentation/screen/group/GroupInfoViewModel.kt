package com.messaging.presentation.screen.group

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.messaging.data.model.response.GroupResponse
import com.messaging.domain.entity.User
import com.messaging.domain.repository.ChatRepository
import com.messaging.util.TokenManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GroupInfoViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val chatRepository: ChatRepository,
    private val tokenManager: TokenManager
) : ViewModel() {
    val groupId: Long = checkNotNull(savedStateHandle.get<Long>("groupId"))
    var currentUserId: Long = 0; private set
    private val _group = MutableStateFlow<GroupResponse?>(null)
    val group = _group.asStateFlow()
    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()
    private val _isUpdating = MutableStateFlow(false)
    val isUpdating = _isUpdating.asStateFlow()
    private val _contactsLoading = MutableStateFlow(false)
    val contactsLoading = _contactsLoading.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _leftGroup = MutableStateFlow(false)
    val leftGroup = _leftGroup.asStateFlow()
    private val _addableContacts = MutableStateFlow<List<User>>(emptyList())
    val addableContacts = _addableContacts.asStateFlow()
    private val _selectedNewMemberIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedNewMemberIds = _selectedNewMemberIds.asStateFlow()

    init { loadGroup() }

    fun loadGroup() {
        if (_isLoading.value) return
        _isLoading.value = true
        viewModelScope.launch {
            try {
                currentUserId = tokenManager.userId.firstOrNull() ?: 0
                chatRepository.getGroupDetails(groupId).onSuccess { _group.value = it }
                    .onFailure { _error.value = it.message ?: "Couldn't load group" }
            } finally { _isLoading.value = false }
        }
    }

    private fun change(action: suspend () -> Unit) {
        if (_isUpdating.value) return
        _isUpdating.value = true
        _error.value = null
        viewModelScope.launch {
            try { action() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _error.value = e.message ?: "Couldn't update group. Please retry." }
            finally { _isUpdating.value = false }
        }
    }

    fun updateDetails(name: String, description: String, onSuccess: () -> Unit) = change {
        _group.value = chatRepository.updateGroup(groupId, name.trim(), description.trim()).getOrThrow()
        onSuccess()
    }

    fun removeMember(userId: Long) = change {
        chatRepository.removeGroupMember(groupId, userId).getOrThrow()
        _group.value = chatRepository.getGroupDetails(groupId).getOrThrow()
    }

    fun setAdmin(userId: Long, admin: Boolean) = change {
        chatRepository.setGroupMemberAdmin(groupId, userId, admin).getOrThrow()
        _group.value = chatRepository.getGroupDetails(groupId).getOrThrow()
    }

    fun deleteGroup(forEveryone: Boolean) = change {
        if (forEveryone) chatRepository.deleteGroup(groupId).getOrThrow()
        else chatRepository.deleteChat(-groupId).getOrThrow()
        _leftGroup.value = true
    }

    fun leaveGroup() = change {
        chatRepository.removeGroupMember(groupId, currentUserId).getOrThrow()
        _leftGroup.value = true
    }

    fun openAddMembers() {
        if (_contactsLoading.value) return
        _selectedNewMemberIds.value = emptySet()
        _contactsLoading.value = true
        viewModelScope.launch {
            try {
                chatRepository.getContacts().onSuccess { all ->
                    val existing = _group.value?.members?.map { it.user.id }?.toSet().orEmpty()
                    _addableContacts.value = all.filterNot { it.id in existing || it.id == currentUserId }
                }.onFailure { _error.value = it.message ?: "Couldn't load contacts" }
            } finally { _contactsLoading.value = false }
        }
    }

    fun toggleNewMemberSelection(userId: Long) {
        _selectedNewMemberIds.value = _selectedNewMemberIds.value.toMutableSet().apply {
            if (!add(userId)) remove(userId)
        }
    }

    fun confirmAddMembers(onSuccess: () -> Unit) = change {
        val ids = _selectedNewMemberIds.value.toList()
        if (ids.isEmpty()) return@change
        chatRepository.addGroupMembers(groupId, ids).getOrThrow()
        _selectedNewMemberIds.value = emptySet()
        _group.value = chatRepository.getGroupDetails(groupId).getOrThrow()
        onSuccess()
    }

    fun clearError() { _error.value = null }
}
