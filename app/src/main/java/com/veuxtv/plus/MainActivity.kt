package com.veuxtv.plus

import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = true
        }
        exoPlayer = player

        val repository = TvRepository(cacheDir)

        setContent {
            VeuxTvApp(
                player = player,
                repository = repository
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

@Composable
private fun VeuxTvApp(
    player: ExoPlayer,
    repository: TvRepository
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val prefs = remember { context.getSharedPreferences("veuxtv_prefs", 0) }
    var playlistUrl by remember {
        mutableStateOf(prefs.getString("playlist_url", "http://192.168.1.10/playlist.m3u") ?: "")
    }
    var channels by remember { mutableStateOf<List<TvChannel>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Укажите адрес .m3u и нажмите Загрузить") }
    var showSettings by remember { mutableStateOf(false) }

    fun playChannel(index: Int) {
        if (channels.isEmpty()) return
        val safeIndex = index.mod(channels.size)
        currentIndex = safeIndex
        val channel = channels[safeIndex]
        val mediaItem = MediaItem.fromUri(channel.url)
        player.setMediaItem(mediaItem)
        player.prepare()
        player.play()
        statusText = "Эфир: ${channel.name}"
    }

    fun fetchPlaylist() {
        val url = playlistUrl.trim()
        if (url.isEmpty()) return
        prefs.edit().putString("playlist_url", url).apply()
        statusText = "Загрузка плейлиста..."
        scope.launch {
            repository.loadPlaylist(url)
                .onSuccess { loaded ->
                    channels = loaded
                    if (loaded.isNotEmpty()) {
                        playChannel(0)
                    } else {
                        statusText = "Плейлист пуст"
                    }
                }
                .onFailure { err ->
                    statusText = "Ошибка: ${err.localizedMessage ?: "нет связи"}"
                }
        }
    }

    LaunchedEffect(Unit) {
        if (playlistUrl.isNotBlank()) {
            fetchPlaylist()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1117))
            .onKeyEvent { event ->
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_CHANNEL_UP -> {
                        playChannel(currentIndex + 1)
                        true
                    }
                    KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                        playChannel(currentIndex - 1)
                        true
                    }
                    else -> false
                }
            }
    ) {
        Column(
            modifier = Modifier
                .weight(0.34f)
                .fillMaxHeight()
                .background(Color(0xFF161B22))
                .padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "VeuxTV+",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { showSettings = !showSettings }) {
                    Text(if (showSettings) "Список" else "URL")
                }
            }

            Spacer(Modifier.height(8.dp))

            if (showSettings) {
                OutlinedTextField(
                    value = playlistUrl,
                    onValueChange = { playlistUrl = it },
                    label = { Text("Ссылка на .m3u") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        showSettings = false
                        fetchPlaylist()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Загрузить с сервера")
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(channels) { index, ch ->
                        val selected = index == currentIndex
                        Surface(
                            color = if (selected) Color(0xFF2563EB) else Color(0xFF21262D),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusable()
                                .clickable { playChannel(index) }
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "${index + 1}. ${ch.name}",
                                    color = Color.White,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                                Text(
                                    text = ch.group,
                                    color = Color(0xFF9CA3AF),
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
                .weight(0.66f)
                .fillMaxHeight()
                .padding(12.dp)
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = statusText,
                color = Color(0xFFE5E7EB),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}
