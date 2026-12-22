package com.veux.player

import android.app.AlertDialog
import android.app.DownloadManager
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@UnstableApi
class MainActivity : AppCompatActivity() {

    private data class UpdateReleaseInfo(
        val versionName: String,
        val versionCode: Int,
        val apkUrl: String,
        val fixed: List<String>,
        val added: List<String>,
        val other: List<String>
    )

    private lateinit var storage: AppStorage
    private lateinit var repository: TvRepository
    private lateinit var trackSelector: DefaultTrackSelector
    private lateinit var player: ExoPlayer

    private lateinit var catalogContainer: View
    private lateinit var playerContainer: View
    private lateinit var playerView: PlayerView
    private lateinit var tvChannelDrawer: View
    private lateinit var rvTvDrawerChannels: RecyclerView
    private lateinit var topOverlay: View
    private lateinit var phoneSwitchOverlay: View
    private lateinit var tvPlayerError: TextView
    private lateinit var ivOverlayLogo: ImageView
    private lateinit var tvOverlayTitle: TextView
    private lateinit var tvOverlayEpg: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvClock: TextView
    private lateinit var btnViewMode: Button
    private lateinit var btnPip: Button
    private lateinit var btnAspectRatio: Button
    private lateinit var btnExitFullscreen: Button
    private lateinit var btnPrevChannel: Button
    private lateinit var btnNextChannel: Button
    private lateinit var recyclerChannels: RecyclerView

    private lateinit var adapter: ChannelAdapter
    private lateinit var shelfAdapter: CategoryShelfAdapter
    private lateinit var drawerAdapter: ChannelAdapter

    private var allChannels: List<TvChannel> = emptyList()
    private var displayedChannels: List<TvChannel> = emptyList()
    private var categories: List<String> = emptyList()
    private var selectedCategory: String? = null
    private var inCategoriesTab = false
    private var currentIndex = 0
    private var isFullscreenPlayer = false
    private var isTvDrawerOpen = false
    private var epgMap: Map<String, List<EpgProgram>> = emptyMap()

