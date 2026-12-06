/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.ImageView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.podcasty.app.ui.components.MaterialSymbol
import com.podcasty.app.ui.components.MaterialSymbols
import com.podcasty.app.ui.theme.LocalPodcastyColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal enum class AnimatedArtworkKind {
    StaticOnly,
    AnimatedDrawable, // Genuine Animated GIF or Animated WebP
    LoopingVideo, // Genuine silent looping MP4 / WebM motion cover
}

@Immutable
internal data class AnimatedArtworkSource(
    val kind: AnimatedArtworkKind,
    val file: File? = null,
) {
    val isGenuineAnimated: Boolean
        get() = (kind == AnimatedArtworkKind.AnimatedDrawable || kind == AnimatedArtworkKind.LoopingVideo) && file != null
}

/**
 * Inspects an artwork file or sibling directory for genuine animated artwork formats:
 * - Animated GIF (`GIF87a` / `GIF89a`)
 * - Animated WebP (`RIFF....WEBP` with `ANIM` / `ANMF` chunks or VP8X animation flag)
 * - Local sibling silent looping motion cover (`cover.mp4`, `cover.webm`, `motion.mp4`, `canvas.mp4`, `cover.gif`, `cover.webp`)
 */
internal object AnimatedArtworkDetector {
    private val SiblingMotionNames = listOf(
        "cover.mp4",
        "canvas.mp4",
        "motion.mp4",
        "artwork.mp4",
        "cover.webm",
        "cover.gif",
        "folder.gif",
        "cover.webp",
        "folder.webp",
        "animated.gif",
        "animated.webp",
    )

    fun detectSource(
        artworkPath: String?,
        audioSourceUri: String? = null,
        context: Context? = null,
    ): AnimatedArtworkSource {
        // 1. Check the resolved artwork file itself for Animated GIF, Animated WebP, or looping video
        val artFile = resolveLocalFile(artworkPath, context)
        if (artFile != null && artFile.isFile && artFile.canRead()) {
            when {
                isAnimatedGifOrWebp(artFile) ->
                    return AnimatedArtworkSource(AnimatedArtworkKind.AnimatedDrawable, artFile)
                artFile.extension.lowercase() in setOf("mp4", "webm", "m4v") ->
                    return AnimatedArtworkSource(AnimatedArtworkKind.LoopingVideo, artFile)
            }
        }

        // 2. Check sibling motion cover files in the audio track's directory if accessible
        val audioFile = resolveLocalFile(audioSourceUri, context)
        val parentDirs = buildList {
            audioFile?.parentFile?.let { add(it) }
            artFile?.parentFile?.let { if (it !in this) add(it) }
        }
        val baseName = audioFile?.nameWithoutExtension
        for (parentDir in parentDirs) {
            if (!parentDir.isDirectory || !parentDir.canRead()) continue
            val candidates = buildList {
                if (!baseName.isNullOrBlank()) {
                    add(File(parentDir, "$baseName.mp4"))
                    add(File(parentDir, "$baseName.webm"))
                    add(File(parentDir, "$baseName.gif"))
                    add(File(parentDir, "$baseName.webp"))
                }
                SiblingMotionNames.forEach { add(File(parentDir, it)) }
            }
            for (cand in candidates) {
                if (!cand.isFile || !cand.canRead() || cand.length() <= 64L) continue
                val ext = cand.extension.lowercase()
                if (ext == "mp4" || ext == "webm") {
                    return AnimatedArtworkSource(AnimatedArtworkKind.LoopingVideo, cand)
                }
                if ((ext == "gif" || ext == "webp") && isAnimatedGifOrWebp(cand)) {
                    return AnimatedArtworkSource(AnimatedArtworkKind.AnimatedDrawable, cand)
                }
            }
        }

        return AnimatedArtworkSource(AnimatedArtworkKind.StaticOnly, artFile)
    }

    internal fun isAnimatedGifOrWebp(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 16L) return@runCatching false
        val header = ByteArray(128)
        val read = file.inputStream().use { it.read(header) }
        if (read < 12) return@runCatching false

        // GIF87a or GIF89a
        if (header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == '8'.code.toByte()
        ) {
            return@runCatching true
        }

