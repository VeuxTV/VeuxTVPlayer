package com.veux.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Xml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException

sealed class EpgProgress {
    data class Downloading(val percent: Int?, val downloadedBytes: Long) : EpgProgress()
    data object Preparing : EpgProgress()
    data class Parsing(val percent: Int, val parsedPrograms: Int) : EpgProgress()
    data class Done(val channels: Int, val programs: Int) : EpgProgress()
}

private class CountingInputStream(
    private val delegate: InputStream,
    private val onBytesRead: (Long) -> Unit
) : InputStream() {
    var totalRead: Long = 0L
        private set
    private var lastReported: Long = 0L

    override fun read(): Int {
        val b = delegate.read()
        if (b >= 0) {
            totalRead += 1L
            reportIfNeeded()
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = delegate.read(b, off, len)
        if (n > 0) {
            totalRead += n.toLong()
            reportIfNeeded()
        }
        return n
    }

    override fun close() = delegate.close()

    private fun reportIfNeeded() {
        if (totalRead - lastReported >= 64 * 1024L) {
            lastReported = totalRead
            onBytesRead(totalRead)
        }
    }
}

object EpgParser {
    private const val MAX_PROGRAMS_PER_CHANNEL = 160
    private const val LOW_RAM_MAX_PROGRAMS_PER_CHANNEL = 60
    private const val PAST_WINDOW_MS = 2L * 60 * 60 * 1000L
    private const val FUTURE_WINDOW_MS = 36L * 60 * 60 * 1000L
    private const val LOW_RAM_FUTURE_WINDOW_MS = 12L * 60 * 60 * 1000L

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun emitProgress(onProgress: (EpgProgress) -> Unit, progress: EpgProgress) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onProgress(progress)
        } else {
            mainHandler.post { onProgress(progress) }
        }
    }

    private fun newDateFormat(pattern: String): SimpleDateFormat =
        SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }

    suspend fun loadEpg(
        context: Context,
        epgUrl: String,
        allowedChannelKeys: Set<String> = emptySet(),
        isLowMemory: Boolean = false,
        onProgress: (EpgProgress) -> Unit = {}
    ): Map<String, List<EpgProgram>> = withContext(Dispatchers.IO) {
        val epgDir = File(context.cacheDir, "epg").apply { mkdirs() }
        val tempDownload = File(epgDir, "epg_download.tmp")
        val xmlFile = File(epgDir, "epg_unpacked.xml")

        try {
            downloadWithRetry(epgUrl, tempDownload, onProgress)
            emitProgress(onProgress, EpgProgress.Preparing)
            unpackSmart(tempDownload, xmlFile, epgUrl)
            if (!xmlFile.exists() || xmlFile.length() == 0L) {
                throw IOException("Не удалось подготовить файл EPG")
            }
            val parsed = parseXmlFile(
                xmlFile = xmlFile,
                allowedKeys = allowedChannelKeys,
                futureWindowMs = if (isLowMemory) LOW_RAM_FUTURE_WINDOW_MS else FUTURE_WINDOW_MS,
                maxPerChannel = if (isLowMemory) LOW_RAM_MAX_PROGRAMS_PER_CHANNEL else MAX_PROGRAMS_PER_CHANNEL,
                onProgress = onProgress
            )
            val totalPrograms = parsed.values.sumOf { it.size }
            emitProgress(onProgress, EpgProgress.Done(channels = parsed.size, programs = totalPrograms))
            parsed
        } finally {
            if (tempDownload.exists()) tempDownload.delete()
            if (xmlFile.exists()) xmlFile.delete()
        }
    }

    private suspend fun downloadWithRetry(
        epgUrl: String,
        target: File,
        onProgress: (EpgProgress) -> Unit
    ) {
        var lastError: Exception? = null
        val delaysMs = listOf(0L, 1200L, 2500L)
        for ((attempt, waitMs) in delaysMs.withIndex()) {
            if (waitMs > 0L) delay(waitMs)
            try {
                downloadToFile(epgUrl, target, onProgress)
                return
            } catch (e: CancellationException) {
                if (target.exists()) target.delete()
                throw e
            } catch (e: Exception) {
                lastError = e
                if (target.exists()) target.delete()
                if (attempt == delaysMs.lastIndex) break
            }
        }
        throw lastError ?: IOException("Не удалось загрузить EPG")
    }

    private fun downloadToFile(
        epgUrl: String,
        target: File,
        onProgress: (EpgProgress) -> Unit
    ) {
        val conn = (URL(epgUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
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
            val contentLength = conn.contentLengthLong
            val rawStream = conn.inputStream
            var downloaded = 0L
            var lastPercent = -1

            rawStream.use { src ->
                BufferedOutputStream(FileOutputStream(target), 32 * 1024).use { dst ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        dst.write(buf, 0, n)
                        downloaded += n.toLong()
                        val pct = if (contentLength > 0L) {
                            ((downloaded * 100L) / contentLength).toInt().coerceIn(0, 100)
                        } else {
                            null
                        }
                        if (pct == null || pct != lastPercent) {
                            lastPercent = pct ?: -1
                            emitProgress(onProgress, EpgProgress.Downloading(pct, downloaded))
                        }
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
                copyStream(
                    GZIPInputStream(BufferedInputStream(FileInputStream(downloadFile), 32 * 1024)),
                    xmlFile
                )
                return
            } catch (_: ZipException) {
                throw IOException("Повреждённый GZIP архив EPG")
            } catch (_: IOException) {
                if (isGzipMagic) throw IOException("Ошибка распаковки GZIP EPG")
            }
        }
        copyStream(BufferedInputStream(FileInputStream(downloadFile), 32 * 1024), xmlFile)
    }

    private fun copyStream(input: InputStream, target: File) {
        target.parentFile?.mkdirs()
        input.use { src ->
            BufferedOutputStream(FileOutputStream(target), 32 * 1024).use { dst ->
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

    private fun parseXmlFile(
        xmlFile: File,
        allowedKeys: Set<String>,
        futureWindowMs: Long,
        maxPerChannel: Int,
        onProgress: (EpgProgress) -> Unit
    ): Map<String, List<EpgProgram>> {
        val now = System.currentTimeMillis()
        val minEnd = now - PAST_WINDOW_MS
        val maxStart = now + futureWindowMs
        val totalBytes = xmlFile.length().coerceAtLeast(1L)

        val map = mutableMapOf<String, MutableList<EpgProgram>>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)

        val fmtWithTz = newDateFormat("yyyyMMddHHmmss Z")
        val fmtPlain = newDateFormat("yyyyMMddHHmmss")

        var parsedCount = 0
        var lastPct = -1

        val counting = CountingInputStream(
            BufferedInputStream(FileInputStream(xmlFile), 32 * 1024)
        ) { readBytes ->
            val pct = ((readBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
            if (pct != lastPct) {
                lastPct = pct
                emitProgress(onProgress, EpgProgress.Parsing(pct, parsedCount))
            }
        }

        counting.use { stream ->
            parser.setInput(stream, "UTF-8")

            var eventType = parser.eventType
            var currentChannelId = ""
            var currentStart = 0L
            var currentEnd = 0L
            var titleBuilder: StringBuilder? = null
            var descBuilder: StringBuilder? = null
            var inProgramme = false
            var currentTag = ""

            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name ?: ""
                        if (currentTag == "programme") {
                            currentChannelId = (parser.getAttributeValue(null, "channel") ?: "").trim()
                            val key = currentChannelId.lowercase(Locale.US)
                            val keyAllowed = allowedKeys.isEmpty() || key in allowedKeys
                            currentStart = parseDate(parser.getAttributeValue(null, "start"), fmtWithTz, fmtPlain)
                            currentEnd = parseDate(parser.getAttributeValue(null, "stop"), fmtWithTz, fmtPlain)
                            val inWindow = (currentEnd == 0L || currentEnd >= minEnd) &&
                                (currentStart == 0L || currentStart <= maxStart)

                            inProgramme = key.isNotBlank() && keyAllowed && inWindow
                            titleBuilder = if (inProgramme) StringBuilder() else null
                            descBuilder = null
                        } else if (inProgramme && currentTag == "desc" && descBuilder == null) {
                            descBuilder = StringBuilder()
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inProgramme && parser.text != null) {
                            when (currentTag) {
                                "title" -> titleBuilder?.append(parser.text)
                                "desc" -> descBuilder?.append(parser.text)
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "programme" && inProgramme) {
                            val title = titleBuilder?.toString()?.trim().orEmpty()
                            if (title.isNotEmpty()) {
                                val key = currentChannelId.lowercase(Locale.US)
                                val bucket = map.getOrPut(key) { ArrayList(32) }
                                if (bucket.size < maxPerChannel) {
                                    bucket.add(
                                        EpgProgram(
                                            channelId = currentChannelId,
                                            title = title,
                                            startMillis = currentStart,
                                            endMillis = currentEnd,
                                            description = descBuilder?.toString()?.trim().orEmpty()
                                        )
                                    )
                                    parsedCount++
                                }
                            }
                            inProgramme = false
                            titleBuilder = null
                            descBuilder = null
                        }
                        currentTag = ""
                    }
                }
                eventType = parser.next()
            }
        }

        map.values.forEach { list -> list.sortBy { it.startMillis } }
        return map
    }

    private fun parseDate(
        raw: String?,
        fmtWithTz: SimpleDateFormat,
        fmtPlain: SimpleDateFormat
    ): Long {
        if (raw.isNullOrBlank()) return 0L
        val trimmed = raw.trim()
        fmtWithTz.parse(trimmed, ParsePosition(0))?.let { return it.time }
        fmtPlain.parse(trimmed, ParsePosition(0))?.let { return it.time }
        return 0L
    }
}
