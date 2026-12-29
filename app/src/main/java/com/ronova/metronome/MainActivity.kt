package com.ronova.metronome

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// 若娜瓦 (Ronova) 配色
private val ObsidianBg = Color(0xFF0B0A0F)
private val SurfaceDark = Color(0xFF15121B)
private val CrimsonMain = Color(0xFFC82333)
private val CrimsonGlow = Color(0xFFFF3B4E)
private val GoldMuted = Color(0xFFC9A66B)
private val TextPrimary = Color(0xFFF3EFEA)
private val TextSub = Color(0xFF9C928E)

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
                RonovaMetronomeScreen(engine)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        engine.release()
    }
}

@Composable
fun RonovaMetronomeScreen(engine: MetronomeEngine) {
    var isPlaying by remember { mutableStateOf(false) }
    var bpm by remember { mutableIntStateOf(120) }
    var beatsPerMeasure by remember { mutableIntStateOf(4) }
    var subdivision by remember { mutableIntStateOf(1) } // 1,2,3,4
    var activeBeat by remember { mutableIntStateOf(-1) }
    var pulseTrigger by remember { mutableStateOf(false) }

    // 每拍獨立音高 (Hz) 與靜音狀態（最多支援 12 拍）
    val beatFreqs = remember {
        mutableStateListOf<Float>().apply {
            repeat(12) { idx -> add(if (idx == 0) 1250f else 880f) }
        }
    }
    val beatMutes = remember {
        mutableStateListOf<Boolean>().apply { repeat(12) { add(false) } }
    }
    var selectedBeatForEdit by remember { mutableStateOf<Int?>(0) }

    // Tap Tempo (8 下計算)
    val tapTimes = remember { mutableStateListOf<Long>() }
    val tapRequired = 8

    // 同步狀態至音訊引擎
    LaunchedEffect(bpm, beatsPerMeasure, subdivision) {
        engine.bpm = bpm
        engine.beatsPerMeasure = beatsPerMeasure
        engine.subdivision = subdivision
    }
    LaunchedEffect(Unit) {
        engine.onTick = { beatIndex, subIndex ->
            activeBeat = beatIndex
            if (subIndex == 0) pulseTrigger = !pulseTrigger
        }
    }

    fun syncBeatArrays() {
        engine.beatFrequencies = beatFreqs.toFloatArray()
        engine.beatMuted = beatMutes.toBooleanArray()
    }

    val ringScale by animateFloatAsState(
        targetValue = if (isPlaying && activeBeat == 0) 1.12f else if (isPlaying) 1.04f else 1.0f,
        animationSpec = tween(durationMillis = if (pulseTrigger) 90 else 120),
        label = "ringScale"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Color(0xFF140B10), ObsidianBg, Color(0xFF070609)))
            )
            .padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // 頂部標題
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "RONOVA · 死之執政",
                color = GoldMuted,
                fontSize = 12.sp,
                letterSpacing = 3.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "節拍器",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.sp
            )
        }

        // 中央日蝕赤紅脈衝圓環 + BPM 顯示
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(210.dp)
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
                            if (isPlaying && activeBeat == 0) CrimsonMain.copy(alpha = 0.28f) else SurfaceDark,
                            ObsidianBg
                        )
                    )
                )
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "$bpm",
                    color = TextPrimary,
                    fontSize = 64.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "BPM",
                    color = GoldMuted,
                    fontSize = 13.sp,
                    letterSpacing = 3.sp
                )
            }
        }

        // BPM 滑桿與 +/- 微調
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = { bpm = (bpm - 1).coerceAtLeast(30) },
                border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.5f)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text("-", color = GoldMuted, fontSize = 20.sp)
            }
            Slider(
                value = bpm.toFloat(),
                onValueChange = { bpm = it.roundToInt() },
                valueRange = 30f..300f,
                colors = SliderDefaults.colors(
                    thumbColor = CrimsonGlow,
                    activeTrackColor = CrimsonMain,
                    inactiveTrackColor = SurfaceDark
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
            OutlinedButton(
                onClick = { bpm = (bpm + 1).coerceAtMost(300) },
                border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.5f)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text("+", color = GoldMuted, fontSize = 20.sp)
            }
        }

        // 菱形拍點燈號（點擊單一拍點即可調整該拍音高）
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "點擊拍點以獨立調節音高 (Hz)",
                color = TextSub,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                for (i in 0 until beatsPerMeasure) {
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
                                    else -> SurfaceDark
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
                            text = "${i + 1}",
                            color = if (isMuted) TextSub else TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.rotate(-45f)
                        )
                    }
                }
            }

            // 單拍音高調整面板
            selectedBeatForEdit?.takeIf { it < beatsPerMeasure }?.let { idx ->
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = SurfaceDark,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "第 ${idx + 1} 拍音高：${beatFreqs[idx].roundToInt()} Hz",
                                color = GoldMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            TextButton(
                                onClick = {
                                    beatMutes[idx] = !beatMutes[idx]
                                    syncBeatArrays()
                                }
                            ) {
                                Text(
                                    text = if (beatMutes[idx]) "已靜音 (點此恢復)" else "設為靜音",
                                    color = if (beatMutes[idx]) CrimsonGlow else TextSub,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        Slider(
                            value = beatFreqs[idx],
                            onValueChange = {
                                beatFreqs[idx] = it
                                syncBeatArrays()
                            },
                            valueRange = 220f..2200f,
                            enabled = !beatMutes[idx],
                            colors = SliderDefaults.colors(
                                thumbColor = GoldMuted,
                                activeTrackColor = CrimsonMain
                            )
                        )
                    }
                }
            }
        }

        // 拍號 & 音符細分選擇器
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 拍號
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("拍號 ", color = TextSub, fontSize = 13.sp)
                listOf(2, 3, 4, 5, 6, 8).forEach { b ->
                    val selected = beatsPerMeasure == b
                    Text(
                        text = "$b",
                        color = if (selected) ObsidianBg else TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) GoldMuted else SurfaceDark)
                            .clickable {
                                beatsPerMeasure = b
                                if ((selectedBeatForEdit ?: 0) >= b) selectedBeatForEdit = 0
                            }
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // 音符細分（四分、八分、三連音、十六分）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val options = listOf(1 to "四分", 2 to "八分", 3 to "三連音", 4 to "十六分")
            options.forEach { (value, label) ->
                val selected = subdivision == value
                OutlinedButton(
                    onClick = { subdivision = value },
                    border = BorderStroke(1.dp, if (selected) CrimsonGlow else GoldMuted.copy(alpha = 0.35f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (selected) CrimsonMain.copy(alpha = 0.35f) else SurfaceDark
                    ),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(label, color = TextPrimary, fontSize = 12.sp)
                }
            }
        }

        // 底部 Play / Stop 與 Tap 8下按鈕
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = {
                    val now = System.currentTimeMillis()
                    if (tapTimes.isNotEmpty() && now - tapTimes.last() > 2500L) {
                        tapTimes.clear()
                    }
                    tapTimes.add(now)
                    if (tapTimes.size > tapRequired) {
                        tapTimes.removeAt(0)
                    }
                    if (tapTimes.size >= 2) {
                        val totalDiff = tapTimes.last() - tapTimes.first()
                        val avgDiff = totalDiff.toDouble() / (tapTimes.size - 1)
                        if (avgDiff > 0) {
                            bpm = (60_000.0 / avgDiff).roundToInt().coerceIn(30, 300)
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = SurfaceDark),
                border = BorderStroke(1.dp, GoldMuted),
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
            ) {
                val countText = if (tapTimes.isEmpty()) "TAP" else "TAP (${tapTimes.size}/8)"
                Text(countText, color = GoldMuted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }

            Button(
                onClick = {
                    if (isPlaying) {
                        engine.stop()
                        isPlaying = false
                        activeBeat = -1
                    } else {
                        syncBeatArrays()
                        engine.start()
                        isPlaying = true
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isPlaying) Color(0xFF4B1218) else CrimsonMain
                ),
                modifier = Modifier
                    .weight(1.4f)
                    .height(54.dp)
            ) {
                Text(
                    text = if (isPlaying) "STOP" else "PLAY",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
            }
        }
    }
}
