package com.lagradost.cloudstream3.ui.livetv

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/** Uses the normal player network code for https, and [PlainHttp] for http */
@OptIn(UnstableApi::class)
class LiveDataSource private constructor(
    private val secure: HttpDataSource,
    private val defaults: Map<String, String>,
) : BaseDataSource(true), HttpDataSource {

    class Factory(
        private val secure: HttpDataSource.Factory,
        private var defaults: Map<String, String>,
    ) : HttpDataSource.Factory {
        override fun createDataSource() = LiveDataSource(secure.createDataSource(), defaults)

        override fun setDefaultRequestProperties(properties: Map<String, String>) = apply {
            defaults = properties
            secure.setDefaultRequestProperties(properties)
        }
    }

    private val properties = LinkedHashMap<String, String>()
    private var plain: PlainHttp? = null
    private var usesSecure = false
    private var left = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        var uri = dataSpec.uri
        repeat(MAX_REDIRECTS) {
            if (!uri.scheme.equals("http", ignoreCase = true)) {
                usesSecure = true
                return secure.open(dataSpec.withUri(uri))
            }

            val response = try {
                val headers = LinkedHashMap(defaults)
                headers += properties
                headers += dataSpec.httpRequestHeaders
                if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
                    val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) ""
                    else (dataSpec.position + dataSpec.length - 1).toString()
                    headers["Range"] = "bytes=${dataSpec.position}-$end"
                }
                PlainHttp.open(uri.toString(), headers)
            } catch (e: IOException) {
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e, dataSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }

            val redirect = response.redirect
            if (redirect != null) {
                response.close()
                uri = Uri.parse(redirect)
                return@repeat
            }
            if (!response.isSuccessful) {
                response.close()
                throw HttpDataSource.InvalidResponseCodeException(
                    response.code, response.message, null, response.headers, dataSpec, ByteArray(0)
                )
            }

            plain = response
            transferInitializing(dataSpec)
            try {
                // The server sent everything instead of the part that was asked for
                if (dataSpec.position > 0 && response.code == 200) {
                    var skip = dataSpec.position
                    val buffer = ByteArray(16 * 1024)
                    while (skip > 0) {
                        val read = response.body.read(buffer, 0, minOf(skip, buffer.size.toLong()).toInt())
                        if (read < 0) throw IOException("The file is too short")
                        skip -= read
                    }
                }
            } catch (e: IOException) {
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e, dataSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            left = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                response.length == null -> C.LENGTH_UNSET.toLong()
                response.code == 200 -> response.length - dataSpec.position
                else -> response.length
            }
            opened = true
            transferStarted(dataSpec)
            return left
        }
        throw HttpDataSource.HttpDataSourceException(
            "Too many redirects", dataSpec,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            HttpDataSource.HttpDataSourceException.TYPE_OPEN
        )
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (usesSecure) return secure.read(buffer, offset, length)
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val wanted = if (left == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), left).toInt()
        val read = try {
            plain?.body?.read(buffer, offset, wanted) ?: -1
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException(
                e, DataSpec(getUri() ?: Uri.EMPTY),
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                HttpDataSource.HttpDataSourceException.TYPE_READ
            )
        }
        if (read < 0) return C.RESULT_END_OF_INPUT
        if (left != C.LENGTH_UNSET.toLong()) left -= read
        bytesTransferred(read)
        return read
    }

    override fun close() {
        if (usesSecure) secure.close()
        usesSecure = false
        runCatching { plain?.close() }
        plain = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    override fun getUri(): Uri? = if (usesSecure) secure.uri else plain?.url?.let(Uri::parse)

    override fun getResponseCode() = if (usesSecure) secure.responseCode else plain?.code ?: -1

    override fun getResponseHeaders(): Map<String, List<String>> =
        if (usesSecure) secure.responseHeaders else plain?.headers ?: emptyMap()

    override fun addTransferListener(transferListener: TransferListener) {
        super.addTransferListener(transferListener)
        secure.addTransferListener(transferListener)
    }

    override fun setRequestProperty(name: String, value: String) {
        properties[name] = value
        secure.setRequestProperty(name, value)
    }

    override fun clearRequestProperty(name: String) {
        properties.remove(name)
        secure.clearRequestProperty(name)
    }

    override fun clearAllRequestProperties() {
        properties.clear()
        secure.clearAllRequestProperties()
    }

    private companion object {
        const val MAX_REDIRECTS = 10
    }
}
