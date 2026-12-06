/*
 * Podcasty — Android Podcast Player
 * Adapted from Airmedy (https://github.com/misa198/airmedy), licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.podcasty.app.ui.components.MaterialSymbol
import com.podcasty.app.ui.components.MaterialSymbols
import com.podcasty.app.ui.components.decodeArtworkBitmap
import com.podcasty.app.ui.theme.LocalPodcastyColors
import kotlin.math.cos
import kotlin.math.sin

private val FullScreenArtworkShape = RoundedCornerShape(16.dp)

enum class PlayerBackgroundMode(val id: String, val displayName: String) {
    Original("original", "Original"),
    Dynamic("dynamic", "Dynamic"),
    Animated("animated", "Animated"),
    ImmersiveBlur("immersive_blur", "Immersive Blur"),
    ;

    companion object {
        fun fromId(id: String?): PlayerBackgroundMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ImmersiveBlur
    }
}

@Immutable
internal data class FullScreenArtwork(
    val pathKey: String,
    val image: ImageBitmap,
    val backdropImage: ImageBitmap,
    val blurredBackdropImage: ImageBitmap,
    val dominant: Color,
    val palette: ArtworkPalette? = null,
)

/**
 * 7-Layer Apple Music-style dynamic animated album artwork background engine (Phases 3, 4, 6, 7, 8 & 9):
 * 1. Base fallback background (adaptive artwork-tinted dark base)
 * 2. Current album artwork (crossfaded across track switches without black flashes)
 * 3. Animated artwork (GIF / WebP / looping video) or multi-layered ambient motion + OpenGL shader
 * 4. Soft adaptive GPU blur & ColorMatrix brightness/saturation enhancement
 * 5. Subtle artwork-derived moving radial & vertical gradients
 * 6. Minimal adaptive contrast overlay preserving readable lyrics & controls
 * 7. Foreground player or lyrics content (rendered by caller)
 */
