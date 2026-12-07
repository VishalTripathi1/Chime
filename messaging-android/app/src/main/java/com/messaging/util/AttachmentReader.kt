package com.messaging.util

import java.io.InputStream
import java.io.ByteArrayOutputStream

fun readAttachment(input: InputStream, limit: Int = 10 * 1024 * 1024): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size() + count <= limit) { "Choose an attachment smaller than 10 MB" }
        output.write(buffer, 0, count)
    }
    require(output.size() > 0) { "The selected file is empty" }
    return output.toByteArray()
}
