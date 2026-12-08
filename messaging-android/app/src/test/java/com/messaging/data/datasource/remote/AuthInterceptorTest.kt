package com.messaging.data.datasource.remote

import com.messaging.util.TokenManager
import kotlinx.coroutines.flow.flowOf
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class AuthInterceptorTest {
    @Test fun replacesOldAuthorizationInsteadOfSendingTwoTokens() {
        val manager = mock<TokenManager>()
        whenever(manager.accessToken).thenReturn(flowOf("current-token"))
        val chain = mock<Interceptor.Chain>()
        val request = Request.Builder().url(com.messaging.util.Constants.BASE_URL + "ws")
            .header("Authorization", "Bearer stale-token").build()
        whenever(chain.request()).thenReturn(request)
        whenever(chain.proceed(any())).thenAnswer {
            val sent = it.getArgument<Request>(0)
            assertEquals(listOf("Bearer current-token"), sent.headers.values("Authorization"))
            Response.Builder().request(sent).protocol(Protocol.HTTP_1_1).code(200).message("OK").build()
        }
        assertEquals(200, AuthInterceptor(manager).intercept(chain).code)
    }
    @Test fun neverSendsAccountTokenToAnExternalHost() {
        val manager = mock<TokenManager>()
        whenever(manager.accessToken).thenReturn(flowOf("private-token"))
        val chain = mock<Interceptor.Chain>()
        whenever(chain.request()).thenReturn(Request.Builder().url("https://example.com/photo.jpg").build())
        whenever(chain.proceed(any())).thenAnswer {
            val sent = it.getArgument<Request>(0)
            assertNull(sent.header("Authorization"))
            Response.Builder().request(sent).protocol(Protocol.HTTP_1_1).code(200).message("OK").build()
        }
        AuthInterceptor(manager).intercept(chain)
    }
}