@Composable
internal fun FullScreenPlayerBackground(
    artwork: FullScreenArtwork?,
    modifier: Modifier,
    artworkPath: String? = null,
    audioSourceUri: String? = null,
    showArtwork: Boolean = false,
    livingArtworkBackground: Boolean = true,
    animatedArtworkEnabled: Boolean = true,
    backgroundMode: String = "immersive_blur",
    blurIntensity: Float = 1.0f,
    brightness: Float = 1.0f,
    motionIntensity: Float = 1.0f,
    saturation: Float = 1.15f,
    isLyricsPanelOpen: Boolean = false,
    isPlaying: Boolean = false,
    isVisible: Boolean = true,
) {
    val colors = LocalPodcastyColors.current
    val mode = remember(backgroundMode) { PlayerBackgroundMode.fromId(backgroundMode) }
    val clampedBlur = blurIntensity.coerceIn(0.3f, 1.8f)
    val clampedBrightness = brightness.coerceIn(0.5f, 1.5f)
    val clampedMotion = if (animatedArtworkEnabled && mode != PlayerBackgroundMode.Original) {
        motionIntensity.coerceIn(0f, 1.8f)
    } else {
        0f
    }
    val clampedSaturation = saturation.coerceIn(0.5f, 1.8f)

    val isDarkCover = artwork?.palette?.isDarkArtwork == true
    val isBrightCover = artwork?.palette?.isBrightArtwork == true

    // Adaptive base color: lifts ultra-dark covers so the atmosphere is never pitch-black
    val adaptedDominant = remember(artwork?.dominant, artwork?.palette, clampedBrightness, clampedSaturation) {
        val raw = artwork?.palette?.dominant ?: artwork?.dominant
        if (raw == null) {
            colors.playerBackdrop
        } else {
            adaptColorForDynamicBackdrop(
                color = raw,
                isDarkCover = isDarkCover,
                isBrightCover = isBrightCover,
                brightnessMultiplier = clampedBrightness,
                saturationMultiplier = clampedSaturation,
            )
        }
    }

    val animatedBaseColor by animateColorAsState(
        targetValue = adaptedDominant,
        animationSpec = tween(480, easing = FastOutSlowInEasing),
        label = "full-screen-background-base-colour",
    )

    val ambientPaletteColors = remember(artwork?.palette, clampedBrightness, clampedSaturation, adaptedDominant) {
        artwork?.palette?.ambientGradientColors(clampedBrightness, clampedSaturation)
            ?: listOf(adaptedDominant, adaptedDominant.copy(alpha = 0.8f), colors.playerBackdrop, colors.playerBackdrop)
    }
    val primaryAccent by animateColorAsState(
        targetValue = ambientPaletteColors.getOrElse(0) { adaptedDominant },
        animationSpec = tween(520, easing = FastOutSlowInEasing),
        label = "full-screen-bg-accent-1",
    )
    val secondaryAccent by animateColorAsState(
        targetValue = ambientPaletteColors.getOrElse(1) { adaptedDominant },
        animationSpec = tween(520, easing = FastOutSlowInEasing),
        label = "full-screen-bg-accent-2",
    )
    val tertiaryAccent by animateColorAsState(
        targetValue = ambientPaletteColors.getOrElse(2) { colors.playerBackdrop },
        animationSpec = tween(520, easing = FastOutSlowInEasing),
        label = "full-screen-bg-accent-3",
    )

    val canAnimate = rememberCanAnimateArtwork(
        animatedArtworkEnabled = animatedArtworkEnabled && mode != PlayerBackgroundMode.Original,
        isPlaying = isPlaying,
        isVisible = isVisible,
        motionIntensity = clampedMotion,
    )
    val detectedSource = rememberAnimatedArtworkSource(
        artworkPath = artworkPath,
        audioSourceUri = audioSourceUri,
        animatedArtworkEnabled = animatedArtworkEnabled &&
            (mode == PlayerBackgroundMode.Animated || mode == PlayerBackgroundMode.ImmersiveBlur),
    )

    val artworkColorFilter = remember(clampedSaturation, clampedBrightness, isDarkCover, isBrightCover) {
        val satMatrix = ColorMatrix().apply { setToSaturation(clampedSaturation) }
        val adaptiveScale = when {
            isDarkCover -> (1.38f * clampedBrightness).coerceIn(0.75f, 1.95f)
            isBrightCover -> (0.86f * clampedBrightness).coerceIn(0.50f, 1.25f)
            else -> (1.08f * clampedBrightness).coerceIn(0.60f, 1.60f)
        }
        val liftOffset = if (isDarkCover) 26f * clampedBrightness else 6f * clampedBrightness
        val scaleMatrix = ColorMatrix(
            floatArrayOf(
                adaptiveScale, 0f, 0f, 0f, liftOffset,
                0f, adaptiveScale, 0f, 0f, liftOffset,
                0f, 0f, adaptiveScale, 0f, liftOffset,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        satMatrix.timesAssign(scaleMatrix)
        ColorFilter.colorMatrix(satMatrix)
    }

    val squareArtworkAlpha by animateFloatAsState(
        targetValue = if (showArtwork) 1f else 0f,
        animationSpec = tween(220),
        label = "square-background-artwork-alpha",
    )
    var livingFailed by remember(livingArtworkBackground) { mutableStateOf(false) }

    // Layer 4 soft adaptive blur radius:
    // Static & ambient artwork layers use the pre-blurred 160x160 backdrop bitmap (zero per-frame GPU blur cost),
    // with an additional light static GPU blur only when the user boosts blurIntensity above 1.15x or when
    // genuine animated GIF/WebP/Video is playing in the background.
    val extraGpuBlurDp = when {
        showArtwork -> 0f
        detectedSource.isGenuineAnimated && canAnimate -> (18f * clampedBlur).coerceIn(8f, 32f)
        clampedBlur > 1.15f -> ((clampedBlur - 1.0f) * 20f).coerceIn(0f, 18f)
        else -> 0f
    }.dp

    // Layer 1: Base fallback background
    Box(
        modifier
            .clipToBounds()
            .background(colors.playerBackdrop)
            .testTag("full_screen_player_background"),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(animatedBaseColor.copy(alpha = (0.58f * clampedBrightness).coerceIn(0.28f, 0.85f))),
        )

        // Layers 2, 3 & 4: Current Album Artwork + Animated / Ambient Motion + Soft Adaptive Blur
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (extraGpuBlurDp > 0.5.dp) {
                        Modifier.blur(extraGpuBlurDp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                    } else {
                        Modifier
                    },
                ),
        ) {
            // Layer 2: Crossfaded current album artwork backdrop (prevents black flashes on track switch)
            if (mode != PlayerBackgroundMode.Dynamic) {
                Crossfade(
                    targetState = artwork,
                    animationSpec = tween(520, easing = FastOutSlowInEasing),
                    label = "full-screen-backdrop-artwork-crossfade",
                ) { currentArt ->
                    if (currentArt != null) {
                        Image(
                            bitmap = currentArt.blurredBackdropImage,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            colorFilter = artworkColorFilter,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = 1.24f
                                    scaleY = 1.24f
                                    alpha = if (mode == PlayerBackgroundMode.Original) 0.76f else 0.86f
                                },
                        )
                    }
                }
            }

            // Layer 3: Genuine animated artwork OR ambient artwork motion + living shader
            if (canAnimate && detectedSource.isGenuineAnimated) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.26f
                            scaleY = 1.26f
                            alpha = 0.90f
                        },
                ) {
                    when (detectedSource.kind) {
                        AnimatedArtworkKind.AnimatedDrawable -> AnimatedDrawableArtworkView(
                            file = requireNotNull(detectedSource.file),
                            isAnimating = true,
                            fallbackArtwork = artwork,
                        )
                        AnimatedArtworkKind.LoopingVideo -> SilentLoopingVideoArtworkView(
                            file = requireNotNull(detectedSource.file),
                            isAnimating = true,
                            fallbackArtwork = artwork,
                        )
                        AnimatedArtworkKind.StaticOnly -> Unit
                    }
                }
            } else if (artwork != null && canAnimate && mode != PlayerBackgroundMode.Original) {
                AmbientMovingArtworkLayers(
                    artwork = artwork,
                    colorFilter = artworkColorFilter,
                    motionIntensity = clampedMotion,
                )
            }

            if (livingArtworkBackground && !livingFailed && mode != PlayerBackgroundMode.Original) {
                val shaderAlpha = when {
                    mode == PlayerBackgroundMode.Dynamic -> 0.88f
                    artwork == null -> 0.92f
                    detectedSource.isGenuineAnimated -> 0.28f
                    else -> 0.48f
                }
                Box(Modifier.fillMaxSize().alpha(shaderAlpha)) {
                    LivingArtworkBackground(
                        palette = artwork?.palette?.shaderColors(
                            brightnessMultiplier = clampedBrightness,
                            saturationMultiplier = clampedSaturation,
                        ),
                        isPlaying = isPlaying && canAnimate,
                        onFailure = { livingFailed = true },
                        motionIntensity = clampedMotion,
                        blurIntensity = clampedBlur,
                    )
                }
            }
        }

        // Layer 5: Subtle artwork-derived moving gradients (never obscures animated layers)
        if (mode != PlayerBackgroundMode.Original) {
            AmbientPaletteGradientOverlay(
                primary = primaryAccent,
                secondary = secondaryAccent,
                tertiary = tertiaryAccent,
                canAnimate = canAnimate,
                motionIntensity = clampedMotion,
            )
        }

        if (squareArtworkAlpha > 0f || showArtwork) {
            Box(Modifier.fillMaxSize().alpha(squareArtworkAlpha)) {
                ArtworkLayer(artwork, 1f)
            }
        }

        // Layer 6: Minimal adaptive contrast overlay for lyrics & control legibility
        val baseScrimAlpha = when {
            showArtwork -> 0.24f + 0.36f * squareArtworkAlpha
            isBrightCover -> if (isLyricsPanelOpen) 0.34f else 0.28f
            isDarkCover -> if (isLyricsPanelOpen) 0.20f else 0.14f
            else -> if (isLyricsPanelOpen) 0.26f else 0.20f
        }
        val brightnessAdjustedScrim = (baseScrimAlpha / clampedBrightness.coerceIn(0.7f, 1.35f)).coerceIn(0.10f, 0.48f)
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to colors.playerBackdrop.copy(alpha = brightnessAdjustedScrim * 0.85f),
                        0.45f to colors.playerBackdrop.copy(alpha = brightnessAdjustedScrim * 0.70f),
                        1.0f to colors.playerBackdrop.copy(alpha = (brightnessAdjustedScrim * 1.25f).coerceAtMost(0.56f)),
                    ),
                ),
        )
    }
}

