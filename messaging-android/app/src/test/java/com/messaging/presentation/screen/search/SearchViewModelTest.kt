package com.messaging.presentation.screen.search

import com.messaging.domain.repository.ChatRepository
import com.messaging.domain.repository.UserRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.mockito.kotlin.*

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val chats = mock<ChatRepository>()
    private val users = mock<UserRepository>()

    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun rapidTypingOnlySearchesFinalQuery() = runTest(dispatcher) {
        whenever(chats.getContacts()).thenReturn(Result.success(emptyList()))
        whenever(chats.searchContacts("alice")).thenReturn(Result.success(emptyList()))
        val model = SearchViewModel(chats, users)
        runCurrent()
        model.searchContacts("a")
        advanceTimeBy(100)
        model.searchContacts("ali")
        advanceTimeBy(100)
        model.searchContacts("alice")
        advanceUntilIdle()
        verify(chats, never()).searchContacts("a")
        verify(chats, never()).searchContacts("ali")
        verify(chats).searchContacts("alice")
        assertFalse(model.isLoading.value)
    }

    @Test fun cancelledSlowRequestCannotReplaceNewerSearchState() = runTest(dispatcher) {
        whenever(chats.getContacts()).thenReturn(Result.success(emptyList()))
        whenever(chats.searchContacts("old")).doSuspendableAnswer {
            withContext(NonCancellable) { delay(1000) }
            Result.failure(IllegalStateException("stale error"))
        }
        whenever(chats.searchContacts("new")).thenReturn(Result.success(emptyList()))
        val model = SearchViewModel(chats, users)
        runCurrent()
        model.searchContacts("old")
        advanceTimeBy(350)
        model.searchContacts("new")
        advanceUntilIdle()
        assertNull(model.errorMessage.value)
        assertFalse(model.isLoading.value)
    }
}
