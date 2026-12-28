package dev.sonora.player.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** The server answered a range request with the whole body, so the caller must download sequentially. */
class RangeIgnoredException : IOException("Server ignored the Range header")

/**
 * Fetches a file of known size as ranges over several connections at once. A dropped range resumes
 * from the last byte written. [abort] unblocks the other connections when one gives up.
 */
suspend fun downloadInParallel(
    target: File,
    totalSize: Long,
    chunkSize: Long = 512L * 1024,
    connections: Int = 4,
    attempts: Int = 4,
    retryDelayMs: Long = 500,
    fetch: (start: Long, end: Long) -> InputStream,
    abort: () -> Unit,
    onProgress: (Long) -> Unit,
) {
    require(totalSize > 0 && chunkSize > 0 && connections > 0 && attempts > 0)
    val nextStart = AtomicLong()
    val written = AtomicLong()
    RandomAccessFile(target, "rw").use { file ->
        file.setLength(totalSize)
        coroutineScope {
            repeat(connections) {
                launch(Dispatchers.IO) {
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val start = nextStart.getAndAdd(chunkSize)
                        if (start >= totalSize) return@launch
                        val end = minOf(start + chunkSize, totalSize) - 1
                        var position = start
                        var failures = 0
                        while (position <= end) {
                            ensureActive()
                            try {
                                fetch(position, end).use { input ->
                                    while (position <= end) {
                                        ensureActive()
                                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), end - position + 1).toInt())
                                        if (read < 0) throw IOException("Range ended early")
                                        val bytes = ByteBuffer.wrap(buffer, 0, read)
                                        while (bytes.hasRemaining()) position += file.channel.write(bytes, position)
                                        onProgress(written.addAndGet(read.toLong()))
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: IOException) {
                                ensureActive()
                                if (e is RangeIgnoredException || ++failures >= attempts) {
                                    abort()
                                    throw e
                                }
                                delay(retryDelayMs * failures)
                            }
                        }
                    }
                }
            }
        }
        file.fd.sync()
    }
}