/**
 * Generates smooth, organic Apple Music-style ambient motion from static album artwork using
 * two counter-drifting, slowly scaling and rotating downsampled artwork layers on the GPU.
 * Automatically unmounts when animation is paused or disabled so zero frames are scheduled.
 */
@Composable
private fun AmbientMovingArtworkLayers(
    artwork: FullScreenArtwork,
    colorFilter: ColorFilter,
    motionIntensity: Float,
) {
    val infinite = rememberInfiniteTransition(label = "ambient-artwork-motion")
    // Defer state reads into graphicsLayer {} so Compose NEVER recomposes during animation frames (Phase 8)
    val phase1State = infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = (18_000f / motionIntensity.coerceIn(0.35f, 1.8f)).toInt(),
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ambient-phase-1",
    )
    val phase2State = infinite.animateFloat(
        initialValue = (Math.PI / 2.0).toFloat(),
        targetValue = (2.5 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = (24_000f / motionIntensity.coerceIn(0.35f, 1.8f)).toInt(),
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ambient-phase-2",
    )

    val amp = motionIntensity.coerceIn(0.2f, 1.8f)
    // Primary drifting & breathing pre-blurred artwork layer (updates purely on RenderThread)
    Image(
        bitmap = artwork.blurredBackdropImage,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        colorFilter = colorFilter,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p1 = phase1State.value
                val s = 1.38f + 0.12f * amp * sin(p1)
                scaleX = s
                scaleY = s
                translationX = size.width * 0.085f * amp * cos(p1)
                translationY = size.height * 0.075f * amp * sin(p1 * 0.8f)
                rotationZ = 10f * amp * sin(p1)
                alpha = 0.74f
            },
    )
    // Secondary counter-drifting pre-blurred artwork lobe for liquid depth
    Image(
        bitmap = artwork.blurredBackdropImage,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        colorFilter = colorFilter,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p2 = phase2State.value
                val s = 1.46f + 0.14f * amp * cos(p2)
                scaleX = -s
                scaleY = s
                translationX = -size.width * 0.095f * amp * sin(p2)
                translationY = size.height * 0.085f * amp * cos(p2)
                rotationZ = -12f * amp * cos(p2)
                alpha = 0.58f
            },
    )
}

