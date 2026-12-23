package com.lagradost.cloudstream3.utils

import com.lagradost.cloudstream3.InternalAPI
import com.lagradost.cloudstream3.downloadApp
import com.lagradost.cloudstream3.network.buildDownloadClient
import com.lagradost.cloudstream3.utils.downloader.VideoDownloadManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.system.measureTimeMillis

/** A small file server that limits the speed of every connection, like many video hosts do */
private class SlowServer(
    val file: ByteArray,
    val bytesPerSecond: Int? = null,
    val honourRange: Boolean = true,
    /** Cuts the first connections off half way through a part */
    dropFirst: Int = 0,
) {
    private val socket = ServerSocket(0)
    private val drops = AtomicInteger(dropFirst)
    val connections = AtomicInteger(0)
    val url get() = "http://127.0.0.1:${socket.localPort}/video.mp4"

    init {
        thread(isDaemon = true) {
            while (true) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                connections.incrementAndGet()
                thread(isDaemon = true) { runCatching { client.use(::serve) } }
            }
        }
    }

    fun close() = socket.close()

    private fun serve(client: Socket) {
        val input = client.getInputStream().bufferedReader()
        val output = client.getOutputStream()
        while (true) {
            val method = input.readLine()?.substringBefore(" ") ?: return
            var range: String? = null
            while (true) {
                val line = input.readLine() ?: return
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter("bytes=")
            }
            val partial = range != null && honourRange
            val start = if (partial) range!!.substringBefore("-").toInt() else 0
            val end = if (partial) range!!.substringAfter("-").toIntOrNull() ?: (file.size - 1) else file.size - 1
            val length = end - start + 1
            output.write(
                buildString {
                    append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                    append("Content-Length: $length\r\nAccept-Ranges: bytes\r\n")
                    if (partial) append("Content-Range: bytes $start-$end/${file.size}\r\n")
                    append("\r\n")
                }.toByteArray()
            )
            if (method != "HEAD") {
                val drop = length > 1024 && drops.getAndDecrement() > 0
                var sent = 0
                while (sent < length) {
                    val size = minOf(16 * 1024, length - sent)
                    output.write(file, start + sent, size)
                    sent += size
                    bytesPerSecond?.let { Thread.sleep(size * 1000L / it) }
                    if (drop && sent > length / 2) return
                }
            }
            output.flush()
        }
    }
}

@OptIn(InternalAPI::class)
class TurboDownloadTest {
    private val file = Random(1996).nextBytes(12 * 1024 * 1024)
    private val chunk = 1024L * 1024L
    private var server: SlowServer? = null

    @Before
    fun setup() {
        downloadApp.baseClient = buildDownloadClient(OkHttpClient())
    }

    @After
    fun tearDown() {
        server?.close()
    }

    private fun download(server: SlowServer, connections: Int, startByte: Long = 0): Pair<ByteArray, Boolean> =
        runBlocking {
            val out = ByteArray(file.size)
            file.copyInto(out, 0, 0, startByte.toInt())
            val items = VideoDownloadManager.streamLazy(
                url = server.url, headers = emptyMap(), referer = "", startByte = startByte, chuckSize = chunk
            )
            val next = AtomicInteger(0)
            var success = true
            (0 until connections).map {
                launch(Dispatchers.IO) {
                    val buffer = ByteArray(items.bufferSize)
                    while (true) {
                        val index = next.getAndIncrement()
                        if (index >= items.size) return@launch
                        val done = items.resolveSafe(index, buffer = buffer) { response ->
                            response.bytes.copyInto(
                                out, response.startByte.toInt(), 0, response.size.toInt()
                            )
                        }
                        if (!done) success = false
                    }
                }
            }.forEach { it.join() }
            out to success
        }

    @Test
    fun moreConnectionsAreFasterAndConnectionsAreReused() {
        val server = SlowServer(file, bytesPerSecond = 2 * 1024 * 1024).also { server = it }
        val results = listOf(1, 3, 8).associateWith { connections ->
            downloadApp.baseClient = buildDownloadClient(OkHttpClient())
            val before = server.connections.get()
            val time = measureTimeMillis {
                val (bytes, success) = download(server, connections)
                assertTrue(success)
                assertArrayEquals(file, bytes)
            }
            val opened = server.connections.get() - before
            println("TURBO $connections connections: $time ms, $opened sockets opened")
            assertTrue("opened $opened sockets", opened <= connections + 1)
            time
        }
        assertTrue(results.getValue(8) * 3 < results.getValue(1))
    }

    @Test
    fun droppedConnectionsContinueWithoutDamage() {
        val server = SlowServer(file, dropFirst = 6).also { server = it }
        val (bytes, success) = download(server, 8)
        assertTrue(success)
        assertArrayEquals(file, bytes)
    }

    @Test
    fun resumeContinuesFromTheMiddle() {
        val server = SlowServer(file).also { server = it }
        val (bytes, success) = download(server, 8, startByte = 5_000_001)
        assertTrue(success)
        assertArrayEquals(file, bytes)
    }

    @Test
    fun serverThatIgnoresRangesIsRefused() {
        val server = SlowServer(file, honourRange = false).also { server = it }
        val (_, success) = download(server, 4)
        assertFalse(success)
    }

    @Test
    fun hlsSegmentsShareConnections() {
        val server = SlowServer(file).also { server = it }
        val data = M3u8Helper2.LazyHlsDownloadData(
            encryptionData = ByteArray(0),
            encryptionIv = ByteArray(0),
            isEncrypted = false,
            allTsLinks = List(6) { M3u8Helper2.TsLink("${server.url}?segment=$it", null) },
            relativeUrl = server.url,
            headers = emptyMap()
        )
        runBlocking {
            for (i in 0 until data.size) assertArrayEquals(file, data.resolveLinkSafe(i))
        }
        println("TURBO HLS: 6 segments, ${server.connections.get()} sockets opened")
        assertTrue(server.connections.get() == 1)
    }
}
