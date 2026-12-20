package com.veuxtv.plus

import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = true
        }
        exoPlayer = player

        setContent {
            VeuxTvApp(
                player = player,
                repository = TvRepository(cacheDir),
                storage = AppStorage(this)
            )
        }
    }

    override fun onStop() {
        super.onStop()
        exoPlayer?.pause()
    }

    override fun onDestroy() {
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }
}

private enum class AppDialog {
    NONE,
    PLAYLISTS,
    EPG,
    TIMEZONE,
    ABOUT,
    CHANNEL_ACTIONS,
    CHANNEL_EPG,
    CHANNEL_PROPS
}

@OptIn(UnstableApi::class)
@Composable
@kotlin.OptIn(ExperimentalFoundationApi::class)
private fun VeuxTvApp(
    player: ExoPlayer,
    repository: TvRepository,
    storage: AppStorage
) {
    val scope = rememberCoroutineScope()

    var playlists by remember { mutableStateOf(storage.getPlaylists()) }
    var activePlaylistId by remember {
        mutableStateOf(storage.getActivePlaylistId() ?: playlists.firstOrNull()?.id)
    }
    var channels by remember { mutableStateOf(emptyList<TvChannel>()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Готово") }

    var epgUrl by remember { mutableStateOf(storage.getEpgUrl()) }
    val epgMapState = remember { mutableStateOf(emptyMap<String, List<EpgProgram>>()) }

    var isPanelExpanded by remember { mutableStateOf(true) }
    var isFullscreen by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var activeDialog by remember { mutableStateOf(AppDialog.NONE) }
    var selectedChannelForDialog by remember { mutableStateOf<TvChannel?>(null) }

    var showClock by remember { mutableStateOf(storage.isShowClock()) }
    var timeZoneId by remember { mutableStateOf(storage.getTimeZoneId()) }
    var clockText by remember { mutableStateOf("") }

    var updateStatus by remember { mutableStateOf("Версия 1.0.0") }

    val timeFormat = remember(timeZoneId) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone(timeZoneId)
        }
    }
    val dayTimeFormat = remember(timeZoneId) {
        SimpleDateFormat("EEE dd.MM HH:mm", Locale("ru")).apply {
            timeZone = TimeZone.getTimeZone(timeZoneId)
        }
    }

    LaunchedEffect(timeZoneId) {
        while (true) {
            clockText = timeFormat.format(Date())
            delay(15_000L)
        }
    }

    fun getCurrentProgram(ch: TvChannel): EpgProgram? {
        val now = System.currentTimeMillis()
        val key = (ch.tvgId ?: ch.name).lowercase()
        val map = epgMapState.value
        val list = map[key] ?: map[ch.name.lowercase()] ?: return null
        return list.firstOrNull { prog -> now in prog.startMillis..prog.endMillis }
    }

    fun getWeekPrograms(ch: TvChannel): List<EpgProgram> {
        val now = System.currentTimeMillis()
        val weekLater = now + 7L * 24 * 60 * 60 * 1000
        val key = (ch.tvgId ?: ch.name).lowercase()
        val map = epgMapState.value
        val list = map[key] ?: map[ch.name.lowercase()] ?: return emptyList()
        return list.filter { prog -> prog.endMillis >= now && prog.startMillis <= weekLater }
    }

    fun playChannel(index: Int) {
        if (channels.isEmpty()) return
        val safeIndex = index.mod(channels.size)
        currentIndex = safeIndex
        val channel = channels[safeIndex]
        player.setMediaItem(MediaItem.fromUri(channel.url))
        player.prepare()
        player.play()
        statusText = "Эфир: ${channel.name}"
    }

    fun loadActivePlaylist() {
        val active = playlists.firstOrNull { it.id == activePlaylistId } ?: playlists.firstOrNull() ?: return
        activePlaylistId = active.id
        storage.setActivePlaylistId(active.id)
        statusText = "Загрузка: ${active.name}..."
        scope.launch {
            repository.loadPlaylist(active.url)
                .onSuccess { loaded ->
                    channels = loaded
                    if (loaded.isNotEmpty()) playChannel(0)
                    else statusText = "Плейлист пуст"
                }
                .onFailure { err ->
                    statusText = "Ошибка: ${err.localizedMessage ?: "нет связи"}"
                }
        }
    }

    fun loadEpgData() {
        if (epgUrl.isBlank()) return
        storage.setEpgUrl(epgUrl)
        statusText = "Загрузка EPG..."
        scope.launch {
            val loaded = EpgParser.loadEpg(epgUrl)
            epgMapState.value = loaded
            statusText = if (loaded.isNotEmpty()) {
                "EPG загружен (${loaded.size} каналов)"
            } else {
                "EPG не загружен или пуст"
            }
        }
    }

    LaunchedEffect(Unit) {
        loadActivePlaylist()
        if (epgUrl.isNotBlank()) loadEpgData()
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1117))
            .statusBarsPadding()
            .displayCutoutPadding()
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_DPAD_UP -> {
                        if (isFullscreen || !isPanelExpanded) {
                            playChannel(currentIndex + 1)
                            true
                        } else false
                    }
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (isFullscreen || !isPanelExpanded) {
                            playChannel(currentIndex - 1)
                            true
                        } else false
                    }
                    else -> false
                }
            }
    ) {
        if (isPanelExpanded && !isFullscreen) {
            Column(
                modifier = Modifier
                    .weight(0.36f)
                    .fillMaxHeight()
                    .background(Color(0xFF161B22))
                    .padding(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "VeuxTV+",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    if (showClock) {
                        Text(
                            text = clockText,
                            color = Color(0xFF9CA3AF),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Меню", tint = Color.White)
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Обновить плейлист") },
                                onClick = { menuExpanded = false; loadActivePlaylist() }
                            )
                            DropdownMenuItem(
                                text = { Text("Плейлисты") },
                                onClick = { menuExpanded = false; activeDialog = AppDialog.PLAYLISTS }
                            )
                            DropdownMenuItem(
                                text = { Text("EPG (Программа передач)") },
                                onClick = { menuExpanded = false; activeDialog = AppDialog.EPG }
                            )
                            DropdownMenuItem(
                                text = { Text(if (showClock) "Скрыть время" else "Показывать время") },
                                onClick = {
                                    menuExpanded = false
                                    showClock = !showClock
                                    storage.setShowClock(showClock)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Часовой пояс") },
                                onClick = { menuExpanded = false; activeDialog = AppDialog.TIMEZONE }
                            )
                            DropdownMenuItem(
                                text = { Text("О приложении") },
                                onClick = { menuExpanded = false; activeDialog = AppDialog.ABOUT }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(channels) { index, ch ->
                        val selected = index == currentIndex
                        val nowProg = getCurrentProgram(ch)
                        Surface(
                            color = if (selected) Color(0xFF2563EB) else Color(0xFF21262D),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusable()
                                .combinedClickable(
                                    onClick = { playChannel(index) },
                                    onLongClick = {
                                        selectedChannelForDialog = ch
                                        activeDialog = AppDialog.CHANNEL_ACTIONS
                                    }
                                )
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "${index + 1}. ${ch.name}",
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                                Text(
                                    text = nowProg?.title ?: ch.group,
                                    color = Color(0xFFD1D5DB),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(if (isPanelExpanded && !isFullscreen) 0.64f else 1f)
                .fillMaxHeight()
                .padding(if (isFullscreen) 0.dp else 8.dp)
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    update = { view ->
                        view.resizeMode = if (isFullscreen) {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    if (!isFullscreen) {
                        IconButton(
                            onClick = { isPanelExpanded = !isPanelExpanded },
                            modifier = Modifier
                                .size(44.dp)
                                .background(Color(0x88000000), MaterialTheme.shapes.small)
                        ) {
                            Icon(Icons.Default.Menu, contentDescription = "Список каналов", tint = Color.White)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    IconButton(
                        onClick = { isFullscreen = !isFullscreen },
                        modifier = Modifier
                            .size(44.dp)
                            .background(Color(0x88000000), MaterialTheme.shapes.small)
                    ) {
                        Icon(
                            imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = "Во весь экран",
                            tint = Color.White
                        )
                    }
                }
            }

            if (!isFullscreen) {
                Text(
                    text = statusText,
                    color = Color(0xFFE5E7EB),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }

    when (activeDialog) {
        AppDialog.PLAYLISTS -> {
            var newName by remember { mutableStateOf("") }
            var newUrl by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { activeDialog = AppDialog.NONE },
                title = { Text("Плейлисты") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        playlists.forEach { p ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                TextButton(
                                    onClick = {
                                        activePlaylistId = p.id
                                        activeDialog = AppDialog.NONE
                                        loadActivePlaylist()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (p.id == activePlaylistId) "✓ ${p.name}" else p.name)
                                }
                                TextButton(onClick = {
                                    val updated = playlists.filterNot { it.id == p.id }
                                    playlists = updated
                                    storage.savePlaylists(updated)
                                }) {
                                    Text("Удалить", color = Color(0xFFEF4444))
                                }
                            }
                        }
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text("Название") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = newUrl,
                            onValueChange = { newUrl = it },
                            label = { Text("Ссылка .m3u") },
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        if (newUrl.isNotBlank()) {
                            val entry = PlaylistEntry(
                                id = UUID.randomUUID().toString(),
                                name = newName.ifBlank { "Плейлист ${playlists.size + 1}" },
                                url = newUrl.trim()
                            )
                            val updated = playlists + entry
                            playlists = updated
                            storage.savePlaylists(updated)
                            activePlaylistId = entry.id
                            activeDialog = AppDialog.NONE
                            loadActivePlaylist()
                        }
                    }) { Text("Добавить") }
                },
                dismissButton = {
                    TextButton(onClick = { activeDialog = AppDialog.NONE }) { Text("Закрыть") }
                }
            )
        }

        AppDialog.EPG -> {
            AlertDialog(
                onDismissRequest = { activeDialog = AppDialog.NONE },
                title = { Text("EPG (XMLTV)") },
                text = {
                    OutlinedTextField(
                        value = epgUrl,
                        onValueChange = { epgUrl = it },
                        label = { Text("Ссылка на xmltv.xml или .gz") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        activeDialog = AppDialog.NONE
                        loadEpgData()
                    }) { Text("Загрузить") }
                },
                dismissButton = {
                    TextButton(onClick = { activeDialog = AppDialog.NONE }) { Text("Отмена") }
                }
            )
        }

        AppDialog.TIMEZONE -> {
            val zones = listOf(
                "Europe/Moscow",
                "Europe/Samara",
                "Asia/Yekaterinburg",
                "Asia/Novosibirsk",
                "Asia/Vladivostok",
                "UTC"
            )
            AlertDialog(
                onDismissRequest = { activeDialog = AppDialog.NONE },
                title = { Text("Часовой пояс") },
                text = {
                    Column {
                        zones.forEach { z ->
                            TextButton(
                                onClick = {
                                    timeZoneId = z
                                    storage.setTimeZoneId(z)
                                    activeDialog = AppDialog.NONE
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (z == timeZoneId) "✓ $z" else z)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = AppDialog.NONE }) { Text("Закрыть") }
                }
            )
        }

        AppDialog.ABOUT -> {
            AlertDialog(
                onDismissRequest = { activeDialog = AppDialog.NONE },
                title = { Text("О приложении VeuxTV+") },
                text = { Text(updateStatus) },
                confirmButton = {
                    Button(onClick = {
                        updateStatus = "Проверка..."
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                try {
                                    val conn = (URL("https://api.github.com/repos/YOUR_USER/VeuxTV/releases/latest")
                                        .openConnection() as HttpURLConnection).apply {
                                        connectTimeout = 8000
                                        readTimeout = 8000
                                    }
                                    val code = conn.responseCode
                                    conn.disconnect()
                                    if (code == 200) "Есть ответ от сервера обновлений (HTTP 200)" else "Обновлений нет (код $code)"
                                } catch (e: Exception) {
                                    "Не удалось проверить: ${e.localizedMessage}"
                                }
                            }
                            updateStatus = result
                        }
                    }) { Text("Проверить обновления") }
                },
                dismissButton = {
                    TextButton(onClick = { activeDialog = AppDialog.NONE }) { Text("Закрыть") }
                }
            )
        }

        AppDialog.CHANNEL_ACTIONS -> {
            val ch = selectedChannelForDialog
            AlertDialog(
                onDismissRequest = { activeDialog = AppDialog.NONE },
                title = { Text(ch?.name ?: "Канал") },
                text = {
                    Column {
                        TextButton(
                            onClick = { activeDialog = AppDialog.CHANNEL_EPG },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Программа передач на неделю") }
                        TextButton(
                            onClick = { activeDialog = AppDialog.CHANNEL_PROPS },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Свойства потока (FPS, разрешение)") }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = AppDialog.NONE }) { Text("Закрыть") }
                }
            )
        }

        AppDialog.CHANNEL_EPG -> {
            val ch = selectedChannelForDialog
            val weekList = ch?.let { getWeekPrograms(it) }.orEmpty()
            AlertDialog(
                onDismissRequest = { activeDialog = AppDialog.NONE },
                title = { Text("Программа: ${ch?.name.orEmpty()}") },
                text = {
                    if (weekList.isEmpty()) {
                        Text("Программа передач для этого канала не найдена. Проверьте ссылку EPG в меню.")
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                            items(weekList) { prog ->
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    Text(
                                        text = dayTimeFormat.format(Date(prog.startMillis)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF60A5FA)
                                    )
                                    Text(text = prog.title, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = AppDialog.NONE }) { Text("Закрыть") }
                }
            )
        }

        AppDialog.CHANNEL_PROPS -> {
            val vf = player.videoFormat
            val res = if (vf != null && vf.width > 0) "${vf.width} × ${vf.height}" else "Определяется..."
            val fps = if (vf != null && vf.frameRate > 0f) String.format(Locale.US, "%.2f fps", vf.frameRate) else "Не указано потоком"
            val br = if (vf != null && vf.bitrate > 0) "${vf.bitrate / 1000} kbps" else "—"
            AlertDialog(
                onDismissRequest = { activeDialog = AppDialog.NONE },
                title = { Text("Свойства: ${selectedChannelForDialog?.name.orEmpty()}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Разрешение: $res")
                        Text("Частота кадров: $fps")
                        Text("Битрейт видео: $br")
                        Text("Ссылка: ${selectedChannelForDialog?.url.orEmpty()}", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { activeDialog = AppDialog.NONE }) { Text("Закрыть") }
                }
            )
        }

        AppDialog.NONE -> Unit
    }
}
