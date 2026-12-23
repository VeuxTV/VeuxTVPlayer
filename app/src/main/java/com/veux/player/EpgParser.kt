package com.veux.player

import android.content.Context
import android.util.Xml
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

object EpgParser {
    private const val MAX_PROGRAMS_PER_CHANNEL = 160
    private const val PAST_WINDOW_MS = 2L * 60 * 60 * 1000L
    private const val FUTURE_WINDOW_MS = 36L * 60 * 60 * 1000L

    private fun newDateFormat(pattern: String): SimpleDateFormat =
        SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }

    suspend fun loadEpg(
        context: Context,
        epgUrl: String,
        allowedChannelKeys: Set<String> = emptySet(),
        isLowMemory: Boolean = false
    ): Map<String, List<EpgProgram>> = withContext(Dispatchers.IO) {
        val epgDir = File(context.cacheDir, "epg").apply { mkdirs() }
        val tempDownload = File(epgDir, "epg_download.tmp")
        val xmlFile = File(epgDir, "epg_unpacked.xml")

        try {
            downloadWithRetry(epgUrl, tempDownload)
            unpackSmart(tempDownload, xmlFile, epgUrl)
            parseXmlFile(
                xmlFile = xmlFile,
                allowedKeys = allowedChannelKeys,
                futureWindowMs = if (isLowMemory) 24L * 60 * 60 * 1000L else FUTURE_WINDOW_MS,
                maxPerChannel = if (isLowMemory) 90 else MAX_PROGRAMS_PER_CHANNEL
            )
        } finally {
            if (tempDownload.exists()) tempDownload.delete()
            if (xmlFile.exists()) xmlFile.delete()
        }
    }

    private suspend fun downloadWithRetry(epgUrl: String, target: File) {
        var lastError: Exception? = null
        val delaysMs = listOf(0L, 1200L, 2500L)
        for ((attempt, waitMs) in delaysMs.withIndex()) {
            if (waitMs > 0L) delay(waitMs)
            try {
                downloadToFile(epgUrl, target)
                return
            } catch (e: Exception) {
                lastError = e
                if (target.exists()) target.delete()
                if (attempt == delaysMs.lastIndex) break
            }
        }
        throw lastError ?: IOException("Не удалось загрузить EPG")
    }

    private fun downloadToFile(epgUrl: String, target: File) {
        val conn = (URL(epgUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept-Encoding", "gzip, identity")
            setRequestProperty("User-Agent", "VeuxPlayer/1.1")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code при загрузке EPG")
            }
            val rawStream = conn.inputStream
            val input: InputStream = if (conn.contentEncoding.equals("gzip", ignoreCase = true)) {
                GZIPInputStream(rawStream)
            } else {
                rawStream
            }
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
                copyStream(GZIPInputStream(BufferedInputStream(FileInputStream(downloadFile), 32 * 1024)), xmlFile)
                return
            } catch (_: ZipException) {
            } catch (_: IOException) {
                if (!isGzipMagic) {
                    copyStream(BufferedInputStream(FileInputStream(downloadFile), 32 * 1024), xmlFile)
                    return
                }
                throw IOException("Ошибка распаковки GZIP EPG")
            }
        }
        copyStream(BufferedInputStream(FileInputStream(downloadFile), 32 * 1024), xmlFile)
    }

    private fun copyStream(input: InputStream, target: File) {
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
        maxPerChannel: Int
    ): Map<String, List<EpgProgram>> {
        val now = System.currentTimeMillis()
        val minEnd = now - PAST_WINDOW_MS
        val maxStart = now + futureWindowMs

        val map = mutableMapOf<String, MutableList<EpgProgram>>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)

        val fmtWithTz = newDateFormat("yyyyMMddHHmmss Z")
        val fmtPlain = newDateFormat("yyyyMMddHHmmss")

        BufferedInputStream(FileInputStream(xmlFile), 32 * 1024).use { stream ->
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
```[cite: 11]

### Правки в `MainActivity.kt`

Передайте ключи каналов из `allChannels` в `EpgParser.loadEpg(...)`, чтобы отсеивать чужие каналы ещё на этапе парсинга (на скриншоте ТВ видно, что их сотни)[cite: 8, 9, 11]:

```kotlin
private var isRefreshingEpg = false
private var isEpgDirtyForUi = false

private fun buildEpgChannelKeys(): Set<String> =
    buildSet {
        for (ch in allChannels) {
            ch.tvgId?.takeIf { it.isNotBlank() }?.let { add(it.trim().lowercase(Locale.US)) }
            ch.tvgName?.takeIf { it.isNotBlank() }?.let { add(it.trim().lowercase(Locale.US)) }
            if (ch.name.isNotBlank()) add(ch.name.trim().lowercase(Locale.US))
        }
    }

private fun refreshEpg(url: String) {
    if (url.isBlank() || isRefreshingEpg) return
    isRefreshingEpg = true
    storage.setEpgUrl(url)
    tvStatus.text = "Обновление EPG..."
    val keys = buildEpgChannelKeys()
    val lowMem = isTelevision(this)
    lifecycleScope.launch {
        try {
            val loadedMap = EpgParser.loadEpg(
                context = applicationContext,
                epgUrl = url,
                allowedChannelKeys = keys,
                isLowMemory = lowMem
            )
            if (isFinishing || isDestroyed) return@launch
            epgMap = loadedMap
            storage.setLastEpgUpdate(System.currentTimeMillis())
            if (isFullscreenPlayer) {
                isEpgDirtyForUi = true
                if (allChannels.isNotEmpty()) {
                    val ch = allChannels[currentIndex.mod(allChannels.size)]
                    tvOverlayEpg.text = getCurrentProgram(ch)?.title ?: channelCategory(ch)
                }
            } else {
                applyLayoutManager()
                syncDrawerAdapter()
                isEpgDirtyForUi = false
            }
            tvStatus.text = "EPG обновлён (${loadedMap.size})"
        } catch (e: Exception) {
            if (isFinishing || isDestroyed) return@launch
            tvStatus.text = "Ошибка EPG: ${e.localizedMessage}"
        } finally {
            isRefreshingEpg = false
        }
    }
}
```[cite: 9, 11]
