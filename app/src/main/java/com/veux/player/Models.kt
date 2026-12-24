package com.veux.player

data class TvChannel(
    val name: String,
    val url: String,
    val group: String = "Эфир",
    val logo: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val userAgent: String? = null,
    val referer: String? = null
)

data class TvChannelItem(
    val number: Int,
    val name: String,
    val url: String,
    val logo: String? = null,
    val epgTitle: String? = null
)

data class PlaylistEntry(
    val id: String,
    val name: String,
    val url: String,
    val userAgent: String? = null,
    val referer: String? = null
)

data class EpgProgram(
    val channelId: String,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String = ""
)

data class LoadedPlaylist(
    val channels: List<TvChannel>,
    val userAgent: String? = null,
    val referer: String? = null
)

enum class ViewMode { LIST, TILE, GRID }
```[cite: 7]

#### 2. `M3uParser.kt`
```kotlin
package com.veux.player

object M3uParser {
    private val groupRegex = Regex("""group-title="([^"]*)"""")
    private val logoRegex = Regex("""tvg-logo="([^"]*)"""")
    private val idRegex = Regex("""tvg-id="([^"]*)"""")
    private val tvgNameRegex = Regex("""tvg-name="([^"]*)"""")
    private val uaRegex = Regex("""(?:http-user-agent|user-agent)=([^\r\n]+)""", RegexOption.IGNORE_CASE)
    private val refRegex = Regex("""(?:http-refer+er|referer)=([^\r\n]+)""", RegexOption.IGNORE_CASE)

    fun parse(content: String): List<TvChannel> = parseWithHeaders(content).channels

    fun parseWithHeaders(content: String): LoadedPlaylist {
        val channels = ArrayList<TvChannel>(128)
        var playlistUa: String? = null
        var playlistRef: String? = null

        var pendingName = ""
        var pendingGroup = "Эфир"
        var pendingLogo: String? = null
        var pendingId: String? = null
        var pendingTvgName: String? = null
        var pendingUa: String? = null
        var pendingRef: String? = null
        var seenFirstChannel = false

        content.lineSequence()
            .map { it.trim() }
            .forEach { line ->
                when {
                    line.startsWith("#EXTM3U", ignoreCase = true) -> {
                        if (playlistUa == null) {
                            playlistUa = uaRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }
                        }
                        if (playlistRef == null) {
                            playlistRef = refRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }
                        }
                    }

                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                        val ua = uaRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }
                        val ref = refRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }
                        if (!seenFirstChannel && ua != null && playlistUa == null) playlistUa = ua
                        if (!seenFirstChannel && ref != null && playlistRef == null) playlistRef = ref
                        if (ua != null) pendingUa = ua
                        if (ref != null) pendingRef = ref
                    }

                    line.startsWith("#EXTINF:", ignoreCase = true) -> {
                        pendingGroup = groupRegex.find(line)?.groupValues?.get(1)?.trim()?.ifBlank { "Эфир" } ?: "Эфир"
                        pendingLogo = logoRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        pendingId = idRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        pendingTvgName = tvgNameRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        val afterComma = line.substringAfterLast(",", "").trim()
                        pendingName = afterComma.ifBlank { pendingTvgName ?: "Канал" }
                    }

                    line.isNotEmpty() && !line.startsWith("#") -> {
                        seenFirstChannel = true
                        channels += TvChannel(
                            name = pendingName.ifBlank { "Канал ${channels.size + 1}" },
                            url = line,
                            group = pendingGroup,
                            logo = pendingLogo,
                            tvgId = pendingId,
                            tvgName = pendingTvgName,
                            userAgent = pendingUa,
                            referer = pendingRef
                        )
                        pendingName = ""
                        pendingGroup = "Эфир"
                        pendingLogo = null
                        pendingId = null
                        pendingTvgName = null
                        pendingUa = null
                        pendingRef = null
                    }
                }
            }

