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
