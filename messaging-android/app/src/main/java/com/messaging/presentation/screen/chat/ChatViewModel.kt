package com.messaging.presentation.screen.chat

import android.util.Log
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.messaging.data.datasource.local.ChatDao
import com.messaging.data.datasource.local.MessageDao
import com.messaging.data.datasource.remote.WebSocketClient
import com.messaging.data.model.WebSocketMessage
import com.messaging.data.model.request.MessageRequest
import com.messaging.data.model.response.GroupResponse
import com.messaging.data.model.response.UserResponse
import com.messaging.domain.entity.Message
import com.messaging.domain.repository.ChatRepository
import com.messaging.util.TokenManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job

/**
 * ChatViewModel - Controls conversation events, message logs, and typing notifications
 */
@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chatRepository: ChatRepository,
    private val chatDao: ChatDao,
    private val messageDao: MessageDao,
    private val webSocketClient: WebSocketClient,
    private val tokenManager: TokenManager,
    private val gson: Gson,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()
    fun clearError() { _errorMessage.value = null }
    private val _loadingOlder = MutableStateFlow(false)
    val loadingOlder = _loadingOlder.asStateFlow()
    private val _hasOlder = MutableStateFlow(false)
    val hasOlder = _hasOlder.asStateFlow()
    private var historyPage = 1
    private var historySync: Job? = null
    private val _sendingMedia = MutableStateFlow(false)
    val sendingMedia = _sendingMedia.asStateFlow()
    private val _mediaSendStatus = MutableStateFlow("")
    val mediaSendStatus = _mediaSendStatus.asStateFlow()

    fun loadOlderMessages() {
        if (_loadingOlder.value || !_hasOlder.value) return
        _loadingOlder.value = true
        viewModelScope.launch {
            try {
                chatRepository.loadOlderMessages(chatId, historyPage).onSuccess {
                    historyPage++
                    _hasOlder.value = it
                }.onFailure { _errorMessage.value = it.message ?: "Couldn't load older messages" }
            } finally { _loadingOlder.value = false }
        }
    }

    val chatId: Long = checkNotNull(savedStateHandle["chatId"])

    val messages: StateFlow<List<Message>> = if (chatId < 0) {
        chatRepository.getGroupMessagesFlow(-chatId)
    } else {
        chatRepository.getMessagesFlow(chatId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _otherUserDisplayName = MutableStateFlow("")
    val otherUserDisplayName: StateFlow<String> = _otherUserDisplayName

    private val _otherUserStatus = MutableStateFlow("OFFLINE")
    val otherUserStatus: StateFlow<String> = _otherUserStatus

    private val _otherUserProfilePictureUrl = MutableStateFlow<String?>(null)
    val otherUserProfilePictureUrl: StateFlow<String?> = _otherUserProfilePictureUrl

    private val _otherUserUsername = MutableStateFlow("")
    val otherUserUsername: StateFlow<String> = _otherUserUsername

    private val _otherUserBio = MutableStateFlow<String?>(null)
    val otherUserBio: StateFlow<String?> = _otherUserBio

    private val _groupDetails = MutableStateFlow<GroupResponse?>(null)
    val groupDetails: StateFlow<GroupResponse?> = _groupDetails
    private val _contacts = MutableStateFlow<List<UserResponse>>(emptyList())
    val contacts: StateFlow<List<UserResponse>> = _contacts

    val accessToken: StateFlow<String?> = tokenManager.accessToken
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _isPeerTyping = MutableStateFlow(false)
    val isPeerTyping: StateFlow<Boolean> = _isPeerTyping

    private var otherUserId: Long? = null
    val blockedPeerId: Long?
        get() = otherUserId
    var currentUserId: Long = 0
    private var peerTypingTimeout: Job? = null

    // True only while this conversation is on screen AND the app is in the foreground. A read
    // receipt must never be sent for a message that arrived while the app was backgrounded: the
    // WebSocket connection survives that state, so without this gate the sender would see a blue
    // tick for a message nobody had actually looked at.
    private val isScreenVisible = MutableStateFlow(false)

    // Highest incoming message id already acknowledged. The messages flow re-emits on every change
    // to the conversation, so without a high-water mark a burst of five messages would fire five
    // separate mark-as-read requests.
    private var lastAcknowledgedIncomingId = 0L

    // Companion to the high-water mark above, for edits. An edit does not create a message, so the
    // highest id does not move and the mark-as-read below would never fire - yet the server has just
    // dropped this reader's read receipt to make the edit unread (see
    // MessageServiceImpl.editMessage). Left alone, a conversation open on screen would grow an
    // unread badge for an edit the reader is looking at, and the sender's tick would stay stuck at
    // one short of read. Hashing the incoming text catches a changed message as well as a new one,
    // and needs no extra column: MessageEntity does not store editedAt.
    private var lastAcknowledgedIncomingRevision = 0

    // Becomes true once chat metadata (in particular otherUserId, needed to route messages to
    // the recipient in real time over WebSocket) has finished loading. sendMessage() suspends
    // on this so that messages typed immediately after opening a chat aren't sent with a null
    // recipientId - previously that race meant the message would save, but never reach the
    // other person live, making it look like "chat isn't working between two people".
    private val chatReady = CompletableDeferred<Unit>()

    init {
        chatRepository.connectWebSocket()
        viewModelScope.launch {
            currentUserId = tokenManager.userId.firstOrNull() ?: 0
            var chat = withContext(Dispatchers.IO) {
                chatDao.getChatById(chatId)
            }
            if (chat == null && chatId > 0) {
                chatRepository.syncChats()
                chat = withContext(Dispatchers.IO) {
                    chatDao.getChatById(chatId)
                }
            } else if (chatId > 0) {
                // Always refresh from the server too so the header (name/status) reflects the
                // latest profile info, not a possibly stale local cache.
                chatRepository.syncChats()
                chat = withContext(Dispatchers.IO) {
                    chatDao.getChatById(chatId)
                } ?: chat
            }
            if (chat != null) {
                if (chat.isGroup) {
                    otherUserId = null
                    _otherUserDisplayName.value = chat.groupName ?: "Group Chat"
                    _otherUserStatus.value = chat.groupDescription ?: "Group conversation"
                    viewModelScope.launch {
                        chatRepository.getGroupDetails(-chatId).onSuccess { _groupDetails.value = it }
                        chatRepository.getContacts().onSuccess { users ->
                            _contacts.value = users.map { user ->
                                UserResponse(user.id, user.username, user.email, user.displayName, user.bio, user.profilePictureUrl, user.status, user.lastSeen)
                            }
                        }
                    }
                } else {
                    otherUserId = chat.otherUserId
                    _otherUserDisplayName.value = chat.otherDisplayName ?: ""
                    _otherUserStatus.value = chat.otherStatus ?: "OFFLINE"
                    _otherUserProfilePictureUrl.value = chat.otherProfilePictureUrl
                    _otherUserUsername.value = chat.otherUsername ?: ""
                    _otherUserBio.value = chat.otherBio
                    otherUserId?.let { targetId ->
                        viewModelScope.launch {
                            chatRepository.isUserBlocked(targetId)
                                .onSuccess { _isBlocked.value = it }
                        }
                    }
                    
                    launch {
                        webSocketClient.incomingMessages
                            .filter { it.type == "TYPING" && it.chatId == chatId && it.senderId == chat?.otherUserId }
                            .collect { wsMessage ->
                                try {
                                    val jsonStr = gson.toJson(wsMessage.payload)
                                    val payloadMap = gson.fromJson(jsonStr, Map::class.java)
                                    val isTyping = payloadMap["isTyping"] as? Boolean ?: false
                                    _isPeerTyping.value = isTyping
                                    peerTypingTimeout?.cancel()
                                    if (isTyping) {
                                        peerTypingTimeout = launch {
                                            kotlinx.coroutines.delay(5_000)
                                            _isPeerTyping.value = false
                                        }
                                    }
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                }
                            }
                    }
                }
            }
            chatReady.complete(Unit)
        }
        syncMessages()
        markAsRead()

        // Acknowledge messages that arrive while the chat is already open. markAsRead() used to run
        // only here in init and on ON_RESUME, so a message received while the reader was sitting in
        // the conversation produced no receipt at all - the sender's ticks stayed grey until the
        // reader backgrounded the app or backed out and re-entered, which is what made read
        // receipts look like they were not real time.
        //
        // Collects the messages flow rather than the raw WebSocket stream so it also covers
        // messages that arrive through the syncMessages() REST fallback after the socket had
        // dropped. Combined with isScreenVisible so that a message received while the app was in
        // the background is acknowledged the moment the user actually returns to it.
        viewModelScope.launch {
            val meId = tokenManager.userId.firstOrNull() ?: 0L
            combine(messages, isScreenVisible) { list, visible -> list to visible }
                .collect { (list, visible) ->
                    if (!visible) return@collect
                    // Negative ids are locally-created outgoing messages awaiting a server id, so
                    // an incoming message always has a real one.
                    val incoming = list.filter { it.senderId != meId && it.id > 0 }
                    val newestIncoming = incoming.maxOfOrNull { it.id } ?: return@collect
                    // Changes when a message is added *or* when one of them is edited, which the
                    // id high-water mark alone cannot see. See lastAcknowledgedIncomingRevision.
                    val revision = incoming.fold(7) { acc, message ->
                        acc * 31 + message.id.hashCode() * 31 + (message.messageText?.hashCode() ?: 0)
                    }
                    if (newestIncoming > lastAcknowledgedIncomingId ||
                        revision != lastAcknowledgedIncomingRevision
                    ) {
                        lastAcknowledgedIncomingId = maxOf(lastAcknowledgedIncomingId, newestIncoming)
                        lastAcknowledgedIncomingRevision = revision
                        markAsRead()
                    }
                }
        }

        // Refill the open conversation as soon as the connection comes back.
        //
        // ChatRepositoryImpl re-syncs the chat *list* on reconnect, but the messages of whichever
        // conversation is on screen are fetched by chat id and are not covered by that. Without
        // this, a chat opened while the backend was still booting stayed empty (or missing the
        // newest messages) until the user backed out and came in again - the in-conversation half of
        // the same "I have to log in again" symptom.
        //
        // drop(1) discards the current value on subscription so this only reacts to genuine
        // transitions: init already calls syncMessages() once, and re-running it for whatever state
        // the socket happened to be in when the screen opened would just duplicate that request.
        viewModelScope.launch {
            chatRepository.observeWebSocketConnection()
                .distinctUntilChanged()
                .drop(1)
                .filter { it }
                .collect {
                    Log.d("ChatViewModel", "WebSocket reconnected - resyncing messages for chat $chatId")
                    syncMessages()
                }
        }

        // Keep the header's online/offline status live. Previously _otherUserStatus was only
        // ever set once (the snapshot read above), so a USER_STATUS update arriving over the
        // WebSocket while this chat screen was already open wouldn't be reflected until the
        // user backed out and reopened the chat.
        if (chatId > 0) {
            viewModelScope.launch {
                chatDao.getChatByIdFlow(chatId)
                    .flowOn(Dispatchers.IO)
                    .collect { chat ->
                        if (chat != null && !chat.isGroup) {
                            _otherUserStatus.value = chat.otherStatus ?: "OFFLINE"
                            _otherUserProfilePictureUrl.value = chat.otherProfilePictureUrl
                            _otherUserUsername.value = chat.otherUsername ?: ""
                            _otherUserBio.value = chat.otherBio
                            _otherUserDisplayName.value = chat.otherDisplayName ?: ""
                        }
                    }
            }
        }
    }

    fun syncMessages() {
        // Also re-verifies the WebSocket connection - the OS can silently drop it while the app
        // is backgrounded/the screen is locked, and reconnecting is idempotent (see
        // WebSocketClient's isConnecting/connectionStatus guard) so it's safe to call on every
        // resume regardless of current state.
        chatRepository.connectWebSocket()
        if (historySync?.isActive == true) return
        historySync = viewModelScope.launch {
            chatRepository.loadOlderMessages(chatId, 0).onSuccess { more ->
                // Once older pages have been exhausted, a resume must not re-enable them.
                if (historyPage == 1) _hasOlder.value = more
            }
        }
    }

    fun markAsRead() {
        viewModelScope.launch {
            chatRepository.markChatAsRead(chatId)
        }
    }

    /** Called from the screen's ON_RESUME - see isScreenVisible. */
    fun onScreenVisible() {
        isScreenVisible.value = true
    }

    /** Called from the screen's ON_PAUSE and on disposal - see isScreenVisible. */
    fun onScreenHidden() {
        isScreenVisible.value = false
    }

    fun sendMessage(text: String, type: String = "TEXT") {
        if (text.isBlank() || isBlocked.value) return
        viewModelScope.launch {
            // Wait (briefly) for chat metadata to finish loading so recipientId is populated -
            // otherwise the message is saved but never delivered live to the other person.
            withTimeoutOrNull(3000) { chatReady.await() }
            val recipientId = otherUserId
            chatRepository.sendMessage(
                recipientId = recipientId,
                chatId = chatId,
                text = text,
                type = type
            ).onFailure { _errorMessage.value = "Message couldn't send. It will retry when connected." }
        }
    }

    fun sendMediaMessage(context: Context, uri: Uri, fileName: String, mimeType: String,
                         type: String, caption: String, onQueued: () -> Unit = {}) {
        if (isBlocked.value || _sendingMedia.value) return
        _sendingMedia.value = true
        _mediaSendStatus.value = "Preparing attachment…"
        viewModelScope.launch {
            try {
                withTimeoutOrNull(3000) { chatReady.await() }
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { com.messaging.util.readAttachment(it) }
                        ?: error("Couldn't read this attachment")
                }
                _mediaSendStatus.value = "Connecting to upload…"
                val uploaded = chatRepository.uploadAttachment(bytes, fileName, mimeType) { percent ->
                    _mediaSendStatus.value = if (percent < 100) "Uploading $percent%" else "Waiting for server to save attachment…"
                }.getOrThrow()
                _mediaSendStatus.value = "Sending message…"
                val path = uploaded["filePath"] as? String ?: error("Upload returned no attachment")
                val result = chatRepository.sendMessage(otherUserId, chatId, caption.trim(), type, path,
                    fileName, mimeType, (uploaded["fileSize"] as? Number)?.toLong() ?: bytes.size.toLong())
                onQueued()
                result.onFailure { _errorMessage.value = "Message couldn't send. It will retry when connected." }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _errorMessage.value = e.message ?: "Upload failed. Your attachment is still selected." }
            finally { _sendingMedia.value = false; _mediaSendStatus.value = "" }
        }
    }

    fun sendTypingState(isTyping: Boolean) {
        if (isBlocked.value) return
        val recipientId = otherUserId ?: return
        viewModelScope.launch {
            val wsMessage = WebSocketMessage(
                type = "TYPING",
                recipientId = recipientId,
                chatId = chatId,
                payload = mapOf("isTyping" to isTyping)
            )
            webSocketClient.sendMessage(wsMessage)
        }
    }

    fun editMessage(messageId: Long, newText: String) {
        viewModelScope.launch {
            chatRepository.editMessage(messageId, newText).onFailure { _errorMessage.value = it.message }
        }
    }

    fun deleteMessage(messageId: Long, deleteForEveryone: Boolean = false) {
        viewModelScope.launch {
            if (deleteForEveryone) {
                chatRepository.deleteMessage(messageId).onFailure { _errorMessage.value = it.message }
            } else withContext(Dispatchers.IO) {
                if (messageId < 0) messageDao.deleteMessageById(messageId)
                else messageDao.hideMessage(messageId)
            }
        }
    }

    fun addGroupMembers(userIds: List<Long>) {
        if (chatId >= 0 || userIds.isEmpty()) return
        viewModelScope.launch {
            chatRepository.addGroupMembers(-chatId, userIds)
                .onSuccess { chatRepository.getGroupDetails(-chatId).onSuccess { _groupDetails.value = it } }
        }
    }

    fun removeGroupMember(userId: Long) {
        if (chatId >= 0) return
        viewModelScope.launch {
            chatRepository.removeGroupMember(-chatId, userId)
                .onSuccess { chatRepository.getGroupDetails(-chatId).onSuccess { _groupDetails.value = it } }
        }
    }

    fun addReaction(messageId: Long, reaction: String) {
        viewModelScope.launch {
            chatRepository.addReaction(messageId, reaction)
        }
    }

    fun removeReaction(messageId: Long) {
        viewModelScope.launch {
            chatRepository.removeReaction(messageId)
        }
    }

    fun toggleReaction(messageId: Long, reaction: String) {
        viewModelScope.launch {
            chatRepository.toggleReaction(messageId, reaction).onFailure { _errorMessage.value = it.message }
        }
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _searchResults = MutableStateFlow<List<Message>>(emptyList())
    val searchResults: StateFlow<List<Message>> = _searchResults

    private val _isBlocked = MutableStateFlow(false)
    val isBlocked: StateFlow<Boolean> = _isBlocked

    /**
     * ContactInfoScreen has its own separate ViewModel and its own separate isBlocked state -
     * toggling block/unblock there never touched this ViewModel's _isBlocked at all, so
     * navigating back to an already-open ChatScreen kept showing the old block state in the
     * overflow menu (and kept the message input enabled/disabled incorrectly) until the whole
     * screen was recreated from scratch. Call this whenever the chat screen resumes.
     */
    fun refreshBlockStatus() {
        viewModelScope.launch {
            val targetId = otherUserId ?: return@launch
            chatRepository.isUserBlocked(targetId).onSuccess { _isBlocked.value = it }
        }
    }

    fun toggleBlockUser() {
        viewModelScope.launch {
            val targetId = otherUserId ?: return@launch
            val nextValue = !_isBlocked.value
            val result = if (nextValue) {
                chatRepository.blockUser(targetId)
            } else {
                chatRepository.unblockUser(targetId)
            }
            if (result.isSuccess) {
                _isBlocked.value = nextValue
            }
        }
    }

    fun clearChat(onSuccess: (() -> Unit)? = null) {
        viewModelScope.launch {
            val result = chatRepository.clearChat(chatId)
            result.onSuccess {
                chatRepository.syncChats()
                onSuccess?.invoke()
            }.onFailure { _errorMessage.value = it.message ?: "Couldn't update conversation" }
        }
    }

    fun deleteChat(onSuccess: (() -> Unit)? = null) {
        viewModelScope.launch {
            val result = chatRepository.deleteChat(chatId)
            result.onSuccess {
                chatRepository.syncChats()
                onSuccess?.invoke()
            }.onFailure { _errorMessage.value = it.message ?: "Couldn't update conversation" }
        }
    }

    fun searchMessages(query: String) {
        _searchQuery.value = query
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            return
        }
        viewModelScope.launch {
            chatRepository.searchMessages(query)
                .onSuccess {
                    _searchResults.value = it
                }
        }
    }
}