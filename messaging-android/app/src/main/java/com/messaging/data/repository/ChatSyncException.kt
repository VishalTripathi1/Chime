package com.messaging.data.repository

class ChatSyncException(val endpoint: String, val statusCode: Int) : Exception(
    when (statusCode) {
        401 -> "Your session was rejected (HTTP 401). Please sign in again."
        403 -> "$endpoint access was denied (HTTP 403)."
        in 500..599 -> "$endpoint is unavailable on the server (HTTP $statusCode). Please retry shortly."
        else -> "$endpoint couldn't load (HTTP $statusCode)."
    }
)

fun conversationSyncError(error: Throwable): String = when (error) {
    is ChatSyncException -> error.message.orEmpty()
    is java.net.UnknownHostException -> "Can't reach the server. Check your internet connection or DNS."
    is java.net.SocketTimeoutException -> "The server took too long to respond. Please retry shortly."
    is javax.net.ssl.SSLException -> "A secure connection failed. Check your device's date and network."
    is java.io.IOException -> "Connection interrupted. Check your network and try again."
    else -> "Couldn't read conversations (${error.javaClass.simpleName}). Please report this error."
}
