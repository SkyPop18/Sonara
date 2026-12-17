package com.ozyern.exhale.desktop.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

internal object AudioTransfer {
    private const val MIN_PART = 512L * 1024
    private val requests = Semaphore(6)
    private val rangeHeader = Regex("""bytes (\d+)-(\d+)/(\d+)""")
    private class UnsupportedRange : IOException()

    suspend fun save(client: OkHttpClient, request: Request, file: File) = withContext(Dispatchers.IO) {
        val url = request.url
        val length = url.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 }
        val source = request.newBuilder().header("Accept-Encoding", "identity").build()
        // MediaProxy walks its stream sequentially. Independent seeks there would re-fetch earlier bytes.
        if (url.host !in setOf("127.0.0.1", "localhost", "::1") && length != null && length >= MIN_PART * 3) {
            try {
                coroutineScope {
                    (0L..2L).map { part ->
                        async {
                            val start = length * part / 3
                            val end = length * (part + 1) / 3 - 1
                            val range = source.newBuilder().header("Range", "bytes=$start-$end").build()
                            requests.withPermit {
                                client.newCall(range).execute().use { response ->
                                    if (response.code == 429 || response.code >= 500) throw IOException("HTTP ${response.code}")
                                    if (response.code != 206 || response.header("Content-Range") != "bytes $start-$end/$length") {
                                        throw UnsupportedRange()
                                    }
                                    write(response, file, start, end - start + 1)
                                }
                            }
                        }
                    }.awaitAll()
                }
                if (file.length() != length) throw IOException("Incomplete download")
                return@withContext
            } catch (_: UnsupportedRange) {
                // All writers have stopped. Start over if this server only serves complete files.
                currentCoroutineContext().ensureActive()
            }
        }
        requests.withPermit {
            client.newCall(source).execute().use { response ->
                val expected = when (response.code) {
                    200 -> length ?: response.body.contentLength()
                    206 -> {
                        val fields = rangeHeader.matchEntire(response.header("Content-Range").orEmpty())?.groupValues
                        val total = fields?.get(3)?.toLongOrNull()
                        if (total == null || fields[1] != "0" || fields[2].toLongOrNull() != total - 1 ||
                            (length != null && length != total)) throw IOException("Incomplete response")
                        total
                    }
                    else -> throw IOException("HTTP ${response.code}")
                }
                RandomAccessFile(file, "rw").use { it.setLength(0) }
                write(response, file, 0, expected)
            }
        }
    }

    private suspend fun write(response: Response, file: File, start: Long, expected: Long) {
        val context = currentCoroutineContext()
        val buffer = ByteArray(128 * 1024)
        val input = response.body.byteStream()
        RandomAccessFile(file, "rw").use { output ->
            output.seek(start)
            var received = 0L
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                received += count
                if (expected >= 0 && received > expected) throw IOException("Unexpected audio length")
                output.write(buffer, 0, count)
            }
            if (received == 0L || (expected >= 0 && received != expected)) throw IOException("Incomplete download")
        }
    }
}