        // RIFF....WEBP with VP8X animation flag or ANIM / ANMF chunk
        if (header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) {
            val ascii = String(header, 0, read, Charsets.ISO_8859_1)
            if (ascii.contains("ANIM") || ascii.contains("ANMF")) return@runCatching true
            // VP8X extended header flags byte at offset 20 has bit 1 (0x02) set for animation
            if (read > 21 && ascii.substring(12, 16) == "VP8X") {
                val flags = header[20].toInt() and 0xFF
                if ((flags and 0x02) != 0) return@runCatching true
            }
        }
        false
    }.getOrDefault(false)

    private fun resolveLocalFile(pathOrUri: String?, context: Context? = null): File? {
        if (pathOrUri.isNullOrBlank()) return null
        return when {
            pathOrUri.startsWith("/") -> File(pathOrUri)
            pathOrUri.startsWith("file://", ignoreCase = true) ->
                runCatching { Uri.parse(pathOrUri).path?.let(::File) }.getOrNull()
            pathOrUri.startsWith("content://media/", ignoreCase = true) && context != null ->
                runCatching {
                    @Suppress("DEPRECATION")
                    context.contentResolver.query(
                        Uri.parse(pathOrUri),
                        arrayOf(MediaStore.Audio.Media.DATA),
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0)?.let(::File) else null
                    }
                }.getOrNull()
            else -> null
        }
    }
}

/**
 * Lifecycle-, screen-, battery-saver-, reduced-motion-, and thermal-aware gate for all
 * player and background artwork animations (Phases 8 & 9).
 */
@Composable
internal fun rememberCanAnimateArtwork(
    animatedArtworkEnabled: Boolean,
    isPlaying: Boolean,
    isVisible: Boolean,
    motionIntensity: Float = 1.0f,
): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val powerManager = remember(context) { context.getSystemService(PowerManager::class.java) }

    var isScreenInteractive by remember { mutableStateOf(powerManager?.isInteractive != false) }
    var isPowerSave by remember { mutableStateOf(powerManager?.isPowerSaveMode == true) }
    var isThermalThrottled by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                (powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >=
                    PowerManager.THERMAL_STATUS_MODERATE
            } else {
                false
            },
        )
    }
    var systemAnimatorsEnabled by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }

    DisposableEffect(context, powerManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> isScreenInteractive = false
                    Intent.ACTION_SCREEN_ON -> isScreenInteractive = true
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        isPowerSave = powerManager?.isPowerSaveMode == true
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        runCatching { context.registerReceiver(receiver, filter) }

        val animObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                systemAnimatorsEnabled = ValueAnimator.areAnimatorsEnabled()
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                animObserver,
            )
        }

        val thermalListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            PowerManager.OnThermalStatusChangedListener { status ->
                isThermalThrottled = status >= PowerManager.THERMAL_STATUS_MODERATE
            }.also { listener ->
                runCatching { powerManager.addThermalStatusListener(context.mainExecutor, listener) }
            }
        } else {
            null
        }

        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            runCatching { context.contentResolver.unregisterContentObserver(animObserver) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalListener != null) {
                runCatching { powerManager?.removeThermalStatusListener(thermalListener) }
            }
        }
    }

    val isResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(isResumed, isPlaying) {
        isScreenInteractive = powerManager?.isInteractive != false
        isPowerSave = powerManager?.isPowerSaveMode == true
    }

    return animatedArtworkEnabled &&
        isVisible &&
        isPlaying &&
        isResumed &&
        isScreenInteractive &&
        !isPowerSave &&
        !isThermalThrottled &&
        systemAnimatorsEnabled &&
        motionIntensity > 0.02f
}

@Composable
internal fun rememberAnimatedArtworkSource(
    artworkPath: String?,
    audioSourceUri: String?,
    animatedArtworkEnabled: Boolean,
): AnimatedArtworkSource {
    val context = LocalContext.current
    var detectedSource by remember(artworkPath, audioSourceUri) {
        mutableStateOf(AnimatedArtworkSource(AnimatedArtworkKind.StaticOnly))
    }
    LaunchedEffect(artworkPath, audioSourceUri, animatedArtworkEnabled) {
        if (!animatedArtworkEnabled) {
            detectedSource = AnimatedArtworkSource(AnimatedArtworkKind.StaticOnly)
            return@LaunchedEffect
        }
        detectedSource = withContext(Dispatchers.IO) {
            AnimatedArtworkDetector.detectSource(artworkPath, audioSourceUri, context)
        }
    }
    return detectedSource
}

/**
 * Renders animated album artwork (Animated WebP, Animated GIF, silent looping motion video,
 * or subtle breathing motion on static artwork) with strict lifecycle, screen-off, battery-saver,
 * reduced-motion, and thermal throttling suspension (Phases 3, 4, 8 & 9).
 */
