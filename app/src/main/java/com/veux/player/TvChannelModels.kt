package com.veux.player

data class TvChannelItem(
    val number: Int,
    val name: String,
    val url: String = "",
    val logo: String? = null,
    val epgTitle: String? = null
)
