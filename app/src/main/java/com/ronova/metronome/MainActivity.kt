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

private fun findRawResId(context: android.content.Context, name: String): Int {
    return context.resources.getIdentifier(name, "raw", context.packageName)
}

private fun findDrawableResId(context: android.content.Context, name: String): Int {
    return context.resources.getIdentifier(name, "drawable", context.packageName)
}

private fun playRawByName(
    context: android.content.Context,
    rawName: String,
    onComplete: (() -> Unit)? = null
): MediaPlayer? {
    val resId = findRawResId(context, rawName)
    if (resId == 0) {
        onComplete?.invoke()
        return null
    }
    return MediaPlayer.create(context, resId)?.apply {
        setOnCompletionListener {
            runCatching { it.release() }
            onComplete?.invoke()
        }
        start()
    }
}
