package com.veux.player

import android.Manifest
import android.app.AlertDialog
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    private lateinit var recordingManager: RecordingManager
    private lateinit var vexProfile: VexDeviceProfile
    private lateinit var potokPlay: PotokPlay

    private lateinit var catalogContainer: View
    private lateinit var playerContainer: View
    private lateinit var playerView: PlayerView
    private lateinit var tvChannelDrawer: View
    private lateinit var rvTvDrawerChannels: RecyclerView
    private lateinit var topOverlay: View
    private lateinit var phoneSwitchOverlay: View
    private lateinit var tvPlayerError: TextView
    private var tvPotokStatus: TextView? = null
    private lateinit var ivOverlayLogo: ImageView
    private lateinit var tvOverlayTitle: TextView
    private lateinit var tvOverlayEpg: TextView
    private var pbOverlayEpg: ProgressBar? = null
    private var tvOverlayNextEpg: TextView? = null
    private var tvDrawerCategory: TextView? = null
    private var tvOverlayClock: TextView? = null
    private var tvChannelNumberBadge: TextView? = null
    private var reminderBanner: View? = null
    private var tvReminderText: TextView? = null
    private var btnReminderSwitch: Button? = null
    private var btnRecord: Button? = null
    private var btnPlaylistSwitch: Button? = null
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
    private var previousChannelIndex: Int? = null
    private var drawerSelectedIndex = 0
    private var drawerBouquets: List<String> = emptyList()
    private var drawerBouquetIndex: Int = 0
    private var drawerChannels: List<TvChannel> = emptyList()

    private var activePlaylistUserAgent: String? = null
    private var activePlaylistReferer: String? = null
    private var isLowRamMode = false
    private var pendingBootChannelOpen = false

    private var isFullscreenPlayer = false
    private var isTvDrawerOpen = false
    private var isZapOverlayOnly = false
    private var epgMap: Map<String, List<EpgProgram>> = emptyMap()
    private var lastLongPressHandledAt = 0L
    private var drawerLongPressConsumed = false
    private var drawerOpenedAtMs = 0L
    private var skipDrawerActionUpOnce = false
    private var containerFallbackStageForUrl: Pair<String, Int>? = null
    private val aspectUrlGuard = arrayOf<String?>(null)
    private var playlistAutoRefreshJob: Job? = null

    private val epgReminderChannelId = "veux_epg_reminders"
    private var reminderNotificationSeq = 1000

    private val digitBuffer = StringBuilder()
    private val digitCommitRunnable = Runnable { commitDigitBuffer() }
    private val reminders = mutableListOf<EpgProgram>()
    private val notifiedReminderKeys = mutableSetOf<String>()
    private var pendingReminderProgram: EpgProgram? = null
    private var pendingRecordChannel: TvChannel? = null

    private var activeDownloadId: Long = -1L
    private var pendingApkFile: File? = null
    private var isDownloadReceiverRegistered = false
    private var timersActive = false

    private var cachedZoneId: String? = null
    private var clockFmt: SimpleDateFormat? = null
    private var epgShortFmt: SimpleDateFormat? = null
    private var epgPeriodFmt: SimpleDateFormat? = null

    private val createRecordingDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp2t")) { uri: Uri? ->
            val channel = pendingRecordChannel
            pendingRecordChannel = null
            if (uri == null || channel == null) return@registerForActivityResult
            startChannelRecordingToUri(uri, channel)
        }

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
                        val fallbackFile = pendingApkFile
                        if (fallbackFile != null && fallbackFile.exists()) {
                            launchPackageInstaller(fallbackFile)
                            return
                        }
                        val uriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                        val uriStr = if (uriIdx >= 0) cursor.getString(uriIdx) else null
                        val parsedUri = uriStr?.let { Uri.parse(it) }
                        if (parsedUri?.scheme == "file") {
                            val file = parsedUri.path?.let { File(it) }
                            if (file != null && file.exists()) {
                                launchPackageInstaller(file)
                                return
                            }
                        }
                        val localUri = dm.getUriForDownloadedFile(id)
                        if (localUri != null) {
                            launchInstallerForUri(localUri)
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
    private val reminderHideRunnable = Runnable {
        reminderBanner?.visibility = View.GONE
        pendingReminderProgram = null
    }
    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClock()
            if (isFullscreenPlayer && allChannels.isNotEmpty() && topOverlay.visibility == View.VISIBLE) {
                updateOverlayEpg(allChannels[currentIndex.mod(allChannels.size)])
            }
            if (timersActive) {
                clockHandler.postDelayed(this, 15_000L)
            }
        }
    }
    private val reminderCheckRunnable = object : Runnable {
        override fun run() {
            checkDueReminders()
            if (timersActive) {
                clockHandler.postDelayed(this, 10_000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        storage = AppStorage(this)
        repository = TvRepository(cacheDir)
        recordingManager = RecordingManager(this)

        vexProfile = VexCore.detectProfile(this)
        isLowRamMode = vexProfile.isConstrained
        VexCore.installCoilPolicy(this, vexProfile)

        pendingBootChannelOpen = intent?.getBooleanExtra(BootReceiver.EXTRA_AUTO_OPEN_CHANNEL, false) == true &&
            storage.isAutoStartChannel()

        createReminderNotificationChannel()
        requestNotificationPermissionIfNeeded()

        potokPlay = PotokPlay(
            scope = lifecycleScope,
            maxAttempts = 5,
            onStateChanged = { st ->
                when (st) {
                    is PotokState.Retrying -> {
                        if (::tvPlayerError.isInitialized) tvPlayerError.visibility = View.GONE
                        tvPotokStatus?.apply {
                            visibility = View.VISIBLE
                            text = "Перезапуск потока (${st.attempt}/${st.maxAttempts})..."
                        }
                    }
                    is PotokState.Failed -> {
                        tvPotokStatus?.visibility = View.GONE
                        if (::tvPlayerError.isInitialized) {
                            tvPlayerError.visibility = View.VISIBLE
                            tvPlayerError.text = "Ошибка запуска канала после 5 попыток: ${st.reason}"
                        }
                    }
                    PotokState.Idle -> {
                        tvPotokStatus?.visibility = View.GONE
                    }
                }
            },
            onRetryAttempt = {
                val ch = allChannels.getOrNull(currentIndex) ?: return@PotokPlay
                val retrySource = buildMediaSourceFactory(ch).createMediaSource(buildMediaItem(ch, stage = 0))
                player.stop()
                player.setMediaSource(retrySource)
                player.prepare()
                player.play()
            },
            onExhausted = { error ->
                tvPotokStatus?.visibility = View.GONE
                if (::tvPlayerError.isInitialized) {
                    val causeName = error.cause?.javaClass?.simpleName
                    tvPlayerError.visibility = View.VISIBLE
                    tvPlayerError.text = if (causeName != null) {
                        "Ошибка запуска канала: ${error.errorCodeName} ($causeName)"
                    } else {
                        "Ошибка запуска канала: ${error.errorCodeName}"
                    }
                }
            }
        )

        val loadControl = VexCore.buildLoadControl(vexProfile)

        trackSelector = DefaultTrackSelector(this).apply {
            VexCore.applyTrackConstraints(this, vexProfile)
        }

        player = ExoPlayer.Builder(this)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = true
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        val ch = allChannels.getOrNull(currentIndex)
                        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && ch != null) {
                            val prevStage = containerFallbackStageForUrl
                                ?.takeIf { it.first == ch.url }
                                ?.second ?: 0
                            val nextStage = prevStage + 1
                            if (nextStage <= 2) {
                                containerFallbackStageForUrl = ch.url to nextStage
                                val retrySource = buildMediaSourceFactory(ch)
                                    .createMediaSource(buildMediaItem(ch, stage = nextStage))
                                player.stop()
                                player.setMediaSource(retrySource)
                                player.prepare()
                                player.play()
                                return
                            }
                        }
                        if (ch != null) {
                            potokPlay.onPlaybackError(ch.url, error)
                        } else if (::tvPlayerError.isInitialized) {
                            val causeName = error.cause?.javaClass?.simpleName
                            tvPlayerError.visibility = View.VISIBLE
                            tvPlayerError.text = if (causeName != null) {
                                "Ошибка запуска канала: ${error.errorCodeName} ($causeName)"
                            } else {
                                "Ошибка запуска канала: ${error.errorCodeName}"
                            }
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            potokPlay.onPlaybackReady()
                            tvPotokStatus?.visibility = View.GONE
                            if (::tvPlayerError.isInitialized) {
                                tvPlayerError.visibility = View.GONE
                            }
                        }
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (!::playerView.isInitialized) return
                        if (!storage.isAutoAspectFillEnabled() && !storage.isFillAspectRatio()) return
                        val url = allChannels.getOrNull(currentIndex)?.url.orEmpty()
                        AspectRatioEngine.applyAutoFillIfNeeded(
                            playerView = playerView,
                            videoWidth = videoSize.width,
                            videoHeight = videoSize.height,
                            pixelWidthHeightRatio = videoSize.pixelWidthHeightRatio,
                            manualFillEnabled = storage.isFillAspectRatio(),
                            lastAppliedUrlHolder = aspectUrlGuard,
                            currentUrl = url
                        )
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

        if (storage.isAutoUpdateEnabled()) {
            checkForUpdates(showNoUpdateDialog = false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(BootReceiver.EXTRA_AUTO_OPEN_CHANNEL, false) && storage.isAutoStartChannel()) {
            pendingBootChannelOpen = true
            tryOpenBootChannelIfReady()
        }
    }

    private fun startBackgroundTimers() {
        if (timersActive) return
        timersActive = true
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.removeCallbacks(reminderCheckRunnable)
        clockHandler.post(clockRunnable)
        clockHandler.postDelayed(reminderCheckRunnable, 10_000L)
    }

    private fun stopBackgroundTimers() {
        timersActive = false
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.removeCallbacks(reminderCheckRunnable)
    }

    private fun startPlaylistAutoRefreshLoop() {
        playlistAutoRefreshJob?.cancel()
        val intervalMin = storage.getPlaylistAutoRefreshMinutes()
        if (intervalMin <= 0) return

        playlistAutoRefreshJob = lifecycleScope.launch {
            val delayMs = intervalMin * 60_000L
            while (true) {
                delay(delayMs)
                if (isFinishing || isDestroyed) break
                val list = storage.getPlaylists()
                val active = list.firstOrNull { it.id == storage.getActivePlaylistId() } ?: continue
                val reqHeaders = buildMap {
                    active.userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
                    active.referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
                }
                repository.loadPlaylist(active.url, reqHeaders).onSuccess { loaded ->
                    if (loaded.channels.isNotEmpty() && !isFullscreenPlayer) {
                        allChannels = loaded.channels
                        activePlaylistUserAgent = loaded.userAgent ?: active.userAgent
                        activePlaylistReferer = loaded.referer ?: active.referer
                        rebuildCategoryIndex()
                        syncDrawerAdapter()
                        applyChannelFilter()
                    }
                }
            }
        }
    }

    private fun ensureFormatters() {
        val zoneId = storage.getTimeZoneId()
        if (zoneId != cachedZoneId || clockFmt == null || epgShortFmt == null || epgPeriodFmt == null) {
            val tz = TimeZone.getTimeZone(zoneId)
            cachedZoneId = zoneId
            clockFmt = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { timeZone = tz }
            epgShortFmt = SimpleDateFormat("HH:mm", Locale("ru")).apply { timeZone = tz }
            epgPeriodFmt = SimpleDateFormat("dd.MM HH:mm", Locale("ru")).apply { timeZone = tz }
        }
    }

    private fun buildMediaItem(channel: TvChannel, stage: Int = 0): MediaItem {
        val uri = channel.url
        val lower = uri.lowercase(Locale.US)
        val builder = MediaItem.Builder().setUri(uri)

        when (stage) {
            0 -> {
                if (lower.contains(".m3u8") || lower.contains("m3u8")) {
                    builder.setMimeType(MimeTypes.APPLICATION_M3U8)
                } else if (lower.contains(".mpd")) {
                    builder.setMimeType(MimeTypes.APPLICATION_MPD)
                }
            }
            1 -> builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        return builder.build()
    }

    private fun createReminderNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                epgReminderChannelId,
                "Напоминания EPG",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Уведомления о начале телепередач"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2001)
            }
        }
    }

    private fun showSystemReminderNotification(program: EpgProgram) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            (program.channelId + program.startMillis).hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, epgReminderChannelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Начинается эфир")
            .setContentText(program.title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(reminderNotificationSeq++, notification)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyStatusBarPadding()
        updateClock()
        if (isInPipMode()) {
            hidePlayerOverlays()
        } else if (isFullscreenPlayer && topOverlay.visibility == View.VISIBLE) {
            showPlayerOverlays(zapOnly = isZapOverlayOnly)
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
        tvPotokStatus = findViewById(R.id.tvPotokStatus)
        ivOverlayLogo = findViewById(R.id.ivOverlayLogo)
        tvOverlayTitle = findViewById(R.id.tvOverlayTitle)
        tvOverlayEpg = findViewById(R.id.tvOverlayEpg)
        pbOverlayEpg = findViewById(resources.getIdentifier("pbOverlayEpg", "id", packageName))
        tvOverlayNextEpg = findViewById(resources.getIdentifier("tvOverlayNextEpg", "id", packageName))
        tvDrawerCategory = findViewById(resources.getIdentifier("tvDrawerCategory", "id", packageName))
        val overlayClockId = resources.getIdentifier("tvOverlayClock", "id", packageName)
        tvOverlayClock = if (overlayClockId != 0) findViewById(overlayClockId) else null
        tvChannelNumberBadge = findViewById(resources.getIdentifier("tvChannelNumberBadge", "id", packageName))
        reminderBanner = findViewById(resources.getIdentifier("reminderBanner", "id", packageName))
        tvReminderText = findViewById(resources.getIdentifier("tvReminderText", "id", packageName))
        btnReminderSwitch = findViewById(resources.getIdentifier("btnReminderSwitch", "id", packageName))
        btnRecord = findViewById(resources.getIdentifier("btnRecord", "id", packageName))
        btnPlaylistSwitch = findViewById(R.id.btnPlaylistSwitch)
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
        updateRecordButtonLabel()
        updatePlaylistSwitcherVisibility()

        enableDpadFocus(btnViewMode)
        btnPlaylistSwitch?.let { enableDpadFocus(it) }
        enableDpadFocus(findViewById(R.id.btnMenu))
        enableDpadFocus(findViewById(R.id.btnTabChannels))
        enableDpadFocus(findViewById(R.id.btnTabCategories))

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

    private fun updatePlaylistSwitcherVisibility() {
        val btn = btnPlaylistSwitch ?: return
        val list = storage.getPlaylists()
        val active = list.firstOrNull { it.id == storage.getActivePlaylistId() } ?: list.firstOrNull()
        if (list.size <= 1 || active == null) {
            btn.visibility = View.GONE
            return
        }
        btn.visibility = View.VISIBLE
        btn.text = active.name
        btn.setOnClickListener { showQuickPlaylistSwitchDialog() }
    }

    private fun showQuickPlaylistSwitchDialog() {
        val list = storage.getPlaylists()
        if (list.size <= 1) return
        val activeId = storage.getActivePlaylistId()
        val currentIdx = list.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
        val labels = list.map { it.name }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Выбор плейлиста")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = list[which]
                storage.setActivePlaylistId(chosen.id)
                updatePlaylistSwitcherVisibility()
                loadPlaylist()
                dialog.dismiss()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun applyAspectRatioMode() {
        val fill = storage.isFillAspectRatio()
        aspectUrlGuard[0] = null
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

    private fun updateRecordButtonLabel() {
        btnRecord?.text = if (recordingManager.isRecording) "Стоп" else "Rec"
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
                if (SystemClock.elapsedRealtime() - drawerOpenedAtMs < 250L) return@ChannelAdapter
                val channel = drawerChannels.getOrNull(index) ?: return@ChannelAdapter
                val realIdx = allChannels.indexOf(channel).takeIf { it >= 0 } ?: return@ChannelAdapter
                val isSameChannel = realIdx == currentIndex
                closeTvDrawer()
                if (!isSameChannel) {
                    playChannel(realIdx, 0)
                }
            },
            onLongClick = { index, _ ->
                val channel = drawerChannels.getOrNull(index) ?: return@ChannelAdapter
                showChannelFunctionsDialog(channel)
            }
        )

        rvTvDrawerChannels.layoutManager = LinearLayoutManager(this)
        rvTvDrawerChannels.adapter = drawerAdapter
        rvTvDrawerChannels.itemAnimator = null
        rvTvDrawerChannels.setHasFixedSize(true)
        rvTvDrawerChannels.isFocusable = true
        rvTvDrawerChannels.isFocusableInTouchMode = true

        recyclerChannels.adapter = adapter
        recyclerChannels.itemAnimator = null
        recyclerChannels.setHasFixedSize(true)
        recyclerChannels.setItemViewCacheSize(vexProfile.recyclerCacheSize)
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
        if (drawerBouquets.isEmpty()) {
            val items = allChannels.mapIndexed { idx, ch -> ch.toChannelItem(idx + 1) }
            drawerAdapter.submitList(items)
        } else {
            applyDrawerBouquet(allChannels.getOrNull(currentIndex))
        }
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
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_refresh_playlist -> loadPlaylist()
                    R.id.action_playlists -> showPlaylistsDialog()
                    R.id.action_epg -> showEpgDialog()
                    R.id.action_settings -> showSettingsDialog()
                    R.id.action_about -> showAboutDialog()
                }
                true
            }
            popup.show()
        }

        btnRecord?.setOnClickListener {
            val channel = allChannels.getOrNull(currentIndex) ?: return@setOnClickListener
            toggleChannelRecording(channel)
        }

        btnReminderSwitch?.setOnClickListener {
            val prog = pendingReminderProgram ?: return@setOnClickListener
            clockHandler.removeCallbacks(reminderHideRunnable)
            reminderBanner?.visibility = View.GONE
            pendingReminderProgram = null
            val idx = findChannelIndexByReminder(prog)
            if (idx >= 0) {
                if (!isFullscreenPlayer) openChannelFullscreen(idx) else playChannel(idx, 0)
            }
        }

        btnPip.setOnClickListener {
            val next = !storage.isPipEnabled()
            storage.setPipEnabled(next)
            updatePipButtonLabel()
            if (next && isFullscreenPlayer) {
                tryEnterPipMode()
            } else {
                showPlayerOverlays(zapOnly = false)
            }
        }

        btnAspectRatio.setOnClickListener {
            val nextFill = !storage.isFillAspectRatio()
            storage.setFillAspectRatio(nextFill)
            applyAspectRatioMode()
            showPlayerOverlays(zapOnly = false)
        }

        btnExitFullscreen.setOnClickListener { exitFullscreenToList() }
        btnPrevChannel.setOnClickListener { switchChannel(-1) }
        btnNextChannel.setOnClickListener { switchChannel(1) }

        playerContainer.setOnClickListener {
            if (isTvDrawerOpen) {
                closeTvDrawer()
            } else if (topOverlay.visibility == View.VISIBLE && !isZapOverlayOnly) {
                hidePlayerOverlays()
            } else {
                showPlayerOverlays(zapOnly = false)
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
            "$cat: ${displayedChannels.size}"
        } else if (inCategoriesTab) {
            "Категорий: ${categories.size}"
        } else {
            "Каналов: ${allChannels.size}"
        }
        applyLayoutManager()
    }

    private fun tryOpenBootChannelIfReady() {
        if (!pendingBootChannelOpen || allChannels.isEmpty() || isFullscreenPlayer) return
        pendingBootChannelOpen = false
        intent?.removeExtra(BootReceiver.EXTRA_AUTO_OPEN_CHANNEL)
        val idx = storage.getLastChannelIndex().coerceIn(0, allChannels.lastIndex)
        openChannelFullscreen(idx)
    }

    private fun loadPlaylist() {
        val list = storage.getPlaylists()
        val active = list.firstOrNull { it.id == storage.getActivePlaylistId() } ?: list.firstOrNull()
        updatePlaylistSwitcherVisibility()
        if (active == null) {
            tvStatus.text = "Добавьте плейлист в меню"
            return
        }
        storage.setActivePlaylistId(active.id)
        tvStatus.text = "Загрузка: ${active.name}..."
        val reqHeaders = buildMap {
            active.userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
            active.referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
        }
        lifecycleScope.launch {
            repository.loadPlaylist(active.url, reqHeaders)
                .onSuccess { loaded ->
                    if (isFinishing || isDestroyed) return@onSuccess
                    allChannels = loaded.channels
                    activePlaylistUserAgent = loaded.userAgent ?: active.userAgent
                    activePlaylistReferer = loaded.referer ?: active.referer
                    rebuildCategoryIndex()
                    syncDrawerAdapter()
                    applyChannelFilter()
                    updatePlaylistSwitcherVisibility()
                    tryOpenBootChannelIfReady()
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
        tvStatus.text = "EPG загружается..."

        val allowedKeys = allChannels
            .flatMap { listOfNotNull(it.tvgId, it.tvgName, it.name) }
            .map { normalizeChannelKey(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        lifecycleScope.launch {
            try {
                val loadedMap = EpgParser.loadEpg(
                    context = applicationContext,
                    epgUrl = url,
                    allowedChannelKeys = allowedKeys,
                    isLowMemory = vexProfile.isConstrained,
                    onProgress = { progress ->
                        if (isFinishing || isDestroyed) return@loadEpg
                        tvStatus.text = when (progress) {
                            is EpgProgress.Downloading -> {
                                val pct = progress.percent
                                if (pct != null) {
                                    "EPG загружается: скачано $pct%"
                                } else {
                                    String.format(
                                        Locale.getDefault(),
                                        "EPG загружается: %.1f МБ",
                                        progress.downloadedBytes / 1_048_576.0
                                    )
                                }
                            }
                            is EpgProgress.Preparing -> "EPG: подготовка..."
                            is EpgProgress.Parsing -> "EPG обновляется: ${progress.percent}% обработано"
                            is EpgProgress.Done -> "EPG обновлён (${progress.programs})"
                        }
                    }
                )
                if (isFinishing || isDestroyed) return@launch
                if (loadedMap.isNotEmpty()) {
                    epgMap = loadedMap
                    storage.setLastEpgUpdate(System.currentTimeMillis())
                    adapter.submitList(displayedChannels.mapIndexed { idx, ch -> ch.toChannelItem(idx + 1) })
                    syncDrawerAdapter()
                    if (isFullscreenPlayer && allChannels.isNotEmpty()) {
                        val ch = allChannels[currentIndex.mod(allChannels.size)]
                        updateOverlayEpg(ch)
                    }
                    val totalPrograms = loadedMap.values.sumOf { it.size }
                    tvStatus.text = "EPG обновлён ($totalPrograms)"
                } else {
                    tvStatus.text = "EPG пуст, сохранён предыдущий"
                }
            } catch (e: Exception) {
                if (isFinishing || isDestroyed) return@launch
                tvStatus.text = if (epgMap.isNotEmpty()) {
                    "Ошибка EPG (используется кэш)"
                } else {
                    "Ошибка EPG: ${e.localizedMessage ?: "сбой загрузки"}"
                }
            }
        }
    }

    private fun buildMediaSourceFactory(channel: TvChannel): DefaultMediaSourceFactory {
        val activePlaylist = storage.getPlaylists()
            .firstOrNull { it.id == storage.getActivePlaylistId() }

        val ua = channel.userAgent?.takeIf { it.isNotBlank() }
            ?: activePlaylistUserAgent?.takeIf { it.isNotBlank() }
            ?: activePlaylist?.userAgent?.takeIf { it.isNotBlank() }
            ?: "VeuxPlayer/1.0"

        val ref = channel.referer?.takeIf { it.isNotBlank() }
            ?: activePlaylistReferer?.takeIf { it.isNotBlank() }
            ?: activePlaylist?.referer?.takeIf { it.isNotBlank() }

        val headers = buildMap {
            if (!ref.isNullOrBlank()) put("Referer", ref)
        }

        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(ua)
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)

        return DefaultMediaSourceFactory(this)
            .setDataSourceFactory(dataSourceFactory)
    }

    private fun openChannelFullscreen(index: Int) {
        if (allChannels.isEmpty()) return
        isFullscreenPlayer = true
        isTvDrawerOpen = false
        drawerLongPressConsumed = false
        skipDrawerActionUpOnce = false
        tvChannelDrawer.visibility = View.GONE
        catalogContainer.visibility = View.GONE
        playerContainer.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsVisible(false)
        applyPhoneLandscapeIfNeeded(true)
        playerContainer.requestFocus()
        playChannel(index, 0)
        autoRefreshEpgIfNeeded()
    }

    private fun exitFullscreenToList() {
        potokPlay.cancel()
        tvPotokStatus?.visibility = View.GONE
        isFullscreenPlayer = false
        isTvDrawerOpen = false
        drawerLongPressConsumed = false
        skipDrawerActionUpOnce = false
        tvChannelDrawer.visibility = View.GONE
        tvChannelNumberBadge?.visibility = View.GONE
        clockHandler.removeCallbacks(overlayHideRunnable)
        clockHandler.removeCallbacks(reminderHideRunnable)
        reminderBanner?.visibility = View.GONE
        pendingReminderProgram = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::player.isInitialized) {
            player.stop()
            player.clearMediaItems()
        }
        playerContainer.visibility = View.GONE
        catalogContainer.visibility = View.VISIBLE
        setSystemBarsVisible(true)
        applyPhoneLandscapeIfNeeded(false)
        recyclerChannels.post { btnViewMode.requestFocus() }
    }

    private fun openTvDrawer() {
        if (allChannels.isEmpty()) return
        isTvDrawerOpen = true
        drawerLongPressConsumed = false
        drawerOpenedAtMs = SystemClock.elapsedRealtime()
        clockHandler.removeCallbacks(overlayHideRunnable)
        hidePlayerOverlays()
        tvChannelDrawer.visibility = View.VISIBLE
        rebuildDrawerBouquets(allChannels.getOrNull(currentIndex))
    }

    private fun rebuildDrawerBouquets(preferredChannel: TvChannel? = null) {
        drawerBouquets = listOf("Все каналы") + categories
        val targetCategory = preferredChannel?.let { channelCategory(it) }
        drawerBouquetIndex = targetCategory
            ?.let { cat -> drawerBouquets.indexOfFirst { it == cat }.takeIf { it >= 0 } }
            ?: 0
        applyDrawerBouquet(preferredChannel)
    }

    private fun applyDrawerBouquet(focusChannel: TvChannel? = null) {
        if (drawerBouquets.isEmpty()) {
            drawerBouquets = listOf("Все каналы")
            drawerBouquetIndex = 0
        }
        val bouquet = drawerBouquets[drawerBouquetIndex.mod(drawerBouquets.size)]
        drawerChannels = if (bouquet == "Все каналы") {
            allChannels
        } else {
            categoryMap[bouquet].orEmpty()
        }

        tvDrawerCategory?.text = "◄ $bouquet (${drawerChannels.size}) ►"

        val items = drawerChannels.map { ch ->
            val globalIdx = allChannels.indexOf(ch).takeIf { it >= 0 } ?: 0
            ch.toChannelItem(globalIdx + 1)
        }
        drawerAdapter.submitList(items)

        val selectedPos = focusChannel
            ?.let { target -> drawerChannels.indexOfFirst { it.url == target.url && it.name == target.name } }
            ?.takeIf { it >= 0 }
            ?: 0

        drawerSelectedIndex = selectedPos
        val activePos = allChannels.getOrNull(currentIndex)?.let { activeCh ->
            drawerChannels.indexOfFirst { it.url == activeCh.url && it.name == activeCh.name }
        } ?: -1
        drawerAdapter.setActiveIndex(activePos)
        focusDrawerIndex(drawerSelectedIndex)
    }

    private fun switchDrawerBouquet(delta: Int) {
        if (drawerBouquets.isEmpty()) return
        val currentFocused = drawerChannels.getOrNull(drawerSelectedIndex)
        drawerBouquetIndex = (drawerBouquetIndex + delta).mod(drawerBouquets.size)
        applyDrawerBouquet(currentFocused)
    }

    private fun moveTvDrawerSelection(delta: Int) {
        if (drawerChannels.isEmpty()) return
        val prev = drawerSelectedIndex
        drawerSelectedIndex = (drawerSelectedIndex + delta).mod(drawerChannels.size)
        drawerAdapter.setActiveIndex(drawerSelectedIndex)
        rvTvDrawerChannels.scrollToPosition(drawerSelectedIndex)
        rvTvDrawerChannels.post {
            val prevHolder = rvTvDrawerChannels.findViewHolderForAdapterPosition(prev)
            prevHolder?.itemView?.setBackgroundColor(Color.TRANSPARENT)
            val holder = rvTvDrawerChannels.findViewHolderForAdapterPosition(drawerSelectedIndex)
            holder?.itemView?.requestFocus()
        }
    }

    private fun focusDrawerIndex(index: Int) {
        rvTvDrawerChannels.scrollToPosition(index)
        rvTvDrawerChannels.post {
            val vh = rvTvDrawerChannels.findViewHolderForAdapterPosition(index)
            val target = vh?.itemView ?: rvTvDrawerChannels
            target.isFocusable = true
            target.isFocusableInTouchMode = true
            target.requestFocus()
        }
    }

    private fun closeTvDrawer() {
        isTvDrawerOpen = false
        drawerLongPressConsumed = false
        skipDrawerActionUpOnce = false
        tvChannelDrawer.visibility = View.GONE
        showPlayerOverlays(zapOnly = false)
    }

    private fun switchChannel(delta: Int) {
        if (allChannels.isEmpty()) return
        playChannel(currentIndex + delta, delta)
    }

    private fun recallPreviousChannel() {
        val prev = previousChannelIndex ?: return
        if (prev in allChannels.indices && prev != currentIndex) {
            playChannel(prev, 0)
        }
    }

    private fun playChannel(index: Int, direction: Int) {
        if (allChannels.isEmpty()) return
        val targetIndex = index.mod(allChannels.size)
        if (targetIndex != currentIndex) {
            previousChannelIndex = currentIndex
        }
        currentIndex = targetIndex
        storage.setLastChannelIndex(currentIndex)
        val ch = allChannels[currentIndex]
        tvPlayerError.visibility = View.GONE
        tvPotokStatus?.visibility = View.GONE
        aspectUrlGuard[0] = null

        VexCore.applyTrackConstraints(trackSelector, vexProfile)
        potokPlay.onChannelStarted(ch.url)

        playerView.animate().cancel()
        playerView.translationX = 0f
        if (!isLowRamMode && direction != 0) {
            playerView.alpha = 0.65f
            playerView.animate().alpha(1f).setDuration(80L).start()
        } else {
            playerView.alpha = 1f
        }

        tvOverlayTitle.text = "${currentIndex + 1}. ${ch.name}"
        updateOverlayEpg(ch)
        if (!ch.logo.isNullOrBlank()) {
            ivOverlayLogo.visibility = View.VISIBLE
            ivOverlayLogo.load(ch.logo) { crossfade(false) }
        } else {
            ivOverlayLogo.visibility = View.GONE
        }

        if (containerFallbackStageForUrl?.first != ch.url) {
            containerFallbackStageForUrl = null
        }
        val mediaSource = buildMediaSourceFactory(ch).createMediaSource(buildMediaItem(ch, stage = 0))
        player.stop()
        player.setMediaSource(mediaSource)
        player.prepare()
        player.play()
        showPlayerOverlays(zapOnly = direction != 0)
    }

    private fun toggleChannelRecording(channel: TvChannel) {
        if (recordingManager.isRecording) {
            recordingManager.stopRecording()
            updateRecordButtonLabel()
            Toast.makeText(this, "Остановка записи...", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = recordingManager.buildDefaultFileName(channel.name)
        if (isLowRamMode) {
            val outFile = File(getExternalFilesDir("Recordings"), fileName)
            startChannelRecordingToFile(outFile, channel)
        } else {
            pendingRecordChannel = channel
            try {
                createRecordingDocumentLauncher.launch(fileName)
            } catch (_: Exception) {
                val outFile = File(getExternalFilesDir("Recordings"), fileName)
                startChannelRecordingToFile(outFile, channel)
            }
        }
    }

    private fun startChannelRecordingToUri(uri: Uri, channel: TvChannel) {
        val activePlaylist = storage.getPlaylists()
            .firstOrNull { it.id == storage.getActivePlaylistId() }
        val ua = channel.userAgent ?: activePlaylistUserAgent ?: activePlaylist?.userAgent
        val ref = channel.referer ?: activePlaylistReferer ?: activePlaylist?.referer

        recordingManager.startRecordingToUri(
            scope = lifecycleScope,
            uri = uri,
            channel = channel,
            userAgent = ua,
            referer = ref,
            onStatus = { msg ->
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
            },
            onFinished = { msg ->
                runOnUiThread {
                    updateRecordButtonLabel()
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        )
        updateRecordButtonLabel()
        Toast.makeText(this, "Запись началась: ${channel.name}", Toast.LENGTH_SHORT).show()
    }

    private fun startChannelRecordingToFile(file: File, channel: TvChannel) {
        val activePlaylist = storage.getPlaylists()
            .firstOrNull { it.id == storage.getActivePlaylistId() }
        val ua = channel.userAgent ?: activePlaylistUserAgent ?: activePlaylist?.userAgent
        val ref = channel.referer ?: activePlaylistReferer ?: activePlaylist?.referer

        recordingManager.startRecordingToFile(
            scope = lifecycleScope,
            targetFile = file,
            channel = channel,
            userAgent = ua,
            referer = ref,
            onStatus = { msg ->
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
            },
            onFinished = { msg ->
                runOnUiThread {
                    updateRecordButtonLabel()
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        )
        updateRecordButtonLabel()
        Toast.makeText(this, "Запись в ${file.name}", Toast.LENGTH_SHORT).show()
    }

    private fun appendDigitKey(digit: Int) {
        if (allChannels.isEmpty() || digitBuffer.length >= 4) return
        digitBuffer.append(digit)
        tvChannelNumberBadge?.apply {
            text = digitBuffer.toString()
            visibility = View.VISIBLE
        }
        clockHandler.removeCallbacks(digitCommitRunnable)
        clockHandler.postDelayed(digitCommitRunnable, 1_100L)
    }

    private fun commitDigitBuffer() {
        val raw = digitBuffer.toString()
        digitBuffer.clear()
        tvChannelNumberBadge?.visibility = View.GONE

        val targetNumber = raw.toIntOrNull() ?: return
        val idx = targetNumber - 1
        if (idx in allChannels.indices) {
            playChannel(idx, 0)
        } else {
            Toast.makeText(this, "Канал $targetNumber не найден", Toast.LENGTH_SHORT).show()
        }
    }

    private fun seekBySeconds(deltaSeconds: Int) {
        if (!::player.isInitialized) return
        val target = (player.currentPosition + deltaSeconds * 1000L).coerceAtLeast(0L)
        player.seekTo(target)
        showPlayerOverlays(zapOnly = false)
        Toast.makeText(
            this,
            if (deltaSeconds < 0) "Назад ${-deltaSeconds} сек" else "Вперёд $deltaSeconds сек",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun setOverlayButtonState(button: Button, enabled: Boolean) {
        button.isEnabled = enabled
        button.isFocusable = enabled
        button.isFocusableInTouchMode = enabled
        if (!enabled) {
            button.clearFocus()
        }
    }

    private fun showPlayerOverlays(zapOnly: Boolean = false) {
        if (isInPipMode()) return
        isZapOverlayOnly = zapOnly
        updateClock()
        if (allChannels.isNotEmpty()) {
            updateOverlayEpg(allChannels[currentIndex.mod(allChannels.size)])
        }
        topOverlay.visibility = View.VISIBLE

        val hideRightButtons = zapOnly || isTelevision(this)
        val showPip = !hideRightButtons && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

        btnRecord?.let { recBtn ->
            val showRec = !zapOnly
            recBtn.visibility = if (showRec) View.VISIBLE else View.GONE
            setOverlayButtonState(recBtn, showRec)
            updateRecordButtonLabel()
        }
        btnPip.visibility = if (showPip) View.VISIBLE else View.GONE
        btnAspectRatio.visibility = if (hideRightButtons) View.GONE else View.VISIBLE
        btnExitFullscreen.visibility = if (hideRightButtons) View.GONE else View.VISIBLE

        setOverlayButtonState(btnPip, showPip)
        setOverlayButtonState(btnAspectRatio, !hideRightButtons)
        setOverlayButtonState(btnExitFullscreen, !hideRightButtons)

        val showPhoneSwitch = !isTelevision(this) && !zapOnly
        phoneSwitchOverlay.visibility = if (showPhoneSwitch) View.VISIBLE else View.GONE
        setOverlayButtonState(btnPrevChannel, showPhoneSwitch)
        setOverlayButtonState(btnNextChannel, showPhoneSwitch)

        if (!hideRightButtons) {
            updatePipButtonLabel()
            btnRecord?.bringToFront()
            btnPip.bringToFront()
            btnAspectRatio.bringToFront()
            btnExitFullscreen.bringToFront()
        }
        if (showPhoneSwitch) {
            btnPrevChannel.bringToFront()
            btnNextChannel.bringToFront()
        }
        clockHandler.removeCallbacks(overlayHideRunnable)
        clockHandler.postDelayed(overlayHideRunnable, 3500L)
    }

    private fun hidePlayerOverlays() {
        isZapOverlayOnly = false
        topOverlay.visibility = View.GONE
        phoneSwitchOverlay.visibility = View.GONE
        btnRecord?.let { setOverlayButtonState(it, false) }
        setOverlayButtonState(btnPip, false)
        setOverlayButtonState(btnAspectRatio, false)
        setOverlayButtonState(btnExitFullscreen, false)
        setOverlayButtonState(btnPrevChannel, false)
        setOverlayButtonState(btnNextChannel, false)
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
            showPlayerOverlays(zapOnly = false)
        }
    }

    override fun onStop() {
        super.onStop()
        stopBackgroundTimers()
        playlistAutoRefreshJob?.cancel()
        playlistAutoRefreshJob = null
        potokPlay.cancel()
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
        updateClock()
        checkDueReminders()
        startBackgroundTimers()
        startPlaylistAutoRefreshLoop()
        if (isFullscreenPlayer && ::player.isInitialized && player.mediaItemCount > 0) {
            player.play()
        }
    }

    private fun normalizeChannelKey(value: String?): String =
        value.orEmpty().trim().lowercase(Locale.US)

    private fun getCurrentProgram(ch: TvChannel): EpgProgram? =
        getCurrentAndNextProgram(ch).first

    private fun getCurrentAndNextProgram(ch: TvChannel): Pair<EpgProgram?, EpgProgram?> {
        val now = System.currentTimeMillis()
        val keys = listOfNotNull(ch.tvgId, ch.tvgName, ch.name).map { normalizeChannelKey(it) }
        for (k in keys) {
            val list = epgMap[k].orEmpty()
            if (list.isEmpty()) continue
            val currentIdx = list.indexOfFirst { now in it.startMillis..it.endMillis }
            if (currentIdx >= 0) {
                return list[currentIdx] to list.getOrNull(currentIdx + 1)
            }
            val upcoming = list.firstOrNull { it.startMillis > now }
            if (upcoming != null) return null to upcoming
        }
        return null to null
    }

    private fun updateOverlayEpg(ch: TvChannel) {
        ensureFormatters()
        val fmt = epgShortFmt ?: return
        val (current, next) = getCurrentAndNextProgram(ch)

        if (current != null && current.endMillis > current.startMillis) {
            val now = System.currentTimeMillis()
            val progress = (((now - current.startMillis).toDouble() /
                (current.endMillis - current.startMillis).toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 100)

            tvOverlayEpg.text = "${fmt.format(Date(current.startMillis))} ${current.title}"
            pbOverlayEpg?.apply {
                visibility = View.VISIBLE
                this.progress = progress
            }
        } else {
            tvOverlayEpg.text = channelCategory(ch)
            pbOverlayEpg?.visibility = View.GONE
        }

        if (next != null) {
            tvOverlayNextEpg?.apply {
                visibility = View.VISIBLE
                text = "Далее: ${fmt.format(Date(next.startMillis))} ${next.title}"
            }
        } else {
            tvOverlayNextEpg?.visibility = View.GONE
        }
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

        val keys = listOfNotNull(ch.tvgId, ch.tvgName, ch.name).map { normalizeChannelKey(it) }
        for (k in keys) {
            val list = epgMap[k]
            if (!list.isNullOrEmpty()) {
                return list.filter { it.endMillis >= startBound && it.startMillis <= endBound }
            }
        }
        return emptyList()
    }

    private fun showChannelFunctionsDialog(channel: TvChannel) {
        val recLabel = if (recordingManager.isRecording) "Остановить запись (PVR)" else "Записать эфир (PVR)"
        val options = arrayOf("Свойства", "Программа передач этого канала", recLabel)
        AlertDialog.Builder(this)
            .setTitle(channel.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showChannelPropertiesDialog(channel)
                    1 -> showEpgScheduleDialog(channel, initialDays = 1)
                    2 -> toggleChannelRecording(channel)
                }
            }
            .show()
    }

    private fun showChannelPropertiesDialog(channel: TvChannel) {
        val vf = if (::player.isInitialized) player.videoFormat else null
        val resolution = if (vf != null && vf.width > 0 && vf.height > 0) {
            "${vf.width}x${vf.height}"
        } else {
            "Авто"
        }
        val fps = if (vf != null && vf.frameRate > 0f) "${vf.frameRate} fps" else "Авто"
        val bitrateKbps = if (vf != null && vf.bitrate > 0) "${vf.bitrate / 1000} kbps" else "Авто"
        val speed = if (::player.isInitialized) "${player.playbackParameters.speed}x" else "1.0x"

        val audioTracks = mutableListOf<String>()
        val subtitleTracks = mutableListOf<String>()

        if (::player.isInitialized) {
            for (group in player.currentTracks.groups) {
                if (group.length == 0) continue
                val format = group.mediaTrackGroup.getFormat(0)
                when (group.type) {
                    C.TRACK_TYPE_AUDIO -> {
                        val lang = format.language ?: "und"
                        val chLabel = when (format.channelCount) {
                            1 -> "моно"
                            2 -> "стерео"
                            in 3..Int.MAX_VALUE -> "${format.channelCount}ch"
                            else -> "аудиодорожка"
                        }
                        val label = format.label?.takeIf { it.isNotBlank() } ?: "Дорожка ${audioTracks.size + 1}"
                        val activeMark = if (group.isSelected) " (активна)" else ""
                        audioTracks.add("$label — $lang, $chLabel$activeMark")
                    }
                    C.TRACK_TYPE_TEXT -> {
                        val lang = format.language ?: "und"
                        val label = format.label?.takeIf { it.isNotBlank() } ?: "Субтитры ${subtitleTracks.size + 1}"
                        val activeMark = if (group.isSelected) " (вкл)" else ""
                        subtitleTracks.add("$label — $lang$activeMark")
                    }
                }
            }
        }

        val audioSummary = if (audioTracks.isEmpty()) "Русский / по умолчанию" else audioTracks.joinToString("; ")
        val subtitleSummary = if (subtitleTracks.isEmpty()) "Отключены" else subtitleTracks.joinToString("; ")
        val modeLabel = "VexCore: ${vexProfile.tier.name} (${vexProfile.totalRamMb} МБ ОЗУ)"

        val message = buildString {
            appendLine("Режим: $modeLabel")
            appendLine("Качество: Авто (ABR, $bitrateKbps)")
            appendLine("Видео: $resolution, $fps")
            appendLine("Скорость: $speed")
            appendLine("Аудио: $audioSummary")
            append("Субтитры: $subtitleSummary")
        }

        AlertDialog.Builder(this)
            .setTitle("Свойства — ${channel.name}")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showEpgScheduleDialog(channel: TvChannel, initialDays: Int = 1) {
        var currentDays = initialDays
        val density = resources.displayMetrics.density

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
        }

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val btnDay = Button(this).apply { text = "На день"; textSize = 14.3f }
        val btnWeek = Button(this).apply { text = "На неделю"; textSize = 14.3f }
        tabsRow.addView(btnDay, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabsRow.addView(btnWeek, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabsRow)

        val scroll = ScrollView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (360 * density).toInt()))

        val tz = TimeZone.getTimeZone(storage.getTimeZoneId())
        val timeFmt = SimpleDateFormat("HH:mm", Locale("ru")).apply { timeZone = tz }
        val dayLineFmt = SimpleDateFormat("EEEE, dd.MM.yyyy", Locale("ru")).apply { timeZone = tz }
        val dayKeyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }

        fun renderList() {
            listContainer.removeAllViews()
            btnDay.isEnabled = currentDays != 1
            btnWeek.isEnabled = currentDays != 7

            val programs = getProgramsForRange(channel, currentDays)
            if (programs.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "Программа не найдена"
                    textSize = 15.4f
                    setTextColor(Color.LTGRAY)
                    setPadding(8, 16, 8, 16)
                }
                listContainer.addView(emptyTv)
                return
            }

            var lastDayKey = ""
            for (prog in programs) {
                val dateObj = Date(prog.startMillis)
                if (currentDays == 7) {
                    val key = dayKeyFmt.format(dateObj)
                    if (key != lastDayKey) {
                        lastDayKey = key
                        val headerRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, (10 * density).toInt(), 0, (4 * density).toInt())
                        }
                        val label = TextView(this).apply {
                            text = dayLineFmt.format(dateObj).replaceFirstChar { it.uppercase() }
                            textSize = 15.4f
                            setTextColor(Color.parseColor("#60A5FA"))
                            setTypeface(null, Typeface.BOLD)
                            setPadding(0, 0, (8 * density).toInt(), 0)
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
                    textSize = 15.4f
                    setTextColor(Color.WHITE)
                    setPadding((8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt())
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
            .setTitle("Программа передач: ${channel.name}")
            .setView(root)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun showProgramDescriptionDialog(program: EpgProgram) {
        ensureFormatters()
        val fmt = epgPeriodFmt ?: return
        val period = "${fmt.format(Date(program.startMillis))} – ${fmt.format(Date(program.endMillis))}"
        val desc = program.description.ifBlank { "Описание отсутствует" }

        AlertDialog.Builder(this)
            .setTitle(program.title)
            .setMessage("$period\n\n$desc")
            .setPositiveButton("OK", null)
            .setNeutralButton("Напомнить") { _, _ ->
                val key = "${program.channelId}_${program.startMillis}"
                if (reminders.none { "${it.channelId}_${it.startMillis}" == key }) {
                    reminders.add(program)
                }
                Toast.makeText(this, "Напоминание добавлено: ${program.title}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun findChannelIndexByReminder(program: EpgProgram): Int {
        val target = normalizeChannelKey(program.channelId)
        if (target.isEmpty()) return -1
        return allChannels.indexOfFirst { ch ->
            listOfNotNull(ch.tvgId, ch.tvgName, ch.name)
                .any { normalizeChannelKey(it) == target }
        }
    }

    private fun checkDueReminders() {
        if (reminders.isEmpty()) return
        val now = System.currentTimeMillis()
        val due = reminders.firstOrNull { prog ->
            val key = "${prog.channelId}_${prog.startMillis}"
            key !in notifiedReminderKeys && now >= prog.startMillis - 15_000L && now <= prog.endMillis
        } ?: return

        notifiedReminderKeys.add("${due.channelId}_${due.startMillis}")
        pendingReminderProgram = due
        showSystemReminderNotification(due)

        if (isFullscreenPlayer) {
            tvReminderText?.text = "Скоро эфир: ${due.title}"
            reminderBanner?.visibility = View.VISIBLE
            clockHandler.removeCallbacks(reminderHideRunnable)
            clockHandler.postDelayed(reminderHideRunnable, 12_000L)
        } else {
            val idx = findChannelIndexByReminder(due)
            AlertDialog.Builder(this)
                .setTitle("Напоминание EPG")
                .setMessage("Начинается: ${due.title}")
                .setPositiveButton("Переключить") { _, _ ->
                    if (idx >= 0) openChannelFullscreen(idx)
                }
                .setNegativeButton("Позже", null)
                .show()
        }
    }

    private fun showPlaylistsDialog() {
        val list = storage.getPlaylists().toMutableList()
        if (list.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Плейлисты")
                .setMessage("Список пуст")
                .setPositiveButton("Добавить") { _, _ -> showAddPlaylistDialog() }
                .setNegativeButton("Закрыть", null)
                .show()
            return
        }

        val names = list.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Плейлисты")
            .setItems(names) { _, which ->
                storage.setActivePlaylistId(list[which].id)
                updatePlaylistSwitcherVisibility()
                loadPlaylist()
            }
            .setPositiveButton("Добавить") { _, _ -> showAddPlaylistDialog() }
            .setNegativeButton("Редактировать") { _, _ -> showSelectPlaylistToEditDialog() }
            .setNeutralButton("Удалить активный") { _, _ ->
                val activeId = storage.getActivePlaylistId()
                val updated = list.filterNot { it.id == activeId }
                storage.savePlaylists(updated)
                storage.setActivePlaylistId(updated.firstOrNull()?.id.orEmpty())
                updatePlaylistSwitcherVisibility()
                loadPlaylist()
            }
            .show()
    }

    private fun showSelectPlaylistToEditDialog() {
        val list = storage.getPlaylists()
        if (list.isEmpty()) return
        val labels = list.map { "${it.name} — ${it.url}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Выберите плейлист")
            .setItems(labels) { _, which -> showEditPlaylistDialog(list[which]) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showEditPlaylistDialog(entry: PlaylistEntry) {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val etName = EditText(this).apply {
            hint = "Название"
            setText(entry.name)
        }
        val etUrl = EditText(this).apply {
            hint = "Ссылка .m3u"
            setText(entry.url)
        }
        container.addView(etName)
        container.addView(etUrl)

        AlertDialog.Builder(this)
            .setTitle("Редактировать плейлист")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                val newUrl = etUrl.text.toString().trim()
                if (newUrl.isEmpty()) {
                    Toast.makeText(this, "Ссылка не может быть пустой", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val updatedEntry = entry.copy(
                    name = etName.text.toString().trim().ifBlank { "Плейлист" },
                    url = newUrl
                )
                val updatedList = storage.getPlaylists().map { if (it.id == entry.id) updatedEntry else it }
                storage.savePlaylists(updatedList)
                updatePlaylistSwitcherVisibility()
                if (storage.getActivePlaylistId() == entry.id) {
                    loadPlaylist()
                } else {
                    Toast.makeText(this, "Плейлист обновлён", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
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
                    updatePlaylistSwitcherVisibility()
                    loadPlaylist()
                }
            }
            .show()
    }

    private fun showEpgDialog() {
        val et = EditText(this).apply { setText(storage.getEpgUrl()) }
        AlertDialog.Builder(this)
            .setTitle("Программа передач (XMLTV / .xml.gz)")
            .setView(et)
            .setPositiveButton("Обновить EPG") { _, _ -> refreshEpg(et.text.toString().trim()) }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showSettingsDialog() {
        val pad = (18 * resources.displayMetrics.density).toInt()
        val gap = (12 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val swClock = SwitchCompat(this).apply {
            text = "Показывать время"
            textSize = 15.4f
            isChecked = storage.isShowClock()
            setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, checked ->
                storage.setShowClock(checked)
                updateClock()
            }
        }

        val btnTz = Button(this).apply {
            text = "Часовой пояс: ${storage.getTimeZoneId()}"
            textSize = 14.3f
            setOnClickListener {
                showTimezoneDialog { selectedZone ->
                    text = "Часовой пояс: $selectedZone"
                }
            }
        }

        val swAutoAspect = SwitchCompat(this).apply {
            text = "Авто-масштабирование квадратных каналов (4:3)"
            textSize = 15.4f
            isChecked = storage.isAutoAspectFillEnabled()
            setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, checked ->
                storage.setAutoAspectFillEnabled(checked)
                aspectUrlGuard[0] = null
            }
        }

        val btnAutoRefresh = Button(this).apply {
            val mins = storage.getPlaylistAutoRefreshMinutes()
            text = if (mins <= 0) "Автообновление плейлиста: выкл" else "Автообновление плейлиста: $mins мин"
            textSize = 14.3f
            setOnClickListener {
                showPlaylistRefreshIntervalDialog { selectedMin ->
                    text = if (selectedMin <= 0) {
                        "Автообновление плейлиста: выкл"
                    } else {
                        "Автообновление плейлиста: $selectedMin мин"
                    }
                    startPlaylistAutoRefreshLoop()
                }
            }
        }

        val swAutoChannel = SwitchCompat(this).apply {
            text = "Автозапуск текущего канала в экран просмотра (ТВ)"
            textSize = 15.4f
            isChecked = storage.isAutoStartChannel() && storage.isAutoStartApp()
            isEnabled = storage.isAutoStartApp()
            setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, checked ->
                storage.setAutoStartChannel(checked)
            }
        }

        val swAutoApp = SwitchCompat(this).apply {
            text = "Автозапуск приложения (ТВ)"
            textSize = 15.4f
            isChecked = storage.isAutoStartApp()
            setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, checked ->
                storage.setAutoStartApp(checked)
                swAutoChannel.isEnabled = checked
                if (!checked) {
                    swAutoChannel.isChecked = false
                    storage.setAutoStartChannel(false)
                }
            }
        }

        box.addView(swClock)
        box.addView(btnTz, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = gap
            bottomMargin = gap
        })
        box.addView(swAutoAspect)
        box.addView(btnAutoRefresh, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = gap
            bottomMargin = gap
        })
        box.addView(swAutoApp)
        box.addView(swAutoChannel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = gap
        })

        AlertDialog.Builder(this)
            .setTitle("Настройки")
            .setView(box)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun showPlaylistRefreshIntervalDialog(onSelected: (Int) -> Unit) {
        val values = intArrayOf(0, 15, 30, 60, 180, 360)
        val labels = arrayOf("Выключено", "15 минут", "30 минут", "1 час", "3 часа", "6 часов")
        AlertDialog.Builder(this)
            .setTitle("Автообновление плейлиста")
            .setItems(labels) { _, which ->
                val minutes = values[which]
                storage.setPlaylistAutoRefreshMinutes(minutes)
                onSelected(minutes)
            }
            .show()
    }

    private fun showTimezoneDialog(onSelected: ((String) -> Unit)? = null) {
        val zones = arrayOf("Europe/Moscow", "Europe/Samara", "Asia/Yekaterinburg", "Asia/Novosibirsk", "UTC")
        AlertDialog.Builder(this)
            .setTitle("Часовой пояс")
            .setItems(zones) { _, which ->
                val zone = zones[which]
                storage.setTimeZoneId(zone)
                updateClock()
                if (isFullscreenPlayer && allChannels.isNotEmpty()) {
                    updateOverlayEpg(allChannels[currentIndex.mod(allChannels.size)])
                }
                onSelected?.invoke(zone)
            }
            .show()
    }

    private fun showAboutDialog() {
        val vf = if (::player.isInitialized) player.videoFormat else null
        val res = if (vf != null && vf.width > 0) "${vf.width}x${vf.height}" else "Авто"

        AlertDialog.Builder(this)
            .setTitle("О приложении")
            .setMessage(
                "Пакет: $packageName\n" +
                    "Разрешение потока: $res\n" +
                    "VexCore: ${vexProfile.tier.name} (${vexProfile.totalRamMb} МБ ОЗУ, ${vexProfile.cpuCores} ядер)"
            )
            .setPositiveButton("Проверить обновления") { _, _ ->
                checkForUpdates(showNoUpdateDialog = true)
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun checkForUpdates(showNoUpdateDialog: Boolean) {
        val manifestUrl = storage.getUpdateManifestUrl().trim()
        val scheme = Uri.parse(manifestUrl).scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            if (showNoUpdateDialog) {
                Toast.makeText(this, "Некорректная ссылка обновлений", Toast.LENGTH_SHORT).show()
            }
            return
        }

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
            textSize = 15.4f
            setTextColor(Color.WHITE)
        }
        val switchView = SwitchCompat(this).apply {
            text = "Автопроверка обновлений"
            textSize = 15.4f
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
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val switchView = SwitchCompat(this).apply {
            text = "Автопроверка обновлений"
            textSize = 15.4f
            isChecked = storage.isAutoUpdateEnabled()
            setTextColor(Color.WHITE)
            setPadding(0, 12, 0, 16)
            setOnCheckedChangeListener { _, isChecked ->
                storage.setAutoUpdateEnabled(isChecked)
            }
        }
        val changesTv = TextView(this).apply {
            text = changelogText
            textSize = 14.3f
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
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            launchInstallerForUri(uri)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Не удалось открыть установщик: ${e.localizedMessage ?: "ошибка файла"}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun launchInstallerForUri(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Установщик пакетов не найден", Toast.LENGTH_LONG).show()
        } catch (e: SecurityException) {
            Toast.makeText(
                this,
                "Нет разрешения на установку APK: ${e.localizedMessage ?: "доступ запрещён"}",
                Toast.LENGTH_LONG
            ).show()
        }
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
            tvOverlayClock?.visibility = View.GONE
            return
        }
        ensureFormatters()
        val fmt = clockFmt ?: return
        val nowStr = fmt.format(Date())
        tvClock.visibility = View.VISIBLE
        tvClock.text = nowStr
        tvOverlayClock?.visibility = View.VISIBLE
        tvOverlayClock?.text = nowStr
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
        if (isFullscreenPlayer) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (isTvDrawerOpen) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (skipDrawerActionUpOnce) {
                                skipDrawerActionUpOnce = false
                                return true
                            }
                            if (drawerLongPressConsumed) {
                                drawerLongPressConsumed = false
                                return true
                            }
                            if (SystemClock.elapsedRealtime() - drawerOpenedAtMs < 220L) {
                                return true
                            }
                            if (drawerChannels.isEmpty()) return true
                            val targetPos = drawerSelectedIndex.mod(drawerChannels.size)
                            val channel = drawerChannels.getOrNull(targetPos) ?: return true
                            val realIdx = allChannels.indexOf(channel).takeIf { it >= 0 } ?: return true
                            val isSameChannel = realIdx == currentIndex
                            closeTvDrawer()
                            if (!isSameChannel) {
                                playChannel(realIdx, 0)
                            }
                            return true
                        }
                    }
                }
                return when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER,
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_CHANNEL_UP,
                    KeyEvent.KEYCODE_CHANNEL_DOWN,
                    KeyEvent.KEYCODE_LAST_CHANNEL -> true
                    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> true
                    else -> super.dispatchKeyEvent(event)
                }
            }

            if (event.action == KeyEvent.ACTION_DOWN) {
                if (isTvDrawerOpen) {
                    return when (event.keyCode) {
                        KeyEvent.KEYCODE_BACK -> {
                            closeTvDrawer()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            switchDrawerBouquet(-1)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            switchDrawerBouquet(1)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            moveTvDrawerSelection(-1)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            moveTvDrawerSelection(1)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (drawerChannels.isEmpty()) return true
                            val targetPos = drawerSelectedIndex.mod(drawerChannels.size)
                            val channel = drawerChannels.getOrNull(targetPos) ?: return true
                            val now = SystemClock.elapsedRealtime()
                            val isLong = event.isLongPress ||
                                (event.repeatCount > 0 && now - lastLongPressHandledAt > 450L)
                            if (isLong) {
                                drawerLongPressConsumed = true
                                lastLongPressHandledAt = now
                                showChannelFunctionsDialog(channel)
                            }
                            true
                        }
                        else -> super.dispatchKeyEvent(event)
                    }
                }

                return when {
                    event.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                        appendDigitKey(event.keyCode - KeyEvent.KEYCODE_0)
                        true
                    }
                    event.keyCode == KeyEvent.KEYCODE_LAST_CHANNEL -> {
                        recallPreviousChannel()
                        true
                    }
                    event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        event.keyCode == KeyEvent.KEYCODE_ENTER ||
                        event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        skipDrawerActionUpOnce = true
                        openTvDrawer()
                        true
                    }
                    event.keyCode == KeyEvent.KEYCODE_CHANNEL_UP ||
                        event.keyCode == KeyEvent.KEYCODE_DPAD_UP -> {
                        switchChannel(1)
                        true
                    }
                    event.keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN ||
                        event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> {
                        switchChannel(-1)
                        true
                    }
                    event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                        event.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        seekBySeconds(-10)
                        true
                    }
                    event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
                        event.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        seekBySeconds(10)
                        true
                    }
                    else -> super.dispatchKeyEvent(event)
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        stopBackgroundTimers()
        playlistAutoRefreshJob?.cancel()
        potokPlay.cancel()
        recordingManager.stopRecording()
        if (isDownloadReceiverRegistered) {
            try {
                unregisterReceiver(downloadReceiver)
            } catch (_: Exception) {
            }
            isDownloadReceiverRegistered = false
        }
        clockHandler.removeCallbacks(overlayHideRunnable)
        clockHandler.removeCallbacks(reminderHideRunnable)
        clockHandler.removeCallbacks(digitCommitRunnable)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::player.isInitialized) {
            player.release()
        }
        super.onDestroy()
    }
}
