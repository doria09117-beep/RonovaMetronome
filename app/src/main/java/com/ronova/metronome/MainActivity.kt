package com.ronova.metronome

import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val ObsidianBg = Color(0xFF0B0A0F)
private val SurfaceDark = Color(0xFF15121B)
private val CrimsonMain = Color(0xFFC82333)
private val CrimsonGlow = Color(0xFFFF3B4E)
private val GoldMuted = Color(0xFFC9A66B)
private val TextPrimary = Color(0xFFF3EFEA)
private val TextSub = Color(0xFF9C928E)

// 若你的 res/raw 裡有實際語音檔，把對應 R.raw.xxx 放進這裡
private val RONOVA_VOICE_RES_IDS: List<Int> = listOf(
    R.raw.vo_ronova_1,
    R.raw.vo_ronova_2,
    R.raw.vo_ronova_3,
    R.raw.vo_ronova_4,
    R.raw.vo_ronova_5
)

data class TimeSignatureOption(val label: String, val beats: Int, val unit: Int)
data class NoteOption(val label: String, val multiplier: Int)

private val TIME_SIGNATURES = listOf(
    TimeSignatureOption("2/4", 2, 4),
    TimeSignatureOption("3/4", 3, 4),
    TimeSignatureOption("4/4", 4, 4),
    TimeSignatureOption("5/4", 5, 4),
    TimeSignatureOption("6/4", 6, 4),
    TimeSignatureOption("7/4", 7, 4),
    TimeSignatureOption("2/2", 2, 2),
    TimeSignatureOption("3/2", 3, 2),
    TimeSignatureOption("4/2", 4, 2),
    TimeSignatureOption("3/8", 3, 8),
    TimeSignatureOption("5/8", 5, 8),
    TimeSignatureOption("6/8", 6, 8),
    TimeSignatureOption("7/8", 7, 8),
    TimeSignatureOption("9/8", 9, 8),
    TimeSignatureOption("10/8", 10, 8),
    TimeSignatureOption("11/8", 11, 8),
    TimeSignatureOption("12/8", 12, 8),
    TimeSignatureOption("4/5", 4, 5),
    TimeSignatureOption("5/16", 5, 16),
    TimeSignatureOption("7/16", 7, 16)
)

private val NOTE_OPTIONS = listOf(
    NoteOption("全/1拍", 1),
    NoteOption("四分", 1),
    NoteOption("八分", 2),
    NoteOption("三連音", 3),
    NoteOption("十六分", 4),
    NoteOption("五連音", 5),
    NoteOption("六連音", 6),
    NoteOption("七連音", 7),
    NoteOption("八分連", 8),
    NoteOption("十二連", 12),
    NoteOption("三十二分", 16)
)

class MainActivity : ComponentActivity() {
    private val engine = MetronomeEngine()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = ObsidianBg,
                    surface = SurfaceDark,
                    primary = CrimsonMain,
                    secondary = GoldMuted,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                var showSplash by remember { mutableStateOf(true) }

                Box(modifier = Modifier.fillMaxSize()) {
                    RonovaMetronomeScreen(engine)

                    if (showSplash) {
                        RonovaSplashVideoOverlay(onFinished = { showSplash = false })
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        engine.release()
    }
}

@Composable
private fun RonovaSplashVideoOverlay(onFinished: () -> Unit) {
    val context = LocalContext.current
    var fadeOutStarted by remember { mutableStateOf(false) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var durationMs by remember { mutableIntStateOf(14_000) }

    val overlayAlpha by animateFloatAsState(
        targetValue = if (fadeOutStarted) 0f else 1f,
        animationSpec = tween(durationMillis = 900),
        label = "splashFadeOut"
    )

    LaunchedEffect(fadeOutStarted) {
        if (fadeOutStarted) {
            val steps = 18
            for (i in steps downTo 0) {
                val vol = i / steps.toFloat()
                runCatching { mediaPlayerRef?.setVolume(vol, vol) }
                delay(50L)
            }
            runCatching { mediaPlayerRef?.stop() }
            onFinished()
        }
    }

    LaunchedEffect(durationMs) {
        val fadeDelay = (durationMs - 950L).coerceAtLeast(500L)
        delay(fadeDelay)
        if (!fadeOutStarted) {
            fadeOutStarted = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(overlayAlpha)
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                VideoView(ctx).apply {
                    val uri = Uri.parse("android.resource://${ctx.packageName}/${R.raw.splash_ronova}")
                    setVideoURI(uri)
                    setOnPreparedListener { mp ->
                        mediaPlayerRef = mp
                        durationMs = mp.duration.takeIf { it > 0 } ?: 14_000
                        mp.setVolume(1f, 1f)
                        start()
                    }
                    setOnCompletionListener {
                        fadeOutStarted = true
                    }
                    setOnErrorListener { _, _, _ ->
                        onFinished()
                        true
                    }
                }
            }
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 40.dp, end = 18.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0x880B0A0F))
                .border(1.dp, GoldMuted.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                .clickable { fadeOutStarted = true }
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text("跳過", color = TextPrimary, fontSize = 12.sp)
        }
    }
}

