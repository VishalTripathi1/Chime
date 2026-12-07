package com.messaging.presentation.screen.chat

import com.messaging.data.datasource.remote.WebSocketClient
import com.messaging.data.repository.ChatSyncException
import com.messaging.domain.repository.ChatRepository
import com.messaging.util.TokenManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.mockito.kotlin.*

@OptIn(ExperimentalCoroutinesApi::class)
class ChatListViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repository = mock<ChatRepository>()
    private val socket = mock<WebSocketClient>()
    private val tokens = mock<TokenManager>()

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        whenever(repository.getChatsFlow()).thenReturn(flowOf(emptyList()))
        whenever(repository.observeWebSocketConnection()).thenReturn(flowOf(true))
        whenever(socket.connectionError).thenReturn(MutableStateFlow(null))
        whenever(tokens.userId).thenReturn(flowOf(1L))
    }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun dismissedErrorStaysDismissedDuringAutomaticRefreshButManualRetryCanReportIt() = runTest(dispatcher) {
        whenever(repository.syncChats()).thenReturn(Result.failure(ChatSyncException("Groups", 500)))
        val model = ChatListViewModel(repository, socket, tokens)
        runCurrent()
        assertNotNull(model.errorMessage.value)
        model.clearError()
        model.syncChats()
        runCurrent()
        assertNull(model.errorMessage.value)
        model.syncChats(userInitiated = true)
        runCurrent()
        assertNotNull(model.errorMessage.value)
    }

    @Test fun recoveryAllowsReportingANewFailure() = runTest(dispatcher) {
        whenever(repository.syncChats()).thenReturn(Result.failure(ChatSyncException("Groups", 500)))
        val model = ChatListViewModel(repository, socket, tokens)
        runCurrent()
        model.clearError()
        whenever(repository.syncChats()).thenReturn(Result.success(Unit))
        model.syncChats()
        runCurrent()
        whenever(repository.syncChats()).thenReturn(Result.failure(ChatSyncException("Groups", 500)))
        model.syncChats()
        runCurrent()
        assertNotNull(model.errorMessage.value)
    }
}
