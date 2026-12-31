package com.wxkb.ring1sound

/** 音效元的静态定义，id 同时是 assets/sounds/ 下的相对路径（不含 .ogg）以及偏好里保存的稳定值。 */
data class SoundOption(
    val id: String,
    val title: String,
    val category: String,
    val durationSeconds: Float,
) {
    val summary: String
        get() = "$category · %.2f 秒".format(durationSeconds)
}

object SoundCatalog {
    /** 不替换，使用微信输入法自带音效 */
    const val SOUND_ORIGINAL = "original"

    /** 用户导入的自定义音频，文件经 LSPosed Remote Files 共享给 Hook 进程 */
    const val SOUND_CUSTOM = "custom"

    /** 默认选中项，保持与旧版本行为一致 */
    const val DEFAULT_SOUND = "ring1"

    const val REMOTE_CUSTOM_FILE = "custom.audio"
    const val MAX_CUSTOM_BYTES = 2 * 1024 * 1024
    const val MAX_CUSTOM_DURATION_MS = 10_000L

    /** 小艺输入法（CeliaKeyboard.hap → resources/rawfile/sound）中的全部 17 个 OGG */
    val builtIn: List<SoundOption> = listOf(
        SoundOption("ring1", "提示音 1", "铃声", 0.30f),
        SoundOption("ring2", "提示音 2", "铃声", 0.31f),
        SoundOption("cup", "敲杯", "提示音", 0.14f),
        SoundOption("typewriter", "打字机", "个性音效", 0.17f),
        SoundOption("rubberduck", "橡皮鸭", "个性音效", 0.32f),
        SoundOption("silencingshot", "消音枪", "个性音效", 0.20f),
        SoundOption("machine_skin/keyclick", "机械键盘 · 按键", "机械手感", 0.12f),
        SoundOption("machine_skin/linearaction", "机械键盘 · 线性轴", "机械手感", 0.12f),
        SoundOption("machine_skin/redswitch", "机械键盘 · 红轴", "机械手感", 0.12f),
        SoundOption("default_other", "默认 · 其他按键", "默认音效", 0.01f),
        SoundOption("default_delete", "默认 · 删除键", "默认音效", 0.02f),
        SoundOption("default_enter", "默认 · 回车键", "默认音效", 0.03f),
        SoundOption("default_space", "默认 · 空格键", "默认音效", 0.03f),
        SoundOption("tune_other", "旋律 · 其他按键", "旋律音效", 0.40f),
        SoundOption("tune_delete", "旋律 · 删除键", "旋律音效", 0.38f),
        SoundOption("tune_enter", "旋律 · 回车键", "旋律音效", 0.36f),
        SoundOption("tune_space", "旋律 · 空格键", "旋律音效", 0.40f),
    )

    fun find(id: String): SoundOption? = builtIn.firstOrNull { it.id == id }
}
