package com.lagradost.cloudstream3.utils

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.IDownloadableMinimum
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.initClient
import com.lagradost.cloudstream3.utils.downloader.DownloadFileManagement
import com.lagradost.cloudstream3.utils.downloader.VideoDownloadManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.random.Random

/** Runs a whole download with real Android storage: network, ordering, and the file in Download/ */
class DownloadOnDeviceTest {
    private fun serve(file: ByteArray): ServerSocket {
        val socket = ServerSocket(0)
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        client.use {
                            val input = it.getInputStream().bufferedReader()
                            val output = it.getOutputStream()
                            while (true) {
                                val head = (input.readLine() ?: return@use).startsWith("HEAD")
                                var range: List<String>? = null
                                while (true) {
                                    val line = input.readLine() ?: return@use
                                    if (line.isEmpty()) break
                                    if (line.startsWith("Range:", true)) {
                                        range = line.substringAfter("bytes=").split("-")
                                    }
                                }
                                val start = range?.get(0)?.toInt() ?: 0
                                val end = range?.get(1)?.toIntOrNull() ?: (file.size - 1)
                                output.write(
                                    ("HTTP/1.1 ${if (range != null) "206 Partial Content" else "200 OK"}\r\n" +
                                            "Accept-Ranges: bytes\r\nContent-Length: ${end - start + 1}\r\n\r\n").toByteArray()
                                )
                                if (!head) output.write(file, start, end - start + 1)
                                output.flush()
                            }
                        }
                    }
                }
            }
        }
        return socket
    }

    @Test
    fun downloadsToPublicStorage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        app.initClient(context, ignoreSSL = false)
        val file = Random(7).nextBytes(60 * 1024 * 1024)
        val server = serve(file)
        val name = "Rootfox test ${System.currentTimeMillis()}"
        val started = System.currentTimeMillis()
        val status = runBlocking {
            VideoDownloadManager.downloadThing(
                context,
                object : IDownloadableMinimum {
                    override val url = "http://127.0.0.1:${server.localPort}/video.mp4"
                    override val referer = ""
                    override val headers = emptyMap<String, String>()
                },
                name, "Movies", "mp4", tryResume = false, parentId = null,
                createNotificationCallback = {}, parallelConnections = 8,
            )
        }
        val saved = DownloadFileManagement.getFolder(context, "Movies", null)
            ?.firstOrNull { it.first == "$name.mp4" }
        Log.i("FOXTEST", "status=$status time=${System.currentTimeMillis() - started}ms file=$saved")
        assertEquals(VideoDownloadManager.DownloadStatus.Success, status)
        assertNotNull(saved)
        context.contentResolver.openInputStream(saved!!.second)!!.use {
            assertArrayEquals(file, it.readBytes())
        }
        context.contentResolver.delete(saved.second, null, null)
        server.close()
    }
}
