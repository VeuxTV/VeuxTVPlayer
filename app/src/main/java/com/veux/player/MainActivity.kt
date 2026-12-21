package com.veuxplayer.app

import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class EpgMode { DAY, WEEK }

data class EpgProgram(
    val id: String,
    val title: String,
    val description: String,
    val startEpochMs: Long,
    val endEpochMs: Long
)

data class ChannelItem(
    val id: String,
    val number: Int,
    val name: String,
    val group: String,
    val logoUrl: String?,
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val epg: List<EpgProgram> = emptyList()
)

data class AudioBadge(
    val label: String,
    val channelsCount: Int,
    val isSurround: Boolean
)

class MainActivity : ComponentActivity() {

    private val updateManifestUrl = "https://example.com/veuxplayer/update.json"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val updater = AppUpdater(this, updateManifestUrl)

        setContent {
            VeuxMaterialYouTheme {
                VeuxPlayerScreen(
                    updater = updater,
                    onExitApp = { finish() }
                )
            }
        }
    }
}

@Composable
private fun VeuxMaterialYouTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VeuxPlayerScreen(
    updater: AppUpdater,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val prefs = remember { context.getSharedPreferences("veux_iptv_prefs", Context.MODE_PRIVATE) }
    var playlistUrl by remember {
        mutableStateOf(prefs.getString("playlist_url", "https://iptv-org.github.io/iptv/index.m3u") ?: "")
    }

    val playlistLoader = remember { IptvPlaylistLoader(context) }
    var allChannels by remember { mutableStateOf<List<ChannelItem>>(emptyList()) }
    var selectedGroup by remember { mutableStateOf("Все") }
    var searchQuery by remember { mutableStateOf("") }
    var isLoadingPlaylist by remember { mutableStateOf(false) }
    var playlistError by remember { mutableStateOf<String?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }

    val groups = remember(allChannels) {
        listOf("Все") + allChannels.map { it.group }.distinct()
    }

    val visibleChannels = remember(allChannels, selectedGroup, searchQuery) {
        allChannels.filter { ch ->
            val groupMatch = selectedGroup == "Все" || ch.group == selectedGroup
            val queryMatch = searchQuery.isBlank() ||
                ch.name.contains(searchQuery, ignoreCase = true) ||
                ch.number.toString() == searchQuery.trim()
            groupMatch && queryMatch
        }
    }

    var activeChannelIndex by remember { mutableIntStateOf(0) }
    var epgMode by remember { mutableStateOf(EpgMode.DAY) }
    var selectedProgram by remember { mutableStateOf<EpgProgram?>(null) }

    var showExitDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var updateInterval by remember { mutableStateOf(UpdaterPrefs.getInterval(context)) }
    var pendingRelease by remember { mutableStateOf<ReleaseInfo?>(null) }

    var isPlaying by remember { mutableStateOf(true) }
    var audioBadge by remember { mutableStateOf(AudioBadge("Stereo", 2, false)) }

    val httpDataSourceFactory = remember {
        DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(20_000)
    }

    val exoPlayer = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpDataSourceFactory))
            .build()
            .apply {
                playWhenReady = true
            }
    }

    fun playChannel(channel: ChannelItem) {
        playbackError = null
        val headers = if (channel.headers.isNotEmpty()) {
            channel.headers
        } else {
            mapOf("User-Agent" to "VeuxPlayer/1.0 (Android)")
        }
        httpDataSourceFactory.setDefaultRequestProperties(headers)
        exoPlayer.setMediaItem(MediaItem.fromUri(channel.streamUrl))
        exoPlayer.prepare()
        exoPlayer.play()
    }

    fun switchChannel(newIndex: Int) {
        if (visibleChannels.isEmpty()) return
        val wrapped = ((newIndex % visibleChannels.size) + visibleChannels.size) % visibleChannels.size
        activeChannelIndex = wrapped
        playChannel(visibleChannels[wrapped])
    }

    suspend fun loadPlaylist(url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) {
            playlistError = "Укажите ссылку на M3U-плейлист"
            return
        }
        isLoadingPlaylist = true
        playlistError = null
        prefs.edit().putString("playlist_url", cleanUrl).apply()
        try {
            val loaded = playlistLoader.loadFromUrl(cleanUrl, useCacheOnError = true)
            val mapped = loaded.mapIndexed { idx, ch ->
                ChannelItem(
                    id = ch.id,
                    number = if (ch.number > 0) ch.number else idx + 1,
                    name = ch.name,
                    group = ch.group.ifBlank { "Без группы" },
                    logoUrl = ch.logoUrl,
                    streamUrl = ch.streamUrl,
                    headers = ch.headers
                )
            }
            allChannels = mapped
            selectedGroup = "Все"
            activeChannelIndex = 0
            if (mapped.isNotEmpty()) {
                playChannel(mapped.first())
            } else {
                playlistError = "Плейлист пуст или не содержит потоков"
            }
        } catch (e: Exception) {
            playlistError = e.message ?: "Ошибка загрузки плейлиста"
        } finally {
            isLoadingPlaylist = false
        }
    }

    LaunchedEffect(Unit) {
        loadPlaylist(playlistUrl)
        updater.checkForUpdate(force = false)
            .onSuccess { release -> pendingRelease = release }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onTracksChanged(tracks: Tracks) {
                audioBadge = detectAudioBadge(tracks)
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.errorCodeName
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    BackHandler(enabled = !showExitDialog) {
        showExitDialog = true
    }

    val currentChannel = visibleChannels.getOrNull(activeChannelIndex)
    val filteredEpg = remember(currentChannel, epgMode) {
        val ch = currentChannel ?: return@remember emptyList()
        val now = System.currentTimeMillis()
        val windowMs = if (epgMode == EpgMode.DAY) {
            24L * 60L * 60L * 1000L
        } else {
            7L * 24L * 60L * 60L * 1000L
        }
        ch.epg.filter { it.endEpochMs >= now - 2 * 60 * 60 * 1000L && it.startEpochMs <= now + windowMs }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Tv, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = currentChannel?.let { "${it.number}. ${it.name}" } ?: "VeuxPlayer IPTV",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    AssistChip(
                        onClick = { showPlaylistDialog = true },
                        label = { Text("M3U") }
                    )
                    Spacer(Modifier.width(4.dp))
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                if (audioBadge.isSurround) "${audioBadge.label} (${audioBadge.channelsCount}.1)"
                                else audioBadge.label
                            )
                        }
                    )
                    IconButton(onClick = { showSettingsSheet = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Настройки")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    player = exoPlayer
                                    useController = false
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isLoadingPlaylist) {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }
                        playbackError?.let { err ->
                            Text(
                                text = "Ошибка потока: $err",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(8.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { switchChannel(activeChannelIndex - 1) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Пред. канал")
                            }
                            IconButton(
                                onClick = {
                                    val pos = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                    exoPlayer.seekTo(pos)
                                }
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Назад 10с")
                            }
                            IconButton(
                                onClick = {
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                }
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlaying) "Пауза" else "Воспроизвести"
                                )
                            }
                            IconButton(
                                onClick = {
                                    val target = exoPlayer.currentPosition + 10_000L
                                    exoPlayer.seekTo(target)
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Вперёд 10с")
                            }
                            IconButton(onClick = { switchChannel(activeChannelIndex + 1) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "След. канал")
                            }
                        }

                        Text(
                            text = currentChannel?.let { "CH ${it.number}" } ?: "${allChannels.size} ch",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Поиск канала или номера") }
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(groups) { group ->
                    FilterChip(
                        selected = group == selectedGroup,
                        onClick = {
                            selectedGroup = group
                            activeChannelIndex = 0
                        },
                        label = { Text(group) }
                    )
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visibleChannels.size) { index ->
                    val ch = visibleChannels[index]
                    FilterChip(
                        selected = index == activeChannelIndex,
                        onClick = { switchChannel(index) },
                        label = { Text("${ch.number}. ${ch.name}", maxLines = 1) }
                    )
                }
            }

            playlistError?.let { err ->
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Телепрограмма:", style = MaterialTheme.typography.titleMedium)
                FilterChip(
                    selected = epgMode == EpgMode.DAY,
                    onClick = { epgMode = EpgMode.DAY },
                    label = { Text("День") }
                )
                FilterChip(
                    selected = epgMode == EpgMode.WEEK,
                    onClick = { epgMode = EpgMode.WEEK },
                    label = { Text("Неделя") }
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredEpg, key = { it.id }) { program ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedProgram = program }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "${formatTime(program.startEpochMs)} – ${formatTime(program.endEpochMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = program.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (program.description.isNotBlank()) {
                                Text(
                                    text = program.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPlaylistDialog) {
        var draftUrl by remember(playlistUrl) { mutableStateOf(playlistUrl) }
        AlertDialog(
            onDismissRequest = { showPlaylistDialog = false },
            title = { Text("Плейлист M3U / M3U8") },
            text = {
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("URL плейлиста") }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        playlistUrl = draftUrl
                        showPlaylistDialog = false
                        scope.launch { loadPlaylist(draftUrl) }
                    }
                ) { Text("Загрузить") }
            },
            dismissButton = {
                TextButton(onClick = { showPlaylistDialog = false }) { Text("Отмена") }
            }
        )
    }

    selectedProgram?.let { program ->
        AlertDialog(
            onDismissRequest = { selectedProgram = null },
            title = { Text(program.title) },
            text = {
                Column(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${formatDateTime(program.startEpochMs)} – ${formatTime(program.endEpochMs)}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(program.description.ifBlank { "Описание отсутствует." })
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedProgram = null }) { Text("Закрыть") }
            }
        )
    }

    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text("Выйти из VeuxPlayer?") },
            text = { Text("Воспроизведение будет остановлено.") },
            confirmButton = {
                Button(
                    onClick = {
                        showExitDialog = false
                        onExitApp()
                    }
                ) { Text("Выйти") }
            },
            dismissButton = {
                TextButton(onClick = { showExitDialog = false }) { Text("Отмена") }
            }
        )
    }

    pendingRelease?.let { release ->
        AlertDialog(
            onDismissRequest = { pendingRelease = null },
            title = { Text("Доступно обновление ${release.versionName}") },
            text = { Text(release.changelog) },
            confirmButton = {
                Button(
                    onClick = {
                        updater.enqueueDownload(release)
                        pendingRelease = null
                        scope.launch {
                            snackbarHostState.showSnackbar("Загрузка обновления запущена")
                        }
                    }
                ) { Text("Скачать") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRelease = null }) { Text("Позже") }
            }
        )
    }

    if (showSettingsSheet) {
        ModalBottomSheet(onDismissRequest = { showSettingsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Период автообновлений", style = MaterialTheme.typography.titleMedium)
                UpdateInterval.entries.forEach { interval ->
                    FilterChip(
                        selected = updateInterval == interval,
                        onClick = {
                            updateInterval = interval
                            UpdaterPrefs.setInterval(context, interval)
                        },
                        label = { Text(interval.label) }
                    )
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            updater.checkForUpdate(force = true)
                                .onSuccess { release ->
                                    if (release != null) {
                                        pendingRelease = release
                                        showSettingsSheet = false
                                    } else {
                                        snackbarHostState.showSnackbar("Установлена актуальная версия")
                                    }
                                }
                                .onFailure {
                                    snackbarHostState.showSnackbar("Не удалось проверить обновления")
                                }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Проверить сейчас")
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

private fun detectAudioBadge(tracks: Tracks): AudioBadge {
    var maxChannels = 2
    var mimeSample = ""

    for (group in tracks.groups) {
        if (group.type == C.TRACK_TYPE_AUDIO && group.isSelected) {
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                if (format.channelCount > maxChannels) {
                    maxChannels = format.channelCount
                }
                mimeSample = format.sampleMimeType.orEmpty()
            }
        }
    }

    return when {
        mimeSample.contains("eac3-joc", ignoreCase = true) -> AudioBadge("Atmos", maxChannels, true)
        maxChannels >= 6 -> AudioBadge("Surround", maxChannels, true)
        else -> AudioBadge("Stereo", 2, false)
    }
}

private fun formatTime(epochMs: Long): String {
    val formatter = DateTimeFormatter.ofPattern("HH:mm")
    return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(formatter)
}

private fun formatDateTime(epochMs: Long): String {
    val formatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
    return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(formatter)
}
