package com.messaging.data.repository

import com.google.gson.Gson
import com.messaging.data.datasource.local.*
import com.messaging.data.datasource.remote.*
import com.messaging.data.model.WebSocketMessage
import com.messaging.util.TokenManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*
import retrofit2.Response

class MessageActionsTest {
    private val api = mock<ChatApiService>()
    private val chats = mock<ChatDao>()
    private val messages = mock<MessageDao>()
    private val socket = mock<WebSocketClient>()
    private val tokens = mock<TokenManager>()
    private lateinit var repository: ChatRepositoryImpl
    private val stored = MessageEntity(5, 1, null, 2, "sender", "original", "TEXT", false, false, 1000, "READ")

    @Before fun setup() {
        whenever(socket.incomingMessages).thenReturn(MutableSharedFlow<WebSocketMessage>())
        whenever(socket.connectionStatus).thenReturn(MutableStateFlow(false))
        whenever(tokens.userId).thenReturn(flowOf(2L))
        whenever(messages.getMessageById(5)).thenReturn(stored)
        repository = ChatRepositoryImpl(api, chats, messages, socket, tokens, Gson())
    }

    @Test fun rejectedEditDoesNotOverwriteLocalMessage() = runBlocking<Unit> {
        whenever(api.editMessage(5, "edited")).thenReturn(Response.error(403, "denied".toResponseBody()))
        assertTrue(repository.editMessage(5, "edited").isFailure)
        verify(messages, never()).insertMessage(any())
        verifyNoInteractions(chats)
    }

    @Test fun failedDeleteDoesNotPretendMessageWasDeleted() = runBlocking<Unit> {
        whenever(api.deleteMessage(5)).thenReturn(Response.error(500, "failure".toResponseBody()))
        assertTrue(repository.deleteMessage(5).isFailure)
        verify(messages, never()).markMessageAsDeleted(any())
        verify(messages, never()).insertMessage(any())
        verifyNoInteractions(chats)
    }

    @Test fun leavingGroupClearsItsCacheOnlyAfterServerConfirms() = runBlocking<Unit> {
        whenever(api.removeGroupMember(7, 2)).thenReturn(Response.error(500, "failure".toResponseBody()))
        assertTrue(repository.removeGroupMember(7, 2).isFailure)
        verify(messages, never()).deleteMessagesForGroup(any())
        whenever(api.removeGroupMember(7, 2)).thenReturn(Response.success(Unit))
        assertTrue(repository.removeGroupMember(7, 2).isSuccess)
        verify(messages).deleteMessagesForGroup(7)
        verify(chats).deleteChat(-7)
    }

    @Test fun olderGroupHistoryUsesTheGroupRouteAndStopsAtEmptyPage() = runBlocking<Unit> {
        whenever(api.getGroupMessages(7, 2, 100)).thenReturn(Response.success(emptyList()))
        assertEquals(false, repository.loadOlderMessages(-7, 2).getOrThrow())
        verify(api).getGroupMessages(7, 2, 100)
        verify(api, never()).getChatMessages(any(), any(), any())
    }
    @Test fun failedReactionDoesNotChangeLocalMessage() = runBlocking<Unit> {
        whenever(api.addReaction(5, "👍")).thenReturn(Response.error(500, "failure".toResponseBody()))
        assertTrue(repository.addReaction(5, "👍").isFailure)
        whenever(api.removeReaction(5)).thenReturn(Response.error(500, "failure".toResponseBody()))
        assertTrue(repository.removeReaction(5).isFailure)
        verify(messages, never()).insertMessage(any())
    }
    @Test fun groupDeletionClearsLocalDataOnlyAfterServerSuccess() = runBlocking<Unit> {
        whenever(api.deleteGroup(7)).thenReturn(Response.error(403, "denied".toResponseBody()))
        assertTrue(repository.deleteGroup(7).isFailure)
        verifyNoInteractions(chats)
        verify(messages, never()).deleteMessagesForGroup(any())
        whenever(api.deleteGroup(7)).thenReturn(Response.success(Unit))
        assertTrue(repository.deleteGroup(7).isSuccess)
        verify(messages).deleteMessagesForGroup(7)
        verify(chats).deleteChat(-7)
    }

    @Test fun deleteGroupForMeUsesOnlyPersonalChatDeletion() = runBlocking<Unit> {
        whenever(api.deleteChat(-7)).thenReturn(Response.success(Unit))
        assertTrue(repository.deleteChat(-7).isSuccess)
        verify(api, never()).deleteGroup(any())
        verify(messages).deleteMessagesForGroup(7)
        verify(chats).deleteChat(-7)
    }
}