@Composable
private fun AmbientPaletteGradientOverlay(
    primary: Color,
    secondary: Color,
    tertiary: Color,
    canAnimate: Boolean,
    motionIntensity: Float,
) {
    val phaseState = if (canAnimate) {
        val infinite = rememberInfiniteTransition(label = "ambient-gradient-overlay")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = (15_000f / motionIntensity.coerceIn(0.35f, 1.8f)).toInt(),
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "ambient-gradient-phase",
        )
    } else {
        null
    }

    Canvas(Modifier.fillMaxSize()) {
        val phase = phaseState?.value ?: 0.6f
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val radius = maxOf(w, h) * 0.78f
        val c1 = Offset(
            x = w * (0.28f + 0.22f * cos(phase)),
            y = h * (0.26f + 0.18f * sin(phase)),
        )
        val c2 = Offset(
            x = w * (0.72f - 0.22f * sin(phase)),
            y = h * (0.68f + 0.18f * cos(phase)),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(primary.copy(alpha = 0.30f), Color.Transparent),
                center = c1,
                radius = radius,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(secondary.copy(alpha = 0.26f), tertiary.copy(alpha = 0.12f), Color.Transparent),
                center = c2,
                radius = radius * 1.05f,
            ),
        )
    }
}

@Composable
internal fun FullScreenPlayerArtwork(
    artwork: FullScreenArtwork?,
    modifier: Modifier,
    livingArtworkBackground: Boolean,
    artworkPath: String? = null,
    audioSourceUri: String? = null,
    animatedArtworkEnabled: Boolean = true,
    motionIntensity: Float = 1.0f,
    isPlaying: Boolean = false,
    isVisible: Boolean = true,
) {
    val colors = LocalPodcastyColors.current
    Box(
        modifier
            .shadow(
                elevation = if (livingArtworkBackground) 24.dp else 0.dp,
                shape = FullScreenArtworkShape,
                clip = false,
                ambientColor = colors.playerBackdrop.copy(alpha = 0.60f),
                spotColor = colors.playerBackdrop.copy(alpha = 0.85f),
            )
            .clip(FullScreenArtworkShape)
            .background(colors.glassElevated)
            .border(1.dp, colors.borderGlass, FullScreenArtworkShape),
        contentAlignment = Alignment.Center,
    ) {
        if (animatedArtworkEnabled && artworkPath != null) {
            AnimatedArtworkLayer(
                artwork = artwork,
                artworkPath = artworkPath,
                audioSourceUri = audioSourceUri,
                animatedArtworkEnabled = animatedArtworkEnabled,
                isPlaying = isPlaying,
                isVisible = isVisible,
                alpha = 1f,
                motionIntensity = motionIntensity,
            )
        } else {
            ArtworkLayer(artwork, 1f)
        }
    }
}

