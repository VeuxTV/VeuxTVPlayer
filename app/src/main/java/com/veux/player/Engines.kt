package com.veux.player

import android.app.ActivityManager
import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

enum class VexDeviceTier {
    ULTRA_LOW,
    LOW,
    STANDARD
}

data class VexDeviceProfile(
    val tier: VexDeviceTier,
    val totalRamMb: Int,
    val cpuCores: Int,
    val isConstrained: Boolean,
    val recyclerCacheSize: Int
)

object VexCore {

    fun detectProfile(context: Context): VexDeviceProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = if (memInfo.totalMem > 0L) {
            (memInfo.totalMem / 1_048_576L).toInt()
        } else {
            2048
        }
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val isLowRamDevice = am?.isLowRamDevice == true

        val tier = when {
            isLowRamDevice || totalRamMb <= 1536 -> VexDeviceTier.ULTRA_LOW
            totalRamMb < 4096 -> VexDeviceTier.LOW
            else -> VexDeviceTier.STANDARD
        }

        val isConstrained = tier != VexDeviceTier.STANDARD
        val recyclerCacheSize = when (tier) {
            VexDeviceTier.ULTRA_LOW -> 4
            VexDeviceTier.LOW -> 8
            VexDeviceTier.STANDARD -> 16
        }

        return VexDeviceProfile(
            tier = tier,
            totalRamMb = totalRamMb,
            cpuCores = cpuCores,
            isConstrained = isConstrained,
            recyclerCacheSize = recyclerCacheSize
        )
    }

    fun installCoilPolicy(context: Context, profile: VexDeviceProfile) {
        val appContext = context.applicationContext
        val memPercent = when (profile.tier) {
            VexDeviceTier.ULTRA_LOW -> 0.08
            VexDeviceTier.LOW -> 0.12
            VexDeviceTier.STANDARD -> 0.18
        }
        val diskBytes = when (profile.tier) {
            VexDeviceTier.ULTRA_LOW -> 20L * 1024L * 1024L
            VexDeviceTier.LOW -> 40L * 1024L * 1024L
            VexDeviceTier.STANDARD -> 96L * 1024L * 1024L
        }

        val loader = ImageLoader.Builder(appContext)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(memPercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(appContext.cacheDir.resolve("coil_cache"))
                    .maxSizeBytes(diskBytes)
                    .build()
            }
            .allowHardware(profile.tier == VexDeviceTier.STANDARD)
            .build()

        Coil.setImageLoader(loader)
    }

    @UnstableApi
    fun buildLoadControl(profile: VexDeviceProfile): LoadControl {
        val minBufferMs: Int
        val maxBufferMs: Int
        val bufferForPlaybackMs: Int
        val bufferForPlaybackAfterRebufferMs: Int

        when (profile.tier) {
            VexDeviceTier.ULTRA_LOW -> {
                minBufferMs = 4_000
                maxBufferMs = 12_000
                bufferForPlaybackMs = 1_200
                bufferForPlaybackAfterRebufferMs = 2_500
            }
            VexDeviceTier.LOW -> {
                minBufferMs = 6_000
                maxBufferMs = 20_000
                bufferForPlaybackMs = 1_500
                bufferForPlaybackAfterRebufferMs = 3_000
            }
            VexDeviceTier.STANDARD -> {
                minBufferMs = 10_000
                maxBufferMs = 35_000
                bufferForPlaybackMs = 1_800
                bufferForPlaybackAfterRebufferMs = 3_500
            }
        }

        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                minBufferMs,
                maxBufferMs,
                bufferForPlaybackMs,
                bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
    }

    @UnstableApi
    fun applyTrackConstraints(trackSelector: DefaultTrackSelector, profile: VexDeviceProfile) {
        val builder = trackSelector.buildUponParameters()
        when (profile.tier) {
            VexDeviceTier.ULTRA_LOW -> {
                builder
                    .setMaxVideoSize(1280, 720)
                    .setMaxVideoFrameRate(30)
                    .setForceLowestBitrate(false)
            }
            VexDeviceTier.LOW -> {
                builder
                    .setMaxVideoSize(1920, 1080)
                    .setMaxVideoFrameRate(60)
                    .setForceLowestBitrate(false)
            }
            VexDeviceTier.STANDARD -> {
                builder
                    .clearVideoSizeConstraints()
                    .setMaxVideoFrameRate(Int.MAX_VALUE)
                    .setForceLowestBitrate(false)
            }
        }
        trackSelector.setParameters(builder)
    }
}

