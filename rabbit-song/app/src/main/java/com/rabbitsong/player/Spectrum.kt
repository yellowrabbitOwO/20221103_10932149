package com.rabbitsong.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 直接從播放器取得 PCM 做頻譜分析，因此不需要麥克風權限。
 * PCM 會比喇叭早幾百毫秒到達，所以每格頻譜都記下媒體時間，畫面再依播放時鐘取用。
 */
@OptIn(UnstableApi::class)
object Spectrum : TeeAudioProcessor.AudioBufferSink {
    const val BANDS = 40
    private const val N = 1024
    private const val RING = 256

    private val frames = Array(RING) { FloatArray(BANDS) }
    private val times = LongArray(RING) { -1 }
    private var write = 0
    private val lock = Any()

    private var sampleRate = 44100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private val samples = FloatArray(N)
    private var filled = 0
    private var framesSeen = 0L

    // 自上次 flush 起，喇叭已播出的媒體時間
    private var played = 0.0
    private var playing = false
    private var speed = 1f
    private var mark = 0L

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) = synchronized(lock) {
        if (sampleRateHz > 0) sampleRate = sampleRateHz
        if (channelCount > 0) channels = channelCount
        this.encoding = encoding
        filled = 0
        framesSeen = 0
        times.fill(-1)
        played = 0.0
        mark = SystemClock.elapsedRealtime()
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (encoding != C.ENCODING_PCM_16BIT) return
        val pcm = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        while (pcm.remaining() >= channels) {
            var sum = 0f
            repeat(channels) { sum += pcm.get() }
            samples[filled++] = sum / channels / 32768f
            framesSeen++
            if (filled == N) {
                filled = 0
                val bands = analyze(samples, sampleRate)
                synchronized(lock) {
                    bands.copyInto(frames[write])
                    times[write] = framesSeen * 1000 / sampleRate
                    write = (write + 1) % RING
                }
            }
        }
    }

    fun setPlaying(isPlaying: Boolean, speed: Float) = synchronized(lock) {
        settle()
        playing = isPlaying
        this.speed = speed
    }

    private fun settle() {
        val now = SystemClock.elapsedRealtime()
        if (playing) played += (now - mark) * speed.toDouble()
        mark = now
    }

    /** 把此刻正在播出的頻譜寫進 [out]；暫停或沒有資料時全部歸零。 */
    fun read(out: FloatArray) = synchronized(lock) {
        settle()
        var best = -1
        if (playing) for (i in 0 until RING) {
            if (times[i] >= 0 && times[i] <= played && (best < 0 || times[i] > times[best])) best = i
        }
        if (best < 0) out.fill(0f) else frames[best].copyInto(out)
    }

    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }

    /** 回傳 40 Hz 到 16 kHz、對數分布的音量（0 到 1）。 */
    fun analyze(input: FloatArray, sampleRate: Int): FloatArray {
        val re = FloatArray(N) { input[it] * window[it] }
        val im = FloatArray(N)
        fft(re, im)
        val top = minOf(16_000.0, sampleRate / 2.0)
        fun edge(b: Int) = 40.0 * (top / 40.0).pow(b.toDouble() / BANDS) * N / sampleRate
        return FloatArray(BANDS) { b ->
            val from = edge(b).toInt().coerceIn(1, N / 2 - 1)
            val to = edge(b + 1).toInt().coerceIn(from, N / 2 - 1)
            var peak = 0f
            for (k in from..to) peak = maxOf(peak, sqrt(re[k] * re[k] + im[k] * im[k]))
            val db = 20 * log10(peak / (N / 4) + 1e-7f)
            // 高頻能量天生較低，稍微補償讓右側也看得到動態
            ((db + 62 + b * 0.35f) / 62f).coerceIn(0f, 1f)
        }
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until N) {
            var bit = N shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= N) {
            val ang = -2 * PI / len
            for (k in 0 until len / 2) {
                val wr = cos(ang * k).toFloat()
                val wi = sin(ang * k).toFloat()
                var i = k
                while (i < N) {
                    val h = i + len / 2
                    val xr = re[h] * wr - im[h] * wi
                    val xi = re[h] * wi + im[h] * wr
                    re[h] = re[i] - xr; im[h] = im[i] - xi
                    re[i] += xr; im[i] += xi
                    i += len
                }
            }
            len = len shl 1
        }
    }
}
