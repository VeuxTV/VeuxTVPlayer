package com.veux.player

import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

@UnstableApi
class MainActivity : AppCompatActivity() {

    private lateinit var storage: AppStorage
    private lateinit var repository: TvRepository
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

        player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    tvPlayerError.visibility = View.VISIBLE
                    tvPlayerError.text = "Ошибка запуска канала: ${error.errorCodeName}"
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        tvPlayerError.visibility = View.GONE
                    }
                }
            })
        }

        bindViews()
        setupRecycler()
        setupListeners()
        setupBackHandler()

        loadPlaylist()
        autoRefreshEpgIfNeeded()
        clockHandler.post(clockRunnable)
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
        recyclerChannels = findViewById(R.id.recyclerChannels)

        playerView.player = player
        playerView.useController = true
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        playerView.setShowFastForwardButton(false)
        playerView.setShowRewindButton(false)
        playerView.setShowPreviousButton(false)
        playerView.setShowNextButton(false)

        if (isTelevision(this)) {
            phoneSwitchOverlay.visibility = View.GONE
        }
        updateViewModeLabel()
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

        recyclerChannels.adapter = adapter
        applyLayoutManager()
    }

    private fun applyLayoutManager() {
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

        findViewById<View>(R.id.btnExitFullscreen).setOnClickListener { exitFullscreenToList() }
        findViewById<View>(R.id.btnPrevChannel).setOnClickListener { switchChannel(-1) }
        findViewById<View>(R.id.btnNextChannel).setOnClickListener { switchChannel(1) }

        playerView.setOnClickListener {
            if (isTvDrawerOpen) {
                closeTvDrawer()
            } else if (topOverlay.visibility == View.VISIBLE) {
                hidePlayerOverlays()
            } else {
                showPlayerOverlays()
            }
        }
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

    private fun
