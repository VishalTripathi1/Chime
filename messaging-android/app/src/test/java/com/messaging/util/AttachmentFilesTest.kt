package com.messaging.util

import android.content.Context
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.*

class AttachmentFilesTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun normalizesApiPathsAndInfersMime() {
        val expected = Constants.ATTACHMENT_BASE_URL + "/v1/attachments/download/test.jpg"
        assertEquals(expected, AttachmentFiles.url("/v1/attachments/download/test.jpg"))
        assertEquals(expected, AttachmentFiles.url("/api/v1/attachments/download/test.jpg"))
        assertEquals(expected, AttachmentFiles.url(expected))
        assertEquals("image/jpeg", AttachmentFiles.mime("application/octet-stream", "photo.jpg"))
        assertTrue(runCatching { AttachmentFiles.url("file:///private/file") }.isFailure)
    }
    @Test fun spreadsheetTypesWorkWithGenericAndIncorrectProviderMetadata() {
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", AttachmentFiles.mime("application/zip", "Report.XLSX"))
        assertEquals("application/vnd.ms-excel", AttachmentFiles.mime(null, "report.xls"))
        assertEquals("text/csv", AttachmentFiles.mime("text/plain", "report.csv"))
    }
    @Test fun downloadsRealBytesCachesThemAndDoesNotSaveErrorPages() = runBlocking<Unit> {
        val context = mock<Context>()
        whenever(context.cacheDir).thenReturn(folder.root)
        val server = ServerSocket(0)
        var hits = 0
        val worker = thread(isDaemon = true) {
            repeat(3) {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    val request = reader.readLine()
                    while (!reader.readLine().isNullOrEmpty()) { }
                    val good = request.contains("/good")
                    if (good) hits++
                    val body = if (good) "attachment bytes" else ""
                    val status = if (good) "200 OK" else "404 Not Found"
                    socket.getOutputStream().write(("HTTP/1.1 $status\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body").toByteArray())
                }
            }
        }
        try {
            val base = "http://127.0.0.1:${server.localPort}"
            val saved = AttachmentFiles.download(context, "$base/good", "file.txt")
            assertEquals("attachment bytes", saved.readText())
            assertEquals(saved, AttachmentFiles.download(context, "$base/good", "file.txt"))
            assertEquals(1, hits)
            val anotherSession = AttachmentFiles.download(context, "$base/good", "file.txt", "other-session")
            assertNotEquals(saved, anotherSession)
            assertEquals(2, hits)
            val failure = runCatching { AttachmentFiles.download(context, "$base/missing", "lost.jpg") }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("send it again"))
            assertFalse(folder.root.walk().any { it.extension == "part" })
        } finally { server.close(); worker.join(1000) }
    }
}
