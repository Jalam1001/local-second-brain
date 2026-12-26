package io.github.jalam1001.lsb.app

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.nio.ByteOrder

/**
 * Sound and video frames for WeMM (v0.4.0), read with Android's own decoders where Tencent's runner calls the FFmpeg
 * program: the sound as mono float samples at the file's own rate (the mean of its channels), and the frames that the
 * native code picks, at the video's own size and turned the way the video is shown.
 */
object AndroidMediaDecode {
    class Pcm(val samples: FloatArray, val rate: Int)
    class Frames(val rgb: Array<ByteArray>, val width: Int, val height: Int, val indices: LongArray, val fps: Double)

    /** The first [maxSeconds] of the first sound track; null when the file has none or it cannot be decoded. */
    fun pcm(location: String, maxSeconds: Double): Pcm? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(location)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = fmt.containsKey(MediaFormat.KEY_PCM_ENCODING) && fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(fmt, null, null, 0)
            c.start()
            var out = FloatArray(1 shl 16)
            var n = 0
            var inputDone = false
            val info = MediaCodec.BufferInfo()
            fun limit() = (maxSeconds * rate).toLong()
            while (n < limit()) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = c.getInputBuffer(i)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { c.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buf = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val frames = if (floatPcm) info.size / 4 / channels else info.size / 2 / channels
                    if (n + frames > out.size) out = out.copyOf(maxOf(out.size * 2, n + frames))
                    if (floatPcm) {
                        val fb = buf.asFloatBuffer()
                        for (k in 0 until frames) { var s = 0f; for (ch in 0 until channels) s += fb.get(); out[n++] = s / channels }
                    } else {
                        val sb = buf.asShortBuffer()
                        for (k in 0 until frames) { var s = 0f; for (ch in 0 until channels) s += sb.get() / 32768f; out[n++] = s / channels }
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            if (n == 0 || rate <= 0) return null
            return Pcm(out.copyOf(minOf(n.toLong(), limit()).toInt()), rate)
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }
            ex.release()
        }
    }

    /** The frames [pick] chooses from the frame count and rate; null when the video cannot be read. */
    fun frames(location: String, pick: (total: Long, fps: Double) -> LongArray): Frames? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(location)
            val total = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull() ?: return null
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            if (total < 2 || ms <= 0) return null
            val fps = total * 1000.0 / ms
            val rotation = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val idx = pick(total, fps)
            if (idx.isEmpty()) return null
            val rgb = ArrayList<ByteArray>(idx.size)
            var w = 0; var h = 0
            val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
            for ((k, i) in idx.withIndex()) {
                if (k > 0 && i == idx[k - 1]) { rgb += rgb.last(); continue }
                var b = r.getFrameAtIndex(i.toInt(), params) ?: return null
                if (rotation != 0) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rotation.toFloat()) }, false)
                if (k == 0) { w = b.width; h = b.height } else if (b.width != w || b.height != h) return null
                val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h); b.recycle()
                val bytes = ByteArray(w * h * 3); var j = 0
                for (p in px) { bytes[j++] = (p shr 16).toByte(); bytes[j++] = (p shr 8).toByte(); bytes[j++] = p.toByte() }
                rgb += bytes
            }
            return Frames(rgb.toTypedArray(), w, h, idx, fps)
        } catch (e: Exception) {
            return null
        } catch (e: OutOfMemoryError) {
            return null
        } finally {
            r.release()
        }
    }
}
