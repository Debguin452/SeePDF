package io.github.debguin452.seepdf

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

class PaperSound(enabled: Boolean) {
    @Volatile private var level = 0f
    @Volatile private var hit = 0f
    @Volatile private var running = enabled
    private val rate = 22050
    private var track: AudioTrack? = null
    private var thread: Thread? = null

    init {
        if (enabled) start()
    }

    fun drive(speed: Float) {
        level = min(1f, speed / 2.5f)
    }

    fun thud(strength: Float) {
        hit = strength.coerceIn(0.3f, 1f)
    }

    fun release() {
        running = false
        val audio = track
        val worker = thread
        Thread {
            worker?.join(300)
            audio?.release()
        }.start()
    }

    private fun start() {
        val chunk = rate / 50
        val audio = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setBufferSizeInBytes(chunk * 16)
                .build()
        }.getOrNull()
        if (audio == null) {
            running = false
            return
        }
        track = audio
        audio.play()
        thread = Thread { loop(audio, chunk) }.apply {
            isDaemon = true
            start()
        }
    }

    private fun loop(audio: AudioTrack, chunk: Int) {
        val out = FloatArray(chunk)
        val attack = 1f - exp(-1f / (0.012f * rate))
        val fall = 1f - exp(-1f / (0.09f * rate))
        var seed = 22222222
        var gain = 0f
        var high = 0f
        var low = 0f
        var crackle = 0f
        var phase = 0f
        var env = 0f
        var idle = 0
        while (running) {
            val target = level
            if (hit > 0f) {
                env = hit
                hit = 0f
            }
            if (target < 0.01f && gain < 0.001f && env < 0.001f) {
                if (++idle > 3) {
                    runCatching { Thread.sleep(20) }
                    continue
                }
            } else idle = 0
            val bright = 0.1f + 0.32f * target
            for (i in 0 until chunk) {
                seed = seed xor (seed shl 13)
                seed = seed xor (seed ushr 17)
                seed = seed xor (seed shl 5)
                val noise = seed / 2147483648f
                gain += (target - gain) * (if (target > gain) attack else fall)
                high += bright * (noise - high)
                low += bright * 0.14f * (noise - low)
                if ((seed ushr 9 and 1023) == 0 && target > 0.05f) crackle = 1f
                crackle *= 0.96f
                env *= 0.99924f
                phase += (2 * PI * 58 / rate).toFloat()
                val rustle = (high - low) * gain * 1.7f + noise * crackle * gain * 0.3f
                val thump = sin(phase) * env * env * 0.55f + low * env * 0.6f
                out[i] = tanh((rustle + thump) * 0.9f) * 0.6f
            }
            audio.write(out, 0, chunk, AudioTrack.WRITE_BLOCKING)
        }
        runCatching { audio.stop() }
    }
}
