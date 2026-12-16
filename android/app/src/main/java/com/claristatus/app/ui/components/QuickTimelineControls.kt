package com.claristatus.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.claristatus.app.domain.ThumbnailExtractor
import com.claristatus.app.ui.QuickPick
import io.github.artcraftandroid.capcraft.ui.Palette
import kotlin.math.abs
import kotlin.math.roundToLong

@Composable
internal fun ThinTrack(label: String, fraction: Float, modifier: Modifier, light: Boolean = false,
                       change: (Float) -> Unit) {
    val latest by rememberUpdatedState(change)
    Canvas(modifier.height(48.dp).semantics {
        contentDescription = label
        setProgress { latest(it.coerceIn(0f, 1f)); true }
    }.progressSemantics(fraction).pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            fun move(x: Float) {
                val inset = 12.dp.toPx()
                latest(((x - inset) / (size.width - inset * 2).coerceAtLeast(1f)).coerceIn(0f, 1f))
            }
            move(down.position.x)
            down.consume()
            while (true) {
                val point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!point.pressed || point.isConsumed) break
                move(point.position.x)
                point.consume()
            }
        }
    }) {
        val start = 12.dp.toPx()
        val length = (size.width - 2 * start).coerceAtLeast(0f)
        val active = if (light) Color(0xff142c2a) else aqua
        val bar = Offset(start, center.y - 2.dp.toPx())
        drawRoundRect(if (light) Color(0xffdde4e4) else Color(0xff484848), bar,
            Size(length, 4.dp.toPx()), CornerRadius(2.dp.toPx()))
        drawRoundRect(active, bar, Size(length * fraction, 4.dp.toPx()), CornerRadius(2.dp.toPx()))
        drawCircle(active, (if (light) 6.dp else 8.dp).toPx(), Offset(start + fraction * length, center.y))
    }
}

@Composable
internal fun Filmstrip(pick: QuickPick, player: Playback): Bitmap? {
    val context = LocalContext.current
    val frames = remember(pick) { mutableStateListOf<Bitmap?>() }
    val edit = pick.edit
    LaunchedEffect(pick) {
        repeat(10) {
            frames.add(ThumbnailExtractor.extractFrame(context, pick.uri, it * edit.sourceMs / 10, 112, 138))
        }
    }
    Column(Modifier.background(Palette.Timeline).padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 9.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (i in 0..4) Text(clockLabel(edit.sourceMs * 250 * i), color = Color(0xffbbbbbb), fontSize = 11.sp)
        }
        Box(Modifier.fillMaxWidth().height(70.dp).pointerInput(pick) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val e = pick.edit
                val span = size.width.toFloat()
                val x = down.position.x
                val a = abs(x - span * e.start / e.sourceMs)
                val b = abs(x - span * e.end / e.sourceMs)
                val handle = if (minOf(a, b) > 24.dp.toPx()) 0 else if (a < b) 1 else 2
                fun applyPosition(value: Float) {
                    val time = (value.coerceIn(0f, span) / span * e.sourceMs).roundToLong()
                    val delta = ((value - x) / span * e.sourceMs).roundToLong()
                    when (handle) {
                        1 -> {
                            pick.edit = e.trim((e.start + delta).coerceAtMost(e.end - e.minimum), e.end)
                            player.scrub(0)
                        }
                        2 -> {
                            pick.edit = e.trim(e.start, e.end + delta)
                            player.scrub(pick.edit.durationUs - 33_334)
                        }
                        else -> player.scrub(((time - e.start) * 1000 / e.speed).toLong().coerceIn(0, e.durationUs - 1))
                    }
                }
                if (handle == 0) applyPosition(x)
                down.consume()
                while (true) {
                    val point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!point.pressed || point.isConsumed) break
                    applyPosition(point.position.x)
                    point.consume()
                }
            }
        }, contentAlignment = Alignment.Center) {
            Row(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(7.dp)).background(well)) {
                repeat(10) { index ->
                    val bitmap = frames.getOrNull(index)
                    if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.weight(1f).fillMaxHeight(),
                        contentScale = ContentScale.Crop)
                    else Spacer(Modifier.weight(1f))
                }
            }
            Canvas(Modifier.matchParentSize()) {
                val a = size.width * edit.start / edit.sourceMs
                val b = size.width * edit.end / edit.sourceMs
                val top = 8.dp.toPx()
                val height = 54.dp.toPx()
                val shade = Color(0x88000000)
                drawRect(shade, Offset(0f, top), Size(a, height))
                drawRect(shade, Offset(b, top), Size(size.width - b, height))
                drawRoundRect(Color.White, Offset(a, top), Size(b - a, height), CornerRadius(5.dp.toPx()),
                    style = Stroke(2.dp.toPx()))
                for (x in listOf(a, b)) {
                    drawRoundRect(Color.White, Offset(x - 7.5.dp.toPx(), top), Size(15.dp.toPx(), height),
                        CornerRadius(5.dp.toPx()))
                    drawLine(Color.DarkGray, Offset(x, center.y - 7.dp.toPx()), Offset(x, center.y + 7.dp.toPx()), 1.dp.toPx())
                }
                val cursor = a + (b - a) * (player.at.toFloat() / edit.durationUs).coerceIn(0f, 1f)
                drawLine(Color.White, Offset(cursor, 0f), Offset(cursor, size.height), 2.dp.toPx())
            }
        }
    }
    return frames.getOrNull(4) ?: frames.firstOrNull()
}
