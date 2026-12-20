package com.veux.player

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPInputStream

object EpgParser {
    private val dateFormats = listOf(
        SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US),
        SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
    )

    suspend fun loadEpg(epgUrl: String): kotlin.Result>> =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(epgUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 25000
                    requestMethod = "GET"
                }
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()

                val stream: InputStream =
                    if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                        GZIPInputStream(ByteArrayInputStream(bytes))
                    } else {
                        ByteArrayInputStream(bytes)
                    }

                val map = mutableMapOf<String, MutableList<EpgProgram>>()
                val parser = Xml.newPullParser()
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                parser.setInput(stream, "UTF-8")

                var eventType = parser.eventType
                var currentChannelId = ""
                var currentStart = 0L
                var currentEnd = 0L
                var currentTitle = ""
                var currentDesc = ""
                var inProgramme = false
                var currentTag = ""

                while (eventType != XmlPullParser.END_DOCUMENT) {
                    when (eventType) {
                        XmlPullParser.START_TAG -> {
                            currentTag = parser.name
                            if (currentTag == "programme") {
                                inProgramme = true
                                currentChannelId = parser.getAttributeValue(null, "channel") ?: ""
                                currentStart = parseDate(parser.getAttributeValue(null, "start"))
                                currentEnd = parseDate(parser.getAttributeValue(null, "stop"))
                                currentTitle = ""
                                currentDesc = ""
                            }
                        }
                        XmlPullParser.TEXT -> {
                            if (inProgramme) {
                                when (currentTag) {
                                    "title" -> currentTitle += parser.text
                                    "desc" -> currentDesc += parser.text
                                }
                            }
                        }
                        XmlPullParser.END_TAG -> {
                            if (parser.name == "programme" && inProgramme) {
                                if (currentChannelId.isNotBlank() && currentTitle.isNotBlank()) {
                                    map.getOrPut(currentChannelId.lowercase()) { mutableListOf() }.add(
                                        EpgProgram(
                                            channelId = currentChannelId,
                                            title = currentTitle.trim(),
                                            startMillis = currentStart,
                                            endMillis = currentEnd,
                                            description = currentDesc.trim()
                                        )
                                    )
                                }
                                inProgramme = false
                            }
                            currentTag = ""
                        }
                    }
                    eventType = parser.next()
                }

                map.values.forEach { list -> list.sortBy { it.startMillis } }
                kotlin.Result.success(map.mapValues { it.value.toList() })
            } catch (e: Exception) {
                kotlin.Result.failure(e)
            }
        }

    private fun parseDate(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val trimmed = raw.trim()
        for (fmt in dateFormats) {
            try {
                val parsed = fmt.parse(trimmed)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }
}
