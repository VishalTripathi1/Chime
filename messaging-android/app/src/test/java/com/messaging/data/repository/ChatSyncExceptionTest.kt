package com.messaging.data.repository

import org.junit.Assert.*
import org.junit.Test

class ChatSyncExceptionTest {
    @Test fun serverFailureNamesTheFailedEndpointAndStatus() {
        val message = conversationSyncError(ChatSyncException("Groups", 500))
        assertTrue(message.contains("Groups"))
        assertTrue(message.contains("HTTP 500"))
    }

    @Test fun authenticationAndNetworkFailuresHaveDifferentRecoveryInstructions() {
        assertTrue(conversationSyncError(ChatSyncException("Conversations", 401)).contains("sign in"))
        assertTrue(conversationSyncError(java.net.UnknownHostException()).contains("DNS"))
    }
}
