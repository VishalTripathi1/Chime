package com.messaging.util

import org.junit.Assert.*
import org.junit.Test

class AttachmentReaderTest {
    @Test fun acceptsFilesAtTheLimit() {
        val bytes = ByteArray(20) { it.toByte() }
        assertArrayEquals(bytes, readAttachment(bytes.inputStream(), 20))
    }
    @Test fun rejectsOversizedFilesBeforeUploading() {
        assertThrows(IllegalArgumentException::class.java) { readAttachment(ByteArray(21).inputStream(), 20) }
    }
    @Test fun rejectsEmptyFiles() {
        assertThrows(IllegalArgumentException::class.java) { readAttachment(byteArrayOf().inputStream()) }
    }
}
