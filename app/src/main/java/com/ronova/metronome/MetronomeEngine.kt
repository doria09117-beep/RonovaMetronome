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
    @Volatile var beatUnit: Int = 4
    @Volatile var subdivision: Int = 1
    @Volatile var subPitchHz: Float = 740f
    @Volatile var subMuted: Boolean = false
    @Volatile var beatFrequencies: FloatArray = FloatArray(16) { if (it == 0) 1200f else 880f }
    @Volatile var beatMuted: BooleanArray = BooleanArray(16) { false }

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
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(maxOf(minBuf, sampleRate / 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun generateClickPcm(freqHz: Float, isMainBeat: Boolean, isFirstBeat: Boolean): ShortArray {
        val durationMs = if (isMainBeat) 42 else 24
        val numSamples = (sampleRate * durationMs / 1000).coerceAtLeast(1)
        val buffer = ShortArray(numSamples)
        val volume = when {
            isFirstBeat && isMainBeat -> 0.95
            isMainBeat -> 0.72
            else -> 0.45
        }
        val decay = if (isMainBeat) 75.0 else 115.0
        val safeFreq = freqHz.coerceIn(60f, 4000f)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            val wave = sin(2.0 * PI * safeFreq * t) + 0.35 * sin(2.0 * PI * safeFreq * 2.1 * t)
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
        val track = audioTrack ?: return

        isRunning = true

        // 暖機靜音 + 預寫第一拍，再啟動播放，避免首拍被硬體吃掉
        val warmupSilence = ShortArray(sampleRate * 8 / 1000)
        track.write(warmupSilence, 0, warmupSilence.size, AudioTrack.WRITE_BLOCKING)

        val firstFreq = beatFrequencies.getOrElse(0) { 1200f }
        val firstMuted = beatMuted.getOrElse(0) { false }
        val firstPcm = if (!firstMuted) generateClickPcm(firstFreq, isMainBeat = true, isFirstBeat = true) else ShortArray(0)
        if (firstPcm.isNotEmpty()) {
            track.write(firstPcm, 0, firstPcm.size, AudioTrack.WRITE_BLOCKING)
        }
        track.play()

        workerThread = Thread {
            val safeBeats = beatsPerMeasure.coerceIn(1, 16)
            val safeSub = subdivision.coerceIn(1, 16)
            var currentBeat = 0
            var currentSub = 0
            var nextTickNs = System.nanoTime()

            onTick?.invoke(0, 0)
            val firstStepNs = (60_000_000_000.0 / (bpm.coerceIn(30, 300) * safeSub)).toLong()
            nextTickNs += firstStepNs

            currentSub++
            if (currentSub >= safeSub) {
                currentSub = 0
                currentBeat = (currentBeat + 1) % safeBeats
            }

            while (isRunning) {
                val loopBeats = beatsPerMeasure.coerceIn(1, 16)
                val loopSub = subdivision.coerceIn(1, 16)
                val bIdx = currentBeat % loopBeats
                val isMain = (currentSub == 0)

                val freq = if (isMain) {
                    beatFrequencies.getOrElse(bIdx) { if (bIdx == 0) 1200f else 880f }
                } else {
                    subPitchHz
                }
                val muted = if (isMain) {
                    beatMuted.getOrElse(bIdx) { false }
                } else {
                    subMuted || beatMuted.getOrElse(bIdx) { false }
                }

                while (isRunning) {
                    val remainNs = nextTickNs - System.nanoTime()
                    if (remainNs <= 0L) break
                    if (remainNs > 2_000_000L) {
                        Thread.sleep(remainNs / 1_000_000L - 1)
                    } else {
                        Thread.yield()
                    }
                }
                if (!isRunning) break

                onTick?.invoke(bIdx, currentSub)

                val clickPcm = if (!muted) {
                    generateClickPcm(freq, isMain, bIdx == 0)
                } else {
                    ShortArray(0)
                }
                if (clickPcm.isNotEmpty()) {
                    track.write(clickPcm, 0, clickPcm.size, AudioTrack.WRITE_BLOCKING)
                }

                val stepDurationNs = (60_000_000_000.0 / (bpm.coerceIn(30, 300) * loopSub)).toLong()
                nextTickNs += stepDurationNs

                currentSub++
                if (currentSub >= loopSub) {
                    currentSub = 0
                    currentBeat = (currentBeat + 1) % loopBeats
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
