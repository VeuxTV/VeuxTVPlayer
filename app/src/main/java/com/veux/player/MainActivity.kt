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
        val barHeight = if (resId > 0)
