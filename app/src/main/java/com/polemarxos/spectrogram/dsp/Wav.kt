package com.polemarxos.spectrogram.dsp

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Mono sound: samples in -1..1. */
class Sound(val samples: FloatArray, val sampleRate: Int) {
    val seconds: Double get() = samples.size.toDouble() / sampleRate
}

object Wav {
    /** Writes mono 16-bit PCM WAV. */
    fun write(out: OutputStream, samples: FloatArray, sampleRate: Int) {
        out.write(header(samples.size * 2, sampleRate))
        val buf = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            if (buf.remaining() < 2) { out.write(buf.array(), 0, buf.position()); buf.clear() }
            buf.putShort(toPcm16(s))
        }
        out.write(buf.array(), 0, buf.position())
        out.flush() // callers may pass a buffered stream and close only the stream under it
    }

    fun toPcm16(s: Float): Short = (s * 32767f).let { Math.round(it).coerceIn(-32768, 32767) }.toShort()

    /** 44-byte header for mono 16-bit PCM with [dataBytes] bytes of samples. */
    fun header(dataBytes: Int, sampleRate: Int): ByteArray {
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + dataBytes); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1)
        b.putInt(sampleRate); b.putInt(sampleRate * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataBytes)
        return b.array()
    }

    /** Reads PCM (8/16/24/32-bit) or float WAV, mixed to mono. Returns null if it is not a WAV this can read. */
    fun read(bytes: ByteArray): Sound? {
        if (bytes.size < 12 || String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var tag = 0; var ch = 0; var rate = 0; var bits = 0
        var dataStart = -1; var dataLen = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val size = bb.getInt(pos + 4).toLong() and 0xffffffffL
            val body = pos + 8
            if (id == "fmt ") {
                tag = bb.getShort(body).toInt() and 0xffff
                ch = bb.getShort(body + 2).toInt()
                rate = bb.getInt(body + 4)
                bits = bb.getShort(body + 14).toInt()
                if (tag == 0xFFFE && size >= 26) tag = bb.getShort(body + 24).toInt() and 0xffff
            } else if (id == "data") {
                dataStart = body
                dataLen = minOf(size, (bytes.size - body).toLong()).toInt()
            }
            pos = (body + size + (size and 1)).coerceAtMost(bytes.size.toLong()).toInt()
            if (size == 0L && id != "data") pos = body
        }
        if (dataStart < 0 || ch < 1 || rate < 1) return null
        if (tag != 1 && tag != 3) return null
        val bps = bits / 8
        if (bps < 1) return null
        val frame = bps * ch
        val frames = dataLen / frame
        val out = FloatArray(frames)
        for (f in 0 until frames) {
            var acc = 0.0
            for (c in 0 until ch) {
                val i = dataStart + f * frame + c * bps
                acc += when {
                    tag == 3 && bits == 32 -> bb.getFloat(i).toDouble()
                    tag == 3 && bits == 64 -> bb.getDouble(i)
                    bits == 8 -> ((bytes[i].toInt() and 0xff) - 128) / 128.0
                    bits == 16 -> bb.getShort(i) / 32768.0
                    bits == 24 -> {
                        var v = (bytes[i].toInt() and 0xff) or ((bytes[i + 1].toInt() and 0xff) shl 8) or (bytes[i + 2].toInt() shl 16)
                        v = (v shl 8) shr 8
                        v / 8388608.0
                    }
                    bits == 32 -> bb.getInt(i) / 2147483648.0
                    else -> return null
                }
            }
            out[f] = (acc / ch).toFloat()
        }
        return Sound(out, rate)
    }
}
