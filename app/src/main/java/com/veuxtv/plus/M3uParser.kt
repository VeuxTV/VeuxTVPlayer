package com.veuxtv.plus

data class TvChannel(
    val name: String,
    val url: String,
    val group: String = "Эфир",
    val logo: String? = null
)

object M3uParser {
    private val groupRegex = Regex("""group-title="([^"]*)"""")
    private val logoRegex = Regex("""tvg-logo="([^"]*)"""")

    fun parse(content: String): List<TvChannel> {
        val channels = mutableListOf<TvChannel>()
        var pendingName = ""
        var pendingGroup = "Эфир"
        var pendingLogo: String? = null

        content.lineSequence()
            .map { it.trim() }
            .forEach { line ->
                when {
                    line.startsWith("#EXTINF:") -> {
                        pendingGroup = groupRegex.find(line)?.groupValues?.get(1)?.ifBlank { "Эфир" } ?: "Эфир"
                        pendingLogo = logoRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        pendingName = line.substringAfterLast(",", "Канал").trim()
                    }
                    line.isNotEmpty() && !line.startsWith("#") -> {
                        channels += TvChannel(
                            name = pendingName.ifBlank { "Канал ${channels.size + 1}" },
                            url = line,
                            group = pendingGroup,
                            logo = pendingLogo
                        )
                        pendingName = ""
                        pendingGroup = "Эфир"
                        pendingLogo = null
                    }
                }
            }
        return channels
    }
}
