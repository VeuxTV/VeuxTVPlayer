package com.veux.player

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingManager(private val context: Context) {

    private var job: Job? = null

    @Volatile
    var isRecording: Boolean = false
        private set

    var activeChannelName: String? = null
        private set

    fun buildDefaultFileName(channelName: String): String {
        val safeName = channelName.replace(Regex("""[^\p{L}\p{N}_-]+"""), "_").take(32)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        return "${safeName.ifBlank { "channel" }}_$stamp.ts"
    }

    fun startRecordingToUri(
        scope: CoroutineScope,
        uri: Uri,
        channel: TvChannel,
        userAgent: String?,
        referer: String?,
        onStatus: (String) -> Unit,
        onFinished: (String) -> Unit
    ) {
        stopRecording()
        isRecording = true
        activeChannelName = channel.name

        job = scope.launch(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            var output: OutputStream? = null
            var totalBytes = 0L

            try {
                if (channel.url.contains(".m3u8", ignoreCase = true)) {
                    onStatus("HLS-поток: запись сырого потока может быть нестабильной")
                }

                connection = (URL(channel.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12_000
                    readTimeout = 15_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", channel.userAgent ?: userAgent ?: "VeuxPlayer/1.0")
                    val ref = channel.referer ?: referer
                    if (!ref.isNullOrBlank()) {
                        setRequestProperty("Referer", ref)
                    }
                }

                output = context.contentResolver.openOutputStream(uri, "w")
                    ?: error("Не удалось открыть файл для записи")

                val buffer = ByteArray(16 * 1024)
                connection.inputStream.use { input ->
                    output.use { out ->
                        while (isRecording) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            totalBytes += read
                        }
                        out.flush()
                    }
                }
                val mb = totalBytes / (1024.0 * 1024.0)
                onFinished(String.format(Locale.US, "Запись сохранена (%.1f МБ)", mb))
            } catch (e: Exception) {
                if (isRecording) {
                    onFinished("Запись прервана: ${e.localizedMessage ?: "ошибка сети"}")
                } else {
                    val mb = totalBytes / (1024.0 * 1024.0)
                    onFinished(String.format(Locale.US, "Запись остановлена (%.1f МБ)", mb))
                }
            } finally {
                isRecording = false
                activeChannelName = null
                try {
                    output?.close()
                } catch (_: Exception) {
                }
                connection?.disconnect()
            }
        }
    }

    fun startRecordingToFile(
        scope: CoroutineScope,
        targetFile: File,
        channel: TvChannel,
        userAgent: String?,
        referer: String?,
        onStatus: (String) -> Unit,
        onFinished: (String) -> Unit
    ) {
        targetFile.parentFile?.mkdirs()
        startRecordingToUri(
            scope = scope,
            uri = Uri.fromFile(targetFile),
            channel = channel,
            userAgent = userAgent,
            referer = referer,
            onStatus = onStatus,
            onFinished = onFinished
        )
    }

    fun stopRecording() {
        isRecording = false
        job?.cancel()
        job = null
    }
}