sealed class PotokState {
    data object Idle : PotokState()
    data class Retrying(
        val attempt: Int,
        val maxAttempts: Int,
        val reason: String
    ) : PotokState()
    data class Failed(
        val attemptsUsed: Int,
        val reason: String
    ) : PotokState()
}

@UnstableApi
class PotokPlay(
    private val scope: CoroutineScope,
    private val maxAttempts: Int = 5,
    private val onStateChanged: (PotokState) -> Unit,
    private val onRetryAttempt: () -> Unit,
    private val onExhausted: (PlaybackException) -> Unit
) {
    private var activeUrl: String? = null
    private var attemptCount: Int = 0
    private var retryJob: Job? = null
    private var exhausted = false

    fun onChannelStarted(url: String) {
        cancel()
        activeUrl = url
        attemptCount = 0
        exhausted = false
        onStateChanged(PotokState.Idle)
    }

    fun onPlaybackReady() {
        retryJob?.cancel()
        retryJob = null
        attemptCount = 0
        exhausted = false
        onStateChanged(PotokState.Idle)
    }

    fun onPlaybackError(url: String, error: PlaybackException): Boolean {
        if (activeUrl != url || exhausted) return false
        if (attemptCount >= maxAttempts) {
            exhausted = true
            val reason = error.cause?.javaClass?.simpleName ?: error.errorCodeName
            onStateChanged(PotokState.Failed(attemptCount, reason))
            onExhausted(error)
            return false
        }

        attemptCount += 1
        val delayMs = (600L * attemptCount).coerceAtMost(3_000L)
        val reason = error.cause?.javaClass?.simpleName ?: error.errorCodeName
        onStateChanged(PotokState.Retrying(attemptCount, maxAttempts, reason))

        retryJob?.cancel()
        retryJob = scope.launch {
            delay(delayMs)
            if (activeUrl == url && !exhausted) {
                onRetryAttempt()
            }
        }
        return true
    }

    fun cancel() {
        retryJob?.cancel()
        retryJob = null
        attemptCount = 0
        exhausted = false
        onStateChanged(PotokState.Idle)
    }
}

@UnstableApi
object AspectRatioEngine {

    fun applyAutoFillIfNeeded(
        playerView: PlayerView,
        videoWidth: Int,
        videoHeight: Int,
        pixelWidthHeightRatio: Float,
        manualFillEnabled: Boolean,
        lastAppliedUrlHolder: Array<String?>,
        currentUrl: String
    ) {
        if (videoWidth <= 0 || videoHeight <= 0) return

        val par = if (pixelWidthHeightRatio > 0f) pixelWidthHeightRatio else 1f
        val effectiveWidth = videoWidth * par
        val ratio = effectiveWidth / videoHeight.toFloat()

        // Узкие / 4:3 кадры (ratio <= 1.38) или явный ручной FILL заполняют экран без полос
        val shouldFill = manualFillEnabled || ratio <= 1.38f

        val targetMode = if (shouldFill) {
            AspectRatioFrameLayout.RESIZE_MODE_FILL
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        }

        if (playerView.resizeMode != targetMode) {
            playerView.resizeMode = targetMode
        }

        // Небольшая защита от повторных лишних переключений на одном и том же потоке
        val prevUrl = lastAppliedUrlHolder.getOrNull(0)
        if (prevUrl != currentUrl) {
            lastAppliedUrlHolder[0] = currentUrl
            val clampedRatio = min(max(ratio, 0.5f), 2.5f)
            if (clampedRatio == 0f) return
        }
    }
}
