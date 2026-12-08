package com.messaging.util

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.security.MessageDigest

object AttachmentFiles {
    fun url(path: String): String {
        val clean = path.trim()
        require(clean.isNotEmpty()) { "Attachment has no download address" }
        if (clean.startsWith("https://")) return clean
        require(!clean.contains("://") && !clean.startsWith("//")) { "Invalid attachment address" }
        return Constants.ATTACHMENT_BASE_URL + "/" + clean.removePrefix("/").removePrefix("api/")
    }

    fun mime(type: String?, name: String?): String = type?.takeIf { it.contains('/') && it != "application/octet-stream" }
        ?: URLConnection.guessContentTypeFromName(name.orEmpty()) ?: "application/octet-stream"

    fun error(code: Int): String = when (code) {
        404, 410 -> "This file is no longer on the server. Ask the sender to send it again."
        401, 403 -> "You don't have access to this file. Sign in again and retry."
        else -> "Couldn't download this file (HTTP $code). Please retry."
    }

    suspend fun download(context: Context, address: String, name: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).joinToString("") { "%02x".format(it) }
        val safeName = name.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(100).ifBlank { "attachment" }
        val target = File(dir, "${hash}_$safeName")
        if (target.isFile && target.length() > 0) return@withContext target
        val temporary = File.createTempFile("download-", ".part", dir)
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 150_000
            connection.readTimeout = 60_000
            if (connection.responseCode !in 200..299) throw java.io.IOException(error(connection.responseCode))
            if (connection.contentType?.startsWith("text/html") == true) throw java.io.IOException("Server is starting. Please retry shortly.")
            connection.inputStream.use { input -> temporary.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 50L * 1024 * 1024) throw java.io.IOException("File exceeds the 50 MB download limit")
                    output.write(buffer, 0, count)
                }
                if (total == 0L) throw java.io.IOException("The downloaded file is empty")
                if (connection.contentLengthLong >= 0 && total != connection.contentLengthLong) throw java.io.IOException("Download was interrupted. Please retry.")
            } }
            if (!temporary.renameTo(target)) throw java.io.IOException("Couldn't save the downloaded file")
            target
        } finally {
            connection.disconnect()
            temporary.delete()
        }
    }
}
