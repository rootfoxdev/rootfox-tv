package com.lagradost.cloudstream3.ui.livetv

import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.ui.player.ExtractorUri
import com.lagradost.cloudstream3.ui.player.SubtitleData
import com.lagradost.cloudstream3.ui.player.VideoGenerator
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink

/** Gives the player the channel list, so next and previous switch the channel */
class LiveTvGenerator(channels: List<LiveChannel>) : VideoGenerator<LiveChannel>(channels) {
    override val hasCache = false
    override val canSkipLoading = false
    override fun getId(index: Int): Int? = videos.getOrNull(index)?.key?.hashCode()

    override suspend fun generateLinks(
        clearCache: Boolean,
        sourceTypes: Set<ExtractorLinkType>,
        callback: (Pair<ExtractorLink?, ExtractorUri?>) -> Unit,
        subtitleCallback: (SubtitleData) -> Unit,
        offset: Int,
        isCasting: Boolean
    ): Boolean {
        val channel = videos.getOrNull(offset) ?: return false
        for ((index, type) in linkTypes(channel.url).withIndex()) {
            callback(
                newExtractorLink(
                    LiveTvRepository.SOURCE,
                    if (index == 0) channel.name else "${channel.name} (${type.name})",
                    channel.url,
                    type
                ) {
                    referer = ""
                    headers = channel.headers
                    // The first guess is tried first, the player falls back to the other one
                    quality = if (index == 0) Qualities.P1080.value else Qualities.Unknown.value
                } to null
            )
        }
        CloudStreamApp.context?.let { LiveTvRepository.addRecent(it, channel) }
        return true
    }

    companion object {
        /** Many IPTV links have no file type, and are either a plain stream or HLS */
        fun linkTypes(url: String): List<ExtractorLinkType> {
            val path = url.substringBefore("?").lowercase()
            return when {
                path.endsWith(".m3u8") -> listOf(ExtractorLinkType.M3U8)
                path.endsWith(".mpd") -> listOf(ExtractorLinkType.DASH)
                path.substringAfterLast("/").contains(".") &&
                        path.substringAfterLast(".") in setOf("ts", "mp4", "mkv", "aac", "mp3") ->
                    listOf(ExtractorLinkType.VIDEO)
                url.contains("m3u8", ignoreCase = true) -> listOf(ExtractorLinkType.M3U8, ExtractorLinkType.VIDEO)
                else -> listOf(ExtractorLinkType.VIDEO, ExtractorLinkType.M3U8)
            }
        }
    }
}
