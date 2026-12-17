package com.claristatus.app.music

import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import java.io.File
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import kotlin.math.roundToInt

internal enum class Badge { Hidden, Card, Cover, Text, Record }

internal data class Label(val style: Badge = Badge.Card, val x: Float = .5f,
    val y: Float = .45f, val zoom: Float = 1f) {
    fun bounds(aspect: Float): RectF {
        val ratio = when (style) {
            Badge.Cover -> .84f
            Badge.Text -> 3.5f
            else -> 3.7f
        }
        val w = minOf(if (style == Badge.Cover) .33f * zoom else .66f * zoom, .94f, .64f * ratio / aspect)
        val h = w * aspect / ratio
        val left = (x - w/2).coerceIn(.03f, maxOf(.03f, .97f - w))
        val top = (y - h/2).coerceIn(.18f, maxOf(.18f, .82f - h))
        return RectF(left, top, left + w, top + h)
    }
}

internal data class Selection(val song: Ready, val label: Label, val png: File?, val offsetUs: Long)

internal fun artwork(track: Track, dir: File): Bitmap? = runCatching {
    val url = track.art.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || !(url.host.endsWith(".ytimg.com") || url.host.endsWith(".googleusercontent.com"))) return null
    val file = File(dir, track.id + ".jpg")
    BitmapFactory.decodeFile(file.path)?.let { return it }
    client.newBuilder().followRedirects(false).build().newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) return null
        val source = it.body!!.source()
        if (source.request(2_000_001L)) return null
        val bytes = source.readByteArray()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth !in 1..2048 || options.outHeight !in 1..2048) return null
        val pic = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        file.writeBytes(bytes)
        pic
    }
}.getOrNull()

// Use the same pixels for the manipulation surface and the compositor.
internal fun badgeBitmap(track: Track, style: Badge, art: Bitmap?): Bitmap {
    val cover = style == Badge.Cover
    val textOnly = style == Badge.Text
    val record = style == Badge.Record
    val w = if (cover) 630 else 1110
    val h = if (cover) 750 else if (textOnly) 317 else 300
    val result = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    val c = Canvas(result)
    val p = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (style == Badge.Card) {
        p.color = 0xa522242a.toInt()
        c.drawRoundRect(0f,0f,w.toFloat(),h.toFloat(),64f,64f,p)
    }
    if (!textOnly) {
        val box = if (cover) RectF(60f,0f,570f,510f) else RectF(32f,32f,268f,268f)
        if (record) {
            p.color = Color.rgb(20,20,22)
            c.drawCircle(150f,150f,146f,p)
            box.inset(30f,30f)
        }
        c.save()
        val radius = if (record) 100f else 38f
        c.clipPath(Path().apply { addRoundRect(box,radius,radius,Path.Direction.CW) })
        p.color = Color.WHITE
        if (art != null) {
            val side = minOf(art.width, art.height)
            val x = (art.width-side)/2
            val y = (art.height-side)/2
            c.drawBitmap(art,Rect(x,y,x+side,y+side),box,p)
        } else {
            c.drawColor(Color.rgb(26,90,103))
            p.textSize = box.width() * .6f
            p.textAlign = Paint.Align.CENTER
            c.drawText("♫",box.centerX(),box.centerY()+p.textSize*.33f,p)
        }
        c.restore()
        if (record) { p.color = Color.BLACK; c.drawCircle(150f,150f,14f,p) }
    }
    p.setShadowLayer(10f,0f,3f,Color.BLACK)
    p.color = Color.WHITE
    val center = cover || textOnly
    p.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
    val x = if (center) w/2f else 310f
    fun line(value: String, y: Float, size: Float, bold: Boolean) {
        p.textSize = size
        p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val display = TextUtils.ellipsize(value,p,if (center) w-24f else w-x-30,TextUtils.TruncateAt.END)
        c.drawText(display.toString(),x,y,p)
    }
    line(track.title,if (cover) 610f else 142f,if (textOnly) 108f else 78f,true)
    line(track.artist,if (cover) 690f else 228f,61f,false)
    return result
}

internal fun saveBadge(dir: File, bitmap: Bitmap, label: Label, aspect: Float): File {
    val scale = minOf(1920f, 1920f/aspect)
    val w = (scale*aspect).roundToInt().coerceAtLeast(1)
    val h = scale.roundToInt().coerceAtLeast(1)
    val frame = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    try {
        val r = label.bounds(aspect)
        Canvas(frame).drawBitmap(bitmap,null,RectF(w*r.left,h*r.top,w*r.right,h*r.bottom),Paint(Paint.FILTER_BITMAP_FLAG))
        return File.createTempFile("song-", ".png",dir).also { file ->
            file.outputStream().use { check(frame.compress(Bitmap.CompressFormat.PNG,100,it)) }
        }
    } finally { frame.recycle() }
}
