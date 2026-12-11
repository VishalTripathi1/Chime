package com.messaging.util

import okhttp3.MediaType.Companion.toMediaType
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class UploadBodyTest {
    @Test fun uploadPreservesBytesAndReportsProgressOnEachAttempt() {
        val bytes = ByteArray(32769) { (it % 256).toByte() }
        val updates = mutableListOf<Int>()
        val body = UploadBody(bytes, "application/octet-stream".toMediaType(), updates::add)
        repeat(2) {
            updates.clear()
            val sink = Buffer()
            body.writeTo(sink)
            assertArrayEquals(bytes, sink.readByteArray())
            assertEquals(0, updates.first())
            assertEquals(100, updates.last())
            assertTrue(updates.zipWithNext().all { (a, b) -> b > a })
            assertEquals(bytes.size.toLong(), body.contentLength())
        }
    }
}
