package com.messaging.util

import okhttp3.MediaType
import okhttp3.RequestBody
import okio.BufferedSink

/** Reports bytes handed to the HTTP sink, not completion of server-side storage. */
class UploadBody(private val bytes: ByteArray, private val type: MediaType?, private val progress: (Int) -> Unit) : RequestBody() {
    override fun contentType() = type
    override fun contentLength() = bytes.size.toLong()
    override fun writeTo(sink: BufferedSink) {
        progress(0)
        var offset = 0
        var lastPercent = 0
        while (offset < bytes.size) {
            val count = minOf(8192, bytes.size - offset)
            sink.write(bytes, offset, count)
            offset += count
            val percent = (offset.toLong() * 100 / bytes.size).toInt()
            if (percent != lastPercent && percent < 100) { progress(percent); lastPercent = percent }
        }
        sink.flush()
        progress(100)
    }
}
