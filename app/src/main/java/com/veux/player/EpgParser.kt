package com.veux.player

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException

object EpgParser {
    private val dateFormats = listOf(
        SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US),
        SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
    )

    suspend fun loadEpg(context: Context, epgUrl: String): Map<String, List<EpgProgram>> =
        withContext(Dispatchers.IO) {
            val epgDir = File(context.cacheDir, "epg").apply { mkdirs() }
            val tempDownload = File(epgDir, "epg_download.tmp")
            val xmlFile = File(epgDir, "epg_unpacked.xml")

            try {
                downloadToFile(epgUrl, tempDownload)
                unpackSmart(tempDownload, xmlFile, epgUrl)
                parseXmlFile(xmlFile)
            } finally {
                if (tempDownload.exists()) tempDownload.delete()
            }
        }

    private fun downloadToFile(epgUrl: String, target: File) {
        val conn = (URL(epgUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 90_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "VeuxPlayer/1.1")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code при загрузке EPG")
            }
            val input = conn.errorStream ?: conn.inputStream
            input.use { src ->
                BufferedOutputStream(FileOutputStream(target)).use { dst ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        dst.write(buf, 0, n)
                    }
                    dst.flush()
                }
            }
            if (!target.exists() || target.length() < 16L) {
                throw IOException("Пустой или повреждённый ответ EPG")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun unpackSmart(downloadFile: File, xmlFile: File, url: String) {
        val isGzipMagic = hasGzipMagic(downloadFile)
        val looksLikeGz = isGzipMagic || url.lowercase(Locale.US).endsWith(".gz")

        if (looksLikeGz) {
            try {
                copyStream(GZIPInputStream(BufferedInputStream(FileInputStream(downloadFile))), xmlFile)
                return
            } catch (_: ZipException) {
                // Сервер мог отдать уже распакованный XML под видом .gz
            } catch (_: IOException) {
                if (!isGzipMagic) {
                    copyStream(BufferedInputStream(FileInputStream(downloadFile)), xmlFile)
                    return
                }
                throw IOException("Ошибка распаковки GZIP EPG")
            }
        }
        copyStream(BufferedInputStream(FileInputStream(downloadFile)), xmlFile)
    }

    private fun copyStream(input: InputStream, target: File) {
        input.use { src ->
            BufferedOutputStream(FileOutputStream(target)).use { dst ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = src.read(buf)
                    if (n <= 0) break
                    dst.write(buf, 0, n)
                }
                dst.flush()
            }
        }
    }

    private fun hasGzipMagic(file: File): Boolean {
        if (!file.exists() || file.length() < 2) return false
        FileInputStream(file).use { fis ->
            return fis.read() == 0x1f && fis.read() == 0x8b
        }
    }

    private fun parseXmlFile(xmlFile: File): Map<String, List<EpgProgram>> {
        val map = mutableMapOf<String, MutableList<EpgProgram>>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)

        BufferedInputStream(FileInputStream(xmlFile)).use { stream ->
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
                        currentTag = parser.name ?: ""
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
                        if (inProgramme && parser.text != null) {
                            when (currentTag) {
                                "title" -> currentTitle += parser.text
                                "desc" -> currentDesc += parser.text
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "programme" && inProgramme) {
                            if (currentChannelId.isNotBlank() && currentTitle.isNotBlank()) {
                                map.getOrPut(currentChannelId.lowercase(Locale.US)) { mutableListOf() }.add(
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
        }

        map.values.forEach { list -> list.sortBy { it.startMillis } }
        return map.mapValues { it.value.toList() }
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
