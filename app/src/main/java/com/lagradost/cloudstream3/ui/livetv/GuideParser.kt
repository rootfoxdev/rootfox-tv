package com.lagradost.cloudstream3.ui.livetv

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

data class Programme(val title: String, val start: Long, val stop: Long)

/** What is on, per channel, sorted by time */
class Guide(
    private val byId: Map<String, List<Programme>>,
    private val idByName: Map<String, String>,
) {
    val size get() = byId.size

    private fun programmes(channel: LiveChannel): List<Programme>? =
        channel.guideId?.let { byId[it.lowercase()] }
            ?: idByName[channel.name.lowercase()]?.let { byId[it] }

    /** The programme that is on now, and the one after it */
    fun nowAndNext(channel: LiveChannel, now: Long): Pair<Programme?, Programme?> {
        val list = programmes(channel) ?: return null to null
        val current = list.firstOrNull { it.start <= now && it.stop > now }
        val next = list.firstOrNull { it.start >= (current?.stop ?: now) }
        return current to next
    }
}

object GuideParser {
    /**
     * Reads an XMLTV file, plain or gzipped. These can be hundreds of MB with weeks of listings for channels nobody
     * asked for, so it is read as a stream and only what the playlist needs is kept.
     */
    fun parse(stream: InputStream, channels: List<LiveChannel>, now: Long): Guide {
        val ids = channels.mapNotNullTo(HashSet()) { it.guideId?.lowercase() }
        val names = channels.mapTo(HashSet()) { it.name.lowercase() }
        val handler = Handler(ids, names, now - HOUR, now + 24 * HOUR)

        val input = BufferedInputStream(stream, 64 * 1024)
        input.mark(4)
        val gzip = input.read() == 0x1f && input.read() == 0x8b
        input.reset()

        SAXParserFactory.newInstance().newSAXParser()
            .parse(if (gzip) GZIPInputStream(input, 64 * 1024) else input, handler)

        return Guide(
            handler.programmes.mapValues { (_, list) -> list.sortedBy { it.start } },
            handler.idByName
        )
    }

    private const val HOUR = 3_600_000L

    private class Handler(
        val ids: Set<String>,
        val names: Set<String>,
        val from: Long,
        val to: Long,
    ) : DefaultHandler() {
        val programmes = HashMap<String, MutableList<Programme>>()
        val idByName = HashMap<String, String>()

        private val wantedByName = HashSet<String>()
        private var channelId: String? = null
        private var programmeId: String? = null
        private var start = 0L
        private var stop = 0L
        private var title: String? = null
        private var text: StringBuilder? = null

        // Never fetch anything the file points to
        override fun resolveEntity(publicId: String?, systemId: String?) =
            InputSource(java.io.StringReader(""))

        override fun skippedEntity(name: String?) = Unit

        override fun startElement(uri: String?, local: String?, qName: String?, attr: Attributes) {
            when (qName?.ifEmpty { local } ?: local) {
                "channel" -> channelId = attr.getValue("id")?.lowercase()
                "display-name" -> if (channelId != null) text = StringBuilder()
                "programme" -> {
                    programmeId = null
                    title = null
                    val id = attr.getValue("channel")?.lowercase() ?: return
                    if (id !in ids && id !in wantedByName) return
                    start = time(attr.getValue("start")) ?: return
                    stop = time(attr.getValue("stop")) ?: return
                    if (stop > from && start < to) programmeId = id
                }
                "title" -> if (programmeId != null && title == null) text = StringBuilder()
            }
        }

        override fun characters(ch: CharArray, offset: Int, length: Int) {
            val builder = text ?: return
            // An entity bomb would grow without end
            if (builder.length + length > 10_000) throw SAXException("Text is too long")
            builder.append(ch, offset, length)
        }

        override fun endElement(uri: String?, local: String?, qName: String?) {
            when (qName?.ifEmpty { local } ?: local) {
                "display-name" -> {
                    val name = text?.trim()?.toString()?.lowercase()
                    val id = channelId
                    if (name != null && id != null && name in names) {
                        idByName.getOrPut(name) { id }
                        wantedByName += id
                    }
                    text = null
                }
                "channel" -> channelId = null
                "title" -> {
                    if (programmeId != null && title == null) title = text?.trim()?.toString()
                    text = null
                }
                "programme" -> {
                    val id = programmeId ?: return
                    val name = title
                    if (!name.isNullOrBlank()) {
                        programmes.getOrPut(id) { ArrayList() } += Programme(name, start, stop)
                    }
                    programmeId = null
                }
            }
        }
    }

    /** 20261223193000 +1030 */
    fun time(value: String?): Long? {
        val text = value?.trim() ?: return null
        if (text.length < 12) return null
        fun part(from: Int, to: Int) =
            if (text.length >= to) text.substring(from, to).toIntOrNull() else null

        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        calendar.clear()
        calendar.set(
            part(0, 4) ?: return null, (part(4, 6) ?: return null) - 1, part(6, 8) ?: return null,
            part(8, 10) ?: return null, part(10, 12) ?: return null, part(12, 14) ?: 0
        )
        val zone = text.substringAfter(" ", "").trim()
        val offset = if (zone.length == 5 && zone[0] in "+-") {
            val hours = zone.substring(1, 3).toIntOrNull() ?: 0
            val minutes = zone.substring(3, 5).toIntOrNull() ?: 0
            (hours * 60 + minutes) * 60_000L * if (zone[0] == '-') -1 else 1
        } else 0L
        return calendar.timeInMillis - offset
    }
}
