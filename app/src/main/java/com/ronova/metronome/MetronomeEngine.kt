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
    val durationMeasures: Int,        // 接力段長度：此規則持續跑幾個小節後才交棒給下一條（>= 1）
    val bpmDelta: Int? = null,        // 可疊加 BPM 變化量（例如 +20、-15），null 表示不改 BPM
    val beatsPerMeasure: Int? = null, // 拍號分子（例如 6/8 的 6），null 表示不改拍號
    val beatUnit: Int? = null         // 拍號分母（例如 6/8 的 8），null 表示不改拍號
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

    // v1.2：死之領域接力式動態變速 / 變拍號規則（先完成 A 再接續 B；跑完停留在最後一段）
    @Volatile var enableTempoRules: Boolean = false
    @Volatile var tempoRules: List<TempoChangeRule> = emptyList()

    var onTick: ((beatIndex: Int, subIndex: Int) -> Unit)? = null
    var onMeasureChange: ((measureNumber: Int, bpm: Int, beatsPerMeasure: Int, beatUnit: Int) -> Unit)? = null
    var onRuleProgress: ((activeRuleIndex: Int, measureInRule: Int, totalRules: Int) -> Unit)? = null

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

        // 【修復錄屏丟拍】明確允許系統 / 錄屏捕獲音訊
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            attrsBuilder.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL)
        }

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attrsBuilder.build())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            // 【修復錄屏丟拍】不使用 PERFORMANCE_MODE_LOW_LATENCY，
            // 改走系統混音器路徑，避免錄屏擷取時漏掉第 2、4 拍或重疊。
            .setBufferSizeInBytes(maxOf(minBuf * 2, sampleRate / 4))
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
            // 【保留第一拍暖機】AudioTrack 啟動初期有初始化延遲，
            // 先寫一段暖機靜音擋過去，避免第一拍被吞掉。
            val warmupMs = 500
            val warmupSamples = sampleRate * warmupMs / 1000
            val warmup = ShortArray(warmupSamples)
            track.write(warmup, 0, warmupSamples, AudioTrack.WRITE_BLOCKING)

            // 等硬體把緩衝區內的暖機靜音播完，讓第一拍寫入後能立即被播放
            val bufferFrames = track.bufferSizeInFrames.toLong()
            val bufferMs = (bufferFrames * 1000L / sampleRate).coerceAtLeast(0L)
            if (bufferMs > 0L) {
                Thread.sleep(bufferMs)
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
                if (clickPcm.isNotEmpty()) {
                    track.write(clickPcm, 0, clickPcm.size, AudioTrack.WRITE_BLOCKING)
                }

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
