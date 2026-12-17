package com.ozyern.exhale.desktop.player

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempFile

class AudioTransferTest {
    private val bytes = ByteArray(3 * 1024 * 1024 + 7) { (it % 251).toByte() }
    private val active = AtomicInteger()
    private val peak = AtomicInteger()
    private val full = AtomicInteger()

    private fun transfer(mode: String, host: String = "audio.example") {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val range = request.header("Range")?.substringAfter("=")?.split("-")
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("audio")
            if (range == null || mode == "ignore") {
                full.incrementAndGet()
                response.code(200).body(bytes.toResponseBody()).build()
            } else {
                val (start, end) = range.map(String::toInt)
                peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                Thread.sleep(60)
                active.decrementAndGet()
                val data = bytes.copyOfRange(start, if (mode == "short") end else end + 1)
                val offset = if (mode == "wrong") start + 1 else start
                response.code(206).header("Content-Range", "bytes $offset-$end/${bytes.size}")
                    .body(data.toResponseBody()).build()
            }
        }.build()
        val file = createTempFile().toFile()
        try {
            val request = Request.Builder().url("https://$host/audio?clen=${bytes.size}").build()
            runBlocking { AudioTransfer.save(client, request, file) }
            assertArrayEquals(bytes, file.readBytes())
        } finally {
            file.delete()
        }
    }

    @Test fun parallelPartsMatchOriginal() {
        transfer("ok")
        assertEquals(3, peak.get())
        assertEquals(0, full.get())
    }

    @Test fun ignoresRangeAndRestartsCleanly() {
        transfer("ignore")
        assertTrue(full.get() >= 2)
    }

    @Test fun badOffsetsUseWholeFile() {
        transfer("wrong")
        assertEquals(1, full.get())
    }

    @Test fun truncatedPartFails() {
        assertThrows(IOException::class.java) { transfer("short") }
    }

    @Test fun localProxyStaysSequential() {
        transfer("ok", "127.0.0.1")
        assertEquals(1, full.get())
        assertEquals(0, peak.get())
    }
}
