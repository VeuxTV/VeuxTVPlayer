package com.veux.player

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class AppStorage(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("veux_player_prefs", Context.MODE_PRIVATE)

    fun getPlaylists(): List<PlaylistEntry> {
        val raw = prefs.getString("playlists_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val name = obj.optString("name")
                    val url = obj.optString("url")
                    val ua = obj.optString("userAgent").ifBlank { null }
                    val ref = obj.optString("referer").ifBlank { null }
                    if (id.isNotBlank() && url.isNotBlank()) {
                        add(PlaylistEntry(id, name.ifBlank { "Плейлист" }, url, ua, ref))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun savePlaylists(list: List<PlaylistEntry>) {
        val arr = JSONArray()
        for (item in list) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("url", item.url)
            if (!item.userAgent.isNullOrBlank()) obj.put("userAgent", item.userAgent)
            if (!item.referer.isNullOrBlank()) obj.put("referer", item.referer)
            arr.put(obj)
        }
        prefs.edit().putString("playlists_json", arr.toString()).apply()
    }

    fun getActivePlaylistId(): String =
        prefs.getString("active_playlist_id", "") ?: ""

    fun setActivePlaylistId(id: String) {
        prefs.edit().putString("active_playlist_id", id).apply()
    }

    fun getEpgUrl(): String =
        prefs.getString("epg_url", DEFAULT_EPG_URL) ?: DEFAULT_EPG_URL

    fun setEpgUrl(url: String) {
        prefs.edit().putString("epg_url", url).apply()
    }

    fun getLastEpgUpdate(): Long =
        prefs.getLong("last_epg_update", 0L)

    fun setLastEpgUpdate(timestamp: Long) {
        prefs.edit().putLong("last_epg_update", timestamp).apply()
    }

    fun isShowClock(): Boolean =
        prefs.getBoolean("show_clock", true)

    fun setShowClock(show: Boolean) {
        prefs.edit().putBoolean("show_clock", show).apply()
    }

    fun getTimeZoneId(): String =
        prefs.getString("timezone_id", "Europe/Moscow") ?: "Europe/Moscow"

    fun setTimeZoneId(zoneId: String) {
        prefs.edit().putString("timezone_id", zoneId).apply()
    }

    fun isAutoStartApp(): Boolean =
        prefs.getBoolean("auto_start_app", false)

    fun setAutoStartApp(enabled: Boolean) {
        prefs.edit().putBoolean("auto_start_app", enabled).apply()
    }

    fun isAutoStartChannel(): Boolean =
        prefs.getBoolean("auto_start_channel", false)

    fun setAutoStartChannel(enabled: Boolean) {
        prefs.edit().putBoolean("auto_start_channel", enabled).apply()
    }

    fun getLastChannelIndex(): Int =
        prefs.getInt("last_channel_index", 0)

    fun setLastChannelIndex(index: Int) {
        prefs.edit().putInt("last_channel_index", index.coerceAtLeast(0)).apply()
    }

    fun getViewMode(): ViewMode {
        val raw = prefs.getString("view_mode", ViewMode.LIST.name) ?: ViewMode.LIST.name
        return try {
            ViewMode.valueOf(raw)
        } catch (_: Exception) {
            ViewMode.LIST
        }
    }

    fun setViewMode(mode: ViewMode) {
        prefs.edit().putString("view_mode", mode.name).apply()
    }

    fun isFillAspectRatio(): Boolean =
        prefs.getBoolean("aspect_fill", false)

    fun setFillAspectRatio(fill: Boolean) {
        prefs.edit().putBoolean("aspect_fill", fill).apply()
    }

    fun isAutoAspectFillEnabled(): Boolean =
        prefs.getBoolean("auto_aspect_fill", true)

    fun setAutoAspectFillEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("auto_aspect_fill", enabled).apply()
    }

    fun getPlaylistAutoRefreshMinutes(): Int =
        prefs.getInt("playlist_auto_refresh_minutes", 60).coerceIn(0, 1440)

    fun setPlaylistAutoRefreshMinutes(minutes: Int) {
        prefs.edit().putInt("playlist_auto_refresh_minutes", minutes.coerceIn(0, 1440)).apply()
    }

    fun isPipEnabled(): Boolean =
        prefs.getBoolean("pip_enabled", true)

    fun setPipEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("pip_enabled", enabled).apply()
    }

    fun isAutoUpdateEnabled(): Boolean =
        prefs.getBoolean("auto_update_enabled", true)

    fun setAutoUpdateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("auto_update_enabled", enabled).apply()
    }

    fun getUpdateManifestUrl(): String =
        prefs.getString("update_manifest_url", DEFAULT_UPDATE_MANIFEST_URL)
            ?: DEFAULT_UPDATE_MANIFEST_URL

    fun setUpdateManifestUrl(url: String) {
        prefs.edit().putString("update_manifest_url", url).apply()
    }

    companion object {
        const val DEFAULT_EPG_URL = "https://iptvx.one/epg/epg.xml.gz"
        const val DEFAULT_UPDATE_MANIFEST_URL =
            "https://raw.githubusercontent.com/VeuxTV/VeuxTVPlayer/refs/heads/main/update.json"
    }
}
