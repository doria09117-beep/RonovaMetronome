package com.ronova.metronome

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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

private data class RonovaVoiceLine(
    val rawName: String,
    val trad: String,
    val simp: String
)

private val RONOVA_LINES = listOf(
    RonovaVoiceLine("vo_ronova_1", "喂！你在聽我說話嗎？", "喂！你在听我说话吗？"),
    RonovaVoiceLine("vo_ronova_2", "哼……你以為我真的沒辦法殺死你們？", "哼……你以为我真的没办法杀死你们？"),
    RonovaVoiceLine("vo_ronova_3", "你在試圖理解神的想法？好吧…那我就告訴你。", "你在试图理解神的想法？好吧…那我就告诉你。"),
    RonovaVoiceLine("vo_ronova_4", "收起你的小伎倆吧，你本該連與我交談的資格都沒有。", "收起你的小伎俩吧，你本该连与我交谈的资格都没有。"),
    RonovaVoiceLine("vo_ronova_5", "吼？這是什麼意思？戰鬥準備？", "吼？这是什么意思？战斗准备？"),
    RonovaVoiceLine("vo_ronova_6", "不明是非……不知所謂……", "不明是非……不知所谓……"),
    RonovaVoiceLine("vo_ronova_7", "別那麼緊張~", "别那么紧张~")
)

private fun findRawResId(context: Context, name: String): Int {
    val direct = context.resources.getIdentifier(name, "raw", context.packageName)
    if (direct != 0) return direct
    return context.resources.getIdentifier(name.lowercase(), "raw", context.packageName)
}

private fun findDrawableResId(context: Context, vararg names: String): Int {
    for (name in names) {
        val id = context.resources.getIdentifier(name, "drawable", context.packageName)
        if (id != 0) return id
    }
    return 0
}

private fun playRawByName(
    context: Context,
    rawName: String,
    onComplete: (() -> Unit)? = null
): MediaPlayer? {
    val resId = findRawResId(context, rawName)
    if (resId == 0) {
        onComplete?.invoke()
        return null
    }

    val mp = MediaPlayer()
    return try {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL)
                }
            }
            .build()

        mp.setAudioAttributes(attrs)

        val afd = runCatching { context.resources.openRawResourceFd(resId) }.getOrNull()
        if (afd != null) {
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            runCatching { afd.close() }
        } else {
            mp.setDataSource(
                context,
                Uri.parse("android.resource://${context.packageName}/$resId")
            )
        }

        mp.setOnCompletionListener {
            runCatching { mp.release() }
            onComplete?.invoke()
        }

        mp.setOnErrorListener { _, _, _ ->
            runCatching { mp.release() }
            onComplete?.invoke()
            true
        }

        mp.prepare()
        mp.start()
        mp
    } catch (_: Throwable) {
        runCatching { mp.release() }
        onComplete?.invoke()
        null
    }
}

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
    TimeSignatureOption("5/16", 5, 16),
    TimeSignatureOption("7/16", 7, 16)
)

