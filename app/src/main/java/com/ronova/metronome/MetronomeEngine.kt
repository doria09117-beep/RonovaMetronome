package com.ronova.metronome

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class MetronomeEngine {
    private val sampleRate = 44100
    private var audioTrack: AudioTrack? = null
    @Volatile private var isRunning = false
    private var workerThread: Thread? = null

    @Volatile var bpm: Int = 120
    @Volatile var beatsPerMeasure: Int = 4
    @Volatile var subdivision: Int = 1 // 1=四分, 2=八分, 3=三連音, 4=十六分
    @Volatile var beatFrequencies: FloatArray = floatArrayOf(1200f, 880f, 880f, 880f)
    @Volatile var beatMuted: BooleanArray = booleanArrayOf(false, false, false, false)

    var onTick: ((beatIndex: Int, subIndex: Int) -> Unit)? = null

    private fun ensureTrack() {
        if (audioTrack != null) return
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, sampleRate / 10))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun generateClickPcm(freqHz: Float, isMainBeat: Boolean, isFirstBeat: Boolean): ShortArray {
        val durationMs = if (isMainBeat) 42 else 26
        val numSamples = sampleRate * durationMs / 1000
        val buffer = ShortArray(numSamples)
        val volume = when {
            isFirstBeat && isMainBeat -> 0.95
            isMainBeat -> 0.72
            else -> 0.42
        }
        val decay = if (isMainBeat) 75.0 else 110.0
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            // 疊加一點高次諧波讓 click 更清脆
            val wave = sin(2.0 * PI * freqHz * t) + 0.35 * sin(2.0 * PI * freqHz * 2.1 * t)
            val env = exp(-decay * t)
            val sample = (wave * env * volume * Short.MAX_VALUE * 0.75).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buffer[i] = sample.toShort()
        }
        return buffer
    }

    fun start() {
        if (isRunning) return
        ensureTrack()
        isRunning = true
        audioTrack?.play()

        workerThread = Thread {
            var currentBeat = 0
            var currentSub = 0
            var nextTickNs = System.nanoTime()

            while (isRunning) {
                val safeBeats = beatsPerMeasure.coerceIn(1, 12)
                val safeSub = subdivision.coerceIn(1, 4)
                val bIdx = currentBeat % safeBeats
                val isMain = (currentSub == 0)

                val freq = beatFrequencies.getOrElse(bIdx) { if (bIdx == 0) 1200f else 880f }
                val muted = beatMuted.getOrElse(bIdx) { false }

                onTick?.invoke(bIdx, currentSub)

                val stepDurationNs = (60_000_000_000.0 / (bpm.coerceIn(30, 300) * safeSub)).toLong()
                val clickPcm = if (!muted) {
                    val actualFreq = if (isMain) freq else (freq * 0.82f).coerceIn(220f, 3000f)
                    generateClickPcm(actualFreq, isMain, bIdx == 0)
                } else {
                    ShortArray(0)
                }

                if (clickPcm.isNotEmpty()) {
                    audioTrack?.write(clickPcm, 0, clickPcm.size)
                }

                // 精準等待到下一拍
                nextTickNs += stepDurationNs
                while (isRunning) {
                    val remainNs = nextTickNs - System.nanoTime()
                    if (remainNs <= 0L) break
                    if (remainNs > 2_000_000L) {
                        Thread.sleep(remainNs / 1_000_000L - 1)
                    } else {
                        Thread.yield()
                    }
                }

                currentSub++
                if (currentSub >= safeSub) {
                    currentSub = 0
                    currentBeat = (currentBeat + 1) % safeBeats
                }
            }
        }.apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun stop() {
        isRunning = false
        workerThread?.join(300)
        workerThread = null
        audioTrack?.pause()
        audioTrack?.flush()
    }

    fun release() {
        stop()
        audioTrack?.release()
        audioTrack = null
    }
}