@Composable
internal fun AnimatedArtworkLayer(
    artwork: FullScreenArtwork?,
    artworkPath: String?,
    audioSourceUri: String? = null,
    animatedArtworkEnabled: Boolean = true,
    isPlaying: Boolean = false,
    isVisible: Boolean = true,
    alpha: Float = 1f,
    motionIntensity: Float = 1.0f,
    colorFilter: ColorFilter? = null,
) {
    val colors = LocalPodcastyColors.current
    val canAnimate = rememberCanAnimateArtwork(
        animatedArtworkEnabled = animatedArtworkEnabled,
        isPlaying = isPlaying,
        isVisible = isVisible,
        motionIntensity = motionIntensity,
    )
    val detectedSource = rememberAnimatedArtworkSource(
        artworkPath = artworkPath,
        audioSourceUri = audioSourceUri,
        animatedArtworkEnabled = animatedArtworkEnabled,
    )

    Box(Modifier.fillMaxSize().alpha(alpha), contentAlignment = Alignment.Center) {
        when {
            canAnimate && detectedSource.kind == AnimatedArtworkKind.AnimatedDrawable && detectedSource.file != null -> {
                AnimatedDrawableArtworkView(
                    file = detectedSource.file,
                    isAnimating = canAnimate,
                    fallbackArtwork = artwork,
                )
            }
            canAnimate && detectedSource.kind == AnimatedArtworkKind.LoopingVideo && detectedSource.file != null -> {
                SilentLoopingVideoArtworkView(
                    file = detectedSource.file,
                    isAnimating = canAnimate,
                    fallbackArtwork = artwork,
                )
            }
            artwork != null -> {
                val breathScale = if (canAnimate) {
                    val infinite = rememberInfiniteTransition(label = "artwork-subtle-motion")
                    val targetScale = 1.0f + 0.036f * motionIntensity.coerceIn(0.2f, 1.8f)
                    val animatedScale by infinite.animateFloat(
                        initialValue = 1.0f,
                        targetValue = targetScale,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 6_800, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "artwork-subtle-scale",
                    )
                    animatedScale
                } else {
                    1.0f
                }
                Image(
                    bitmap = artwork.image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = colorFilter,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = breathScale
                            scaleY = breathScale
                        },
                )
            }
            else -> {
                MaterialSymbol(MaterialSymbols.Podcasts, null, tint = colors.textMuted, size = 64.dp)
            }
        }
    }
}

@Composable
internal fun AnimatedDrawableArtworkView(
    file: File,
    isAnimating: Boolean,
    fallbackArtwork: FullScreenArtwork?,
) {
    val context = LocalContext.current
    val drawable = remember(file.absolutePath) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                    if (info.size.width > 720 || info.size.height > 720) {
                        decoder.setTargetSampleSize(2)
                    }
                }
            }.getOrNull()
        } else {
            null
        }
    }

    if (drawable == null) {
        if (fallbackArtwork != null) {
            Image(fallbackArtwork.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        return
    }

    DisposableEffect(drawable, isAnimating) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
            if (isAnimating) drawable.start() else drawable.stop()
        }
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
                drawable.stop()
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageDrawable(drawable)
            }
        },
        update = { view ->
            if (view.drawable !== drawable) {
                view.setImageDrawable(drawable)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
                if (isAnimating && !drawable.isRunning) drawable.start()
                else if (!isAnimating && drawable.isRunning) drawable.stop()
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
internal fun SilentLoopingVideoArtworkView(
    file: File,
    isAnimating: Boolean,
    fallbackArtwork: FullScreenArtwork?,
) {
    var videoFailed by remember(file.absolutePath) { mutableStateOf(false) }
    val mediaPlayerRef = remember(file.absolutePath) { arrayOfNulls<MediaPlayer>(1) }

    DisposableEffect(file.absolutePath) {
        onDispose {
            runCatching {
                mediaPlayerRef[0]?.stop()
                mediaPlayerRef[0]?.release()
            }
            mediaPlayerRef[0] = null
        }
    }

    if (videoFailed) {
        if (fallbackArtwork != null) {
            Image(fallbackArtwork.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
        if (fallbackArtwork != null) {
            Image(fallbackArtwork.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            runCatching {
                                val mp = MediaPlayer().apply {
                                    setDataSource(file.absolutePath)
                                    setSurface(holder.surface)
                                    setVolume(0f, 0f) // Strictly silent motion cover; never interferes with ExoPlayer
                                    isLooping = true
                                    setOnPreparedListener { player ->
                                        if (isAnimating) player.start()
                                    }
                                    setOnErrorListener { _, _, _ ->
                                        videoFailed = true
                                        true
                                    }
                                    prepareAsync()
                                }
                                mediaPlayerRef[0] = mp
                            }.onFailure {
                                videoFailed = true
                            }
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            runCatching {
                                mediaPlayerRef[0]?.stop()
                                mediaPlayerRef[0]?.release()
                            }
                            mediaPlayerRef[0] = null
                        }
                    })
                }
            },
            update = {
                val mp = mediaPlayerRef[0]
                runCatching {
                    if (mp != null) {
                        if (isAnimating && !mp.isPlaying) mp.start()
                        else if (!isAnimating && mp.isPlaying) mp.pause()
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
