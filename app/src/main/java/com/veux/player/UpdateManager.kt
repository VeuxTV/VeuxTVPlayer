package com.veux.player

import android.content.pm.PackageManager
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val fixedItems: List<String>,
    val newItems: List<String>,
    val otherItems: List<String>,
    val rawChangelog: String
)

object UpdateManager {

    suspend fun checkForUpdate(
        context: Context,
        manifestUrl: String
    ): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "VeuxPlayer-Updater/1.0")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(body)
            val remoteCode = json.optInt("versionCode", 0)
            val currentCode = getCurrentVersionCode(context)
            if (remoteCode <= currentCode) {
                return@withContext Result.success(null)
            }

            val versionName = json.optString("versionName", remoteCode.toString())
            val apkUrl = json.optString("apkUrl", "").trim()
            if (apkUrl.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Не указан apkUrl"))
            }

            val changelog = json.optString("changelog", "")
            val parsed = parseChangelog(changelog)

            Result.success(
                AppUpdateInfo(
                    versionCode = remoteCode,
                    versionName = versionName,
                    apkUrl = apkUrl,
                    fixedItems = parsed.first,
                    newItems = parsed.second,
                    otherItems = parsed.third,
                    rawChangelog = changelog
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun parseChangelog(changelog: String): Triple<List<String>, List<String>, List<String>> {
        val fixed = mutableListOf<String>()
        val added = mutableListOf<String>()
        val other = mutableListOf<String>()

        var section = "other"
        changelog.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            val lower = line.lowercase()
            when {
                lower.startsWith("---") && lower.contains("исправ") -> {
                    section = "fixed"
                    val rest = line.removePrefix("---").trim().removePrefix("Исправлено").removePrefix("исправлено").trim()
                    if (rest.isNotEmpty()) fixed.add(rest)
                }
                lower.startsWith("---") && lower.contains("нов") -> {
                    section = "new"
                    val rest = line.removePrefix("---").trim().removePrefix("Новое").removePrefix("новое").trim()
                    if (rest.isNotEmpty()) added.add(rest)
                }
                lower.startsWith("---") && lower.contains("проч") -> {
                    section = "other"
                    val rest = line.removePrefix("---").trim().removePrefix("Прочее").removePrefix("прочее").trim()
                    if (rest.isNotEmpty()) other.add(rest)
                }
                else -> {
                    val cleaned = line.removePrefix("-").removePrefix("•").trim()
                    when (section) {
                        "fixed" -> fixed.add(cleaned)
                        "new" -> added.add(cleaned)
                        else -> other.add(cleaned)
                    }
                }
            }
        }
        return Triple(fixed, added, other)
    }

    fun formatChangelogForDialog(info: AppUpdateInfo): String = buildString {
        appendLine("Версия: ${info.versionName} (${info.versionCode})")
        appendLine()
        appendLine("--- Исправлено")
        if (info.fixedItems.isEmpty()) appendLine("• Нет изменений")
        else info.fixedItems.forEach { appendLine("• $it") }

        appendLine()
        appendLine("--- Новое")
        if (info.newItems.isEmpty()) appendLine("• Нет изменений")
        else info.newItems.forEach { appendLine("• $it") }

        appendLine()
        appendLine("--- Прочее")
        if (info.otherItems.isEmpty()) appendLine("• Нет изменений")
        else info.otherItems.forEach { appendLine("• $it") }
    }.trim()

    fun downloadAndInstallApk(
        context: Context,
        info: AppUpdateInfo,
        onStatus: (String) -> Unit
    ) {
        val fileName = "VeuxPlayer_${info.versionName}.apk"
        val targetFile = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), fileName)
        if (targetFile.exists()) {
            targetFile.delete()
        }

        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(info.apkUrl))
            .setTitle("VeuxPlayer ${info.versionName}")
            .setDescription("Загрузка обновления")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName)

        val downloadId = dm.enqueue(request)
        onStatus("Загрузка обновления ${info.versionName}...")

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (id != downloadId) return
                try {
                    ctx.unregisterReceiver(this)
                } catch (_: Exception) {
                }

                val query = DownloadManager.Query().setFilterById(downloadId)
                dm.query(query)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                        val status = if (statusIdx >= 0) cursor.getInt(statusIdx) else -1
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            installApkFile(ctx, targetFile)
                        } else {
                            onStatus("Ошибка загрузки обновления")
                        }
                    }
                }
            }
        }

        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun installApkFile(context: Context, apkFile: File) {
        if (!apkFile.exists()) return
        val authority = "${context.packageName}.fileprovider"
        val uri: Uri = FileProvider.getUriForFile(context, authority, apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

        @Suppress("DEPRECATION")
    private fun getCurrentVersionCode(context: Context): Int {
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageManagerFlags.of(0)
            )
        } else {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode.toInt()
        } else {
            pkgInfo.versionCode
        }
    }
