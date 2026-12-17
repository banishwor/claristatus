package com.claristatus.app.music

import android.media.*
import kotlinx.coroutines.*
import java.nio.ByteOrder
import kotlin.math.*

internal fun startAfterDrag(initial: Long, pixels: Float, width: Int, length: Long, max: Long) =
    (initial - pixels.toDouble() * length / (.4 * width.coerceAtLeast(1))).roundToLong().coerceIn(0L,max)

// Decode only to peak buckets, never to a second media file or a whole-song PCM buffer.
internal suspend fun decodePeaks(song: Ready): FloatArray = withContext(Dispatchers.IO) {
    val peaks = FloatArray((song.ms / 35).coerceIn(128L, 18000L).toInt())
    val src = MediaExtractor()
    try {
        src.setDataSource(song.file.path)
        val track = (0 until src.trackCount).first {
            src.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        src.selectTrack(track)
        val format = src.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            codec.configure(format,null,null,0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var ended = false
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var idle = 0
            while (true) {
                ensureActive()
                if (!ended) {
                    val i = codec.dequeueInputBuffer(5000)
                    if (i >= 0) {
                        val count = src.readSampleData(checkNotNull(codec.getInputBuffer(i)),0)
                        ended = count < 0
                        codec.queueInputBuffer(i,0,maxOf(count,0),maxOf(0L,src.sampleTime),
                            if (ended) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (!ended) src.advance()
                    }
                }
                val i = codec.dequeueOutputBuffer(info,5000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                }
                if (i < 0) { check(++idle < 500); continue }
                idle = 0
                try {
                    if (info.size > 0) {
                        val data = checkNotNull(codec.getOutputBuffer(i)).order(ByteOrder.nativeOrder())
                        val bucket = (info.presentationTimeUs.toDouble()*peaks.size/(song.ms*1000)).toInt().coerceIn(peaks.indices)
                        var peak = peaks[bucket]
                        while (data.remaining() >= 4) {
                            val sample = when (encoding) {
                                AudioFormat.ENCODING_PCM_FLOAT -> data.float
                                AudioFormat.ENCODING_PCM_16BIT -> data.short/32768f
                                else -> error("Unsupported PCM")
                            }
                            peak = max(peak,abs(sample))
                        }
                        peaks[bucket] = peak
                    }
                } finally { codec.releaseOutputBuffer(i,false) }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { codec.release() }
    } finally { src.release() }
    peaks
}