@Composable
private fun ArtworkLayer(artwork: FullScreenArtwork?, alpha: Float) {
    val colors = LocalPodcastyColors.current
    if (artwork != null) {
        Image(artwork.image, null, Modifier.fillMaxSize().alpha(alpha), contentScale = ContentScale.Crop)
    } else {
        Box(Modifier.fillMaxSize().alpha(alpha), contentAlignment = Alignment.Center) {
            MaterialSymbol(MaterialSymbols.Podcasts, null, tint = colors.textMuted, size = 64.dp)
        }
    }
}

private val fullScreenArtworkCache = LruCache<String, FullScreenArtwork>(8).also { cache ->
    com.podcasty.app.ui.components.onArtworkCacheInvalidated = { path ->
        if (path == null) cache.evictAll() else cache.remove(path)
    }
}

@Composable
internal fun rememberFullscreenArtwork(artworkPath: String?): FullScreenArtwork? {
    val context = LocalContext.current
    val normalizedPath = artworkPath?.trim()?.takeIf { it.isNotEmpty() }
    var artwork by remember(normalizedPath) {
        mutableStateOf(normalizedPath?.let { fullScreenArtworkCache.get(it) })
    }
    LaunchedEffect(normalizedPath) {
        if (normalizedPath == null) {
            artwork = null
            return@LaunchedEffect
        }
        if (artwork != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            val bitmap = decodeArtworkBitmap(context, normalizedPath, 1080, Bitmap.Config.ARGB_8888)
                ?: return@withContext null
            // Downsampled 128x128 backdrop bitmap + pre-blurred soft-focus bitmap computed once on IO thread
            val backdropBmp = Bitmap.createScaledBitmap(bitmap, 128, 128, true)
            val blurredBmp = fastGaussianBlurBitmap(backdropBmp, radius = 14)
            val thumbnail = Bitmap.createScaledBitmap(backdropBmp, 64, 64, false)
            val pixels = IntArray(64 * 64)
            thumbnail.getPixels(pixels, 0, 64, 0, 0, 64, 64)
            if (thumbnail !== backdropBmp) thumbnail.recycle()
            val backdropSample = Bitmap.createScaledBitmap(backdropBmp, 24, 24, false)
            val backdropPixels = IntArray(24 * 24)
            backdropSample.getPixels(backdropPixels, 0, 24, 0, 0, 24, 24)
            if (backdropSample !== backdropBmp) backdropSample.recycle()
            FullScreenArtwork(
                pathKey = normalizedPath,
                image = bitmap.asImageBitmap(),
                backdropImage = backdropBmp.asImageBitmap(),
                blurredBackdropImage = blurredBmp.asImageBitmap(),
                dominant = dominantColor(backdropBmp),
                palette = extractArtworkPalette(pixels, backdropPixels),
            )
        }
        if (loaded != null) {
            fullScreenArtworkCache.put(normalizedPath, loaded)
        }
        artwork = loaded
    }
    return artwork
}

