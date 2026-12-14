package com.polemarxos.spectrogram.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.polemarxos.spectrogram.dsp.Sound
import com.polemarxos.spectrogram.dsp.Wav
import java.nio.ByteOrder

/** Opens any audio file Android can decode (MP3, M4A/AAC, OGG, Opus, FLAC, WAV, AMR…) as mono samples. */
object Decoder {
    const val MAX_SECONDS = 20 * 60

    fun decode(context: Context, uri: Uri, cancelled: () -> Boolean = { false }): Sound {
        // Plain WAV (also 24-bit and float, which MediaCodec may not read) is parsed directly.
        context.contentResolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(12)
            var got = 0
            while (got < 12) { val r = input.read(head, got, 12 - got); if (r < 0) break; got += r }
            if (got == 12 && String(head, 0, 4) == "RIFF" && String(head, 8, 4) == "WAVE") {
                val all = head + input.readBytes()
                Wav.read(all)?.let { return it }
            }
        }
        return decodeWithCodec(context, uri, cancelled)
    }

    private fun decodeWithCodec(context: Context, uri: Uri, cancelled: () -> Boolean): Sound {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("This file has no sound track.")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(fmt, null, null, 0)
                codec.start()
                var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var floatPcm = false
                var out = FloatArray(1 shl 20)
                var count = 0
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                while (true) {
                    if (cancelled()) throw com.polemarxos.spectrogram.dsp.CancelledException()
                    if (!inputDone) {
                        val ii = codec.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            val buf = codec.getInputBuffer(ii)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val oi = codec.dequeueOutputBuffer(info, 10_000)
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val of = codec.outputFormat
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (oi >= 0) {
                        val buf = codec.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val frames = if (floatPcm) info.size / 4 / channels else info.size / 2 / channels
                        if (count + frames > out.size) out = out.copyOf(maxOf(out.size * 2, count + frames))
                        for (f in 0 until frames) {
                            var acc = 0f
                            for (c in 0 until channels) acc += if (floatPcm) buf.float else buf.short / 32768f
                            out[count++] = acc / channels
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (count > MAX_SECONDS.toLong() * rate) break
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
                if (count == 0) throw IllegalArgumentException("No sound could be read from this file.")
                return Sound(out.copyOf(count), rate)
            } finally {
                try { codec.stop() } catch (_: Exception) {}
                codec.release()
            }
        } finally {
            ex.release()
        }
    }
}
