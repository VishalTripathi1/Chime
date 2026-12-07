package com.messaging.data.repository

import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class PaginationTest {
    @Test fun includesConversationsBeyondFirstPage() = runTest {
        val pages = mutableListOf<Int>()
        val result = fetchAllPages { page ->
            pages += page
            Response.success(if (page == 0) (1..100).toList() else listOf(101))
        }
        assertEquals(listOf(0, 1), pages)
        assertEquals((1..101).toList(), result.body())
    }

    @Test fun failedLaterPageDoesNotBecomeSuccessfulPartialSnapshot() = runTest {
        val result = fetchAllPages { page ->
            if (page == 0) Response.success((1..100).toList())
            else Response.error(503, "unavailable".toResponseBody())
        }
        assertFalse(result.isSuccessful)
        assertNull(result.body())
    }
}
