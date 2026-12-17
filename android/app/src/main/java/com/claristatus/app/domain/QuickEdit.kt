package com.claristatus.app.domain

import com.claristatus.app.data.model.CompressionPreset
import kotlin.math.roundToLong

internal enum class QuickQuality(val label: String, val mbps: Int) {
    CLASSIC("Classic", 0), STANDARD("Standard", 4), HIGH("High", 8), MAXIMUM("Maximum", 12);

    // Keep the chosen rate for labels and size estimates. Only the encoder
    // request gets r18 headroom. Classic passes through unchanged.
    fun requestPreset(base: CompressionPreset): CompressionPreset =
        if (this == CLASSIC) base else applyTo(base).copy(targetBitrateBps = mbps * 800_000)

    fun applyTo(base: CompressionPreset): CompressionPreset = if (this == CLASSIC) base else
        base.copy(targetBitrateBps = mbps * 1_000_000, maxBitrateBps = mbps * 1_100_000)
}

internal enum class QuickFilter(val title: String, val effect: String?) {
    NONE("None", null), WARM("Warm", "concat.warm"), COOL("Cool", "concat.cool"),
    MONO("Mono", "concat.mono"), VIVID("Vivid", "concat.vivid")
}

internal data class QuickEdit(
    val sourceMs: Long,
    val start: Long = 0,
    val end: Long = sourceMs,
    val speed: Double = 1.0,
    val text: String = "",
    val color: String = "#ffffff",
    val size: Float = .055f,
    val x: Float = 0f,
    val y: Float = 0f,
    val filter: QuickFilter = QuickFilter.NONE,
    val intensity: Float = 1f,
    val music: String? = null,
    val musicOffsetUs: Long = 0,
    val musicTitle: String? = null,
    val selection: com.claristatus.app.music.Selection? = null,
    val musicVolume: Float = .4f,
    val videoVolume: Float = 1f,
    val crop: Boolean = false
) {
    val durationUs get() = ((end - start) * 1000 / speed).roundToLong()
    val frames get() = ((durationUs * 30 + 500_000) / 1_000_000).coerceAtLeast(1)
    val effect get() = filter.effect.takeIf { intensity > 0 }
    val changed get() = start != 0L || end != sourceMs || speed != 1.0 || text.isNotBlank() ||
        effect != null || music != null || videoVolume != 1f || crop
    val minimum get() = minOf(sourceMs, 1000L)

    fun trim(a: Long, b: Long): QuickEdit {
        val from = a.coerceIn(0L, sourceMs - minimum)
        return copy(start = from, end = b.coerceIn(from + minimum, sourceMs))
    }

    // Normalized offsets from the canvas centre. Guides never enter the timeline.
    fun move(dx: Float, dy: Float) = copy(
        x = (x + dx).coerceIn(-.42f, .42f),
        y = (y + dy).coerceIn(-.32f + size, .32f - size)
    )
}

internal class PickGeneration {
    var value = 0L
        private set
    fun advance(): Long = ++value
    fun current(token: Long) = token == value
}

internal data class TitlePlacement(val x: Double, val y: Double, val scale: Double)

internal fun safeTitle(edit: QuickEdit, width: Double, height: Double, cx: Double, cy: Double): TitlePlacement {
    require(width > 0 && height > 0)
    val scale = minOf(1.0, .94 / width, .64 / height)
    fun offset(position: Float, center: Double, extent: Double, limit: Double): Double {
        val room = (limit - extent * scale / 2).coerceAtLeast(0.0)
        return position.toDouble().coerceIn(-room, room) - (center - .5) * scale
    }
    return TitlePlacement(offset(edit.x, cx, width, .47), offset(edit.y, cy, height, .32), scale)
}