        return LoadedPlaylist(
            channels = channels,
            userAgent = playlistUa,
            referer = playlistRef
        )
    }
}
```[cite: 8]

#### 3. `TvRepository.kt`
```kotlin
package com.veux.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class TvRepository(cacheDir: File) {
    private val cacheFile = File(cacheDir, "veuxplayer_playlist.m3u")

    suspend fun loadPlaylist(
        playlistUrl: String,
        requestHeaders: Map<String, String> = emptyMap()
    ): Result<LoadedPlaylist> = withContext(Dispatchers.IO) {
        try {
            val connection = (URL(playlistUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                requestMethod = "GET"
                requestHeaders.forEach { (k, v) ->
                    if (v.isNotBlank()) setRequestProperty(k, v)
                }
            }
            val text = try {
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
            cacheFile.writeText(text)
            Result.success(M3uParser.parseWithHeaders(text))
        } catch (e: Exception) {
            if (cacheFile.exists()) {
                Result.success(M3uParser.parseWithHeaders(cacheFile.readText()))
            } else {
                Result.failure(e)
            }
        }
    }
}
```[cite: 15]

#### 4. `AppStorage.kt`
```kotlin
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
        const val DEFAULT_EPG_URL = "https://example.com/epg.xml.gz"
        const val DEFAULT_UPDATE_MANIFEST_URL =
            "https://raw.githubusercontent.com/YOUR_USER/VeuxTV/main/update.json"
    }
}
```[cite: 14]

#### 5. `ChannelAdapter.kt`
```kotlin
package com.veux.player

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class ChannelAdapter(
    private val onClick: (index: Int, item: TvChannelItem) -> Unit,
    private val onLongClick: ((index: Int, item: TvChannelItem) -> Unit)? = null
) : RecyclerView.Adapter<ChannelAdapter.ChannelViewHolder>() {

    private val items = mutableListOf<TvChannelItem>()
    private var activeIndex: Int = -1

    fun submitList(newItems: List<TvChannelItem>) {
        items.clear()
        items.addAll(newItems)
        if (activeIndex >= items.size) {
            activeIndex = -1
        }
        notifyDataSetChanged()
    }

    fun setActiveIndex(index: Int) {
        val prev = activeIndex
        activeIndex = index
        if (prev in items.indices) notifyItemChanged(prev)
        if (index in items.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelViewHolder {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (10 * density).toInt()

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(padH, padV, padH, padV)
            isFocusable = true
            isFocusableInTouchMode = true
            isLongClickable = true
        }

        val logo = ImageView(context).apply {
            id = View.generateViewId()
            val size = (40 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (10 * density).toInt()
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val title = TextView(context).apply {
            id = View.generateViewId()
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 1
        }

        val epg = TextView(context).apply {
            id = View.generateViewId()
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 12f
            maxLines = 1
        }

        textCol.addView(title)
        textCol.addView(epg)
        row.addView(logo)
        row.addView(textCol)

        return ChannelViewHolder(row, logo, title, epg)
    }

    override fun onBindViewHolder(holder: ChannelViewHolder, position: Int) {
        val item = items[position]
        holder.bind(item, position, position == activeIndex)
    }

    override fun onViewRecycled(holder: ChannelViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.setOnFocusChangeListener(null)
    }

    override fun getItemCount(): Int = items.size

    inner class ChannelViewHolder(
        itemView: View,
        private val ivLogo: ImageView,
        private val tvTitle: TextView,
        private val tvEpg: TextView
    ) : RecyclerView.ViewHolder(itemView) {

        fun bind(item: TvChannelItem, position: Int, isActive: Boolean) {
            tvTitle.text = "${item.number}. ${item.name}"
            tvEpg.text = item.epgTitle ?: "Программа отсутствует"

            if (!item.logo.isNullOrBlank()) {
                ivLogo.visibility = View.VISIBLE
                ivLogo.load(item.logo) { crossfade(false) }
            } else {
                ivLogo.visibility = View.GONE
            }

            itemView.isSelected = isActive
            itemView.setBackgroundColor(
                if (isActive) Color.parseColor("#333B82F6") else Color.TRANSPARENT
            )

            itemView.setOnFocusChangeListener { v, hasFocus ->
                v.setBackgroundColor(
                    when {
                        hasFocus -> Color.parseColor("#662563EB")
                        isActive -> Color.parseColor("#333B82F6")
                        else -> Color.TRANSPARENT
                    }
                )
            }

            itemView.setOnClickListener {
                val idx = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position
                items.getOrNull(idx)?.let { onClick(idx, it) }
            }

            itemView.setOnLongClickListener {
                val idx = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position
                val current = items.getOrNull(idx) ?: return@setOnLongClickListener false
                val handler = onLongClick ?: return@setOnLongClickListener false
                handler(idx, current)
                true
            }
        }
    }
}
```[cite: 13]

#### 6. `activity_main.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<FrameLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="#0E1117">

    <LinearLayout
        android:id="@+id/catalogContainer"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:orientation="vertical"
        android:paddingLeft="8dp"
        android:paddingTop="16dp"
        android:paddingRight="8dp"
        android:paddingBottom="8dp">

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:gravity="center_vertical"
            android:orientation="horizontal">

            <TextView
                android:id="@+id/tvAppTitle"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:ellipsize="end"
                android:maxLines="1"
                android:text="VeuxPlayer"
                android:textColor="#FFFFFF"
                android:textSize="18sp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/tvClock"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginEnd="8dp"
                android:textColor="#9CA3AF"
                android:textSize="13sp" />

            <Button
                android:id="@+id/btnViewMode"
                android:layout_width="wrap_content"
                android:layout_height="36dp"
                android:focusable="true"
                android:focusableInTouchMode="true"
                android:text="Список"
                android:textSize="12sp" />

            <ImageButton
                android:id="@+id/btnMenu"
                android:layout_width="40dp"
                android:layout_height="40dp"
                android:background="?attr/selectableItemBackgroundBorderless"
                android:contentDescription="Меню"
                android:focusable="true"
                android:focusableInTouchMode="true"
                android:src="@android:drawable/ic_menu_more" />
        </LinearLayout>

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="6dp"
            android:orientation="horizontal">

            <Button
                android:id="@+id/btnTabChannels"
                android:layout_width="0dp"
                android:layout_height="36dp"
                android:layout_marginEnd="6dp"
                android:layout_weight="1"
                android:focusable="true"
                android:focusableInTouchMode="true"
                android:text="Каналы"
                android:textSize="12sp" />

            <Button
                android:id="@+id/btnTabCategories"
                android:layout_width="0dp"
                android:layout_height="36dp"
                android:layout_weight="1"
                android:focusable="true"
                android:focusableInTouchMode="true"
                android:text="Категории"
                android:textSize="12sp" />
        </LinearLayout>

        <TextView
            android:id="@+id/tvStatus"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="4dp"
            android:ellipsize="end"
            android:maxLines="1"
            android:textColor="#D1D5DB"
            android:textSize="12sp" />

        <androidx.recyclerview.widget.RecyclerView
            android:id="@+id/recyclerChannels"
            android:layout_width="match_parent"
            android:layout_height="0dp"
            android:layout_marginTop="6dp"
            android:layout_weight="1"
            android:descendantFocusability="afterDescendants" />
    </LinearLayout>

    <FrameLayout
        android:id="@+id/playerContainer"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:background="#000000"
        android:focusable="true"
        android:focusableInTouchMode="true"
        android:visibility="gone">

        <androidx.media3.ui.PlayerView
            android:id="@+id/playerView"
            android:layout_width="match_parent"
            android:layout_height="match_parent"
            android:focusable="false" />

        <TextView
            android:id="@+id/tvChannelNumberBadge"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_gravity="top|end"
            android:layout_marginTop="20dp"
            android:layout_marginEnd="20dp"
            android:background="#CC0B1220"
            android:paddingLeft="14dp"
            android:paddingTop="8dp"
            android:paddingRight="14dp"
            android:paddingBottom="8dp"
            android:textColor="#FFFFFF"
            android:textSize="26sp"
            android:textStyle="bold"
            android:visibility="gone" />

        <LinearLayout
            android:id="@+id/tvChannelDrawer"
            android:layout_width="320dp"
            android:layout_height="match_parent"
            android:layout_gravity="start"
            android:background="#E611161F"
            android:clickable="true"
            android:focusable="false"
            android:orientation="vertical"
            android:padding="10dp"
            android:visibility="gone">

            <TextView
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:paddingBottom="4dp"
                android:text="Каналы в эфире"
                android:textColor="#FFFFFF"
                android:textSize="16sp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/tvDrawerCategory"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:paddingBottom="6dp"
                android:text="◄ Все каналы ►"
                android:textColor="#60A5FA"
                android:textSize="13sp"
                android:textStyle="bold" />

            <androidx.recyclerview.widget.RecyclerView
                android:id="@+id/rvTvDrawerChannels"
                android:layout_width="match_parent"
                android:layout_height="0dp"
                android:layout_weight="1"
                android:descendantFocusability="afterDescendants"
                android:focusable="true"
                android:focusableInTouchMode="true" />
        </LinearLayout>

        <LinearLayout
            android:id="@+id/topOverlay"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:background="#B3000000"
            android:gravity="center_vertical"
            android:orientation="horizontal"
            android:paddingLeft="12dp"
            android:paddingTop="12dp"
            android:paddingRight="12dp"
            android:paddingBottom="12dp"
            android:visibility="gone">

            <ImageView
                android:id="@+id/ivOverlayLogo"
                android:layout_width="36dp"
                android:layout_height="36dp"
                android:layout_marginEnd="10dp"
                android:contentDescription="@string/app_name"
                android:scaleType="fitCenter" />

            <LinearLayout
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:orientation="vertical">

                <TextView
                    android:id="@+id/tvOverlayTitle"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:ellipsize="end"
                    android:maxLines="1"
                    android:textColor="#FFFFFF"
                    android:textSize="16sp"
                    android:textStyle="bold" />

                <TextView
                    android:id="@+id/tvOverlayEpg"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:ellipsize="end"
                    android:maxLines="1"
                    android:textColor="#D1D5DB"
                    android:textSize="12sp" />

                <ProgressBar
                    android:id="@+id/pbOverlayEpg"
                    style="?android:attr/progressBarStyleHorizontal"
                    android:layout_width="match_parent"
                    android:layout_height="4dp"
                    android:layout_marginTop="4dp"
                    android:max="100"
                    android:progress="0"
                    android:progressBackgroundTint="#374151"
                    android:progressTint="#60A5FA"
                    android:visibility="gone" />

                <TextView
                    android:id="@+id/tvOverlayNextEpg"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:layout_marginTop="2dp"
                    android:ellipsize="end"
                    android:maxLines="1"
                    android:textColor="#9CA3AF"
                    android:textSize="11sp"
                    android:visibility="gone" />
            </LinearLayout>

            <TextView
                android:id="@+id/tvOverlayClock"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginEnd="10dp"
                android:textColor="#FFFFFF"
                android:textSize="13sp"
                android:visibility="gone" />

            <Button
                android:id="@+id/btnRecord"
                android:layout_width="wrap_content"
                android:layout_height="36dp"
                android:layout_marginEnd="6dp"
                android:clickable="true"
                android:focusable="true"
                android:text="Rec"
                android:textSize="12sp" />

            <Button
                android:id="@+id/btnPip"
                android:layout_width="wrap_content"
                android:layout_height="36dp"
                android:layout_marginEnd="6dp"
                android:clickable="true"
                android:focusable="true"
                android:text="PiP ON"
                android:textSize="12sp" />

            <Button
                android:id="@+id/btnAspectRatio"
                android:layout_width="wrap_content"
                android:layout_height="36dp"
                android:layout_marginEnd="6dp"
                android:clickable="true"
                android:focusable="true"
                android:text="FIT"
                android:textSize="12sp" />

            <Button
                android:id="@+id/btnExitFullscreen"
                android:layout_width="wrap_content"
                android:layout_height="36dp"
                android:clickable="true"
                android:focusable="true"
                android:text="Свернуть"
                android:textSize="12sp" />
        </LinearLayout>

        <LinearLayout
            android:id="@+id/phoneSwitchOverlay"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_gravity="bottom"
            android:background="#80000000"
            android:clickable="false"
            android:focusable="false"
            android:gravity="center"
            android:orientation="horizontal"
            android:padding="10dp"
            android:visibility="gone">

            <Button
                android:id="@+id/btnPrevChannel"
                android:layout_width="wrap_content"
                android:layout_height="40dp"
                android:layout_marginEnd="16dp"
                android:clickable="true"
                android:focusable="true"
                android:text="◄ Назад" />

            <Button
                android:id="@+id/btnNextChannel"
                android:layout_width="wrap_content"
                android:layout_height="40dp"
                android:clickable="true"
                android:focusable="true"
                android:text="Вперёд ►" />
        </LinearLayout>

        <LinearLayout
            android:id="@+id/reminderBanner"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_gravity="bottom|end"
            android:layout_margin="18dp"
            android:background="#E6111827"
            android:gravity="center_vertical"
            android:orientation="horizontal"
            android:padding="12dp"
            android:visibility="gone">

            <TextView
                android:id="@+id/tvReminderText"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginEnd="12dp"
                android:textColor="#FFFFFF"
                android:textSize="13sp" />

            <Button
                android:id="@+id/btnReminderSwitch"
                android:layout_width="wrap_content"
                android:layout_height="36dp"
                android:text="Переключить"
                android:textSize="12sp" />
        </LinearLayout>

        <TextView
            android:id="@+id/tvPlayerError"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_gravity="center"
            android:background="#CC991B1B"
            android:padding="14dp"
            android:textColor="#FFFFFF"
            android:textSize="15sp"
            android:visibility="gone" />
    </FrameLayout>
</FrameLayout>
```[cite: 9]

Если хочешь, следующим шагом скину полный `MainActivity.kt` уже со всеми этими блоками (PVR, букеты, цифры, `Recall`, EPG-прогресс и `DefaultLoadControl`).