/**
 * Fast 3-pass separable box blur on a 128x128 thumbnail (~0.8 ms on Dispatchers.IO),
 * producing a silky-smooth Gaussian-approximated soft-focus backdrop so per-frame
 * RenderThread animations require zero full-screen Gaussian blur passes (Phase 8).
 */
private fun fastGaussianBlurBitmap(src: Bitmap, radius: Int): Bitmap {
    val w = src.width
    val h = src.height
    if (w <= 0 || h <= 0 || radius <= 0) return src
    val pixels = IntArray(w * h)
    val temp = IntArray(w * h)
    src.getPixels(pixels, 0, w, 0, 0, w, h)
    val r = radius.coerceIn(1, 24)
    val div = 2 * r + 1

    repeat(3) {
        // Horizontal pass
        for (y in 0 until h) {
            var sumR = 0
            var sumG = 0
            var sumB = 0
            val rowOffset = y * w
            for (i in -r..r) {
                val p = pixels[rowOffset + i.coerceIn(0, w - 1)]
                sumR += (p ushr 16) and 0xFF
                sumG += (p ushr 8) and 0xFF
                sumB += p and 0xFF
            }
            for (x in 0 until w) {
                temp[rowOffset + x] = (0xFF shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                val outP = pixels[rowOffset + (x - r).coerceAtLeast(0)]
                val inP = pixels[rowOffset + (x + r + 1).coerceAtMost(w - 1)]
                sumR += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                sumG += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                sumB += (inP and 0xFF) - (outP and 0xFF)
            }
        }
        // Vertical pass
        for (x in 0 until w) {
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (i in -r..r) {
                val p = temp[i.coerceIn(0, h - 1) * w + x]
                sumR += (p ushr 16) and 0xFF
                sumG += (p ushr 8) and 0xFF
                sumB += p and 0xFF
            }
            for (y in 0 until h) {
                pixels[y * w + x] = (0xFF shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                val outP = temp[(y - r).coerceAtLeast(0) * w + x]
                val inP = temp[(y + r + 1).coerceAtMost(h - 1) * w + x]
                sumR += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                sumG += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                sumB += (inP and 0xFF) - (outP and 0xFF)
            }
        }
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}

private fun dominantColor(bitmap: Bitmap): Color {
    val sample = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
    val pixels = IntArray(24 * 24)
    sample.getPixels(pixels, 0, 24, 0, 0, 24, 24)
    if (sample !== bitmap) sample.recycle()
    val opaque = pixels.filter { android.graphics.Color.alpha(it) > 32 }
    if (opaque.isEmpty()) return Color.Transparent
    return Color(
        opaque.sumOf { android.graphics.Color.red(it) } / opaque.size,
        opaque.sumOf { android.graphics.Color.green(it) } / opaque.size,
        opaque.sumOf { android.graphics.Color.blue(it) } / opaque.size,
    )
}
