package com.lagradost.cloudstream3.ui.livetv

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.InternalAPI
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.downloadApp
import com.lagradost.cloudstream3.mvvm.logError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

@Serializable
data class LivePlaylist(
    @SerialName("id") val id: String = UUID.randomUUID().toString(),
    @SerialName("name") val name: String,
    /** null if it was added from a file */
    @SerialName("url") val url: String? = null,
    /** Overrides the guide that the playlist points to */
    @SerialName("guideUrl") val guideUrl: String? = null,
)

@Serializable
data class LiveSaved(
    @SerialName("playlists") val playlists: List<LivePlaylist> = emptyList(),
    @SerialName("selected") val selected: String? = null,
    @SerialName("favourites") val favourites: Set<String> = emptySet(),
    @SerialName("recent") val recent: List<String> = emptyList(),
)

/** The link is not encrypted, and the user has not allowed that yet */
class PlainHttpNotAllowed(val url: String) : IOException("Plain HTTP is not allowed")

/**
 * Playlists are kept in the app's own files and not in its settings, because an IPTV link often holds a user name and
 * password, and the settings end up in backup files.
 */
object LiveTvRepository {
    /** Marks links that come from Live TV, see [com.lagradost.cloudstream3.ui.player.CS3IPlayer] */
    const val SOURCE = "Rootfox Live TV"
    private const val HTTP_KEY = "rootfox_live_http"
    private const val PLAYLIST_AGE_MS = 12 * 3_600_000L
    private const val GUIDE_AGE_MS = 6 * 3_600_000L
    private const val RECENT_SIZE = 20

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    private fun folder(context: Context) = File(context.filesDir, "livetv").apply { mkdirs() }
    private fun playlistFile(context: Context, id: String) = File(folder(context), "$id.m3u")
    private fun guideFile(context: Context, id: String) = File(folder(context), "$id.xml")

    fun isPlainHttp(url: String) = url.startsWith("http://", ignoreCase = true)

    fun allowsPlainHttp(): Boolean = CloudStreamApp.context?.let {
        PreferenceManager.getDefaultSharedPreferences(it).getBoolean(HTTP_KEY, false)
    } == true

    suspend fun read(context: Context): LiveSaved = lock.withLock { readUnlocked(context) }

    private suspend fun readUnlocked(context: Context) = withContext(Dispatchers.IO) {
        val file = File(folder(context), "saved.json")
        try {
            if (file.exists()) json.decodeFromString<LiveSaved>(file.readText()) else LiveSaved()
        } catch (t: Throwable) {
            logError(t)
            LiveSaved()
        }
    }

    suspend fun update(context: Context, change: (LiveSaved) -> LiveSaved): LiveSaved = lock.withLock {
        withContext(Dispatchers.IO) {
            val saved = change(readUnlocked(context))
            val file = File(folder(context), "saved.json")
            val temp = File(folder(context), "saved.json.tmp")
            temp.writeText(json.encodeToString(LiveSaved.serializer(), saved))
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
            saved
        }
    }

    suspend fun addRecent(context: Context, channel: LiveChannel) = update(context) { saved ->
        saved.copy(recent = (listOf(channel.key) + saved.recent.filter { it != channel.key }).take(RECENT_SIZE))
    }

    suspend fun importFile(context: Context, id: String, uri: Uri) = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Can't open the file")
        input.use { source -> playlistFile(context, id).outputStream().use { source.copyTo(it) } }
    }

    fun delete(context: Context, id: String) {
        playlistFile(context, id).delete()
        guideFile(context, id).delete()
    }

    suspend fun channels(context: Context, playlist: LivePlaylist, refresh: Boolean): ParsedPlaylist =
        withContext(Dispatchers.IO) {
            val file = playlistFile(context, playlist.id)
            val url = playlist.url
            if (url != null && (refresh || isOld(file, PLAYLIST_AGE_MS))) {
                try {
                    download(url, file)
                } catch (e: PlainHttpNotAllowed) {
                    throw e
                } catch (t: Throwable) {
                    // An old list is better than none, unless the user asked for a new one
                    if (refresh || !file.exists()) throw t
                    logError(t)
                }
            }
            val parsed = file.bufferedReader().use { PlaylistParser.parse(it) }
            if (parsed.channels.isEmpty()) {
                file.delete()
                throw ErrorLoadingException(context.getString(R.string.live_no_channels))
            }
            parsed
        }

    suspend fun guide(
        context: Context,
        playlist: LivePlaylist,
        parsed: ParsedPlaylist,
        refresh: Boolean
    ): Guide? = withContext(Dispatchers.IO) {
        val url = playlist.guideUrl?.takeIf { it.isNotBlank() } ?: parsed.guideUrl ?: return@withContext null
        val file = guideFile(context, playlist.id)
        if (refresh || isOld(file, GUIDE_AGE_MS)) {
            try {
                download(url, file)
            } catch (t: Throwable) {
                if (!file.exists()) throw t
                logError(t)
            }
        }
        file.inputStream().use { GuideParser.parse(it, parsed.channels, System.currentTimeMillis()) }
    }

    private fun isOld(file: File, age: Long) =
        !file.exists() || System.currentTimeMillis() - file.lastModified() > age

    private suspend fun download(url: String, target: File) {
        val temp = File(target.path + ".tmp")
        try {
            open(url) { input -> temp.outputStream().use { input.copyTo(it) } }
            target.delete()
            if (!temp.renameTo(target)) throw IOException("Can't save the file")
        } finally {
            temp.delete()
        }
    }

    @OptIn(InternalAPI::class)
    private suspend fun open(url: String, use: (InputStream) -> Unit) {
        var address = url.trim()
        repeat(10) {
            if (!isPlainHttp(address)) {
                val response = downloadApp.get(address, headers = mapOf("User-Agent" to PlainHttp.USER_AGENT))
                response.body.use { body ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    use(body.byteStream())
                }
                return
            }
            if (!allowsPlainHttp()) throw PlainHttpNotAllowed(address)
            PlainHttp.open(address).use { response ->
                val redirect = response.redirect
                if (redirect == null) {
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    use(response.body)
                    return
                }
                address = redirect
            }
        }
        throw IOException("Too many redirects")
    }
}
