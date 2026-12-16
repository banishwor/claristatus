package com.claristatus.app.domain

import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.claristatus.app.data.model.CompressionPreset
import java.io.File
import kotlin.math.abs

/** Mean video bitrate over the cap: retryable at a lower encoder target. */
internal class BitrateCeilingExceeded(val meanBps: Long, val capBps: Int) :
    IllegalStateException(
        "Video mean bitrate %.2f Mbps exceeds the %.2f Mbps Status ceiling"
            .format(meanBps / 1_000_000.0, capBps / 1_000_000.0)
    )

internal fun BitrateCeilingExceeded.quickMessage(): String =
    "Video averaged %.2f Mbps after retries. The limit is %.2f Mbps. Try a lower quality.".format(
        meanBps / 1_000_000.0, capBps / 1_000_000.0
    )

/** Next encoder target after a mean overshoot: scale by cap/mean with a
 * safety margin, always step down at least 5%, never below 40% of the
 * preset target. Null when already at the floor. */
internal fun retryTargetBps(currentBps: Int, meanBps: Long, capBps: Int, presetBps: Int): Int? {
    if (meanBps <= capBps) return null
    val scaled = (currentBps * (capBps.toDouble() / meanBps) * 0.97).toInt()
    val stepped = minOf(scaled, (currentBps * 0.95).toInt())
    val floor = (presetBps * 0.4).toInt()
    return stepped.coerceAtLeast(floor).takeIf { it < currentBps }
}

/** Check the actual MP4 before releasing it to the posting UI. A requested
 * VBR target alone does not establish an output ceiling. */
internal fun verifyStatus(file: File, w: Int, h: Int, preset: CompressionPreset, part: StatusRange, sound: Boolean) {
    val reader = MediaExtractor()
    try {
        reader.setDataSource(file.path)
        val formats = (0 until reader.trackCount).map { reader.getTrackFormat(it) }
        val video = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME) == "video/avc" }
        val audio = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm" }
        check(video >= 0 && (audio >= 0) == sound) { "Unexpected Status tracks" }
        val vf = formats[video]
        check(vf.getInteger(MediaFormat.KEY_WIDTH) == w && vf.getInteger(MediaFormat.KEY_HEIGHT) == h) {
            "Encoder changed the Status canvas"
        }
        val sps = checkNotNull(vf.getByteBuffer("csd-0")).duplicate()
        while (sps.hasRemaining() && sps.get().toInt() == 0) { /* Annex B start code */ }
        check(sps.remaining() >= 4 && sps.get().toInt() and 31 == 7) { "Missing AVC SPS" }
        val profile = sps.get().toInt() and 255
        sps.get()
        val level = sps.get().toInt() and 255
        // 1152x1920 = 8,640 macroblocks/frame exceeds Level 4.1 (8,192);
        // FHD must report 4.2, HD 768x1280 reports 4.1.
        val macroblocks = ((w + 15) / 16) * ((h + 15) / 16)
        val expectedLevel = if (macroblocks > 8192) 42 else 41
        check(profile == 100 && level == expectedLevel) {
            "Expected AVC High ${expectedLevel / 10}.${expectedLevel % 10}, received $profile/$level"
        }
        reader.selectTrack(video)
        if (sound) {
            check(formats[audio].getInteger(MediaFormat.KEY_SAMPLE_RATE) == 44100) { "Wrong audio sample rate" }
            reader.selectTrack(audio)
        }
        val frames = mutableListOf<Pair<Long, Long>>()
        val keys = mutableListOf<Long>()
        var soundStart = Long.MAX_VALUE
        var soundEnd = Long.MIN_VALUE
        var audioBytes = 0L
        while (reader.sampleTrackIndex >= 0) {
            if (reader.sampleTrackIndex == video) {
                frames.add(reader.sampleTime to reader.sampleSize)
                if (reader.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) keys.add(reader.sampleTime)
            } else if (reader.sampleTrackIndex == audio) {
                soundStart = minOf(soundStart, reader.sampleTime)
                soundEnd = maxOf(soundEnd, reader.sampleTime)
                audioBytes += reader.sampleSize
            }
            if (!reader.advance()) break
        }
        check(frames.size.toLong() == part.frames) { "Frame count ${frames.size}, expected ${part.frames}" }
        val ordered = frames.sortedBy { it.first }
        check(ordered.indices.all { abs(ordered[it].first - it * 1_000_000L / 30) <= 1000 }) {
            "Non-contiguous video timestamps"
        }
        check(keys.firstOrNull() == ordered.first().first &&
            (keys.sorted() + part.durationUs).zipWithNext().all { (a,b) -> b - a <= 1_001_000 }) {
            "Invalid first keyframe or GOP longer than one second"
        }
        val avg = ordered.sumOf { it.second } * 8_000_000L / part.durationUs
        val peak = peakBitsPerSecond(ordered)
        val audioRate = audioBytes * 8_000_000L / part.durationUs
        Log.i("DirectStatus", "size=${w}x$h frames=${frames.size} durationUs=${part.durationUs} " +
            "target=${preset.targetBitrateBps} mean=$avg peak1s=$peak cap=${preset.maxBitrateBps} " +
            "avc=$profile/$level keys=$keys aacMean=$audioRate audio=$sound first=$soundStart last=$soundEnd")
        // Average is the hard gate (matches the old Quick Post encoder, which
        // WhatsApp accepts). Rolling 1s peak is logged above only: normal VBR
        // keyframe bursts cross the cap even at a correct mean.
        if (avg > preset.maxBitrateBps) throw BitrateCeilingExceeded(avg, preset.maxBitrateBps)
        if (sound) {
            // Start offset is real sync risk: keep ≤50 ms. End skew is AAC
            // priming/padding + Sonic flush tail (inaudible, timestamps exact,
            // old path shipped it): allow ≤120 ms.
            val startSkewMs = soundStart / 1000
            val endSkewMs = (soundEnd + 23_220 - part.durationUs) / 1000
            check(audioBytes > 0 && abs(soundStart) <= 50_000 &&
                abs(soundEnd + 23_220 - part.durationUs) <= 120_000) {
                "Audio/video boundary skew start ${startSkewMs} ms (max 50), end ${endSkewMs} ms (max 120)"
            }
        }
    } finally {
        reader.release()
    }
}

/** The unedited path still uses the foreground converter. Gate only the
 * newly offered rates, using the same mean video ceiling as Route B. */
internal fun checkQuickMean(file: File, cap: Int) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.path)
        val video = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
        }
        val durationUs = extractor.getTrackFormat(video).getLong(MediaFormat.KEY_DURATION)
        check(durationUs > 0L) { "Missing video duration" }
        extractor.selectTrack(video)
        var bytes = 0L
        while (extractor.sampleTrackIndex == video) {
            bytes += extractor.sampleSize
            if (!extractor.advance()) break
        }
        check(bytes > 0L) { "Empty video" }
        val mean = bytes * 8_000_000L / durationUs
        if (mean > cap) throw BitrateCeilingExceeded(mean, cap)
    } finally { extractor.release() }
}
