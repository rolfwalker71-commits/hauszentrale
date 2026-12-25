package ch.rolfwalker.hauszentrale.home

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * A picture as a silent video. A Hub puts its clock or photos over a picture after a while, but not over something that
 * plays. Only one short group of frames is encoded; it is written to the file again and again until the length is reached.
 */
internal object StillVideo {
    private const val GROUP = 40
    private const val FPS = 2
    private class Frame(val data: ByteArray, val key: Boolean)

    /** Width and height must be multiples of 16. */
    fun mp4(src: Bitmap, w: Int, h: Int, seconds: Int, tmp: File): ByteArray {
        val (format, frames) = encode(src, w, h)
        check(frames.isNotEmpty() && frames[0].key) { "kein Schlüsselbild" }
        try {
            val mux = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val track = mux.addTrack(format); mux.start()
                val info = MediaCodec.BufferInfo()
                var n = 0
                while (n < seconds * FPS) for (f in frames) {
                    info.set(0, f.data.size, n++ * 1_000_000L / FPS, if (f.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    mux.writeSampleData(track, ByteBuffer.wrap(f.data), info)
                }
                mux.stop()
            } finally { mux.release() }
            return tmp.readBytes()
        } finally { tmp.delete() }
    }

    private fun encode(src: Bitmap, w: Int, h: Int): Pair<MediaFormat, List<Frame>> {
        val yuv = yuv(src, w, h)
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000); setInteger(MediaFormat.KEY_FRAME_RATE, 10); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 60)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709); setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        // the software encoder first: it behaves the same on every device and leaves the TV's video hardware alone
        val soft = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { it.isEncoder && it.isSoftwareOnly && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes }
        val c = if (soft != null) MediaCodec.createByCodecName(soft.name) else MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); c.start()
            val out = ArrayList<Frame>(); var format: MediaFormat? = null
            val info = MediaCodec.BufferInfo(); var sent = 0; val until = System.currentTimeMillis() + 30_000
            while (true) {
                check(System.currentTimeMillis() < until) { "Encoder zu langsam" }
                if (sent <= GROUP) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        if (sent < GROUP) { fill(c.getInputImage(i) ?: error("kein Eingabebild"), yuv, w, h); c.queueInputBuffer(i, 0, w * h * 3 / 2, sent * 100_000L, 0) }
                        else c.queueInputBuffer(i, 0, 0, sent * 100_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        sent++
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = c.outputFormat
                else if (o >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val b = c.getOutputBuffer(o)!!; b.position(info.offset); b.limit(info.offset + info.size)
                        out += Frame(ByteArray(info.size).also { b.get(it) }, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return (format ?: error("kein Format")) to out
        } finally { runCatching { c.stop() }; c.release() }
    }

    private fun fill(img: android.media.Image, yuv: Array<ByteArray>, w: Int, h: Int) = img.planes.forEachIndexed { i, p ->
        val pw = if (i == 0) w else w / 2; val ph = if (i == 0) h else h / 2; val b = p.buffer; val src = yuv[i]
        for (y in 0 until ph) {
            if (p.pixelStride == 1) { b.position(y * p.rowStride); b.put(src, y * pw, pw) }
            else for (x in 0 until pw) b.put(y * p.rowStride + x * p.pixelStride, src[y * pw + x])
        }
    }

    /** BT.709, limited range, 4:2:0. */
    private fun yuv(src: Bitmap, w: Int, h: Int): Array<ByteArray> {
        val s = if (src.width == w && src.height == h) src else Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h)
        val y = ByteArray(w * h); val u = ByteArray(w * h / 4); val v = ByteArray(w * h / 4)
        for (i in px.indices) { val p = px[i]; y[i] = (16.5f + 0.1826f * (p shr 16 and 255) + 0.6142f * (p shr 8 and 255) + 0.0620f * (p and 255)).toInt().toByte() }
        for (j in 0 until h / 2) for (i in 0 until w / 2) {
            var r = 0; var g = 0; var b = 0
            for (k in 0..3) { val p = px[(j * 2 + (k shr 1)) * w + i * 2 + (k and 1)]; r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255 }
            val n = j * w / 2 + i
            u[n] = (128.5f + (-0.1006f * r - 0.3386f * g + 0.4392f * b) / 4).toInt().toByte()
            v[n] = (128.5f + (0.4392f * r - 0.3989f * g - 0.0403f * b) / 4).toInt().toByte()
        }
        return arrayOf(y, u, v)
    }
}