@Composable
fun RonovaMetronomeScreen(engine: MetronomeEngine) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    var bpm by remember { mutableIntStateOf(120) }
    var selectedTimeSig by remember { mutableStateOf(TIME_SIGNATURES[2]) }
    var selectedNoteIndex by remember { mutableIntStateOf(1) }
    var activeBeat by remember { mutableIntStateOf(-1) }
    var pulseTrigger by remember { mutableStateOf(false) }

    var subPitchHz by remember { mutableFloatStateOf(740f) }
    var subMuted by remember { mutableStateOf(false) }

    // 頭像點擊動畫與防前 3 次重複語音佇列
    var avatarPressed by remember { mutableStateOf(false) }
    var avatarPulseKey by remember { mutableIntStateOf(0) }
    var voiceStatus by remember { mutableStateOf("點擊頭像聽若娜瓦語音") }
    val recentVoiceHistory = remember { ArrayDeque<Int>() }
    var activeVoicePlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    val avatarScale by animateFloatAsState(
        targetValue = when {
            avatarPressed -> 0.88f
            avatarPulseKey % 2 == 1 -> 1.05f
            else -> 1.0f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "avatarScale"
    )

    LaunchedEffect(avatarPulseKey) {
        if (avatarPulseKey > 0) {
            delay(180L)
            avatarPulseKey = 0
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                activeVoicePlayer?.stop()
                activeVoicePlayer?.release()
            }
        }
    }

    fun playRonovaVoiceNoRepeat3() {
        avatarPulseKey++
        if (RONOVA_VOICE_RES_IDS.isEmpty()) {
            voiceStatus = "尚未放入語音檔 (res/raw)"
            return
        }
        val total = RONOVA_VOICE_RES_IDS.size
        val blocked = if (total > 3) recentVoiceHistory.takeLast(3).toSet() else recentVoiceHistory.takeLast(1).toSet()
        val candidates = (0 until total).filter { it !in blocked }.ifEmpty { (0 until total).toList() }
        val chosenIdx = candidates.random()

        recentVoiceHistory.addLast(chosenIdx)
        while (recentVoiceHistory.size > 3) {
            recentVoiceHistory.removeFirst()
        }

        runCatching {
            activeVoicePlayer?.stop()
            activeVoicePlayer?.release()
        }
        val mp = MediaPlayer.create(context, RONOVA_VOICE_RES_IDS[chosenIdx])
        activeVoicePlayer = mp
        if (mp != null) {
            voiceStatus = "語音 #${chosenIdx + 1}"
            mp.setOnCompletionListener {
                runCatching { it.release() }
                if (activeVoicePlayer === it) activeVoicePlayer = null
                voiceStatus = "點擊頭像聽若娜瓦語音"
            }
            mp.start()
        } else {
            voiceStatus = "語音播放失敗"
        }
    }

    val beatFreqs = remember {
        mutableStateListOf<Float>().apply {
            repeat(16) { idx -> add(if (idx == 0) 1250f else 880f) }
        }
    }
    val beatMutes = remember {
        mutableStateListOf<Boolean>().apply { repeat(16) { add(false) } }
    }
    var selectedBeatForEdit by remember { mutableStateOf<Int?>(0) }

    val tapTimes = remember { mutableStateListOf<Long>() }
    val tapRequired = 8

    fun syncEngine() {
        engine.bpm = bpm
        engine.beatsPerMeasure = selectedTimeSig.beats
        engine.beatUnit = selectedTimeSig.unit
        engine.subdivision = NOTE_OPTIONS[selectedNoteIndex].multiplier
        engine.subPitchHz = subPitchHz
        engine.subMuted = subMuted
        engine.beatFrequencies = beatFreqs.toFloatArray()
        engine.beatMuted = beatMutes.toBooleanArray()
    }

    LaunchedEffect(bpm, selectedTimeSig, selectedNoteIndex, subPitchHz, subMuted) {
        syncEngine()
    }
    LaunchedEffect(Unit) {
        engine.onTick = { beatIndex, subIndex ->
            activeBeat = beatIndex
            if (subIndex == 0) pulseTrigger = !pulseTrigger
        }
    }

    val ringScale by animateFloatAsState(
        targetValue = if (isPlaying && activeBeat == 0) 1.12f else if (isPlaying) 1.04f else 1.0f,
        animationSpec = tween(durationMillis = if (pulseTrigger) 90 else 120),
        label = "ringScale"
    )

    Box(modifier = Modifier.fillMaxSize().background(ObsidianBg)) {
        Image(
            painter = painterResource(id = R.drawable.ronova_bg),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(0.30f)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xCC0B0A0F), Color(0x99140B10), Color(0xE6070609))
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 頂部標題 + 若娜瓦圓角正方形頭像
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("RONOVA · 死之執政", color = GoldMuted, fontSize = 12.sp, letterSpacing = 3.sp)
                    Text("節拍器 (${selectedTimeSig.label})", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(voiceStatus, color = TextSub, fontSize = 11.sp)
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .scale(avatarScale)
                        .clip(RoundedCornerShape(14.dp))
                        .border(
                            width = if (avatarPulseKey > 0) 2.5.dp else 1.5.dp,
                            color = if (avatarPulseKey > 0) CrimsonGlow else GoldMuted,
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable {
                            avatarPressed = true
                            playRonovaVoiceNoRepeat3()
                            avatarPressed = false
                        }
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ronova_avatar),
                        contentDescription = "若娜瓦頭像",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(180.dp)
                    .scale(ringScale)
                    .clip(CircleShape)
                    .border(
                        width = if (activeBeat == 0 && isPlaying) 3.dp else 1.5.dp,
                        brush = Brush.radialGradient(listOf(CrimsonGlow, GoldMuted.copy(alpha = 0.6f))),
                        shape = CircleShape
                    )
                    .background(
                        Brush.radialGradient(
                            listOf(
                                if (isPlaying && activeBeat == 0) CrimsonMain.copy(alpha = 0.32f) else SurfaceDark.copy(alpha = 0.85f),
                                ObsidianBg.copy(alpha = 0.88f)
                            )
                        )
                    )
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$bpm", color = TextPrimary, fontSize = 58.sp, fontWeight = FontWeight.Bold)
                    Text("BPM", color = GoldMuted, fontSize = 12.sp, letterSpacing = 3.sp)
                }
            }

            Slider(
                value = bpm.toFloat(),
                onValueChange = { bpm = it.roundToInt() },
                valueRange = 30f..300f,
                colors = SliderDefaults.colors(thumbColor = CrimsonGlow, activeTrackColor = CrimsonMain)
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(-10, -5, -1, 1, 5, 10).forEach { delta ->
                    val label = if (delta > 0) "+$delta" else "$delta"
                    OutlinedButton(
                        onClick = { bpm = (bpm + delta).coerceIn(30, 300) },
                        border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = SurfaceDark.copy(alpha = 0.78f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(label, color = GoldMuted, fontSize = 13.sp)
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Text("拍號", color = TextSub, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TIME_SIGNATURES.forEach { sig ->
                        val selected = sig == selectedTimeSig
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) GoldMuted else SurfaceDark.copy(alpha = 0.85f))
                                .clickable {
                                    selectedTimeSig = sig
                                    if ((selectedBeatForEdit ?: 0) >= sig.beats) selectedBeatForEdit = 0
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(sig.label, color = if (selected) ObsidianBg else TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Text("音符細分", color = TextSub, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NOTE_OPTIONS.forEachIndexed { idx, opt ->
                        val selected = idx == selectedNoteIndex
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) CrimsonMain else SurfaceDark.copy(alpha = 0.85f))
                                .border(1.dp, if (selected) CrimsonGlow else GoldMuted.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                .clickable { selectedNoteIndex = idx }
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        ) {
                            Text(opt.label, color = TextPrimary, fontSize = 12.sp)
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            ) {
                for (i in 0 until selectedTimeSig.beats) {
                    val isActive = isPlaying && activeBeat == i
                    val isSelected = selectedBeatForEdit == i
                    val isMuted = beatMutes[i]
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(if (i == 0) 36.dp else 30.dp)
                            .rotate(45f)
                            .background(
                                color = when {
                                    isMuted -> Color(0xFF232028)
                                    isActive && i == 0 -> CrimsonGlow
                                    isActive -> CrimsonMain
                                    else -> SurfaceDark.copy(alpha = 0.88f)
                                },
                                shape = RoundedCornerShape(4.dp)
                            )
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) GoldMuted else CrimsonMain.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(4.dp)
                            )
                            .clickable { selectedBeatForEdit = i }
                    ) {
                        Text(
                            "${i + 1}",
                            color = if (isMuted) TextSub else TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.rotate(-45f)
                        )
                    }
                }
            }

            selectedBeatForEdit?.takeIf { it < selectedTimeSig.beats }?.let { idx ->
                Surface(
                    color = SurfaceDark.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("第 ${idx + 1} 拍 Click：${beatFreqs[idx].roundToInt()} Hz", color = GoldMuted, fontSize = 13.sp)
                            TextButton(onClick = { beatMutes[idx] = !beatMutes[idx]; syncEngine() }) {
                                Text(if (beatMutes[idx]) "已靜音" else "靜音", color = if (beatMutes[idx]) CrimsonGlow else TextSub, fontSize = 12.sp)
                            }
                        }
                        Slider(
                            value = beatFreqs[idx],
                            onValueChange = { beatFreqs[idx] = it; syncEngine() },
                            valueRange = 60f..2640f,
                            enabled = !beatMutes[idx],
                            colors = SliderDefaults.colors(thumbColor = GoldMuted, activeTrackColor = CrimsonMain)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { beatFreqs[idx] = (beatFreqs[idx] - 440f).coerceIn(60f, 2640f); syncEngine() },
                                border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.5f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                            ) { Text("-440Hz", color = GoldMuted, fontSize = 12.sp) }
                            OutlinedButton(
                                onClick = { beatFreqs[idx] = (beatFreqs[idx] + 440f).coerceIn(60f, 2640f); syncEngine() },
                                border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.5f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                            ) { Text("+440Hz", color = GoldMuted, fontSize = 12.sp) }
                        }

                        HorizontalDivider(color = GoldMuted.copy(alpha = 0.2f), modifier = Modifier.padding(vertical = 4.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("細分拍/子拍音高：${subPitchHz.roundToInt()} Hz", color = TextPrimary, fontSize = 13.sp)
                            TextButton(onClick = { subMuted = !subMuted; syncEngine() }) {
                                Text(if (subMuted) "子拍已靜音" else "子拍靜音", color = if (subMuted) CrimsonGlow else TextSub, fontSize = 12.sp)
                            }
                        }
                        Slider(
                            value = subPitchHz,
                            onValueChange = { subPitchHz = it; syncEngine() },
                            valueRange = 60f..2640f,
                            enabled = !subMuted,
                            colors = SliderDefaults.colors(thumbColor = CrimsonGlow, activeTrackColor = GoldMuted)
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        val now = System.currentTimeMillis()
                        if (tapTimes.isNotEmpty() && now - tapTimes.last() > 2500L) tapTimes.clear()
                        tapTimes.add(now)
                        if (tapTimes.size > tapRequired) tapTimes.removeAt(0)
                        if (tapTimes.size >= 2) {
                            val avgDiff = (tapTimes.last() - tapTimes.first()).toDouble() / (tapTimes.size - 1)
                            if (avgDiff > 0) bpm = (60_000.0 / avgDiff).roundToInt().coerceIn(30, 300)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SurfaceDark.copy(alpha = 0.9f)),
                    border = BorderStroke(1.dp, GoldMuted),
                    modifier = Modifier.weight(1f).height(54.dp)
                ) {
                    Text(if (tapTimes.isEmpty()) "TAP" else "TAP (${tapTimes.size}/8)", color = GoldMuted, fontSize = 15.sp)
                }

                Button(
                    onClick = {
                        if (isPlaying) {
                            engine.stop()
                            isPlaying = false
                            activeBeat = -1
                        } else {
                            syncEngine()
                            engine.start()
                            isPlaying = true
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = if (isPlaying) Color(0xFF4B1218) else CrimsonMain),
                    modifier = Modifier.weight(1.4f).height(54.dp)
                ) {
                    Text(if (isPlaying) "STOP" else "PLAY", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
