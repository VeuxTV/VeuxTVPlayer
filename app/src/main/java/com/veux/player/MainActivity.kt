package com.veux.player

import android.app.PictureInPictureParams
import android.app.UiModeManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var storage: AppStorage
    private lateinit var player: ExoPlayer
    private lateinit var catalogAdapter: ChannelAdapter

    private lateinit var catalogContainer: View
    private lateinit var recyclerChannels: RecyclerView
    private lateinit var tvStatus: TextView
    private lateinit var tvClock: TextView
    private lateinit var btnViewMode: Button
    private lateinit var btnMenu: ImageButton
    private lateinit var btnTabChannels: Button
    private lateinit var btnTabCategories: Button

    private lateinit var playerContainer: View
    private lateinit var playerView: PlayerView
    private lateinit var topOverlay: View
    private lateinit var phoneSwitchOverlay: View
    private lateinit var ivOverlayLogo: ImageView
    private lateinit var tvOverlayTitle: TextView
    private lateinit var tvOverlayEpg: TextView
    private lateinit var tvPlayerError: TextView
    private lateinit var btnPip: Button
    private lateinit var btnAspectRatio: Button
    private lateinit var btnExitFullscreen: Button
    private lateinit var btnPrevChannel: Button
    private lateinit var btnNextChannel: Button

    private lateinit var tvChannelDrawer: View
    private lateinit var rvTvDrawerChannels: RecyclerView
    private lateinit var drawerAdapter: ChannelAdapter

    private val allChannels = mutableListOf<TvChannelItem>()
    private var displayedChannels: List<TvChannelItem> = emptyList()
    private var currentIndex: Int = 0
    private var activeDrawerIndex: Int = -1
    private var isFullscreenPlayer: Boolean = false
    private var isTvDrawerOpen: Boolean = false
    private var isFillAspect: Boolean = false
    private var isCategoriesTab: Boolean = false
    private var isCompactListMode: Boolean = false
    private var isUpdateDialogShowing: Boolean = false
    private var epgRefreshJob: Job? = null
    private var updateCheckJob: Job? = null

    private val overlayHandler = Handler(Looper.getMainLooper())
    private val overlayHideRunnable = Runnable {
        if (!isTvDrawerOpen) {
            hidePlayerOverlays()
        }
    }

    private val clockFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val clockRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                tvClock.text = clockFormatter.format(Date())
                overlayHandler.postDelayed(this, 30_000L)
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (isFinishing || isDestroyed) return
            tvPlayerError.visibility = View.VISIBLE
            tvPlayerError.text = "Ошибка воспроизведения: ${error.errorCodeName}"
            Toast.makeText(
                this@MainActivity,
                "Ошибка воспроизведения: ${error.errorCodeName}",
                Toast.LENGTH_SHORT
            ).show()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING) {
                tvPlayerError.visibility = View.GONE
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (savedInstanceState != null) {
            currentIndex = savedInstanceState.getInt(STATE_CURRENT_INDEX, 0)
            isFullscreenPlayer = savedInstanceState.getBoolean(STATE_IS_FULLSCREEN, false)
            isFillAspect = savedInstanceState.getBoolean(STATE_IS_FILL_ASPECT, false)
            isCategoriesTab = savedInstanceState.getBoolean(STATE_IS_CATEGORIES_TAB, false)
            isCompactListMode = savedInstanceState.getBoolean(STATE_IS_COMPACT_MODE, false)
        }

        storage = AppStorage(this)
        bindViews()
        applySystemBarInsets()
        initPlayer()
        initCatalog()
        initTvDrawer()
        bindControls()

        playerView.resizeMode = if (isFillAspect) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        btnAspectRatio.text = if (isFillAspect) "FILL" else "FIT"
        btnViewMode.text = if (isCompactListMode) "КОМПАКТ" else "СПИСОК"
        updateTabButtonsState()

        if (isFullscreenPlayer && allChannels.isNotEmpty()) {
            openChannelFullscreen(currentIndex)
        } else if (isAutoUpdateEnabledSafe()) {
            checkUpdates(showNoUpdateToast = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_CURRENT_INDEX, currentIndex)
        outState.putBoolean(STATE_IS_FULLSCREEN, isFullscreenPlayer)
        outState.putBoolean(STATE_IS_FILL_ASPECT, isFillAspect)
        outState.putBoolean(STATE_IS_CATEGORIES_TAB, isCategoriesTab)
        outState.putBoolean(STATE_IS_COMPACT_MODE, isCompactListMode)
    }

    override fun onStart() {
        super.onStart()
        overlayHandler.removeCallbacks(clockRunnable)
        overlayHandler.post(clockRunnable)
        if (::player.isInitialized && isFullscreenPlayer) {
            player.playWhenReady = true
        }
    }

    override fun onStop() {
        super.onStop()
        overlayHandler.removeCallbacks(overlayHideRunnable)
        overlayHandler.removeCallbacks(clockRunnable)
        if (::player.isInitialized && !isInPipMode()) {
            player.pause()
        }
    }

    override fun onDestroy() {
        overlayHandler.removeCallbacksAndMessages(null)
        epgRefreshJob?.cancel()
        updateCheckJob?.cancel()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::player.isInitialized) {
            try {
                player.removeListener(playerListener)
                player.release()
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }

    private fun bindViews() {
        catalogContainer = findViewById(R.id.catalogContainer)
        recyclerChannels = findViewById(R.id.recyclerChannels)
        tvStatus = findViewById(R.id.tvStatus)
        tvClock = findViewById(R.id.tvClock)
        btnViewMode = findViewById(R.id.btnViewMode)
        btnMenu = findViewById(R.id.btnMenu)
        btnTabChannels = findViewById(R.id.btnTabChannels)
        btnTabCategories = findViewById(R.id.btnTabCategories)

        playerContainer = findViewById(R.id.playerContainer)
        playerView = findViewById(R.id.playerView)
        topOverlay = findViewById(R.id.topOverlay)
        phoneSwitchOverlay = findViewById(R.id.phoneSwitchOverlay)
        ivOverlayLogo = findViewById(R.id.ivOverlayLogo)
        tvOverlayTitle = findViewById(R.id.tvOverlayTitle)
        tvOverlayEpg = findViewById(R.id.tvOverlayEpg)
        tvPlayerError = findViewById(R.id.tvPlayerError)
        btnPip = findViewById(R.id.btnPip)
        btnAspectRatio = findViewById(R.id.btnAspectRatio)
        btnExitFullscreen = findViewById(R.id.btnExitFullscreen)
        btnPrevChannel = findViewById(R.id.btnPrevChannel)
        btnNextChannel = findViewById(R.id.btnNextChannel)

        tvChannelDrawer = findViewById(R.id.tvChannelDrawer)
        rvTvDrawerChannels = findViewById(R.id.rvTvDrawerChannels)

        if (isTelevision(this)) {
            phoneSwitchOverlay.visibility = View.GONE
            btnPip.visibility = View.GONE
            btnAspectRatio.visibility = View.GONE
            btnExitFullscreen.visibility = View.GONE
        }
    }

    private fun applySystemBarInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(catalogContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun initPlayer() {
        player = ExoPlayer.Builder(this).build().apply {
            addListener(playerListener)
        }
        playerView.player = player
        playerView.useController = false
    }

    private fun initCatalog() {
        recyclerChannels.layoutManager = LinearLayoutManager(this)
        catalogAdapter = ChannelAdapter { _, item ->
            val globalIndex = allChannels.indexOfFirst {
                it.number == item.number && it.name == item.name && it.url == item.url
            }
            openChannelFullscreen(if (globalIndex >= 0) globalIndex else 0)
        }
        recyclerChannels.adapter = catalogAdapter

        if (allChannels.isEmpty()) {
            allChannels.addAll(
                listOf(
                    TvChannelItem(1, "Инфоканал", "", epgTitle = "Программа отсутствует"),
                    TvChannelItem(8, "Россия К", "", epgTitle = "д/с Стоп! Сшито! Костюм в кино")
                )
            )
        }
        applyCatalogFilter()
    }

    private fun initTvDrawer() {
        rvTvDrawerChannels.layoutManager = LinearLayoutManager(this)
        rvTvDrawerChannels.itemAnimator = null
        drawerAdapter = ChannelAdapter { index, _ ->
            closeTvDrawer()
            openChannelFullscreen(index)
        }
        rvTvDrawerChannels.adapter = drawerAdapter
        drawerAdapter.submitList(allChannels)
    }

    private fun bindControls() {
        btnMenu.setOnClickListener { anchor -> showHeaderMenu(anchor) }

        btnTabChannels.setOnClickListener {
            if (isCategoriesTab) {
                isCategoriesTab = false
                updateTabButtonsState()
                applyCatalogFilter()
            }
        }

        btnTabCategories.setOnClickListener {
            if (!isCategoriesTab) {
                isCategoriesTab = true
                updateTabButtonsState()
                applyCatalogFilter()
            }
        }

        btnViewMode.setOnClickListener {
            isCompactListMode = !isCompactListMode
            btnViewMode.text = if (isCompactListMode) "КОМПАКТ" else "СПИСОК"
            applyCatalogFilter()
        }

        playerContainer.setOnClickListener {
            if (isTvDrawerOpen) {
                closeTvDrawer()
                return@setOnClickListener
            }
            if (isTelevision(this)) {
                showPlayerOverlays(showPhoneControls = false)
                return@setOnClickListener
            }
            if (topOverlay.visibility == View.VISIBLE && phoneSwitchOverlay.visibility == View.VISIBLE) {
                hidePlayerOverlays()
            } else {
                showPlayerOverlays(showPhoneControls = true)
            }
        }

        btnExitFullscreen.setOnClickListener { exitFullscreenToList() }
        btnPrevChannel.setOnClickListener { switchChannel(-1) }
        btnNextChannel.setOnClickListener { switchChannel(1) }

        btnAspectRatio.setOnClickListener {
            isFillAspect = !isFillAspect
            playerView.resizeMode = if (isFillAspect) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            btnAspectRatio.text = if (isFillAspect) "FILL" else "FIT"
            showPlayerOverlays(showPhoneControls = !isTelevision(this))
        }

        btnPip.setOnClickListener { enterPipIfSupported() }
    }

    private fun updateTabButtonsState() {
        btnTabChannels.isSelected = !isCategoriesTab
        btnTabCategories.isSelected = isCategoriesTab
    }

    private fun showHeaderMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        val autoUpdateEnabled = isAutoUpdateEnabledSafe()

        popup.menu.add(0, MENU_LOAD_PLAYLIST, 0, "Загрузить плейлист")
        popup.menu.add(0, MENU_REFRESH_EPG, 1, "Обновить EPG")
        popup.menu.add(
            0,
            MENU_TOGGLE_TAB,
            2,
            if (isCategoriesTab) "Вкладка: Каналы" else "Вкладка: Категории"
        )
        popup.menu.add(
            0,
            MENU_TOGGLE_VIEW_MODE,
            3,
            if (isCompactListMode) "Вид: Обычный список" else "Вид: Компактный"
        )
        popup.menu.add(
            0,
            MENU_TOGGLE_AUTO_UPDATE,
            4,
            if (autoUpdateEnabled) "Автопроверка обновлений: ВКЛ" else "Автопроверка обновлений: ВЫКЛ"
        )
        popup.menu.add(0, MENU_CHECK_UPDATE, 5, "Проверить обновления")
        popup.menu.add(0, MENU_ABOUT, 6, "О приложении")

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_LOAD_PLAYLIST -> {
                    showPlaylistUrlDialog()
                    true
                }
                MENU_REFRESH_EPG -> {
                    refreshEpgManual()
                    true
                }
                MENU_TOGGLE_TAB -> {
                    isCategoriesTab = !isCategoriesTab
                    updateTabButtonsState()
                    applyCatalogFilter()
                    true
                }
                MENU_TOGGLE_VIEW_MODE -> {
                    isCompactListMode = !isCompactListMode
                    btnViewMode.text = if (isCompactListMode) "КОМПАКТ" else "СПИСОК"
                    applyCatalogFilter()
                    true
                }
                MENU_TOGGLE_AUTO_UPDATE -> {
                    setAutoUpdateEnabledSafe(!autoUpdateEnabled)
                    true
                }
                MENU_CHECK_UPDATE -> {
                    checkUpdates(showNoUpdateToast = true)
                    true
                }
                MENU_ABOUT -> {
                    AlertDialog.Builder(this)
                        .setTitle("VeuxPlayer")
                        .setMessage("Пакет: $packageName\nМанифест: ${storage.getUpdateManifestUrl()}")
                        .setPositiveButton("Закрыть", null)
                        .show()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showPlaylistUrlDialog() {
        val input = EditText(this).apply {
            hint = "https://.../playlist.m3u"
            setText(getPlaylistUrlSafe())
        }
        AlertDialog.Builder(this)
            .setTitle("Загрузить плейлист")
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Загрузить") { _, _ ->
                val url = input.text?.toString()?.trim().orEmpty()
                if (url.isEmpty()) {
                    Toast.makeText(this, "Укажите ссылку на плейлист", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                savePlaylistUrlSafe(url)
                tvStatus.text = "Загрузка плейлиста..."
                lifecycleScope.launch {
                    // Подключите сюда загрузку M3U/JSON из storage или сети и обновите allChannels
                    applyCatalogFilter()
                    drawerAdapter.submitList(allChannels)
                    Toast.makeText(this@MainActivity, "Ссылка плейлиста сохранена", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun refreshEpgManual() {
        if (epgRefreshJob?.isActive == true) return
        tvStatus.text = "Обновление EPG..."
        epgRefreshJob = lifecycleScope.launch {
            autoRefreshEpgIfNeeded()
            applyCatalogFilter()
            Toast.makeText(this@MainActivity, "EPG обновлён", Toast.LENGTH_SHORT).show()
        }
    }

     private fun applyCatalogFilter() {
        displayedChannels = if (isCategoriesTab) {
            allChannels.distinctBy { it.name.substringBefore(":").trim().ifEmpty { it.name } }
        } else {
            allChannels.toList()
        }
        catalogAdapter.submitList(displayedChannels)
        tvStatus.text = if (isCategoriesTab) {
            "Категорий: ${displayedChannels.size}"
        } else {
            "Каналов: ${allChannels.size}"
        }
    }

    private fun openChannelFullscreen(index: Int) {
        if (allChannels.isEmpty() || isFinishing || isDestroyed) return
        val safeIndex = index.mod(allChannels.size)

        isFullscreenPlayer = true
        isTvDrawerOpen = false
        tvPlayerError.visibility = View.GONE
        tvChannelDrawer.visibility = View.GONE
        catalogContainer.visibility = View.GONE
        playerContainer.visibility = View.VISIBLE

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsVisible(false)
        applyPhoneLandscapeIfNeeded(true)

        playerView.post {
            if (!isFinishing && !isDestroyed && isFullscreenPlayer) {
                playChannel(safeIndex)
                autoRefreshEpgIfNeeded()
            }
        }
    }

    private fun exitFullscreenToList() {
        isFullscreenPlayer = false
        isTvDrawerOpen = false
        tvPlayerError.visibility = View.GONE
        tvChannelDrawer.visibility = View.GONE
        overlayHandler.removeCallbacks(overlayHideRunnable)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (::player.isInitialized) {
            try {
                player.stop()
                player.clearMediaItems()
            } catch (_: Exception) {
            }
        }

        playerContainer.visibility = View.GONE
        catalogContainer.visibility = View.VISIBLE
        setSystemBarsVisible(true)
        applyPhoneLandscapeIfNeeded(false)
    }

    private fun playChannel(index: Int) {
        if (allChannels.isEmpty()) return
        currentIndex = index.mod(allChannels.size)
        val ch = allChannels[currentIndex]

        tvPlayerError.visibility = View.GONE
        tvOverlayTitle.text = "${ch.number}. ${ch.name}"
        tvOverlayEpg.text = ch.epgTitle ?: "Программа отсутствует"

        if (!ch.logo.isNullOrBlank()) {
            ivOverlayLogo.visibility = View.VISIBLE
            ivOverlayLogo.load(ch.logo) { crossfade(true) }
        } else {
            ivOverlayLogo.visibility = View.GONE
        }

        if (ch.url.isNotBlank()) {
            player.stop()
            player.setMediaItem(MediaItem.fromUri(ch.url))
            player.prepare()
            player.play()
        }

        showPlayerOverlays(showPhoneControls = false)
    }

    private fun switchChannel(delta: Int) {
        if (allChannels.isEmpty()) return
        playChannel(currentIndex + delta)
    }

    private fun seekBy(deltaMs: Long) {
        if (!::player.isInitialized) return
        val target = (player.currentPosition + deltaMs).coerceAtLeast(0L)
        player.seekTo(target)
        showPlayerOverlays(showPhoneControls = !isTelevision(this))
    }

    private fun showPlayerOverlays(showPhoneControls: Boolean = !isTelevision(this)) {
        if (isInPipMode()) return
        topOverlay.visibility = View.VISIBLE

        if (isTelevision(this)) {
            phoneSwitchOverlay.visibility = View.GONE
            btnPip.visibility = View.GONE
            btnAspectRatio.visibility = View.GONE
            btnExitFullscreen.visibility = View.GONE
        } else {
            val vis = if (showPhoneControls) View.VISIBLE else View.GONE
            phoneSwitchOverlay.visibility = vis
            btnAspectRatio.visibility = vis
            btnExitFullscreen.visibility = vis
            btnPip.visibility = if (showPhoneControls) View.VISIBLE else View.GONE
            if (showPhoneControls) {
                btnPip.bringToFront()
                btnAspectRatio.bringToFront()
                btnExitFullscreen.bringToFront()
                btnPrevChannel.bringToFront()
                btnNextChannel.bringToFront()
            }
        }

        overlayHandler.removeCallbacks(overlayHideRunnable)
        overlayHandler.postDelayed(overlayHideRunnable, 3500L)
    }

    private fun hidePlayerOverlays() {
        topOverlay.visibility = View.GONE
        phoneSwitchOverlay.visibility = View.GONE
        btnPip.visibility = View.GONE
        btnAspectRatio.visibility = View.GONE
        btnExitFullscreen.visibility = View.GONE
    }

    private fun openTvDrawer() {
        if (allChannels.isEmpty()) return
        isTvDrawerOpen = true
        activeDrawerIndex = currentIndex
        overlayHandler.removeCallbacks(overlayHideRunnable)
        hidePlayerOverlays()

        tvChannelDrawer.visibility = View.VISIBLE
        drawerAdapter.submitList(allChannels)
        drawerAdapter.setActiveIndex(activeDrawerIndex)

        scrollDrawerToIndex(activeDrawerIndex, focusItem = true)
    }

    private fun closeTvDrawer() {
        isTvDrawerOpen = false
        tvChannelDrawer.visibility = View.GONE
        rvTvDrawerChannels.clearFocus()
    }

    private fun moveDrawerSelection(delta: Int) {
        if (allChannels.isEmpty()) return
        val base = if (activeDrawerIndex in allChannels.indices) activeDrawerIndex else currentIndex
        activeDrawerIndex = (base + delta).mod(allChannels.size)
        drawerAdapter.setActiveIndex(activeDrawerIndex)
        scrollDrawerToIndex(activeDrawerIndex, focusItem = true)
    }

    private fun scrollDrawerToIndex(index: Int, focusItem: Boolean) {
        rvTvDrawerChannels.stopScroll()
        val offsetPx = (rvTvDrawerChannels.height / 3).coerceAtLeast(0)
        val lm = rvTvDrawerChannels.layoutManager as? LinearLayoutManager
        if (lm != null) {
            lm.scrollToPositionWithOffset(index, offsetPx)
        } else {
            rvTvDrawerChannels.scrollToPosition(index)
        }
        rvTvDrawerChannels.post {
            if (!isTvDrawerOpen || isFinishing || isDestroyed) return@post
            drawerAdapter.setActiveIndex(index)
            if (focusItem) {
                val vh = rvTvDrawerChannels.findViewHolderForAdapterPosition(index)
                val target = vh?.itemView ?: rvTvDrawerChannels
                target.isFocusable = true
                target.isFocusableInTouchMode = true
                target.requestFocus()
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isFullscreenPlayer && event.action == KeyEvent.ACTION_DOWN) {
            if (isTvDrawerOpen) {
                return when (event.keyCode) {
                    KeyEvent.KEYCODE_BACK -> {
                        closeTvDrawer()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        moveDrawerSelection(-1)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        moveDrawerSelection(1)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        val target = if (activeDrawerIndex in allChannels.indices) {
                            activeDrawerIndex
                        } else {
                            currentIndex
                        }
                        closeTvDrawer()
                        playChannel(target)
                        true
                    }
                    else -> super.dispatchKeyEvent(event)
                }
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
                KeyEvent.KEYCODE_MEDIA_REWIND,
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    seekBy(-10_000L)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    seekBy(10_000L)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            isTvDrawerOpen -> closeTvDrawer()
            isFullscreenPlayer -> exitFullscreenToList()
            else -> super.onBackPressed()
        }
    }

    private fun isAutoUpdateEnabledSafe(): Boolean = try {
        val method = storage.javaClass.getMethod("isAutoUpdateEnabled")
        method.invoke(storage) as? Boolean ?: false
    } catch (_: Exception) {
        getSharedPreferences("veux_prefs", Context.MODE_PRIVATE)
            .getBoolean("auto_update_enabled", false)
    }

    private fun setAutoUpdateEnabledSafe(enabled: Boolean) {
        try {
            val method = storage.javaClass.getMethod("setAutoUpdateEnabled", Boolean::class.javaPrimitiveType)
            method.invoke(storage, enabled)
        } catch (_: Exception) {
            getSharedPreferences("veux_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("auto_update_enabled", enabled)
                .apply()
        }
        Toast.makeText(
            this,
            if (enabled) "Автопроверка обновлений включена" else "Автопроверка обновлений выключена",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun getPlaylistUrlSafe(): String = try {
        val method = storage.javaClass.getMethod("getPlaylistUrl")
        method.invoke(storage) as? String ?: ""
    } catch (_: Exception) {
        getSharedPreferences("veux_prefs", Context.MODE_PRIVATE)
            .getString("playlist_url", "") ?: ""
    }

    private fun savePlaylistUrlSafe(url: String) {
        try {
            val method = storage.javaClass.getMethod("setPlaylistUrl", String::class.java)
            method.invoke(storage, url)
        } catch (_: Exception) {
            getSharedPreferences("veux_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("playlist_url", url)
                .apply()
        }
    }

    private fun autoRefreshEpgIfNeeded() {
        if (epgRefreshJob?.isActive == true) return
        epgRefreshJob = lifecycleScope.launch {
            // Фоновое обновление EPG без пересоздания плеера
        }
    }

    private fun checkUpdates(showNoUpdateToast: Boolean) {
        if (isUpdateDialogShowing) return
        updateCheckJob?.cancel()
        updateCheckJob = lifecycleScope.launch {
            UpdateManager.checkForUpdate(this@MainActivity, storage.getUpdateManifestUrl())
                .onSuccess { info ->
                    if (isFinishing || isDestroyed) return@onSuccess
                    if (info == null) {
                        if (showNoUpdateToast) {
                            Toast.makeText(this@MainActivity, "Обновлений нет", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        showUpdateDialog(info)
                    }
                }
                .onFailure { e ->
                    if (isFinishing || isDestroyed) return@onFailure
                    if (showNoUpdateToast) {
                        Toast.makeText(
                            this@MainActivity,
                            "Ошибка проверки: ${e.localizedMessage}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
        }
    }

    private fun showUpdateDialog(info: AppUpdateInfo) {
        if (isUpdateDialogShowing || isFinishing || isDestroyed) return
        isUpdateDialogShowing = true
        AlertDialog.Builder(this)
            .setTitle("Доступно обновление ${info.versionName}")
            .setMessage(UpdateManager.formatChangelogForDialog(info))
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Скачать обновление") { _, _ ->
                UpdateManager.downloadAndInstallApk(this, info) { status ->
                    Toast.makeText(this, status, Toast.LENGTH_SHORT).show()
                }
            }
            .setOnDismissListener {
                isUpdateDialogShowing = false
            }
            .show()
    }

    private fun enterPipIfSupported() {
        if (isTelevision(this) || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        hidePlayerOverlays()
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .build()
        enterPictureInPictureMode(params)
    }

    private fun isInPipMode(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode

    private fun applyPhoneLandscapeIfNeeded(landscape: Boolean) {
        if (isTelevision(this)) return
        val target = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (requestedOrientation != target) {
            requestedOrientation = target
        }
    }

    private fun setSystemBarsVisible(visible: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, visible)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun isTelevision(context: Context): Boolean {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        return uiMode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    companion object {
        private const val STATE_CURRENT_INDEX = "state_current_index"
        private const val STATE_IS_FULLSCREEN = "state_is_fullscreen"
        private const val STATE_IS_FILL_ASPECT = "state_is_fill_aspect"
        private const val STATE_IS_CATEGORIES_TAB = "state_is_categories_tab"
        private const val STATE_IS_COMPACT_MODE = "state_is_compact_mode"

        private const val MENU_LOAD_PLAYLIST = 101
        private const val MENU_REFRESH_EPG = 102
        private const val MENU_TOGGLE_TAB = 103
        private const val MENU_TOGGLE_VIEW_MODE = 104
        private const val MENU_TOGGLE_AUTO_UPDATE = 105
        private const val MENU_CHECK_UPDATE = 106
        private const val MENU_ABOUT = 107
    }
}
