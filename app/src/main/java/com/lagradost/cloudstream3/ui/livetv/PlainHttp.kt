package com.lagradost.cloudstream3.ui.livetv

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/**
 * A minimal HTTP/1.1 client for unencrypted IPTV streams.
 *
 * Android blocks plain HTTP for the whole app, see res/xml/network_security_config.xml, and that block can't be
 * lifted for one feature. So instead of opening it up for every plugin as well, Live TV has its own small client,
 * that is only used after the user has allowed it.
 */
class PlainHttp private constructor(
    private val socket: Socket,
    val code: Int,
    val message: String,
    val headers: Map<String, List<String>>,
    val url: String,
    val body: InputStream,
    /** null if the server did not say */
    val length: Long?,
) : Closeable {
    fun header(name: String) = headers[name.lowercase()]?.firstOrNull()
    val isSuccessful get() = code in 200..299

    /** The address this points to, if it is a redirect */
    val redirect: String?
        get() = if (code in setOf(301, 302, 303, 307, 308)) {
            header("location")?.let { URI(url).resolve(it.replace(" ", "%20")).toString() }
        } else null

    override fun close() = socket.close()

    companion object {
        const val USER_AGENT = "RootfoxTV"
        private const val TIMEOUT_MS = 15_000
        private const val MAX_HEADER_BYTES = 64 * 1024

        /** Does not follow redirects, as the next address can be https */
        @Throws(IOException::class)
        fun open(url: String, headers: Map<String, String> = emptyMap()): PlainHttp {
            val uri = try {
                URI(url.replace(" ", "%20").replace("|", "%7C"))
            } catch (e: Exception) {
                throw IOException("Invalid address", e)
            }
            if (!uri.scheme.equals("http", ignoreCase = true)) throw IOException("Not a http address")
            val host = uri.host ?: throw IOException("No host in the address")
            val port = if (uri.port > 0) uri.port else 80

            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host.removeSurrounding("[", "]"), port), TIMEOUT_MS)
                socket.soTimeout = TIMEOUT_MS
                socket.tcpNoDelay = true

                val all = LinkedHashMap<String, String>()
                all["Host"] = if (port == 80) host else "$host:$port"
                all["User-Agent"] = USER_AGENT
                all["Accept"] = "*/*"
                uri.rawUserInfo?.let { info ->
                    all["Authorization"] = "Basic " + okio.ByteString.of(
                        *(URI("http://$info@x").userInfo ?: info).toByteArray()
                    ).base64()
                }
                headers.forEach { (key, value) ->
                    // A line break would let a playlist add its own headers
                    if ((key + value).any { it == '\r' || it == '\n' }) return@forEach
                    all.keys.firstOrNull { it.equals(key, ignoreCase = true) }?.let { all.remove(it) }
                    all[key] = value
                }
                all["Connection"] = "close"
                all["Accept-Encoding"] = "identity"

                val path = (uri.rawPath?.ifEmpty { "/" } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
                socket.getOutputStream().apply {
                    write(buildString {
                        append("GET $path HTTP/1.1\r\n")
                        all.forEach { (key, value) -> append("$key: $value\r\n") }
                        append("\r\n")
                    }.toByteArray())
                    flush()
                }

                val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
                var budget = MAX_HEADER_BYTES
                fun line(): String {
                    val out = StringBuilder()
                    while (true) {
                        val c = input.read()
                        if (c < 0) throw EOFException("The server closed the connection")
                        if (--budget < 0) throw IOException("The headers are too long")
                        if (c == '\n'.code) return out.toString().trimEnd('\r')
                        out.append(c.toChar())
                    }
                }

                // "HTTP/1.1 200 OK", or "ICY 200 OK" from radio servers
                val status = line().split(" ", limit = 3)
                val code = status.getOrNull(1)?.toIntOrNull() ?: throw IOException("Not a HTTP server")
                val received = HashMap<String, MutableList<String>>()
                while (true) {
                    val header = line()
                    if (header.isEmpty()) break
                    received.getOrPut(header.substringBefore(":").trim().lowercase()) { ArrayList() }
                        .add(header.substringAfter(":", "").trim())
                }

                val chunked = received["transfer-encoding"]?.any { it.contains("chunked", true) } == true
                val length = if (chunked) null else received["content-length"]?.firstOrNull()?.toLongOrNull()
                val body = when {
                    chunked -> Chunked(input)
                    length != null -> Limited(input, length)
                    else -> input
                }
                return PlainHttp(
                    socket, code, status.getOrNull(2).orEmpty(), received, url, body, length
                )
            } catch (t: Throwable) {
                socket.close()
                throw t as? IOException ?: IOException(t)
            }
        }
    }

    private class Limited(private val source: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left <= 0) return -1
            val read = source.read(b, off, minOf(len.toLong(), left).toInt())
            if (read < 0) throw EOFException("The connection closed too early")
            left -= read
            return read
        }
    }

    private class Chunked(private val source: InputStream) : InputStream() {
        private var left = 0L
        private var first = true
        private var ended = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        private fun line(): String {
            val out = StringBuilder()
            while (true) {
                val c = source.read()
                if (c < 0) throw EOFException("The connection closed too early")
                if (c == '\n'.code) return out.toString().trim()
                if (out.length > 1024) throw IOException("Invalid chunk")
                out.append(c.toChar())
            }
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (ended) return -1
            if (left == 0L) {
                if (!first) line() // The line break after the last chunk
                first = false
                left = line().substringBefore(";").trim().toLongOrNull(16)
                    ?: throw IOException("Invalid chunk")
                if (left == 0L) {
                    ended = true
                    return -1
                }
            }
            val read = source.read(b, off, minOf(len.toLong(), left).toInt())
            if (read < 0) throw EOFException("The connection closed too early")
            left -= read
            return read
        }
    }
}