// 細分選項：multiplier = 每拍分成幾份（一拍＝拍號分母那個音符）。
// 以 4/4（一拍＝四分音符）為例：
//   四分=1、八分=2、十六分=4、三十二分=8、六十四分=16
//   三連音=3、五連音=5、六連音=6、七連音=7、十二連音=12
private val NOTE_OPTIONS = listOf(
    NoteOption("四分", 1),
    NoteOption("八分", 2),
    NoteOption("三連音", 3),
    NoteOption("十六分", 4),
    NoteOption("五連音", 5),
    NoteOption("六連音", 6),
    NoteOption("七連音", 7),
    NoteOption("三十二分", 8),
    NoteOption("十二連音", 12),
    NoteOption("六十四分", 16)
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
                var splashFadingOut by remember { mutableStateOf(false) }

                val contentAlpha by animateFloatAsState(
                    targetValue = if (splashFadingOut) 1f else 0f,
                    animationSpec = tween(
                        durationMillis = 600,
                        easing = FastOutSlowInEasing
                    ),
                    label = "contentAlpha"
                )
                val contentScale by animateFloatAsState(
                    targetValue = if (splashFadingOut) 1f else 1.05f,
                    animationSpec = tween(
                        durationMillis = 1000,
                        easing = FastOutSlowInEasing
                    ),
                    label = "contentScale"
                )

                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = contentAlpha
                                scaleX = contentScale
                                scaleY = contentScale
                            }
                    ) {
                        RonovaMetronomeScreen(engine)
                    }
                    if (showSplash) {
                        RonovaSplashVideoOverlay(
                            onFadeOutStart = { splashFadingOut = true },
                            onFinished = {
                                splashFadingOut = true
                                showSplash = false
                            }
                        )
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
private fun RonovaSplashVideoOverlay(
    onFadeOutStart: () -> Unit = {},
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    var fadeOutStarted by remember { mutableStateOf(false) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var surfaceRef by remember { mutableStateOf<Surface?>(null) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var pendingStartPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var hasStartedPlayback by remember { mutableStateOf(false) }

    val overlayAlpha by animateFloatAsState(
        targetValue = if (fadeOutStarted) 0f else 1f,
        animationSpec = tween(
            durationMillis = 900,
            easing = FastOutSlowInEasing
        ),
        label = "splashFadeOut"
    )

    fun cleanupPlayer() {
        pendingStartPlayer = null
        runCatching { mediaPlayerRef?.stop() }
        runCatching { mediaPlayerRef?.release() }
        mediaPlayerRef = null
        runCatching { surfaceRef?.release() }
        surfaceRef = null
    }

    fun startMediaPlayer(
        ctx: Context,
        tv: TextureView,
        surfaceTexture: SurfaceTexture? = null,
        attempt: Int = 0
    ) {
        if (fadeOutStarted) return

        val st = surfaceTexture ?: if (tv.isAvailable) tv.surfaceTexture else null
        val validSize = tv.isAvailable && tv.width > 0 && tv.height > 0 && st != null

        if (!validSize) {
            if (attempt < 12) {
                tv.postDelayed({
                    if (!fadeOutStarted && mediaPlayerRef == null) {
                        val nextSt = if (tv.isAvailable) tv.surfaceTexture else null
                        startMediaPlayer(ctx, tv, nextSt, attempt + 1)
                    }
                }, 60L)
            } else {
                if (!fadeOutStarted) fadeOutStarted = true
            }
            return
        }

        val finalSurfaceTexture = st ?: return

        cleanupPlayer()
        hasStartedPlayback = false

        val mp = MediaPlayer()
        mediaPlayerRef = mp

        try {
            val surface = Surface(finalSurfaceTexture)
            surfaceRef = surface

            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL)
                        }
                    }
                    .build()
            )

            val resId = R.raw.splash_ronova
            val afd = runCatching { ctx.resources.openRawResourceFd(resId) }.getOrNull()
            if (afd != null) {
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                runCatching { afd.close() }
            } else {
                mp.setDataSource(
                    ctx,
                    Uri.parse("android.resource://${ctx.packageName}/$resId")
                )
            }

            mp.setSurface(surface)
            mp.isLooping = false
            mp.setVolume(1f, 1f)

            mp.setOnPreparedListener { prepared ->
                val w = prepared.videoWidth
                val h = prepared.videoHeight
                if (w > 0 && h > 0) {
                    videoWidth = w
                    videoHeight = h
                }
                pendingStartPlayer = prepared
            }

            mp.setOnCompletionListener {
                if (!fadeOutStarted) fadeOutStarted = true
            }

            mp.setOnErrorListener { _, _, _ ->
                if (attempt < 2 && !fadeOutStarted) {
                    tv.postDelayed({
                        cleanupPlayer()
                        if (!fadeOutStarted) {
                            val nextSt = if (tv.isAvailable) tv.surfaceTexture else null
                            startMediaPlayer(ctx, tv, nextSt, attempt + 1)
                        }
                    }, 150L)
                } else {
                    if (!fadeOutStarted) fadeOutStarted = true
                }
                true
            }

            mp.prepareAsync()
        } catch (_: Throwable) {
            if (attempt < 2 && !fadeOutStarted) {
                tv.postDelayed({
                    cleanupPlayer()
                    if (!fadeOutStarted) {
                        val nextSt = if (tv.isAvailable) tv.surfaceTexture else null
                        startMediaPlayer(ctx, tv, nextSt, attempt + 1)
                    }
                }, 150L)
            } else {
                if (!fadeOutStarted) fadeOutStarted = true
            }
        }
    }

    LaunchedEffect(fadeOutStarted) {
        if (fadeOutStarted) {
            onFadeOutStart()
            val steps = 17
            for (i in steps downTo 0) {
                val vol = i / steps.toFloat()
                runCatching { mediaPlayerRef?.setVolume(vol, vol) }
                delay(50L)
            }
            cleanupPlayer()
            onFinished()
        }
    }

    LaunchedEffect(videoWidth, videoHeight, pendingStartPlayer) {
        val mp = pendingStartPlayer
        if (mp != null && !hasStartedPlayback && !fadeOutStarted) {
            delay(80L)
            if (!hasStartedPlayback && !fadeOutStarted && mediaPlayerRef === mp) {
                hasStartedPlayback = true
                runCatching { mp.start() }
                pendingStartPlayer = null
            }
        }
    }

    LaunchedEffect(Unit) {
        delay(3500L)
        if (!hasStartedPlayback && !fadeOutStarted) {
            val tv = textureViewRef
            if (mediaPlayerRef == null && tv != null && tv.isAvailable && tv.width > 0 && tv.height > 0) {
                val st = tv.surfaceTexture
                if (st != null) {
                    startMediaPlayer(context, tv, st, 0)
                } else if (!fadeOutStarted) {
                    fadeOutStarted = true
                }
            } else if (mediaPlayerRef == null && !fadeOutStarted) {
                fadeOutStarted = true
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val mp = mediaPlayerRef
            if (mp != null && !fadeOutStarted) {
                val duration = runCatching { mp.duration }.getOrNull() ?: 0
                val position = runCatching { mp.currentPosition }.getOrNull() ?: 0
                if (duration > 0 && position > 0) {
                    val remaining = duration - position
                    if (remaining in 1..900) {
                        fadeOutStarted = true
                    }
                }
            }
            delay(50L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cleanupPlayer()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .alpha(overlayAlpha)
            .background(Color.Black)
            .clipToBounds()
    ) {
        val density = LocalDensity.current
        val containerW = constraints.maxWidth
        val containerH = constraints.maxHeight

        val (targetW, targetH) = if (videoWidth > 0 && videoHeight > 0) {
            val videoAspect = videoWidth.toFloat() / videoHeight
            val containerAspect = containerW.toFloat() / containerH
            if (containerAspect > videoAspect) {
                containerW to (containerW / videoAspect).toInt()
            } else {
                (containerH * videoAspect).toInt() to containerH
            }
        } else {
            containerW to containerH
        }

        if (containerW > 0 && containerH > 0) {
            AndroidView(
                modifier = Modifier
                    .align(Alignment.Center)
                    .requiredSize(
                        with(density) { targetW.toDp() },
                        with(density) { targetH.toDp() }
                    ),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        textureViewRef = this
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surfaceTexture: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                if (mediaPlayerRef != null || fadeOutStarted) return
                                startMediaPlayer(ctx, this@apply, surfaceTexture, 0)
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {}

                            override fun onSurfaceTextureDestroyed(
                                surface: SurfaceTexture
                            ): Boolean {
                                cleanupPlayer()
                                return true
                            }

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                        }
                    }
                }
            )
        }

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
    var isSimplified by remember { mutableStateOf(false) }
    fun tr(trad: String, simp: String) = if (isSimplified) simp else trad

    var inDeathDomain by remember { mutableStateOf(false) }
    var flashColor by remember { mutableStateOf(Color.Red) }
    var flashAlpha by remember { mutableFloatStateOf(0f) }
    var isEnteringDomain by remember { mutableStateOf(false) }
    var isTriggeringAuthority by remember { mutableStateOf(false) }
    var isLiberatingFoolEye by remember { mutableStateOf(false) }
    var flashWhiteTrigger by remember { mutableIntStateOf(0) }
    var tempoRules by remember { mutableStateOf<List<TempoChangeRule>>(emptyList()) }
    var activeRuleIndex by remember { mutableIntStateOf(-1) }
    var measureInRule by remember { mutableIntStateOf(0) }
    var totalRulesCount by remember { mutableIntStateOf(0) }

    var isPlaying by remember { mutableStateOf(false) }
    var bpm by remember { mutableIntStateOf(120) }
    var selectedTimeSig by remember { mutableStateOf(TIME_SIGNATURES[2]) }
    var selectedNoteIndex by remember { mutableIntStateOf(0) }
    var activeBeat by remember { mutableIntStateOf(-1) }
    var pulseTrigger by remember { mutableStateOf(false) }
    var subPitchHz by remember { mutableFloatStateOf(740f) }
    var subMuted by remember { mutableStateOf(false) }

    var avatarPressed by remember { mutableStateOf(false) }
    var avatarPulseKey by remember { mutableIntStateOf(0) }
    var voiceStatus by remember { mutableStateOf(tr("摸摸小瓦頭", "摸摸小瓦头")) }
    val recentVoiceHistory = remember { ArrayDeque<Int>() }
    var activeVoicePlayer by remember { mutableStateOf<MediaPlayer?>(null) }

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
        engine.enableTempoRules = inDeathDomain
        engine.tempoRules = tempoRules
    }

    fun resetAllSettings() {
        engine.stop()
        isPlaying = false
        activeBeat = -1
        bpm = 120
        selectedTimeSig = TIME_SIGNATURES[2]
        selectedNoteIndex = 0
        subPitchHz = 740f
        subMuted = false
        tempoRules = emptyList()
        activeRuleIndex = -1
        measureInRule = 0
        totalRulesCount = 0
        isLiberatingFoolEye = false
        for (i in 0 until 16) {
            beatFreqs[i] = if (i == 0) 1250f else 880f
            beatMutes[i] = false
        }
        selectedBeatForEdit = 0
        tapTimes.clear()
        syncEngine()
    }

    LaunchedEffect(bpm, selectedTimeSig, selectedNoteIndex, subPitchHz, subMuted, inDeathDomain, tempoRules) {
        syncEngine()
    }

    LaunchedEffect(Unit) {
        engine.onTick = { beatIndex, subIndex ->
            activeBeat = beatIndex
            if (subIndex == 0) pulseTrigger = !pulseTrigger
        }
        engine.onMeasureChange = { _, newBpm, newBeats, newUnit ->
            bpm = newBpm.coerceIn(30, 300)
            val matchedSig = TIME_SIGNATURES.firstOrNull { it.beats == newBeats && it.unit == newUnit }
                ?: TIME_SIGNATURES.firstOrNull { it.beats == newBeats }
            if (matchedSig != null) {
                selectedTimeSig = matchedSig
            }
        }
        engine.onRuleProgress = { ruleIdx, mInRule, total ->
            activeRuleIndex = ruleIdx
            measureInRule = mInRule
            totalRulesCount = total
        }
    }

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

    LaunchedEffect(isEnteringDomain) {
        if (isEnteringDomain) {
            flashColor = Color.Red
            flashAlpha = 0.9f
            runCatching {
                activeVoicePlayer?.stop()
                activeVoicePlayer?.release()
            }
            activeVoicePlayer = playRawByName(context, "finger")
            delay(140L)
            flashAlpha = 0f
            delay(160L)
            inDeathDomain = true
            isEnteringDomain = false
        }
    }

    LaunchedEffect(isTriggeringAuthority) {
        if (isTriggeringAuthority) {
            flashColor = Color.Black
            flashAlpha = 0.96f
            runCatching {
                activeVoicePlayer?.stop()
                activeVoicePlayer?.release()
            }
            activeVoicePlayer = playRawByName(context, "finger")
            resetAllSettings()
            delay(160L)
            flashAlpha = 0f
            isTriggeringAuthority = false
        }
    }

    LaunchedEffect(flashWhiteTrigger) {
        if (flashWhiteTrigger > 0) {
            flashColor = Color.White
            flashAlpha = 0.96f
            inDeathDomain = false
            engine.enableTempoRules = false
            delay(180L)
            flashAlpha = 0f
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
        val total = RONOVA_LINES.size
        val blocked = if (total > 3) recentVoiceHistory.takeLast(3).toSet() else recentVoiceHistory.takeLast(1).toSet()
        val candidates = (0 until total).filter { it !in blocked }.ifEmpty { (0 until total).toList() }
        val chosenIdx = candidates.random()
        val line = RONOVA_LINES[chosenIdx]
        recentVoiceHistory.addLast(chosenIdx)
        while (recentVoiceHistory.size > 3) recentVoiceHistory.removeFirst()

        runCatching {
            activeVoicePlayer?.stop()
            activeVoicePlayer?.release()
        }
        voiceStatus = tr(line.trad, line.simp)
        activeVoicePlayer = playRawByName(context, line.rawName) {
            voiceStatus = tr("摸摸小瓦頭", "摸摸小瓦头")
        }
    }

    val ringScale by animateFloatAsState(
        targetValue = if (isPlaying && activeBeat == 0) 1.12f else if (isPlaying) 1.04f else 1.0f,
        animationSpec = tween(durationMillis = if (pulseTrigger) 90 else 120),
        label = "ringScale"
    )

    val domainBgId = remember(context) {
        findDrawableResId(context, "ronava_bg2", "ronova_bg2", "ronova_bg")
    }
    val normalBgId = remember(context) {
        findDrawableResId(context, "ronova_bg", "ronava_bg2")
    }
    val avatarResId = remember(context) {
        findDrawableResId(context, "ronova_avatar", "ronova_bg")
    }

    Box(modifier = Modifier.fillMaxSize().background(ObsidianBg)) {
        if (inDeathDomain && domainBgId != 0) {
            val domainMatrix = remember {
                ColorMatrix().apply { setToScale(0.35f, 0.35f, 0.35f, 1f) }
            }
            Image(
                painter = painterResource(id = domainBgId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = ColorFilter.colorMatrix(domainMatrix),
                modifier = Modifier.fillMaxSize()
            )
        } else if (normalBgId != 0) {
            Image(
                painter = painterResource(id = normalBgId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(0.30f)
            )
        }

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
            if (inDeathDomain) {
                TempoRulesPanel(
                    isSimplified = isSimplified,
                    isPlaying = isPlaying,
                    activeRuleIndex = activeRuleIndex,
                    measureInRule = measureInRule,
                    rules = tempoRules,
                    onAddRule = { newRule: TempoChangeRule -> tempoRules = tempoRules + newRule },
                    onRemoveRule = { ruleId: String -> tempoRules = tempoRules.filterNot { it.id == ruleId } },
                    onClearRules = {
                        tempoRules = emptyList()
                        activeRuleIndex = -1
                        measureInRule = 0
                        totalRulesCount = 0
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        if (inDeathDomain) tr("RONOVA · 死之領域", "RONOVA · 死之领域") else "RONOVA · 死之執政",
                        color = if (inDeathDomain) CrimsonGlow else GoldMuted,
                        fontSize = 12.sp,
                        letterSpacing = 3.sp
                    )
                    Text(
                        tr("節拍器 (${selectedTimeSig.label})", "节拍器 (${selectedTimeSig.label})"),
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(voiceStatus, color = TextSub, fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = { isSimplified = !isSimplified },
                    border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.padding(end = 8.dp)
                ) {
                    Text(if (isSimplified) "简/繁" else "繁/简", color = GoldMuted, fontSize = 11.sp)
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
                    if (avatarResId != 0) {
                        Image(
                            painter = painterResource(id = avatarResId),
                            contentDescription = tr("若娜瓦頭像", "若娜瓦头像"),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!inDeathDomain) {
                    Button(
                        onClick = { if (!isEnteringDomain) isEnteringDomain = true },
                        colors = ButtonDefaults.buttonColors(containerColor = CrimsonMain),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(tr("死之領域", "死之领域"), fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedButton(
                    onClick = { if (!isTriggeringAuthority) isTriggeringAuthority = true },
                    border = BorderStroke(1.dp, CrimsonGlow.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = SurfaceDark.copy(alpha = 0.85f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(tr("死之詛咒", "死之诅咒"), color = CrimsonGlow, fontWeight = FontWeight.Bold)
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
                        brush = Brush.radialGradient(listOf(CrimsonGlow, GoldMuted.copy(alpha = 0.4f))),
                        shape = CircleShape
                    )
                    .background(
                        Brush.radialGradient(
                            listOf(
                                if (isPlaying && activeBeat == 0) CrimsonMain.copy(alpha = 0.35f) else CrimsonMain.copy(alpha = 0.12f),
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
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = SurfaceDark.copy(alpha = 0.8f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(label, color = GoldMuted, fontSize = 13.sp)
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Text(tr("拍號", "拍号"), color = TextSub, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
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
                            Text(sig.label, color = if (selected) ObsidianBg else TextPrimary, fontSize = 12.sp)
                        }
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Text(tr("音符細分", "音符细分"), color = TextSub, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    NOTE_OPTIONS.forEachIndexed { idx, opt ->
                        val selected = idx == selectedNoteIndex
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) CrimsonMain else SurfaceDark.copy(alpha = 0.85f))
                                .border(1.dp, if (selected) CrimsonGlow else GoldMuted.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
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
                                color = if (isSelected) GoldMuted else CrimsonMain.copy(alpha = 0.5f),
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
                            Text(tr("第 ${idx + 1} 拍 Click：${beatFreqs[idx].roundToInt()} Hz", "第 ${idx + 1} 拍 Click：${beatFreqs[idx].roundToInt()} Hz"), color = GoldMuted, fontSize = 12.sp)
                            TextButton(onClick = { beatMutes[idx] = !beatMutes[idx]; syncEngine() }) {
                                Text(if (beatMutes[idx]) tr("已靜音", "已静音") else tr("靜音", "静音"), color = if (beatMutes[idx]) CrimsonGlow else TextSub, fontSize = 12.sp)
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
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("-440Hz", color = GoldMuted, fontSize = 12.sp) }
                            OutlinedButton(
                                onClick = { beatFreqs[idx] = (beatFreqs[idx] + 440f).coerceIn(60f, 2640f); syncEngine() },
                                border = BorderStroke(1.dp, GoldMuted.copy(alpha = 0.5f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("+440Hz", color = GoldMuted, fontSize = 12.sp) }
                        }
                        HorizontalDivider(color = GoldMuted.copy(alpha = 0.2f), modifier = Modifier.padding(vertical = 4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("細分拍/子拍音高：${subPitchHz.roundToInt()} Hz", "细分拍/子拍音高：${subPitchHz.roundToInt()} Hz"), color = TextSub, fontSize = 12.sp)
                            TextButton(onClick = { subMuted = !subMuted; syncEngine() }) {
                                Text(if (subMuted) tr("子拍已靜音", "子拍已静音") else tr("子拍靜音", "子拍静音"), color = if (subMuted) CrimsonGlow else TextSub, fontSize = 12.sp)
                            }
                        }
                        Slider(
                            value = subPitchHz,
                            onValueChange = { subPitchHz = it; syncEngine() },
                            valueRange = 60f..2640f,
                            enabled = !subMuted,
                            colors = SliderDefaults.colors(thumbColor = CrimsonGlow, activeTrackColor = CrimsonMain)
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
                    Text(if (tapTimes.isEmpty()) "TAP" else "TAP (${tapTimes.size}/8)", color = GoldMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold)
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
                    Text(
                        if (isPlaying) "STOP" else "PLAY",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )
                }
            }

            if (inDeathDomain) {
                Button(
                    enabled = !isLiberatingFoolEye,
                    onClick = {
                        if (isLiberatingFoolEye) return@Button
                        isLiberatingFoolEye = true
                        runCatching {
                            activeVoicePlayer?.stop()
                            activeVoicePlayer?.release()
                        }
                        voiceStatus = tr("愚人之眼解放中……", "愚人之眼解放中……")
                        activeVoicePlayer = playRawByName(context, "vo_clown_1") {
                            voiceStatus = tr("摸摸小瓦頭", "摸摸小瓦头")
                            isLiberatingFoolEye = false
                            flashWhiteTrigger++
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp, bottom = 12.dp)
                ) {
                    Text(
                        if (isLiberatingFoolEye) tr("解放語音播放中…", "解放语音播放中…") else tr("愚人之眼解放！", "愚人之眼解放！"),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (flashAlpha > 0f) {
            Box(modifier = Modifier.fillMaxSize().background(flashColor.copy(alpha = flashAlpha)))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TempoRulesPanel(
    isSimplified: Boolean,
    isPlaying: Boolean,
    activeRuleIndex: Int,
    measureInRule: Int,
    rules: List<TempoChangeRule>,
    onAddRule: (TempoChangeRule) -> Unit,
    onRemoveRule: (String) -> Unit,
    onClearRules: () -> Unit
) {
    var durationText by remember { mutableStateOf("4") }
    var targetBpmText by remember { mutableStateOf("140") }
    var selectedSig by remember { mutableStateOf<TimeSignatureOption?>(null) }
    var sigMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = SurfaceDark.copy(alpha = 0.92f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, CrimsonGlow.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isSimplified) "死之领域 · 接力变速/变拍号（A→B）" else "死之領域 · 接力變速/變拍號（A→B）",
                    color = CrimsonGlow,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                if (rules.isNotEmpty()) {
                    TextButton(onClick = onClearRules, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                        Text(if (isSimplified) "清空" else "清空", color = TextSub, fontSize = 11.sp)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = durationText,
                    onValueChange = { durationText = it.filter(Char::isDigit) },
                    label = { Text(if (isSimplified) "持续小节" else "持續小節", fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(0.95f)
                )
                OutlinedTextField(
                    value = targetBpmText,
                    onValueChange = { input -> targetBpmText = input.filter(Char::isDigit) },
                    label = { Text(if (isSimplified) "目标BPM" else "目標 BPM", fontSize = 10.sp) },
                    placeholder = { Text("例如 140", fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1.05f)
                )
                ExposedDropdownMenuBox(
                    expanded = sigMenuExpanded,
                    onExpandedChange = { sigMenuExpanded = !sigMenuExpanded },
                    modifier = Modifier.weight(1f)
                ) {
                    OutlinedTextField(
                        value = selectedSig?.label ?: if (isSimplified) "不改拍号" else "不改拍號",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(if (isSimplified) "拍号" else "拍號", fontSize = 10.sp) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = sigMenuExpanded) },
                        singleLine = true,
                        modifier = Modifier.menuAnchor()
                    )
                    ExposedDropdownMenu(
                        expanded = sigMenuExpanded,
                        onDismissRequest = { sigMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (isSimplified) "不改拍号" else "不改拍號", fontSize = 12.sp) },
                            onClick = {
                                selectedSig = null
                                sigMenuExpanded = false
                            }
                        )
                        TIME_SIGNATURES.forEach { sig ->
                            DropdownMenuItem(
                                text = { Text(sig.label, fontSize = 12.sp) },
                                onClick = {
                                    selectedSig = sig
                                    sigMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                Button(
                    onClick = {
                        val durationM = durationText.toIntOrNull()?.coerceAtLeast(1) ?: 1
                        val targetBpm = targetBpmText.toIntOrNull()?.coerceIn(30, 300)
                        val sig = selectedSig
                        if (targetBpm != null || sig != null) {
                            onAddRule(
                                TempoChangeRule(
                                    id = "${System.nanoTime()}",
                                    durationMeasures = durationM,
                                    targetBpm = targetBpm,
                                    beatsPerMeasure = sig?.beats,
                                    beatUnit = sig?.unit
                                )
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonMain),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(if (isSimplified) "添加" else "新增", fontSize = 12.sp)
                }
            }

            if (rules.isNotEmpty()) {
                val totalMeasures = rules.sumOf { it.durationMeasures.coerceAtLeast(1) }
                val targetBpms = rules.mapNotNull { it.targetBpm }
                val targetsText = targetBpms.joinToString(" → ")
                val targetSummary = if (targetBpms.isEmpty()) "" else {
                    if (isSimplified) "（目标 BPM：$targetsText）" else "（目標 BPM：$targetsText）"
                }
                val progressHint = if (isPlaying && activeRuleIndex in rules.indices) {
                    val cur = rules[activeRuleIndex].durationMeasures.coerceAtLeast(1)
                    if (isSimplified) " · 当前第 #${activeRuleIndex + 1} 段（$measureInRule/$cur 小节）"
                    else " · 目前第 #${activeRuleIndex + 1} 段（$measureInRule/$cur 小節）"
                } else ""

                Text(
                    (if (isSimplified) "共 ${rules.size} 段接力，合计 $totalMeasures 小节" else "共 ${rules.size} 段接力，合計 $totalMeasures 小節") + targetSummary + progressHint,
                    color = GoldMuted,
                    fontSize = 11.sp
                )
            }

            rules.forEachIndexed { idx, rule ->
                val isCurrent = isPlaying && activeRuleIndex == idx
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isCurrent) CrimsonMain.copy(alpha = 0.25f) else Color.Transparent)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val desc = buildString {
                        if (isCurrent) append("▶ ")
                        append("#${idx + 1} ")
                        if (idx == 0) {
                            append(if (isSimplified) "先跑 ${rule.durationMeasures} 小节 → " else "先跑 ${rule.durationMeasures} 小節 → ")
                        } else {
                            append(if (isSimplified) "接续跑 ${rule.durationMeasures} 小节 → " else "接續跑 ${rule.durationMeasures} 小節 → ")
                        }
                        rule.targetBpm?.let { t ->
                            append("BPM $t ")
                        }
                        if (rule.beatsPerMeasure != null && rule.beatUnit != null) {
                            append(if (isSimplified) "拍号 ${rule.beatsPerMeasure}/${rule.beatUnit}" else "拍號 ${rule.beatsPerMeasure}/${rule.beatUnit}")
                        }
                    }
                    Text(
                        desc,
                        color = if (isCurrent) CrimsonGlow else TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                    )
                    TextButton(onClick = { onRemoveRule(rule.id) }) {
                        Text(if (isSimplified) "删除" else "刪除", color = CrimsonGlow, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
