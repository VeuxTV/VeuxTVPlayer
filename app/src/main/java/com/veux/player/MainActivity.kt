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
import android.os.SystemClock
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
import androidx.media3.common.C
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
    private var tvOverlayClock: TextView? = null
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
    private lateinit var drawerAdapter: ChannelAdapter

    private var allChannels: List<TvChannel> = emptyList()
    private var displayedChannels: List<TvChannel> = emptyList()
    private var categoryMap: Map<String, List<TvChannel>> = emptyMap()
    private var categories: List<String> = emptyList()
    private var selectedCategory: String? = null
    private var inCategoriesTab = false
    private var currentIndex = 0
    private var drawerSelectedIndex = 0
    private var isFullscreenPlayer = false
    private var isTvDrawerOpen = false
    private var epgMap: Map<String, List<EpgProgram>> = emptyMap()
    private var lastLongPressHandledAt = 0L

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
                        val uriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                        val uriStr = if (uriIdx >= 0) cursor.getString(uriIdx) else null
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
        val overlayClockId = resources.getIdentifier("tvOverlayClock", "id", packageName)
        tvOverlayClock = if (overlayClockId != 0) findViewById<TextView>(overlayClockId) else null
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
        playerView.isFocusable = false
        playerView.descendantFocusability = RecyclerView.FOCUS_BLOCK_DESCENDANTS
        applyAspectRatioMode()
        updatePipButtonLabel()

        enableDpadFocus(btnViewMode)
        enableDpadFocus(findViewById(R.id.btnMenu))
        enableDpadFocus(findViewById(R.id.btnTabChannels))
        enableDpadFocus(findViewById(R.id.btnTabCategories))
        enableDpadFocus(recyclerChannels)

        if (isTelevision(this)) {
            phoneSwitchOverlay.visibility = View.GONE
            btnPip.visibility = View.GONE
        }
        applyStatusBarPadding()
        updateViewModeLabel()
        updateClock()
        recyclerChannels.post { btnViewMode.requestFocus() }
    }

    private fun enableDpadFocus(view: View) {
        view.isFocusable = true
        view.isFocusableInTouchMode = true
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

    private fun channelCategory(channel: TvChannel): String =
        channel.group.trim().ifEmpty { "Эфир" }

    private fun rebuildCategoryIndex() {
        val grouped = linkedMapOf<String, MutableList<TvChannel>>()
        for (ch in allChannels) {
            val cat = channelCategory(ch)
            grouped.getOrPut(cat) { mutableListOf() }.add(ch)
        }
        categoryMap = grouped.mapValues { it.value.toList() }
        categories = categoryMap.keys.toList()
        if (selectedCategory != null && selectedCategory !in categoryMap) {
            selectedCategory = null
        }
    }

    private fun TvChannel.toChannelItem(number: Int): TvChannelItem = TvChannelItem(
        number = number,
        name = name,
        url = url,
        logo = logo,
        epgTitle = getCurrentProgram(this)?.title ?: "Программа отсутствует"
    )

    private fun setupRecycler() {
        adapter = ChannelAdapter(
            onClick = { index, item ->
                if (inCategoriesTab && selectedCategory == null) {
                    val catName = categories.getOrNull(index) ?: item.name
                    selectedCategory = catName
                    applyChannelFilter()
                } else {
                    val channel = displayedChannels.getOrNull(index) ?: return@ChannelAdapter
                    val realIdx = allChannels.indexOf(channel).takeIf { it >= 0 } ?: index
                    openChannelFullscreen(realIdx)
                }
            },
            onLongClick = { index, item ->
                if (inCategoriesTab && selectedCategory == null) {
                    val catName = categories.getOrNull(index) ?: item.name
                    val firstChannel = categoryMap[catName]?.firstOrNull() ?: return@ChannelAdapter
                    showChannelFunctionsDialog(firstChannel)
                } else {
                    val channel = displayedChannels.getOrNull(index) ?: return@ChannelAdapter
                    showChannelFunctionsDialog(channel)
                }
            }
        )

        drawerAdapter = ChannelAdapter(
            onClick = { index, _ ->
                val channel = allChannels.getOrNull(index) ?: return@ChannelAdapter
                val realIdx = allChannels.indexOf(channel).takeIf { it >= 0 } ?: index
                closeTvDrawer()
                playChannel(realIdx, 0)
            },
            onLongClick = { index, _ ->
                val channel = allChannels.getOrNull(index) ?: return@ChannelAdapter
                showChannelFunctionsDialog(channel)
            }
        )

        rvTvDrawerChannels.layoutManager = LinearLayoutManager(this)
        rvTvDrawerChannels.adapter = drawerAdapter
        rvTvDrawerChannels.isFocusable = true
        rvTvDrawerChannels.isFocusableInTouchMode = true

        recyclerChannels.adapter = adapter
        applyLayoutManager()
    }

    private fun applyLayoutManager() {
        if (!::recyclerChannels.isInitialized || !::adapter.isInitialized) return

        if (inCategoriesTab && selectedCategory == null) {
            recyclerChannels.layoutManager = LinearLayoutManager(this)
            val catItems = categories.mapIndexed { idx, cat ->
                val count = categoryMap[cat]?.size ?: 0
                TvChannelItem(
                    number = idx + 1,
                    name = cat,
                    url = "",
                    logo = null,
                    epgTitle = "Каналов: $count"
                )
            }
            adapter.submitList(catItems)
            return
        }

        recyclerChannels.layoutManager = when (storage.getViewMode()) {
            ViewMode.LIST -> LinearLayoutManager(this)
            ViewMode.TILE -> GridLayoutManager(this, 2)
            ViewMode.GRID -> GridLayoutManager(this, 3)
        }
        val items = displayedChannels.mapIndexed { idx, ch -> ch.toChannelItem(idx + 1) }
        adapter.submitList(items)
    }

    private fun syncDrawerAdapter() {
        if (!::drawerAdapter.isInitialized) return
        val items = allChannels.mapIndexed { idx, ch -> ch.toChannelItem(idx + 1) }
        drawerAdapter.submitList(items)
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
            popup.menu.findItem(R.id.action_toggle_clock)?.title =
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
        val cat = selectedCategory
        displayedChannels = if (inCategoriesTab && cat != null) {
            categoryMap[cat].orEmpty()
        } else {
            allChannels
        }
        tvStatus.text = if (inCategoriesTab && cat != null) {
            "$cat:${displayedChannels.size}"
        } else if (inCategoriesTab) {
            "Категорий: ${categories.size}"
        } else {
            "Каналов: ${allChannels.size}"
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
                    rebuildCategoryIndex()
                    syncDrawerAdapter()
                    applyChannelFilter()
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
        if (url
