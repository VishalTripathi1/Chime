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
        if (clean.startsWith("https://")) {
            require(isBackendUrl(clean)) { "Untrusted attachment address" }
            return clean
        }
        require(!clean.contains("://") && !clean.startsWith("//")) { "Invalid attachment address" }
        return Constants.ATTACHMENT_BASE_URL + "/" + clean.removePrefix("/").removePrefix("api/")
    }

    fun isBackendUrl(address: String): Boolean = runCatching {
        val target = java.net.URI(address)
        val backend = java.net.URI(Constants.BASE_URL)
        target.scheme == backend.scheme && target.host == backend.host && target.port == backend.port && target.path.startsWith(backend.path)
    }.getOrDefault(false)

    fun mime(type: String?, name: String?): String {
        // Providers sometimes label Office files as ZIP or generic binary data.
        val spreadsheetType = when (name.orEmpty().substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)) {
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "csv" -> "text/csv"
            else -> null
        }
        return spreadsheetType ?: type?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)
            ?.takeIf { it.contains('/') && it != "application/octet-stream" }
            ?: URLConnection.guessContentTypeFromName(name.orEmpty()) ?: "application/octet-stream"
    }

    fun error(code: Int): String = when (code) {
        404, 410 -> "This file is no longer on the server. Ask the sender to send it again."
        401, 403 -> "You don't have access to this file. Sign in again and retry."
        else -> "Couldn't download this file (HTTP $code). Please retry."
    }

    suspend fun download(context: Context, address: String, name: String, accessToken: String? = null, client: okhttp3.OkHttpClient = okhttp3.OkHttpClient()): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256").digest((address + "|" + accessToken.orEmpty()).toByteArray()).joinToString("") { "%02x".format(it) }
        val safeName = name.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._-]"), "_").takeLast(100).ifBlank { "attachment" }
        val target = File(dir, "${hash}_$safeName")
        if (target.isFile && target.length() > 0) return@withContext target
        val temporary = File.createTempFile("download-", ".part", dir)
        val call = client.newCall(okhttp3.Request.Builder().url(address).build())
        try {
            call.execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException(error(response.code))
            val body = response.body ?: throw java.io.IOException("The downloaded file is empty")
            if (body.contentType()?.toString()?.startsWith("text/html") == true) throw java.io.IOException("Server is starting. Please retry shortly.")
            body.byteStream().use { input -> temporary.outputStream().use { output ->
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
                if (body.contentLength() >= 0 && total != body.contentLength()) throw java.io.IOException("Download was interrupted. Please retry.")
            } }
            }
            if (!temporary.renameTo(target)) throw java.io.IOException("Couldn't save the downloaded file")
            target
        } finally {
            call.cancel()
            temporary.delete()
        }
    }
}
