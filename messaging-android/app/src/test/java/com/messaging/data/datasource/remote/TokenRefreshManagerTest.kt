package com.messaging.data.datasource.remote

import android.util.Log
import com.google.gson.Gson
import com.messaging.util.TokenManager
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.mockito.MockedStatic
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.*

class TokenRefreshManagerTest {
    private lateinit var logging: MockedStatic<Log>
    private val tokens = mock<TokenManager>()
    private val client = mock<OkHttpClient>()
    private val call = mock<Call>()

    @Before fun setup() {
        logging = mockStatic(Log::class.java)
        whenever(tokens.accessToken).thenReturn(flowOf("expired-access"))
        whenever(tokens.refreshToken).thenReturn(flowOf("expired-refresh"))
        whenever(client.newCall(any())).thenReturn(call)
    }
    @After fun teardown() { logging.close() }

    private fun respond(code: Int) {
        whenever(call.execute()).thenReturn(Response.Builder()
            .request(Request.Builder().url("https://example.com/refresh").build())
            .protocol(Protocol.HTTP_1_1).code(code).message("test")
            .body("{}".toResponseBody()).build())
    }

    @Test fun rejectedRefreshRequestsReauthentication() = runBlocking {
        respond(400)
        assertNull(TokenRefreshManager(tokens, client, Gson()).refreshForAccessToken("expired-access"))
        verify(tokens).expireSession("expired-refresh")
        verify(tokens, never()).clearTokens()
    }

    @Test fun serverOutageDoesNotSignTheUserOut() = runBlocking {
        respond(503)
        assertNull(TokenRefreshManager(tokens, client, Gson()).refreshForAccessToken("expired-access"))
        verify(tokens, never()).expireSession(anyOrNull())
    }

    @Test fun timeoutDoesNotSignTheUserOut() = runBlocking {
        whenever(call.execute()).thenThrow(java.net.SocketTimeoutException())
        assertNull(TokenRefreshManager(tokens, client, Gson()).refreshForAccessToken("expired-access"))
        verify(tokens, never()).expireSession(anyOrNull())
    }
}
