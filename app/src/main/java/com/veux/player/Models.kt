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
