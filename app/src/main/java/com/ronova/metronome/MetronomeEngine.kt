package com.ronova.metronome

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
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

    // 死之領域接力式動態變速 / 變拍號規則
    @Volatile var enableTempoRules: Boolean = false
    @Volatile var tempoRules: List<TempoChangeRule> = emptyList()

    var onTick: ((beatIndex: Int, subIndex: Int) -> Unit)? = null
    var onMeasureChange: ((measureNumber: Int, bpm: Int, beatsPerMeasure: Int, beatUnit: Int) -> Unit)? = null
    var onRuleProgress: ((activeRuleIndex: Int, measureInRule: Int, totalRules: Int) -> Unit)? = null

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

        // 允許系統錄屏 / 內錄擷取音訊（Android 10+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            attrsBuilder.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL)
        }

        // 回到穩定可播的約 125ms 緩衝區，不使用過大的 1 秒緩衝
        val bufferBytes = maxOf(minBuf * 2, sampleRate / 4)

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attrsBuilder.build())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            // 不設定 PERFORMANCE_MODE_LOW_LATENCY，改走系統混音器路徑，錄屏才能完整抓到聲音
            .setBufferSizeInBytes(bufferBytes)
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
            // 保留原本有效的暖機：先寫 500ms 靜音，讓第一拍不會被吞掉
            val warmupSamples = sampleRate * 500 / 1000
            writePcmBlocking(track, ShortArray(warmupSamples))

            var currentMeasure = 1
            var currentBeat = 0
            var currentSub = 0

            while (isRunning) {
                val loopBeats = beatsPerMeasure.coerceIn(1, 16)
                val loopSub = subdivision.coerceIn(1, 16)
                val bIdx = currentBeat % loopBeats
                val isMain = (currentSub == 0)

                val safeBpm = bpm.coerceIn(30, 300)
                // 每一個子拍/拍子的完整長度（樣本數）
                val stepSamples = (sampleRate * 60.0 / (safeBpm * loopSub))
                    .roundToInt()
                    .coerceAtLeast(1)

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

                // 【關鍵修復】每一拍都寫入「完整一拍長度」的 PCM：
                // 開頭放 Click，後面補滿靜音，讓音訊流永遠連續不斷流，
                // 系統錄屏就不會因為 AudioTrack 反覆下溢而漏拍、重疊或隨機沒聲。
                val stepBuffer = ShortArray(stepSamples)
                if (!muted) {
                    val clickPcm = generateClickPcm(freq, isMain, bIdx == 0 && isMain)
                    val copyLen = minOf(clickPcm.size, stepBuffer.size)
                    System.arraycopy(clickPcm, 0, stepBuffer, 0, copyLen)
                }

                onTick?.invoke(bIdx, currentSub)
                if (currentSub == 0 && currentBeat == 0) {
                    onMeasureChange?.invoke(currentMeasure, bpm, loopBeats, beatUnit)
                    onRuleProgress?.invoke(
                        if (initialRules.isEmpty()) -1 else ruleIndex,
                        measuresInCurrentRule,
                        initialRules.size
                    )
                }

                writePcmBlocking(track, stepBuffer)
                if (!isRunning) break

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
                                } else {
                                    rulesCompleted = true
                                }
                            }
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
}package com.ronova.metronome

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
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

    // 死之領域接力式動態變速 / 變拍號規則
    @Volatile var enableTempoRules: Boolean = false
    @Volatile var tempoRules: List<TempoChangeRule> = emptyList()

    var onTick: ((beatIndex: Int, subIndex: Int) -> Unit)? = null
    var onMeasureChange: ((measureNumber: Int, bpm: Int, beatsPerMeasure: Int, beatUnit: Int) -> Unit)? = null
    var onRuleProgress: ((activeRuleIndex: Int, measureInRule: Int, totalRules: Int) -> Unit)? = null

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

        // 允許系統錄屏 / 內錄擷取音訊（Android 10+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            attrsBuilder.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL)
        }

        // 回到穩定可播的約 125ms 緩衝區，不使用過大的 1 秒緩衝
        val bufferBytes = maxOf(minBuf * 2, sampleRate / 4)

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attrsBuilder.build())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            // 不設定 PERFORMANCE_MODE_LOW_LATENCY，改走系統混音器路徑，錄屏才能完整抓到聲音
            .setBufferSizeInBytes(bufferBytes)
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
            // 保留原本有效的暖機：先寫 500ms 靜音，讓第一拍不會被吞掉
            val warmupSamples = sampleRate * 500 / 1000
            writePcmBlocking(track, ShortArray(warmupSamples))

            var currentMeasure = 1
            var currentBeat = 0
            var currentSub = 0

            while (isRunning) {
                val loopBeats = beatsPerMeasure.coerceIn(1, 16)
                val loopSub = subdivision.coerceIn(1, 16)
                val bIdx = currentBeat % loopBeats
                val isMain = (currentSub == 0)

                val safeBpm = bpm.coerceIn(30, 300)
                // 每一個子拍/拍子的完整長度（樣本數）
                val stepSamples = (sampleRate * 60.0 / (safeBpm * loopSub))
                    .roundToInt()
                    .coerceAtLeast(1)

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

                // 【關鍵修復】每一拍都寫入「完整一拍長度」的 PCM：
                // 開頭放 Click，後面補滿靜音，讓音訊流永遠連續不斷流，
                // 系統錄屏就不會因為 AudioTrack 反覆下溢而漏拍、重疊或隨機沒聲。
                val stepBuffer = ShortArray(stepSamples)
                if (!muted) {
                    val clickPcm = generateClickPcm(freq, isMain, bIdx == 0 && isMain)
                    val copyLen = minOf(clickPcm.size, stepBuffer.size)
                    System.arraycopy(clickPcm, 0, stepBuffer, 0, copyLen)
                }

                onTick?.invoke(bIdx, currentSub)
                if (currentSub == 0 && currentBeat == 0) {
                    onMeasureChange?.invoke(currentMeasure, bpm, loopBeats, beatUnit)
                    onRuleProgress?.invoke(
                        if (initialRules.isEmpty()) -1 else ruleIndex,
                        measuresInCurrentRule,
                        initialRules.size
                    )
                }

                writePcmBlocking(track, stepBuffer)
                if (!isRunning) break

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
                                } else {
                                    rulesCompleted = true
                                }
                            }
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
