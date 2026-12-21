package com.veuxplayer.app

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

enum class UpdateInterval(val days: Int, val label: String) {
    DAILY(1, "Каждый день"),
    EVERY_3_DAYS(3, "Раз в 3 дня"),
    WEEKLY(7, "Раз в неделю"),
    MANUAL(0, "Вручную")
}

data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val changelog: String
)

object UpdaterPrefs {
    private const val PREFS_NAME = "veux_updater_prefs"
    private const val KEY_INTERVAL_DAYS = "update_interval_days"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"

    fun getInterval(context: Context): UpdateInterval {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val days = prefs.getInt(KEY_INTERVAL_DAYS, UpdateInterval.WEEKLY.days)
        return UpdateInterval.entries.firstOrNull { it.days == days } ?: UpdateInterval.WEEKLY
    }

    fun setInterval(context: Context, interval: UpdateInterval) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_INTERVAL_DAYS, interval.days)
            .apply()
    }

    fun shouldAutoCheck(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val interval = getInterval(context)
        if (interval == UpdateInterval.MANUAL) return false

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastCheck = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        val intervalMs = interval.days * 24L * 60L * 60L * 1000L
        return nowMs - lastCheck >= intervalMs
    }

    fun markCheckedNow(context: Context, nowMs: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK_MS, nowMs)
            .apply()
    }
}

class AppUpdater(
    private val context: Context,
    private val manifestUrl: String
) {
    fun currentVersionCode(): Int {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                info.versionCode
            }
        } catch (_: Exception) {
            1
        }
    }

    suspend fun checkForUpdate(force: Boolean = false): Result<ReleaseInfo?> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!force && !UpdaterPrefs.shouldAutoCheck(context)) {
                    return@runCatching null
                }

                val connection = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }

                val body = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()

                UpdaterPrefs.markCheckedNow(context)

                val json = JSONObject(body)
                val remoteCode = json.optInt("versionCode", 0)
                val remoteName = json.optString("versionName", "")
                val apkUrl = json.optString("apkUrl", "")
                val changelog = json.optString("changelog", "Доступно обновление.")

                if (remoteCode > currentVersionCode() && apkUrl.isNotBlank()) {
                    ReleaseInfo(
                        versionCode = remoteCode,
                        versionName = remoteName,
                        apkUrl = apkUrl,
                        changelog = changelog
                    )
                } else {
                    null
                }
            }
        }

    fun enqueueDownload(release: ReleaseInfo): Long {
        val fileName = "VeuxPlayer-${release.versionName.ifBlank { release.versionCode }}.apk"
        val request = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle("VeuxPlayer ${release.versionName}")
            .setDescription("Загрузка обновления")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)

        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return dm.enqueue(request)
    }

    fun installApk(apkFile: File) {
        val authority = "${context.packageName}.fileprovider"
        val uri: Uri = FileProvider.getUriForFile(context, authority, apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
