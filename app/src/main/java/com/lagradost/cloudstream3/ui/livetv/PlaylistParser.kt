package com.lagradost.cloudstream3.ui.livetv

import java.io.Reader

/** One channel from an M3U playlist */
data class LiveChannel(
    val name: String,
    val url: String,
    val group: String? = null,
    val logo: String? = null,
    val guideId: String? = null,
    val headers: Map<String, String> = emptyMap(),
) {
    /** Stays the same when the link changes, as many providers put a new token in it every day */
    val key: String get() = "${guideId.orEmpty()}|$name|${group.orEmpty()}"
}

data class ParsedPlaylist(val channels: List<LiveChannel>, val guideUrl: String?)

object PlaylistParser {
    private val attribute = Regex("""([a-zA-Z0-9_-]+)=(?:"([^"]*)"|([^\s",]+))""")

    fun parse(reader: Reader): ParsedPlaylist {
        val channels = ArrayList<LiveChannel>()
        var guideUrl: String? = null

        var name: String? = null
        var attributes = emptyMap<String, String>()
        var group: String? = null
        var headers = mutableMapOf<String, String>()

        reader.buffered().forEachLine { raw ->
            val line = raw.trim().removePrefix("\uFEFF")
            when {
                line.isEmpty() -> {}

                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val header = attributes(line)
                    guideUrl = (header["url-tvg"] ?: header["x-tvg-url"])
                        ?.split(",")?.firstOrNull { it.isNotBlank() }?.trim()
                }

                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val split = titleIndex(line)
                    attributes = attributes(if (split < 0) line else line.substring(0, split))
                    name = if (split < 0) null else line.substring(split + 1).trim()
                    headers = mutableMapOf()
                    group = null
                    attributes["user-agent"]?.let { headers["User-Agent"] = it }
                }

                line.startsWith("#EXTGRP:", ignoreCase = true) ->
                    group = line.substringAfter(":").trim()

                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val option = line.substringAfter(":")
                    val value = option.substringAfter("=", "").trim()
                    when (option.substringBefore("=").trim().lowercase()) {
                        "http-user-agent" -> headers["User-Agent"] = value
                        "http-referrer", "http-referer" -> headers["Referer"] = value
                        "http-origin" -> headers["Origin"] = value
                    }
                }

                line.startsWith("#") -> {}

                line.startsWith("http://", true) || line.startsWith("https://", true) -> {
                    // Kodi style: https://host/stream.m3u8|User-Agent=x&Referer=y
                    val url = line.substringBefore("|")
                    line.substringAfter("|", "").split("&").forEach {
                        val key = it.substringBefore("=").trim()
                        val value = it.substringAfter("=", "").trim()
                        if (key.isNotEmpty() && value.isNotEmpty()) headers[key] = decode(value)
                    }
                    channels += LiveChannel(
                        name = name?.takeIf { it.isNotBlank() }
                            ?: attributes["tvg-name"]?.takeIf { it.isNotBlank() }
                            ?: url.substringAfterLast("/"),
                        url = url,
                        group = (attributes["group-title"] ?: group)
                            ?.split(";")?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() },
                        logo = attributes["tvg-logo"]?.takeIf { it.isNotBlank() },
                        guideId = attributes["tvg-id"]?.takeIf { it.isNotBlank() },
                        headers = headers,
                    )
                    name = null
                    attributes = emptyMap()
                    group = null
                    headers = mutableMapOf()
                }
            }
        }
        return ParsedPlaylist(channels, guideUrl)
    }

    private fun decode(value: String) = try {
        java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        value
    }

    private fun attributes(text: String) = attribute.findAll(text).associate {
        it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] }.trim()
    }

    /** The name comes after the first comma that is not inside quotes */
    private fun titleIndex(line: String): Int {
        var quoted = false
        line.forEachIndexed { index, char ->
            if (char == '"') quoted = !quoted
            if (char == ',' && !quoted) return index
        }
        return line.lastIndexOf(',')
    }
}
