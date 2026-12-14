package com.polemarxos.spectrogram.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/** Plays mono float samples; [position] (0..1) follows the playback for the play-head line. */
class Player {
    @Volatile var position = 0f; private set
    @Volatile var playing = false; private set
    private var thread: Thread? = null
    @Volatile private var stopFlag = false

    fun play(samples: FloatArray, rate: Int, onEnd: () -> Unit = {}) {
        stop()
        stopFlag = false
        playing = true
        position = 0f
        thread = Thread({
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(min, rate)).setTransferMode(AudioTrack.MODE_STREAM).build()
            try {
                track.play()
                var off = 0
                val chunk = rate / 20
                while (!stopFlag && off < samples.size) {
                    val n = minOf(chunk, samples.size - off)
                    val w = track.write(samples, off, n, AudioTrack.WRITE_BLOCKING)
                    if (w < 0) break
                    off += w
                    position = (track.playbackHeadPosition.toFloat() / samples.size).coerceIn(0f, 1f)
                }
                // Let the last buffer play out.
                while (!stopFlag && track.playbackHeadPosition < samples.size) {
                    position = (track.playbackHeadPosition.toFloat() / samples.size).coerceIn(0f, 1f)
                    Thread.sleep(20)
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) break
                }
            } catch (_: Exception) {
            } finally {
                try { track.stop() } catch (_: Exception) {}
                track.release()
                playing = false
                position = 0f
                if (!stopFlag) onEnd()
            }
        }, "player").apply { start() }
    }

    fun stop() {
        stopFlag = true
        thread?.join(500)
        thread = null
        playing = false
        position = 0f
    }
}
