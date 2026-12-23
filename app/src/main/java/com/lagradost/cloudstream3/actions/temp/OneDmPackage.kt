package com.lagradost.cloudstream3.actions.temp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.actions.VideoClickAction
import com.lagradost.cloudstream3.isEpisodeBased
import com.lagradost.cloudstream3.ui.result.LinkLoadingResult
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.utils.AppContextUtils.isAppInstalled
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.downloader.DownloadFileManagement
import com.lagradost.cloudstream3.utils.txt

/** Hands a link to 1DM, with the headers the server expects.
 * https://www.apps2sd.info/idmp/faq */
object OneDmPackage : VideoClickAction() {
    /** Newest paid version first, then free, then lite */
    private val packages = listOf(
        "idm.internet.download.manager.plus",
        "idm.internet.download.manager",
        "idm.internet.download.manager.adm.lite",
    )

    /** What 1DM can download */
    val supportedTypes: Set<ExtractorLinkType> = setOf(
        ExtractorLinkType.VIDEO,
        ExtractorLinkType.M3U8,
        ExtractorLinkType.DASH,
    )

    override val name = txt(R.string.fox_download_with_1dm)
    override val oneSource = true
    override val sourceTypes = supportedTypes

    private fun installedPackage(context: Context) =
        packages.firstOrNull { context.isAppInstalled(it) }

    fun isInstalled(context: Context) = installedPackage(context) != null

    override fun shouldShow(context: Context?, video: ResultEpisode?) =
        context != null && isInstalled(context)

    fun fileName(context: Context, title: String?, video: ResultEpisode): String {
        val isMovie = !video.tvType.isEpisodeBased()
        val episode = if (isMovie) null else DownloadFileManagement.getFileName(
            context, video.name, video.episode, video.season
        )
        val name = listOfNotNull(title?.takeIf { it.isNotBlank() }, episode)
            .joinToString(" - ")
            .ifBlank { video.name ?: "video" }
        return DownloadFileManagement.sanitizeFilename(name) + ".mp4"
    }

    suspend fun send(context: Context, link: ExtractorLink, fileName: String) {
        val target = installedPackage(context)
            ?: throw ErrorLoadingException(context.getString(R.string.fox_1dm_missing))

        val userAgent = link.headers.entries
            .firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value ?: USER_AGENT

        launch(Intent(Intent.ACTION_VIEW).apply {
            component = ComponentName(target, "idm.internet.download.manager.Downloader")
            data = link.url.toUri()
            putExtra("extra_filename", fileName)
            putExtra("extra_useragent", userAgent)
            if (link.referer.isNotBlank()) putExtra("extra_referer", link.referer)
            putExtra("extra_headers", Bundle().apply {
                link.headers.forEach { (key, value) -> putString(key, value) }
            })
        })
    }

    override suspend fun runAction(
        context: Context?,
        video: ResultEpisode,
        result: LinkLoadingResult,
        index: Int?
    ) {
        if (context == null) return
        val link = result.links.getOrNull(index ?: 0) ?: return
        send(context, link, fileName(context, video.headerName, video))
    }
}
