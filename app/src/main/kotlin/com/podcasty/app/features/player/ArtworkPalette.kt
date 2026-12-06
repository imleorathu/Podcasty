/*
 * Podcasty — Android Podcast Player
 * Adapted from Airmedy (https://github.com/misa198/airmedy), licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

import androidx.compose.ui.graphics.Color
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

internal data class ArtworkPalette(
    val vibrant: Color,
    val dominant: Color,
    val muted: Color,
    val backdrop: Color,
) {
    val averageLuminance: Float
        get() = (0.2126f * backdrop.red + 0.7152f * backdrop.green + 0.0722f * backdrop.blue).coerceIn(0f, 1f)

    val isDarkArtwork: Boolean
        get() = averageLuminance < 0.22f

    val isBrightArtwork: Boolean
        get() = averageLuminance > 0.72f

    fun shaderColors(
        brightnessMultiplier: Float = 1.0f,
        saturationMultiplier: Float = 1.15f,
    ): FloatArray {
        val averageBrightness = brightness(backdrop)
        val backgroundMuted = if (averageBrightness >= 220f && brightness(muted) < 40f) backdrop else muted
        val rawColors = listOf(vibrant, dominant, backgroundMuted)
        val adaptedColors = rawColors.map { color ->
            adaptColorForDynamicBackdrop(
                color = color,
                isDarkCover = isDarkArtwork,
                isBrightCover = isBrightArtwork,
                brightnessMultiplier = brightnessMultiplier,
                saturationMultiplier = saturationMultiplier,
            )
        }
        val colors = adaptedColors.flatMap { color ->
            listOf(color.red, color.green, color.blue)
        }.toFloatArray()
        val baseScale = (if (isDarkArtwork) 0.58f else 0.42f) * brightnessMultiplier.coerceIn(0.5f, 1.5f)
        return colors + floatArrayOf(
            (colors[3] * baseScale).coerceIn(0.06f, 0.85f),
            (colors[4] * baseScale).coerceIn(0.06f, 0.85f),
            (colors[5] * baseScale).coerceIn(0.06f, 0.85f),
        )
    }

    fun ambientGradientColors(
        brightnessMultiplier: Float = 1.0f,
        saturationMultiplier: Float = 1.15f,
    ): List<Color> = listOf(vibrant, dominant, muted, backdrop).map { color ->
        adaptColorForDynamicBackdrop(
            color = color,
            isDarkCover = isDarkArtwork,
            isBrightCover = isBrightArtwork,
            brightnessMultiplier = brightnessMultiplier,
            saturationMultiplier = saturationMultiplier,
        )
    }
}

internal fun adaptColorForDynamicBackdrop(
    color: Color,
    isDarkCover: Boolean,
    isBrightCover: Boolean,
    brightnessMultiplier: Float = 1.0f,
    saturationMultiplier: Float = 1.15f,
): Color {
    val r = color.red.coerceIn(0f, 1f)
    val g = color.green.coerceIn(0f, 1f)
    val b = color.blue.coerceIn(0f, 1f)
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC

    val h = when {
        delta < 1e-5f -> 0f
        maxC == r -> (60f * (((g - b) / delta) % 6f) + 360f) % 360f
        maxC == g -> (60f * (((b - r) / delta) + 2f) + 360f) % 360f
        else -> (60f * (((r - g) / delta) + 4f) + 360f) % 360f
    }
    val rawSat = if (maxC < 1e-5f) 0f else (delta / maxC).coerceIn(0f, 1f)
    val rawVal = maxC

    // Lift saturation moderately so background colors feel rich and alive without clipping
    val minSat = if (rawSat > 0.06f) 0.28f else 0f
    val s = (rawSat * saturationMultiplier.coerceIn(0.4f, 2.0f)).coerceIn(minSat, 0.94f)
    // Adaptive value range: lift very dark covers so the dynamic background glows visibly,
    // and cap very bright covers so white lyrics and controls remain effortlessly readable.
    val minVal = if (isDarkCover) 0.28f else 0.22f
    val maxVal = if (isBrightCover) 0.74f else 0.82f
    val liftedBaseValue = if (isDarkCover && rawVal < 0.36f) {
        0.28f + rawVal * 0.65f
    } else {
        rawVal
    }
    val v = (liftedBaseValue * brightnessMultiplier.coerceIn(0.5f, 1.5f)).coerceIn(minVal, maxVal)

    val c = v * s
    val x = c * (1f - kotlin.math.abs(((h / 60f) % 2f) - 1f))
    val m = v - c
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f,
    )
}

private fun brightness(c: Color): Float =
    sqrt(0.299f * c.red * c.red + 0.587f * c.green * c.green + 0.114f * c.blue * c.blue) * 255f

internal fun extractArtworkPalette(argb: IntArray, backdropArgb: IntArray = argb): ArtworkPalette? {
    val pixels = argb.filter { (it ushr 24) >= 128 }.map {
        floatArrayOf(((it shr 16) and 255).toFloat(), ((it shr 8) and 255).toFloat(), (it and 255).toFloat())
    }
    if (pixels.isEmpty()) return null
    fun distance(a: FloatArray, b: FloatArray) = a.indices.sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() }
    fun nearest(p: FloatArray, centers: List<FloatArray>) = centers.indices.minBy { distance(p, centers[it]) }
    val centers = mutableListOf(pixels.first().copyOf())
    repeat(min(3, pixels.size) - 1) {
        centers += pixels.maxBy { p -> distance(p, centers[nearest(p, centers)]) }.copyOf()
    }
    repeat(10) {
        val sums = Array(centers.size) { FloatArray(3) }
        val counts = IntArray(centers.size)
        pixels.forEach { p ->
            val index = nearest(p, centers)
            counts[index]++
            repeat(3) { sums[index][it] += p[it] }
        }
        centers.indices.forEach { i ->
            if (counts[i] > 0) repeat(3) { centers[i][it] = (sums[i][it] / counts[i]).toInt().toFloat() }
        }
    }
    val counts = IntArray(centers.size)
    pixels.forEach { counts[nearest(it, centers)]++ }
    val dominant = counts.indices.maxBy { counts[it] }
    val vibrant = counts.indices.filter { counts[it].toFloat() / pixels.size >= 0.004f }.maxByOrNull {
        val c = centers[it]
        (c.max() - c.min()) * min(1f, sqrt(counts[it].toFloat() / pixels.size / 0.02f))
    } ?: dominant
    val backdropPixels = backdropArgb.filter { (it ushr 24) >= 128 }
    val average = FloatArray(3) { channel ->
        if (backdropPixels.isEmpty()) 0f
        else (backdropPixels.sumOf { ((it shr (16 - channel * 8)) and 255).toLong() } / backdropPixels.size).toFloat()
    }
    val muted = counts.indices.filter { it != dominant && it != vibrant && counts[it] * 50 >= pixels.size }
        .maxByOrNull { counts[it] }
    fun color(c: FloatArray) = Color(c[0] / 255f, c[1] / 255f, c[2] / 255f)
    return ArtworkPalette(
        color(centers[vibrant]),
        color(centers[dominant]),
        color(muted?.let { centers[it] } ?: average),
        color(average),
    )
}

internal fun approachArtworkPalette(from: FloatArray, to: FloatArray, deltaSeconds: Float): FloatArray {
    val weight = 1f - exp(-deltaSeconds.coerceIn(0f, 0.1f) * 1.5f)
    return FloatArray(from.size) { from[it] + (to[it] - from[it]) * weight }
}

internal class ArtworkPaletteAnimation {
    private var target: FloatArray? = null
    private var current: FloatArray? = null

    fun update(colors: FloatArray?) {
        if (colors != null) target = colors.copyOf()
    }

    fun frame(deltaSeconds: Float, motionEnabled: Boolean): FloatArray? {
        val colors = target ?: return null
        val displayed = when {
            !motionEnabled || current == null -> colors.copyOf()
            else -> approachArtworkPalette(current!!, colors, deltaSeconds)
        }
        current = displayed
        return displayed
    }
}
