package com.ronova.metronome

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

data class TempoChangeRule(
    val id: String,
    val durationMeasures: Int,
    val bpmDelta: Int? = null,
    val beatsPerMeasure: Int? = null,
    val beatUnit: Int? = null
)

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

    @Volatile var enableTempoRules: Boolean = false
    @Volatile var tempoRules: List<TempoChangeRule> = emptyList()

    var onTick: ((beatIndex: Int, subIndex: Int) -> Unit)? = null
    var onMeasureChange: ((measureNumber: Int, bpm: Int, beatsPerMeasure: Int, beatUnit: Int) -> Unit)? = null
    var onRuleProgress: ((activeRuleIndex: Int, measureInRule: Int, totalRules: Int) -> Unit)? = null

    // 强制把完整 PCM 数据写入缓冲，避免只写了一半就返回造成丢帧
    private fun writePcmBlocking(track: AudioTrack, data: ShortArray) {
        if (data.isEmpty()) return
        var offset = 0
        while (offset < data.size && isRunning) {
            val written = track.write(data, offset, data.size - offset, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            offset += written
        }
    }

    private fun ensureTrack() {
        if (audioTrack != null) return
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        val attrsBuilder = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            attrsBuilder.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL)
        }

        // 缓冲区放大到约 1 秒，抵御录屏混音抓流时的线程调度抖动
        val customBufBytes = maxOf(minBuf * 4, sampleRate * 2)

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attrsBuilder.build())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(customBufBytes)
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

    private fun applyRule(rule: TempoChangeRule) {
        rule.bpmDelta?.let { delta ->
            bpm = (bpm + delta).coerceIn(30, 300)
        }
        if (rule.beatsPerMeasure != null && rule.beatUnit != null) {
            beatsPerMeasure = rule.beatsPerMeasure.coerceIn(1, 16)
            beatUnit = rule.beatUnit
        } else {
            rule.beatsPerMeasure?.let { beatsPerMeasure = it.coerceIn(1, 16) }
            rule.beatUnit?.let { beatUnit = it }
        }
    }

    fun start() {
        if (isRunning) return
        ensureTrack()
        val track = audioTrack ?: return

        isRunning = true

        val initialRules = if (enableTempoRules) tempoRules else emptyList()
        var ruleIndex = 0
        var measuresInCurrentRule = 0
        var rulesCompleted = initialRules.isEmpty()

        if (enableTempoRules && initialRules.isNotEmpty()) {
            applyRule(initialRules[0])
            measuresInCurrentRule = 1
        }

        track.play()

        workerThread = Thread {
            // 先写入 500ms 暖机静音，渡过 AudioTrack 启动初期的静默/丢帧窗口
            val warmupMs = 500
            val warmupSamples = sampleRate * warmupMs / 1000
            writePcmBlocking(track, ShortArray(warmupSamples))

            // 等待缓冲内暖机静音消费一部分，确保第一拍紧跟在静音后播出
            val bufferFrames = track.bufferSizeInFrames.toLong()
            val bufferMs = (bufferFrames * 1000L / sampleRate).coerceAtLeast(0L)
            if (bufferMs > 0L) {
                Thread.sleep((bufferMs / 2).coerceAtMost(300L))
            }

            val startNs = System.nanoTime()
            var nextTickNs = startNs

            val safeBeats = beatsPerMeasure.coerceIn(1, 16)
            val safeSub = subdivision.coerceIn(1, 16)
            var currentMeasure = 1
            var currentBeat = 0
            var currentSub = 0
            var firstTick = true

            while (isRunning) {
                val loopBeats = beatsPerMeasure.coerceIn(1, 16)
                val loopSub = subdivision.coerceIn(1, 16)
                val bIdx = currentBeat % loopBeats
                val isMain = (currentSub == 0)

                if (!firstTick) {
                    while (isRunning) {
                        val remainNs = nextTickNs - System.nanoTime()
                        if (remainNs <= 0L) break
                        if (remainNs > 2_000_000L) {
                            Thread.sleep(remainNs / 1_000_000L - 1)
                        } else {
                            Thread.yield()
                        }
                    }
                }
                firstTick = false
                if (!isRunning) break

                onTick?.invoke(bIdx, currentSub)
                if (currentSub == 0 && currentBeat == 0) {
                    onMeasureChange?.invoke(currentMeasure, bpm, loopBeats, beatUnit)
                    onRuleProgress?.invoke(
                        if (initialRules.isEmpty()) -1 else ruleIndex,
                        measuresInCurrentRule,
                        initialRules.size
                    )
                }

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
                val clickPcm = if (!muted) {
                    generateClickPcm(freq, isMain, bIdx == 0 && isMain)
                } else {
                    ShortArray(0)
                }
                writePcmBlocking(track, clickPcm)

                val stepDurationNs = (60_000_000_000.0 / (bpm.coerceIn(30, 300) * loopSub)).toLong()
                nextTickNs += stepDurationNs

                currentSub++
                if (currentSub >= loopSub) {
                    currentSub = 0
                    currentBeat++
                    if (currentBeat >= loopBeats) {
                        currentBeat = 0
                        currentMeasure++

                        val snapshotRules = if (enableTempoRules) tempoRules else emptyList()
                        if (enableTempoRules && snapshotRules.isNotEmpty() && !rulesCompleted) {
                            val activeIndex = ruleIndex.coerceIn(0, snapshotRules.lastIndex)
                            val activeRule = snapshotRules[activeIndex]
                            val targetDuration = activeRule.durationMeasures.coerceAtLeast(1)

                            if (measuresInCurrentRule < targetDuration) {
                                measuresInCurrentRule++
                            } else {
                                if (activeIndex + 1 < snapshotRules.size) {
                                    ruleIndex = activeIndex + 1
                                    measuresInCurrentRule = 1
                                    applyRule(snapshotRules[ruleIndex])
                                    onMeasureChange?.invoke(currentMeasure, bpm, beatsPerMeasure, beatUnit)
                                } else {
                                    rulesCompleted = true
                                }
                            }
                            onRuleProgress?.invoke(ruleIndex, measuresInCurrentRule, snapshotRules.size)
                        }
                    }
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
