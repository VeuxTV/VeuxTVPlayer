package com.veuxtv.plus

data class TvChannel(
    val name: String,
    val url: String,
    val group: String = "Эфир",
    val logo: String? = null,
    val tvgId: String? = null
)

data class PlaylistEntry(
    val id: String,
    val name: String,
    val url: String
)

data class EpgProgram(
    val channelId: String,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String = ""
)
