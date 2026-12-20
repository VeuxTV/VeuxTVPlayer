package com.veux.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone
import java.util.UUID

class AppStorage(context: Context) {
    private val prefs = context.getSharedPreferences("veuxplayer_prefs", Context.MODE_PRIVATE)

    companion object {
        // СЮДА ПОДСТАВЬ СВОЮ ССЫЛКУ НА EPG (xmltv.xml или .xml.gz)
        const val DEFAULT_EPG_URL = ""
    }

    fun getPlaylists(): List<PlaylistEntry> {
        val raw = prefs.getString("playlists_json", null)
        if (raw.isNullOrBlank()) {
            val legacy = prefs.getString("playlist_url", "http://192.168.1.10/playlist.m3u") ?: ""
            return if (legacy.isNotBlank()) {
                listOf(PlaylistEntry(id = "default", name = "Основной", url = legacy))
            } else emptyList()
        }
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { i ->
            val obj = arr.getJSONObject(i)
            PlaylistEntry(
                id = obj.optString("id", UUID.randomUUID().toString()),
                name = obj.optString("name", "Плейлист"),
                url = obj.optString("url", "")
            )
        }
    }

    fun savePlaylists(list: List<PlaylistEntry>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("url", p.url)
            })
        }
        prefs.edit().putString("playlists_json", arr.toString()).apply()
    }

    fun getActivePlaylistId(): String? = prefs.getString("active_playlist_id", null)
    fun setActivePlaylistId(id: String) = prefs.edit().putString("active_playlist_id", id).apply()

    fun getEpgUrl(): String {
        val saved = prefs.getString("epg_url", null)
        return if (saved.isNullOrBlank()) DEFAULT_EPG_URL else saved.trim()
    }

    fun setEpgUrl(url: String) = prefs.edit().putString("epg_url", url.trim()).apply()

    fun getLastEpgUpdate(): Long = prefs.getLong("epg_last_update", 0L)
    fun setLastEpgUpdate(ts: Long) = prefs.edit().putLong("epg_last_update", ts).apply()

    fun isShowClock(): Boolean = prefs.getBoolean("show_clock", true)
    fun setShowClock(show: Boolean) = prefs.edit().putBoolean("show_clock", show).apply()

    fun getTimeZoneId(): String = prefs.getString("timezone_id", TimeZone.getDefault().id) ?: TimeZone.getDefault().id
    fun setTimeZoneId(id: String) = prefs.edit().putString("timezone_id", id).apply()

    fun getViewMode(): ViewMode = runCatching {
        ViewMode.valueOf(prefs.getString("view_mode", ViewMode.LIST.name) ?: ViewMode.LIST.name)
    }.getOrDefault(ViewMode.LIST)

    fun setViewMode(mode: ViewMode) = prefs.edit().putString("view_mode", mode.name).apply()
}
