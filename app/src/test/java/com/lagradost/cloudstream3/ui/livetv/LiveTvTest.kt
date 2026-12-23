package com.lagradost.cloudstream3.ui.livetv

import com.lagradost.cloudstream3.utils.ExtractorLinkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

class LiveTvTest {
    @Test
    fun readsPlaylist() {
        val result = PlaylistParser.parse(
            """
            #EXTM3U url-tvg="https://example.com/guide.xml.gz,https://example.com/b.xml"
            #EXTINF:-1 tvg-id="One.au" tvg-logo="https://example.com/1.png" group-title="News, local;More",Channel One, HD
            https://example.com/one.m3u8
            #EXTINF:-1,Two
            #EXTGRP:Sport
            #EXTVLCOPT:http-user-agent=Test Agent/1.0
            #EXTVLCOPT:http-referrer=https://example.com/
            http://example.com:8080/user/pass/2

            #EXTINF:-1 tvg-name="Three",
            https://example.com/3.ts|User-Agent=a%20b&Referer=https://x.com/
            rtmp://example.com/no
            """.trimIndent().replace("\n", "\r\n").reader()
        )
        assertEquals("https://example.com/guide.xml.gz", result.guideUrl)
        assertEquals(listOf("Channel One, HD", "Two", "Three"), result.channels.map { it.name })
        val (one, two, three) = result.channels
        assertEquals("News, local", one.group)
        assertEquals("One.au", one.guideId)
        assertEquals("https://example.com/1.png", one.logo)
        assertTrue(one.headers.isEmpty())
        assertEquals("Sport", two.group)
        assertEquals("http://example.com:8080/user/pass/2", two.url)
        assertEquals(mapOf("User-Agent" to "Test Agent/1.0", "Referer" to "https://example.com/"), two.headers)
        assertNull(three.group)
        assertEquals("https://example.com/3.ts", three.url)
        assertEquals(mapOf("User-Agent" to "a b", "Referer" to "https://x.com/"), three.headers)
    }

    @Test
    fun htmlIsNotAPlaylist() =
        assertTrue(PlaylistParser.parse("<html>\n<a href='https://x.com'>x</a></html>".reader()).channels.isEmpty())

    @Test
    fun readsGuide() {
        val now = GuideParser.time("20261223120000 +0000")!!
        assertEquals(now, GuideParser.time("20261223223000 +1030"))
        assertEquals(now, GuideParser.time("202612231200"))
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?><!DOCTYPE tv SYSTEM "xmltv.dtd">
            <tv><channel id="one.AU"><display-name>x</display-name></channel>
            <channel id="b"><display-name>Two</display-name></channel>
            <programme channel="One.au" start="20261223130000 +0000" stop="20261223140000 +0000"><title>Later</title></programme>
            <programme channel="One.au" start="20261223113000 +0000" stop="20261223130000 +0000"><title>Tom &amp; Co</title></programme>
            <programme channel="b" start="20261223223000 +1030" stop="20261223233000 +1030"><title>By name</title></programme>
            <programme channel="unknown" start="20261223113000 +0000" stop="20261223130000 +0000"><title>No</title></programme>
            </tv>
        """.trimIndent()
        val channels = listOf(LiveChannel("One", "u", guideId = "One.au"), LiveChannel("Two", "u"))
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(xml.toByteArray()) } }
        for (bytes in listOf(xml.toByteArray(), zipped.toByteArray())) {
            val guide = GuideParser.parse(bytes.inputStream(), channels, now)
            assertEquals(2, guide.size)
            val (current, next) = guide.nowAndNext(channels[0], now)
            assertEquals("Tom & Co", current?.title)
            assertEquals("Later", next?.title)
            assertEquals("By name", guide.nowAndNext(channels[1], now).first?.title)
        }
    }

    /** Answers every request with the same bytes, and gives the request back */
    private fun serve(answer: String, block: (String, () -> String) -> Unit) = ServerSocket(0).use { server ->
        var request = ""
        val worker = thread(isDaemon = true) {
            runCatching {
                server.accept().use { client ->
                    val input = client.getInputStream().bufferedReader()
                    request = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.joinToString("\n")
                    client.getOutputStream().apply { write(answer.toByteArray()); flush() }
                }
            }
        }
        block("http://127.0.0.1:${server.localPort}") { worker.join(5000); request }
    }

    @Test
    fun plainHttpReadsBodies() {
        serve("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n6;x=y\r\n world\r\n0\r\n\r\n") { url, request ->
            PlainHttp.open("$url/a b?c=d", mapOf("user-agent" to "Mine", "Bad" to "x\r\nEvil: 1")).use {
                assertTrue(it.isSuccessful)
                assertEquals("hello world", it.body.readBytes().decodeToString())
            }
            val sent = request()
            assertTrue(sent, sent.startsWith("GET /a%20b?c=d HTTP/1.1"))
            assertTrue(sent, sent.contains("user-agent: Mine"))
            assertFalse(sent, sent.contains("RootfoxTV") || sent.contains("Evil"))
        }
        serve("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\nabcdef") { url, _ ->
            PlainHttp.open(url).use { assertEquals("abc", it.body.readBytes().decodeToString()) }
        }
        serve("HTTP/1.1 200 OK\r\nContent-Length: 30\r\n\r\nabc") { url, _ ->
            try {
                PlainHttp.open(url).use { it.body.readBytes() }
                fail("A cut off file has to be an error")
            } catch (_: IOException) {
            }
        }
        serve("HTTP/1.1 302 Found\r\nLocation: /next?x=1\r\n\r\n") { url, _ ->
            PlainHttp.open("$url/a/b").use { assertEquals("$url/next?x=1", it.redirect) }
        }
    }

    @Test
    fun guessesTheStreamType() {
        fun types(url: String) = LiveTvGenerator.linkTypes(url)
        assertEquals(listOf(ExtractorLinkType.M3U8), types("https://a.com/x.m3u8?token=1.ts"))
        assertEquals(listOf(ExtractorLinkType.VIDEO), types("http://a.com:80/live/u/p/1.ts"))
        assertEquals(listOf(ExtractorLinkType.DASH), types("https://a.com/x.mpd"))
        assertEquals(listOf(ExtractorLinkType.VIDEO, ExtractorLinkType.M3U8), types("http://a.com/u/p/1"))
    }
}
