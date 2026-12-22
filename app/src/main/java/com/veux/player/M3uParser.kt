package com.veux.player

object M3uParser {
    private val groupRegex = Regex("""group-title="([^"]*)"""")
    private val logoRegex = Regex("""tvg-logo="([^"]*)"""")
    private val idRegex = Regex("""tvg-id="([^"]*)"""")
    private val tvgNameRegex = Regex("""tvg-name="([^"]*)"""")

    fun parse(content: String): List<TvChannel> {
        val channels = mutableListOf<TvChannel>()
        var pendingName = ""
        var pendingGroup = "Эфир"
        var pendingLogo: String? = null
        var pendingId: String? = null
        var pendingTvgName: String? = null

        content.lineSequence()
            .map { it.trim() }
            .forEach { line ->
                when {
                    line.startsWith("#EXTINF:") -> {
                        pendingGroup = groupRegex.find(line)?.groupValues?.get(1)?.trim()?.ifBlank { "Эфир" } ?: "Эфир"
                        pendingLogo = logoRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        pendingId = idRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        pendingTvgName = tvgNameRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        val afterComma = line.substringAfterLast(",", "").trim()
                        pendingName = afterComma.ifBlank { pendingTvgName ?: "Канал" }
                    }
                    line.isNotEmpty() && !line.startsWith("#") -> {
                        channels += TvChannel(
                            name = pendingName.ifBlank { "Канал ${channels.size + 1}" },
                            url = line,
                            group = pendingGroup,
                            logo = pendingLogo,
                            tvgId = pendingId,
                            tvgName = pendingTvgName
                        )
                        pendingName = ""
                        pendingGroup = "Эфир"
                        pendingLogo = null
                        pendingId = null
                        pendingTvgName = null
                    }
                }
            }
        return channels
    }
}