    private var activeDownloadId: Long = -1L
    private var pendingApkFile: File? = null
    private var isDownloadReceiverRegistered = false

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id == -1L || id != activeDownloadId) return

            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(id)
            dm.query(query)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val status = if (statusIdx >= 0) cursor.getInt(statusIdx) else -1
                    if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        val uriStr = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                            .takeIf { it >= 0 }?.let { cursor.getString(it) }
                        val targetFile = uriStr?.let { Uri.parse(it).path }?.let { File(it) }
                            ?: pendingApkFile
                        if (targetFile != null && targetFile.exists()) {
                            launchPackageInstaller(targetFile)
                        } else {
                            val localUri = dm.getUriForDownloadedFile(id)
                            if (localUri != null) {
                                launchInstallerForUri(localUri)
                            }
                        }
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            "Не удалось скачать обновление",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private val clockHandler = Handler(Looper.getMainLooper())
    private val overlayHideRunnable = Runnable { hidePlayerOverlays() }
    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClock()
            clockHandler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        storage = AppStorage(this)
        repository = TvRepository(cacheDir)

        trackSelector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setForceHighestSupportedBitrate(false)
                .clearVideoSizeConstraints()
                .build()
        }

        player = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = true
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        if (::tvPlayerError.isInitialized) {
                            tvPlayerError.visibility = View.VISIBLE
                            tvPlayerError.text = "Ошибка запуска канала: ${error.errorCodeName}"
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY && ::tvPlayerError.isInitialized) {
                            tvPlayerError.visibility = View.GONE
                        }
                    }
                })
            }

        registerDownloadReceiver()
        bindViews()
        setupRecycler()
        setupListeners()
        setupBackHandler()

        loadPlaylist()
        autoRefreshEpgIfNeeded()
        clockHandler.post(clockRunnable)

        if (storage.isAutoUpdateEnabled()) {
            checkForUpdates(showNoUpdateDialog = false)
        }
    }

    private fun registerDownloadReceiver() {
        if (isDownloadReceiverRegistered) return
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(downloadReceiver, filter)
        }
        isDownloadReceiverRegistered = true
    }

    private fun bindViews() {
        catalogContainer = findViewById(R.id.catalogContainer)
        playerContainer = findViewById(R.id.playerContainer)
        playerView = findViewById(R.id.playerView)
        tvChannelDrawer = findViewById(R.id.tvChannelDrawer)
        rvTvDrawerChannels = findViewById(R.id.rvTvDrawerChannels)
        topOverlay = findViewById(R.id.topOverlay)
        phoneSwitchOverlay = findViewById(R.id.phoneSwitchOverlay)
        tvPlayerError = findViewById(R.id.tvPlayerError)
        ivOverlayLogo = findViewById(R.id.ivOverlayLogo)
        tvOverlayTitle = findViewById(R.id.tvOverlayTitle)
        tvOverlayEpg = findViewById(R.id.tvOverlayEpg)
        tvStatus = findViewById(R.id.tvStatus)
        tvClock = findViewById(R.id.tvClock)
        btnViewMode = findViewById(R.id.btnViewMode)
        btnPip = findViewById(R.id.btnPip)
        btnAspectRatio = findViewById(R.id.btnAspectRatio)
        btnExitFullscreen = findViewById(R.id.btnExitFullscreen)
        btnPrevChannel = findViewById(R.id.btnPrevChannel)
        btnNextChannel = findViewById(R.id.btnNextChannel)
        recyclerChannels = findViewById(R.id.recyclerChannels)

        playerView.player = player
        playerView.useController = false
        applyAspectRatioMode()
        updatePipButtonLabel()

        if (isTelevision(this)) {
            phoneSwitchOverlay.visibility = View.GONE
            btnPip.visibility = View.GONE
        }
        applyStatusBarPadding()
        updateViewModeLabel()
        updateClock()
    }

    private fun applyAspectRatioMode() {
        val fill = storage.isFillAspectRatio()
        playerView.resizeMode = if (fill) {
            AspectRatioFrameLayout.RESIZE_MODE_FILL
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        btnAspectRatio.text = if (fill) "FILL" else "FIT"
    }

    private fun updatePipButtonLabel() {
        val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isTelevision(this)
        if (!supported) {
            btnPip.visibility = View.GONE
            return
        }
        btnPip.visibility = View.VISIBLE
        btnPip.text = if (storage.isPipEnabled()) "PiP ON" else "PiP OFF"
    }

    private fun applyStatusBarPadding() {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val barHeight = if (resId > 0) resources.getDimensionPixelSize(resId) else 0
        val density = resources.displayMetrics.density
        val sidePad = (8 * density).toInt()
        val extraTop = (8 * density).toInt()

        catalogContainer.setPadding(sidePad, barHeight + extraTop, sidePad, sidePad)
        topOverlay.setPadding(
            (12 * density).toInt(),
            barHeight + extraTop,
            (12 * density).toInt(),
            (12 * density).toInt()
        )
    }

    private fun setupRecycler() {
        adapter = ChannelAdapter(
            onClick = { index, channel ->
                if (inCategoriesTab && selectedCategory == null) {
                    selectedCategory = channel.group
                    applyChannelFilter()
                } else {
                    val realIdx = allChannels.indexOf(channel).takeIf { it >= 0 } ?: index
                    openChannelFullscreen(realIdx)
                }
            },
            onLongClick = { channel -> showChannelDialog(channel) },
            epgProvider = { ch -> getCurrentProgram(ch)?.title ?: "" }
        )

        shelfAdapter = CategoryShelfAdapter(
            onOpenCategoryList = { categoryName ->
                inCategoriesTab = true
                selectedCategory = categoryName
                applyChannelFilter()
            },
            onChannelClick = { channel ->
                val realIdx = allChannels.indexOf(channel).takeIf { it >= 0 } ?: 0
                openChannelFullscreen(realIdx)
            },
            onChannelLongClick = { channel -> showChannelDialog(channel) },
            epgProvider = { ch -> getCurrentProgram(ch) },
            channelNumberProvider = { ch ->
                val idx = allChannels.indexOf(ch)
                if (idx >= 0) idx + 1 else 1
            }
        )

        drawerAdapter = ChannelAdapter(
            onClick = { _, channel ->
                val realIdx = allChannels.indexOf(channel).takeIf { it >= 0 } ?: 0
                closeTvDrawer()
                playChannel(realIdx, 0)
            },
            onLongClick = { channel -> showChannelDialog(channel) },
            epgProvider = { ch -> getCurrentProgram(ch)?.title ?: "" }
        )

        rvTvDrawerChannels.layoutManager = LinearLayoutManager(this)
        rvTvDrawerChannels.adapter = drawerAdapter
        rvTvDrawerChannels.descendantFocusability = RecyclerView.FOCUS_AFTER_DESCENDANTS

        recyclerChannels.adapter = adapter
        applyLayoutManager()
    }

    private fun applyLayoutManager() {
        if (!::recyclerChannels.isInitialized) return
        if (inCategoriesTab && selectedCategory == null) {
            recyclerChannels.layoutManager = LinearLayoutManager(this)
            recyclerChannels.adapter = shelfAdapter
            val shelves = categories.map { grp ->
                CategoryShelf(
                    title = grp,
                    channels = allChannels.filter { it.group == grp }
                )
            }
            shelfAdapter.submitShelves(shelves)
            return
        }

        val mode = storage.getViewMode()
        recyclerChannels.layoutManager = when (mode) {
            ViewMode.LIST -> LinearLayoutManager(this)
            ViewMode.TILE -> GridLayoutManager(this, 2)
            ViewMode.GRID -> GridLayoutManager(this, 3)
        }
        recyclerChannels.adapter = adapter
        adapter.submitList(displayedChannels, mode)
    }

    private fun setupListeners() {
        btnViewMode.setOnClickListener {
            val next = when (storage.getViewMode()) {
                ViewMode.LIST -> ViewMode.TILE
                ViewMode.TILE -> ViewMode.GRID
                ViewMode.GRID -> ViewMode.LIST
            }
            storage.setViewMode(next)
            updateViewModeLabel()
            applyLayoutManager()
        }

        findViewById<View>(R.id.btnTabChannels).setOnClickListener {
            inCategoriesTab = false
            selectedCategory = null
            applyChannelFilter()
        }

        findViewById<View>(R.id.btnTabCategories).setOnClickListener {
            inCategoriesTab = true
            selectedCategory = null
            applyChannelFilter()
        }

        findViewById<View>(R.id.btnMenu).setOnClickListener { anchor ->
            val popup = PopupMenu(this, anchor)
            popup.menuInflater.inflate(R.menu.main_menu, popup.menu)
            popup.menu.findItem(R.id.action_toggle_clock).title =
                if (storage.isShowClock()) "Скрыть время" else "Показывать время"
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_refresh_playlist -> loadPlaylist()
                    R.id.action_playlists -> showPlaylistsDialog()
                    R.id.action_epg -> showEpgDialog()
                    R.id.action_toggle_clock -> {
                        storage.setShowClock(!storage.isShowClock())
                        updateClock()
                    }
                    R.id.action_timezone -> showTimezoneDialog()
                    R.id.action_about -> showAboutDialog()
                }
                true
            }
            popup.show()
        }

        btnPip.setOnClickListener {
            val next = !storage.isPipEnabled()
            storage.setPipEnabled(next)
            updatePipButtonLabel()
            if (next && isFullscreenPlayer) {
                tryEnterPipMode()
            } else {
                showPlayerOverlays()
            }
        }

        btnAspectRatio.setOnClickListener {
            val nextFill = !storage.isFillAspectRatio()
            storage.setFillAspectRatio(nextFill)
            applyAspectRatioMode()
            showPlayerOverlays()
        }

        btnExitFullscreen.setOnClickListener { exitFullscreenToList() }
        btnPrevChannel.setOnClickListener { switchChannel(-1) }
        btnNextChannel.setOnClickListener { switchChannel(1) }

        playerContainer.setOnClickListener {
            if (isTvDrawerOpen) {
                closeTvDrawer()
            } else if (topOverlay.visibility == View.VISIBLE) {
                hidePlayerOverlays()
            } else {
                showPlayerOverlays()
            }
        }
        playerView.setOnClickListener { playerContainer.performClick() }
        phoneSwitchOverlay.setOnClickListener { }
        topOverlay.setOnClickListener { }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    isTvDrawerOpen -> closeTvDrawer()
                    isFullscreenPlayer -> exitFullscreenToList()
                    inCategoriesTab && selectedCategory != null -> {
                        selectedCategory = null
                        applyChannelFilter()
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun applyChannelFilter() {
        displayedChannels = if (inCategoriesTab && selectedCategory != null) {
            allChannels.filter { it.group == selectedCategory }
        } else {
            allChannels
        }
        applyLayoutManager()
    }

    private fun loadPlaylist() {
        val list = storage.getPlaylists()
        val active = list.firstOrNull { it.id == storage.getActivePlaylistId() } ?: list.firstOrNull()
        if (active == null) {
            tvStatus.text = "Добавьте плейлист в меню"
            return
        }
        storage.setActivePlaylistId(active.id)
        tvStatus.text = "Загрузка: ${active.name}..."
        lifecycleScope.launch {
            repository.loadPlaylist(active.url)
                .onSuccess { loaded ->
                    if (isFinishing || isDestroyed) return@onSuccess
                    allChannels = loaded
                    categories = loaded.map { it.group }.distinct()
                    if (::drawerAdapter.isInitialized) {
                        drawerAdapter.submitList(allChannels, ViewMode.LIST)
                    }
                    applyChannelFilter()
                    tvStatus.text = "Каналов: ${loaded.size}"
                }
                .onFailure { e ->
                    if (isFinishing || isDestroyed) return@onFailure
                    tvStatus.text = "Ошибка плейлиста: ${e.localizedMessage}"
                }
        }
    }

    private fun autoRefreshEpgIfNeeded() {
        val url = storage.getEpgUrl()
        if (url.isBlank()) return
        val age = System.currentTimeMillis() - storage.getLastEpgUpdate()
        if (epgMap.isEmpty() || age > 6 * 60 * 60 * 1000L) {
            refreshEpg(url)
        }
    }

    private fun refreshEpg(url: String) {
        if (url.isBlank()) return
        storage.setEpgUrl(url)
        tvStatus.text = "Обновление EPG..."
        lifecycleScope.launch {
            try {
                val loadedMap = EpgParser.loadEpg(applicationContext, url)
                if (isFinishing || isDestroyed) return@launch
                epgMap = loadedMap
                storage.setLastEpgUpdate(System.currentTimeMillis())
                if (::adapter.isInitialized) adapter.notifyDataSetChanged()
                if (::shelfAdapter.isInitialized) shelfAdapter.notifyDataSetChanged()
                if (::drawerAdapter.isInitialized) drawerAdapter.notifyDataSetChanged()
                if (isFullscreenPlayer && allChannels.isNotEmpty()) {
                    val ch = allChannels[currentIndex.mod(allChannels.size)]
                    tvOverlayEpg.text = getCurrentProgram(ch)?.title ?: ch.group
                }
                tvStatus.text = "EPG обновлён (${loadedMap.size})"
            } catch (e: Exception) {
                if (isFinishing || isDestroyed) return@launch
                tvStatus.text = "Ошибка EPG: ${e.localizedMessage}"
            }
        }
    }

    private fun openChannelFullscreen(index: Int) {
        if (allChannels.isEmpty()) return
        isFullscreenPlayer = true
        isTvDrawerOpen = false
        tvChannelDrawer.visibility = View.GONE
        catalogContainer.visibility = View.GONE
        playerContainer.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsVisible(false)
        applyPhoneLandscapeIfNeeded(true)
        playChannel(index, 0)
        autoRefreshEpgIfNeeded()
    }

    private fun exitFullscreenToList() {
        isFullscreenPlayer = false
        isTvDrawerOpen = false
        tvChannelDrawer.visibility = View.GONE
        clockHandler.removeCallbacks(overlayHideRunnable)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::player.isInitialized) {
            player.stop()
            player.clearMediaItems()
        }
        playerContainer.visibility = View.GONE
        catalogContainer.visibility = View.VISIBLE
        setSystemBarsVisible(true)
        applyPhoneLandscapeIfNeeded(false)
    }

    private fun openTvDrawer() {
        isTvDrawerOpen = true
        clockHandler.removeCallbacks(overlayHideRunnable)
        hidePlayerOverlays()
        tvChannelDrawer.visibility = View.VISIBLE
        rvTvDrawerChannels.post {
            rvTvDrawerChannels.scrollToPosition(currentIndex)
            rvTvDrawerChannels.findViewHolderForAdapterPosition(currentIndex)?.itemView?.requestFocus()
                ?: rvTvDrawerChannels.requestFocus()
        }
    }

    private fun closeTvDrawer() {
        isTvDrawerOpen = false
        tvChannelDrawer.visibility = View.GONE
        showPlayerOverlays()
    }

    private fun switchChannel(delta: Int) {
        if (allChannels.isEmpty()) return
        playChannel(currentIndex + delta, delta)
    }

    private fun playChannel(index: Int, direction: Int) {
        currentIndex = index.mod(allChannels.size)
        val ch = allChannels[currentIndex]
        tvPlayerError.visibility = View.GONE

        trackSelector.parameters = trackSelector.buildUponParameters()
            .clearVideoSizeConstraints()
            .setForceHighestSupportedBitrate(false)
            .build()

        playerView.animate().cancel()
        playerView.translationX = 0f
        playerView.alpha = 1f
        if (direction != 0) {
            playerView.alpha = 0.35f
            playerView.animate().alpha(1f).setDuration(180).start()
        }

        tvOverlayTitle.text = "${currentIndex + 1}. ${ch.name}"
        tvOverlayEpg.text = getCurrentProgram(ch)?.title ?: ch.group
        if (!ch.logo.isNullOrBlank()) {
            ivOverlayLogo.visibility = View.VISIBLE
            ivOverlayLogo.load(ch.logo)
        } else {
            ivOverlayLogo.visibility = View.GONE
        }

        player.stop()
        player.setMediaItem(MediaItem.fromUri(ch.url))
        player.prepare()
        player.play()
        showPlayerOverlays()
    }

    private fun seekBySeconds(deltaSeconds: Int) {
        if (!::player.isInitialized) return
        val target = (player.currentPosition + deltaSeconds * 1000L).coerceAtLeast(0L)
        player.seekTo(target)
        showPlayerOverlays()
        Toast.makeText(
            this,
            if (deltaSeconds < 0) "Назад ${-deltaSeconds} сек" else "Вперёд $deltaSeconds сек",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showPlayerOverlays() {
        if (isInPipMode()) return
        topOverlay.visibility = View.VISIBLE
        if (!isTelevision(this)) phoneSwitchOverlay.visibility = View.VISIBLE
        updatePipButtonLabel()
        btnPip.bringToFront()
        btnAspectRatio.bringToFront()
        btnExitFullscreen.bringToFront()
        btnPrevChannel.bringToFront()
        btnNextChannel.bringToFront()
        clockHandler.removeCallbacks(overlayHideRunnable)
        clockHandler.postDelayed(overlayHideRunnable, 3500L)
    }

    private fun hidePlayerOverlays() {
        topOverlay.visibility = View.GONE
        phoneSwitchOverlay.visibility = View.GONE
    }

    private fun isInPipMode(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode

    private fun tryEnterPipMode(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isTelevision(this)) return false
        if (!isFullscreenPlayer || !storage.isPipEnabled()) return false
        return try {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        } catch (_: Exception) {
            false
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!tryEnterPipMode() && ::player.isInitialized) {
            player.pause()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            hidePlayerOverlays()
            tvChannelDrawer.visibility = View.GONE
        } else if (isFullscreenPlayer) {
            showPlayerOverlays()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isInPipMode() && ::player.isInitialized) {
            if (isFinishing) {
                player.stop()
                player.clearMediaItems()
            } else {
                player.pause()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (isFullscreenPlayer && ::player.isInitialized && player.mediaItemCount > 0) {
            player.play()
        }
    }

    private fun getCurrentProgram(ch: TvChannel): EpgProgram? {
        val now = System.currentTimeMillis()
        val keys = listOfNotNull(ch.tvgId, ch.tvgName, ch.name).map { it.lowercase(Locale.US) }
        for (k in keys) {
            val prog = epgMap[k]?.firstOrNull { now in it.startMillis..it.endMillis }
            if (prog != null) return prog
        }
        return null
    }

    private fun getProgramsForRange(ch: TvChannel, days: Int): List<EpgProgram> {
        val now = System.currentTimeMillis()
        val calStart = Calendar.getInstance(TimeZone.getTimeZone(storage.getTimeZoneId())).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startBound = calStart.timeInMillis
        val endBound = now + days.toLong() * 24 * 60 * 60 * 1000L

        val keys = listOfNotNull(ch.tvgId, ch.tvgName, ch.name).map { it.lowercase(Locale.US) }
        for (k in keys) {
            val list = epgMap[k]
            if (!list.isNullOrEmpty()) {
                return list.filter { it.endMillis >= startBound && it.startMillis <= endBound }
            }
        }
        return emptyList()
    }

    private fun showChannelDialog(channel: TvChannel) {
        AlertDialog.Builder(this)
            .setTitle(channel.name)
            .setItems(arrayOf("Программа передач", "Свойства (FPS, разрешение)")) { _, which ->
                if (which == 0) showEpgScheduleDialog(channel, initialDays = 1) else showPropsDialog(channel)
            }
            .show()
    }

    private fun showEpgScheduleDialog(channel: TvChannel, initialDays: Int) {
        var currentDays = initialDays

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 12)
        }

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val btnDay = Button(this).apply { text = "На день" }
        val btnWeek = Button(this).apply { text = "На неделю" }
        tabsRow.addView(btnDay, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabsRow.addView(btnWeek, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabsRow)

        val scroll = ScrollView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 0)
        }
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 720))

        val tz = TimeZone.getTimeZone(storage.getTimeZoneId())
        val timeFmt = SimpleDateFormat("HH:mm", Locale("ru")).apply { timeZone = tz }
        val dayLineFmt = SimpleDateFormat("EEEE, dd.MM.yyyy", Locale("ru")).apply { timeZone = tz }

        fun renderList() {
            listContainer.removeAllViews()
            btnDay.isEnabled = currentDays != 1
            btnWeek.isEnabled = currentDays != 7

            val programs = getProgramsForRange(channel, currentDays)
            if (programs.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "Программа не найдена"
                    setTextColor(Color.LTGRAY)
                    setPadding(8, 16, 8, 16)
                }
                listContainer.addView(emptyTv)
                return
            }

            var lastDayKey = ""
            val dayKeyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }

            for (prog in programs) {
                val dateObj = Date(prog.startMillis)
                if (currentDays == 7) {
                    val key = dayKeyFmt.format(dateObj)
                    if (key != lastDayKey) {
                        lastDayKey = key
                        val headerRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, 16, 0, 6)
                        }
                        val label = TextView(this).apply {
                            text = dayLineFmt.format(dateObj).replaceFirstChar { it.uppercase() }
                            setTextColor(Color.parseColor("#60A5FA"))
                            setTypeface(null, Typeface.BOLD)
                            setPadding(0, 0, 12, 0)
                        }
                        val line = View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 2, 1f)
                            setBackgroundColor(Color.parseColor("#3B82F6"))
                        }
                        headerRow.addView(label)
                        headerRow.addView(line)
                        listContainer.addView(headerRow)
                    }
                }

                val itemView = TextView(this).apply {
                    val startStr = timeFmt.format(Date(prog.startMillis))
                    val stopStr = timeFmt.format(Date(prog.endMillis))
                    text = "$startStr–$stopStr  ${prog.title}"
                    setTextColor(Color.WHITE)
                    setPadding(10, 14, 10, 14)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setBackgroundResource(android.R.drawable.list_selector_background)
                    setOnClickListener { showProgramDescriptionDialog(prog) }
                }
                listContainer.addView(itemView)
            }
        }

        btnDay.setOnClickListener {
            currentDays = 1
            renderList()
        }
        btnWeek.setOnClickListener {
            currentDays = 7
            renderList()
        }

        renderList()

        AlertDialog.Builder(this)
            .setTitle("EPG: ${channel.name}")
            .setView(root)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun showProgramDescriptionDialog(program: EpgProgram) {
        val tz = TimeZone.getTimeZone(storage.getTimeZoneId())
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale("ru")).apply { timeZone = tz }
        val period = "${fmt.format(Date(program.startMillis))} – ${fmt.format(Date(program.endMillis))}"
        val desc = program.description.ifBlank { "Описание отсутствует" }

        AlertDialog.Builder(this)
            .setTitle(program.title)
            .setMessage("$period\n\n$desc")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showPropsDialog(channel: TvChannel) {
        val vf = if (::player.isInitialized) player.videoFormat else null
        val res = if (vf != null && vf.width > 0) "${vf.width}x${vf.height}" else "Не определено"
        val fps = if (vf != null && vf.frameRate > 0f) "${vf.frameRate} fps" else "Не указано"
        AlertDialog.Builder(this)
            .setTitle("Свойства")
            .setMessage("Разрешение: $res\nFPS: $fps\nURL: ${channel.url}")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showPlaylistsDialog() {
        val list = storage.getPlaylists().toMutableList()
        val names = list.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Плейлисты")
            .setItems(names) { _, which ->
                storage.setActivePlaylistId(list[which].id)
                loadPlaylist()
            }
            .setPositiveButton("Добавить") { _, _ -> showAddPlaylistDialog() }
            .setNeutralButton("Удалить активный") { _, _ ->
                val activeId = storage.getActivePlaylistId()
                val updated = list.filterNot { it.id == activeId }
                storage.savePlaylists(updated)
                loadPlaylist()
            }
            .show()
    }

    private fun showAddPlaylistDialog() {
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val etName = EditText(this).apply { hint = "Название" }
        val etUrl = EditText(this).apply { hint = "Ссылка .m3u" }
        container.addView(etName)
        container.addView(etUrl)
        AlertDialog.Builder(this)
            .setTitle("Новый плейлист")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                val url = etUrl.text.toString().trim()
                if (url.isNotEmpty()) {
                    val entry = PlaylistEntry(
                        UUID.randomUUID().toString(),
                        etName.text.toString().ifBlank { "Плейлист" },
                        url
                    )
                    val updated = storage.getPlaylists() + entry
                    storage.savePlaylists(updated)
                    storage.setActivePlaylistId(entry.id)
                    loadPlaylist()
                }
            }
            .show()
    }

    private fun showEpgDialog() {
        val et = EditText(this).apply { setText(storage.getEpgUrl()) }
        AlertDialog.Builder(this)
            .setTitle("EPG (XMLTV / .xml.gz)")
            .setView(et)
            .setPositiveButton("Обновить EPG") { _, _ -> refreshEpg(et.text.toString().trim()) }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showTimezoneDialog() {
        val zones = arrayOf("Europe/Moscow", "Europe/Samara", "Asia/Yekaterinburg", "Asia/Novosibirsk", "UTC")
        AlertDialog.Builder(this)
            .setTitle("Часовой пояс")
            .setItems(zones) { _, which ->
                storage.setTimeZoneId(zones[which])
                updateClock()
            }
            .show()
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle("О приложении VeuxPlayer")
            .setMessage("Версия 1.1.0\nПакет: com.veux.player")
            .setPositiveButton("Проверить обновления") { _, _ ->
                checkForUpdates(showNoUpdateDialog = true)
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun checkForUpdates(showNoUpdateDialog: Boolean) {
        val manifestUrl = storage.getUpdateManifestUrl()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15_000
                        readTimeout = 20_000
                        requestMethod = "GET"
                    }
                    try {
                        if (conn.responseCode !in 200..299) {
                            error("HTTP ${conn.responseCode}")
                        }
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        parseUpdateReleaseInfo(JSONObject(body))
                    } finally {
                        conn.disconnect()
                    }
                }
            }
            if (isFinishing || isDestroyed) return@launch

            result.onSuccess { remote ->
                val currentCode = getCurrentVersionCode()
                if (remote.versionCode > currentCode) {
                    showUpdateDialog(remote)
                } else if (showNoUpdateDialog) {
                    showNoUpdateDialogWithSwitch(currentCode)
                }
            }.onFailure { e ->
                if (showNoUpdateDialog) {
                    Toast.makeText(
                        this@MainActivity,
                        "Ошибка проверки обновлений: ${e.localizedMessage}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun parseUpdateReleaseInfo(json: JSONObject): UpdateReleaseInfo {
        fun readList(key: String): List<String> {
            val arr = json.optJSONArray(key) ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }
        return UpdateReleaseInfo(
            versionName = json.optString("versionName", "1.0.0"),
            versionCode = json.optInt("versionCode", 0),
            apkUrl = json.optString("apkUrl", ""),
            fixed = readList("fixed"),
            added = readList("added"),
            other = readList("other")
        )
    }

    private fun showNoUpdateDialogWithSwitch(currentCode: Int) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val infoTv = TextView(this).apply {
            text = "Установлена актуальная версия (код $currentCode)."
            setTextColor(Color.WHITE)
        }
        val switchView = SwitchCompat(this).apply {
            text = "Автопроверка обновлений"
            isChecked = storage.isAutoUpdateEnabled()
            setTextColor(Color.WHITE)
            setPadding(0, 24, 0, 0)
            setOnCheckedChangeListener { _, isChecked ->
                storage.setAutoUpdateEnabled(isChecked)
            }
        }
        box.addView(infoTv)
        box.addView(switchView)

        AlertDialog.Builder(this)
            .setTitle("Обновления")
            .setView(box)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun showUpdateDialog(info: UpdateReleaseInfo) {
        val changelogText = buildString {
            appendLine("--- Исправлено")
            if (info.fixed.isEmpty()) appendLine("• Нет изменений") else info.fixed.forEach { appendLine("• $it") }
            appendLine()
            appendLine("--- Новое")
            if (info.added.isEmpty()) appendLine("• Нет изменений") else info.added.forEach { appendLine("• $it") }
            appendLine()
            appendLine("--- Прочее")
            if (info.other.isEmpty()) appendLine("• Нет изменений") else info.other.forEach { appendLine("• $it") }
        }.trim()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val versionTv = TextView(this).apply {
            text = "Версия приложения: ${info.versionName} (${info.versionCode})"
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val switchView = SwitchCompat(this).apply {
            text = "Автопроверка обновлений"
            isChecked = storage.isAutoUpdateEnabled()
            setTextColor(Color.WHITE)
            setPadding(0, 12, 0, 16)
            setOnCheckedChangeListener { _, isChecked ->
                storage.setAutoUpdateEnabled(isChecked)
            }
        }
        val changesTv = TextView(this).apply {
            text = changelogText
            setTextColor(Color.LTGRAY)
        }
        box.addView(versionTv)
        box.addView(switchView)
        box.addView(changesTv)

        AlertDialog.Builder(this)
            .setTitle("Доступно обновление")
            .setView(box)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Скачать обновление") { _, _ ->
                startApkDownload(info.apkUrl, info.versionName)
            }
            .show()
    }

    private fun startApkDownload(apkUrl: String, versionName: String) {
        if (apkUrl.isBlank()) {
            Toast.makeText(this, "Не указана ссылка на APK", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = "VeuxPlayer-$versionName.apk"
        val outFile = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), fileName)
        if (outFile.exists()) outFile.delete()
        pendingApkFile = outFile

        val request = DownloadManager.Request(Uri.parse(apkUrl))
            .setTitle("VeuxPlayer $versionName")
            .setDescription("Загрузка обновления")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(outFile))
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)

        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        activeDownloadId = dm.enqueue(request)
        Toast.makeText(this, "Скачивание обновления...", Toast.LENGTH_SHORT).show()
    }

    private fun launchPackageInstaller(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        launchInstallerForUri(uri)
    }

    private fun launchInstallerForUri(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    @Suppress("DEPRECATION")
    private fun getCurrentVersionCode(): Int {
        val info = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            info.versionCode
        }
    }

    private fun updateViewModeLabel() {
        btnViewMode.text = when (storage.getViewMode()) {
            ViewMode.LIST -> "Список"
            ViewMode.TILE -> "Плитка"
            ViewMode.GRID -> "Сетка"
        }
    }

    private fun updateClock() {
        if (!storage.isShowClock()) {
            tvClock.visibility = View.GONE
            return
        }
        tvClock.visibility = View.VISIBLE
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone(storage.getTimeZoneId())
        }
        tvClock.text = fmt.format(Date())
    }

    @Suppress("DEPRECATION")
    private fun setSystemBarsVisible(visible: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (visible) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            val flags = if (visible) {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            } else {
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            }
            window.decorView.systemUiVisibility = flags
            if (visible) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            } else {
                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            }
        }
    }

    private fun applyPhoneLandscapeIfNeeded(landscape: Boolean) {
        if (isTelevision(this)) return
        requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun isTelevision(context: Context): Boolean {
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        return uiMode == Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isFullscreenPlayer && event.action == KeyEvent.ACTION_DOWN) {
            if (isTvDrawerOpen) {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    closeTvDrawer()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    openTvDrawer()
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_UP,
                KeyEvent.KEYCODE_DPAD_UP -> {
                    switchChannel(1)
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN,
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    switchChannel(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    seekBySeconds(-10)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    seekBySeconds(10)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        if (isDownloadReceiverRegistered) {
            try {
                unregisterReceiver(downloadReceiver)
            } catch (_: Exception) {
            }
            isDownloadReceiverRegistered = false
        }
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.removeCallbacks(overlayHideRunnable)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::player.isInitialized) {
            player.release()
        }
        super.onDestroy()
    }
}
