package com.wxkb.ring1sound

import android.content.Context
import android.content.SharedPreferences
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import java.io.File

/** 设置页与 Hook 进程共享的全部配置。 */
data class AppSettings(
    val soundId: String = SoundCatalog.DEFAULT_SOUND,
    val customName: String = "",
    val volumeScale: Float = 1.0f,
    val colorMode: ColorSchemeMode = ColorSchemeMode.System,
    val smoothCorners: Boolean = true,
    val blurEnabled: Boolean = true,
    /** 自定义音频版本号，每次导入/删除加一，Hook 侧据此重新加载音频 */
    val soundRev: Int = 0,
    /** 当前音效来自哪个导入的音效包（内置音效为空） */
    val selectedPack: String = "",
    /** 当前音效在音效包里的 ID，用于界面高亮 */
    val selectedPackSound: String = "",
)

/**
 * 设置的唯一持有者。
 *
 * 配置通过 LSPosed Remote Preferences（group = "config"）与微信输入法进程里的 Hook 实时同步：
 * - 模块 App 通过 [XposedService.getRemotePreferences] 写入；
 * - Hook 侧通过 XposedModule.getRemotePreferences("config") 读取并监听变更；
 * - 尚未连接 LSPosed 时退回本机 SharedPreferences 暂存，连接后自动迁移并补传自定义音频。
 */
class SettingsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val local: SharedPreferences =
        appContext.createDeviceProtectedStorageContext()
            .getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var remote: SharedPreferences? = null

    @Volatile
    private var service: XposedService? = null

    private val customFile: File = File(appContext.filesDir, "custom_sound.bin")

    private val _settings = MutableStateFlow(readFrom(local))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _frameworkInfo = MutableStateFlow("")
    val frameworkInfo: StateFlow<String> = _frameworkInfo.asStateFlow()

    private val _scope = MutableStateFlow<List<String>>(emptyList())
    val scope: StateFlow<List<String>> = _scope.asStateFlow()

    /** LSPosed 服务绑定 / 解绑时调用。传 null 表示服务已断开。 */
    @Synchronized
    fun attachService(newService: XposedService?) {
        service = newService
        if (newService == null) {
            remote = null
            _connected.value = false
            _frameworkInfo.value = ""
            _scope.value = emptyList()
            _settings.value = readFrom(local)
            return
        }
        try {
            val prefs = newService.getRemotePreferences(REMOTE_GROUP)
            // 首次连接或离线期间改过设置：把本机设置迁移/覆盖到 Remote Preferences，供 Hook 进程读取
            if (local.getBoolean(KEY_LOCAL_DIRTY, false) ||
                (!prefs.contains(KEY_SOUND) && local.contains(KEY_SOUND))
            ) {
                writeTo(prefs, readFrom(local))
                local.edit().putBoolean(KEY_LOCAL_DIRTY, false).apply()
            }
            // 补传此前未能上传的自定义音频
            if (local.getBoolean(KEY_PENDING_CUSTOM, false)) {
                val bytes = if (customFile.exists() && customFile.length() > 0) customFile.readBytes() else null
                if (bytes != null && writeRemoteCustom(newService, bytes)) {
                    local.edit().putBoolean(KEY_PENDING_CUSTOM, false).apply()
                }
            } else if (prefs.getString(KEY_SOUND, "") == SoundCatalog.SOUND_CUSTOM &&
                customFile.exists() && customFile.length() > 0
            ) {
                // 远端自定义音频丢失时用本机缓存补齐
                val existing = runCatching { newService.listRemoteFiles().contains(SoundCatalog.REMOTE_CUSTOM_FILE) }
                    .getOrDefault(false)
                if (!existing) {
                    writeRemoteCustom(newService, customFile.readBytes())
                }
            }
            remote = prefs
            _frameworkInfo.value = buildString {
                append(newService.frameworkName)
                val version = newService.frameworkVersion
                if (!version.isNullOrBlank()) append(' ').append(version)
            }.ifBlank { "LSPosed" }
            _scope.value = runCatching { newService.scope }.getOrDefault(emptyList())
            _connected.value = true
            _settings.value = readFrom(prefs)
        } catch (t: Throwable) {
            Log.w(TAG, "attachService failed", t)
            remote = null
            _connected.value = false
            _settings.value = readFrom(local)
        }
    }

    // ---------------------------------------------------------------- 单字段更新

    @Synchronized
    fun setSoundId(id: String) {
        apply(
            _settings.value.copy(
                soundId = id,
                selectedPack = "",
                selectedPackSound = "",
            ),
        )
    }

    @Synchronized
    fun setVolumeScale(scale: Float) {
        apply(_settings.value.copy(volumeScale = scale.coerceIn(MIN_VOLUME, MAX_VOLUME)))
    }

    @Synchronized
    fun setColorMode(mode: ColorSchemeMode) {
        apply(_settings.value.copy(colorMode = mode))
    }

    @Synchronized
    fun setSmoothCorners(enabled: Boolean) {
        apply(_settings.value.copy(smoothCorners = enabled))
    }

    @Synchronized
    fun setBlurEnabled(enabled: Boolean) {
        apply(_settings.value.copy(blurEnabled = enabled))
    }

    /** 在 LSPosed 管理器中弹出作用域授权面板。 */
    fun requestScope() {
        val current = service ?: return
        runCatching {
            current.requestScope(
                listOf(WeTypePackage),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(packages: List<String>) {
                        _scope.value = runCatching { current.scope }.getOrDefault(packages)
                    }

                    override fun onScopeRequestFailed(reason: String) {
                        Log.w(TAG, "scope request failed: $reason")
                    }
                },
            )
        }.onFailure { Log.w(TAG, "requestScope failed", it) }
    }

    // ---------------------------------------------------------------- 自定义音频

    /** 本机缓存的自定义音频（同时供设置页试听）。 */
    fun customAudioFile(): File? = customFile.takeIf { it.exists() && it.length() > 0 }

    /**
     * 保存导入的自定义音频并立即切换为当前音效。
     * @return true 表示已保存；已连接 LSPosed 但写入远程失败时返回 false。
     */
    @Synchronized
    fun importCustom(bytes: ByteArray, displayName: String): Boolean {
        if (!writeLocalCustom(bytes)) return false

        val current = _settings.value
        val currentService = service
        if (currentService != null) {
            val uploaded = writeRemoteCustom(currentService, bytes)
            local.edit().putBoolean(KEY_PENDING_CUSTOM, !uploaded).apply()
            if (!uploaded) return false
        } else {
            local.edit().putBoolean(KEY_PENDING_CUSTOM, true).apply()
        }
        apply(
            current.copy(
                soundId = SoundCatalog.SOUND_CUSTOM,
                customName = displayName,
                soundRev = current.soundRev + 1,
                selectedPack = "",
                selectedPackSound = "",
            ),
        )
        return true
    }

    /**
     * 选择导入音效包里的某个音效：把该音效复制为自定义音频并同步给 Hook 进程。
     * @return true 表示已保存；已连接 LSPosed 但写入远程失败时返回 false。
     */
    @Synchronized
    fun selectPackSound(
        packId: String,
        packName: String,
        sound: SoundOption,
        audioFile: java.io.File,
    ): Boolean {
        val bytes = try {
            audioFile.readBytes()
        } catch (t: Throwable) {
            Log.w(TAG, "read pack sound failed", t)
            return false
        }
        if (bytes.isEmpty() || !writeLocalCustom(bytes)) return false

        val current = _settings.value
        val currentService = service
        if (currentService != null) {
            val uploaded = writeRemoteCustom(currentService, bytes)
            local.edit().putBoolean(KEY_PENDING_CUSTOM, !uploaded).apply()
            if (!uploaded) return false
        } else {
            local.edit().putBoolean(KEY_PENDING_CUSTOM, true).apply()
        }
        apply(
            current.copy(
                soundId = SoundCatalog.SOUND_CUSTOM,
                customName = "$packName · ${sound.title}",
                soundRev = current.soundRev + 1,
                selectedPack = packId,
                selectedPackSound = sound.id,
            ),
        )
        return true
    }

    /** 删除音效包后同步清理当前选择。 */
    @Synchronized
    fun onPackRemoved(packId: String) {
        val current = _settings.value
        if (current.selectedPack != packId) return
        if (current.soundId == SoundCatalog.SOUND_CUSTOM) {
            removeCustom()
        } else {
            apply(current.copy(selectedPack = "", selectedPackSound = ""))
        }
    }

    @Synchronized
    fun removeCustom() {
        runCatching { customFile.delete() }
        local.edit().putBoolean(KEY_PENDING_CUSTOM, false).apply()
        service?.let { s -> runCatching { s.deleteRemoteFile(SoundCatalog.REMOTE_CUSTOM_FILE) } }
        val current = _settings.value
        apply(
            current.copy(
                customName = "",
                soundId = if (current.soundId == SoundCatalog.SOUND_CUSTOM) SoundCatalog.DEFAULT_SOUND else current.soundId,
                soundRev = current.soundRev + 1,
                selectedPack = "",
                selectedPackSound = "",
            ),
        )
    }

    // ---------------------------------------------------------------- 内部实现

    private fun writeLocalCustom(bytes: ByteArray): Boolean = try {
        customFile.parentFile?.mkdirs()
        val tmp = File(customFile.parentFile, "custom_sound.tmp")
        tmp.writeBytes(bytes)
        if (tmp.length() != bytes.size.toLong()) {
            tmp.delete()
            false
        } else {
            if (customFile.exists()) customFile.delete()
            tmp.renameTo(customFile)
        }
    } catch (t: Throwable) {
        Log.w(TAG, "save custom file failed", t)
        false
    }

    private fun apply(next: AppSettings) {
        writeTo(local, next)
        val r = remote
        if (r != null) {
            try {
                writeTo(r, next)
                local.edit().putBoolean(KEY_LOCAL_DIRTY, false).apply()
            } catch (t: Throwable) {
                Log.w(TAG, "write remote preferences failed", t)
                local.edit().putBoolean(KEY_LOCAL_DIRTY, true).apply()
            }
        } else {
            local.edit().putBoolean(KEY_LOCAL_DIRTY, true).apply()
        }
        _settings.value = next
    }

    private fun writeTo(prefs: SharedPreferences, s: AppSettings) {
        prefs.edit()
            .putString(KEY_SOUND, s.soundId)
            .putString(KEY_CUSTOM_NAME, s.customName)
            .putFloat(KEY_VOLUME, s.volumeScale)
            .putString(KEY_COLOR_MODE, s.colorMode.name)
            .putBoolean(KEY_SMOOTH, s.smoothCorners)
            .putBoolean(KEY_BLUR, s.blurEnabled)
            .putInt(KEY_SOUND_REV, s.soundRev)
            .putString(KEY_SELECTED_PACK, s.selectedPack)
            .putString(KEY_SELECTED_PACK_SOUND, s.selectedPackSound)
            .apply()
    }

    private fun readFrom(prefs: SharedPreferences): AppSettings = try {
        AppSettings(
            soundId = prefs.getString(KEY_SOUND, SoundCatalog.DEFAULT_SOUND) ?: SoundCatalog.DEFAULT_SOUND,
            customName = prefs.getString(KEY_CUSTOM_NAME, "") ?: "",
            volumeScale = prefs.getFloat(KEY_VOLUME, 1.0f).coerceIn(MIN_VOLUME, MAX_VOLUME),
            colorMode = parseColorMode(prefs.getString(KEY_COLOR_MODE, ColorSchemeMode.System.name)),
            smoothCorners = prefs.getBoolean(KEY_SMOOTH, true),
            blurEnabled = prefs.getBoolean(KEY_BLUR, true),
            soundRev = prefs.getInt(KEY_SOUND_REV, 0),
            selectedPack = prefs.getString(KEY_SELECTED_PACK, "") ?: "",
            selectedPackSound = prefs.getString(KEY_SELECTED_PACK_SOUND, "") ?: "",
        )
    } catch (t: Throwable) {
        Log.w(TAG, "read preferences failed", t)
        AppSettings()
    }

    private fun writeRemoteCustom(target: XposedService, bytes: ByteArray): Boolean = try {
        // openRemoteFile 不会截断已有内容，先删再写保证长度正确
        runCatching { target.deleteRemoteFile(SoundCatalog.REMOTE_CUSTOM_FILE) }
        ParcelFileDescriptor.AutoCloseOutputStream(target.openRemoteFile(SoundCatalog.REMOTE_CUSTOM_FILE)).use { out ->
            out.write(bytes)
            out.flush()
        }
        true
    } catch (t: Throwable) {
        Log.w(TAG, "write remote custom failed", t)
        false
    }

    private fun parseColorMode(name: String?): ColorSchemeMode =
        ColorSchemeMode.entries.firstOrNull { it.name == name } ?: ColorSchemeMode.System

    companion object {
        private const val TAG = "WxkbRing1Sound"
        private const val LOCAL_PREFS = "local_config"
        private const val REMOTE_GROUP = "config"
        const val WeTypePackage = "com.tencent.wetype"

        private const val KEY_SOUND = "sound_id"
        private const val KEY_CUSTOM_NAME = "custom_name"
        private const val KEY_VOLUME = "volume_multiplier"
        private const val KEY_COLOR_MODE = "color_mode"
        private const val KEY_SMOOTH = "smooth_corners"
        private const val KEY_BLUR = "blur_enabled"
        private const val KEY_PENDING_CUSTOM = "custom_pending_upload"
        private const val KEY_SOUND_REV = "sound_rev"
        private const val KEY_LOCAL_DIRTY = "local_dirty"
        private const val KEY_SELECTED_PACK = "selected_pack"
        private const val KEY_SELECTED_PACK_SOUND = "selected_pack_sound"

        const val MIN_VOLUME = 0.2f
        const val MAX_VOLUME = 2.0f
    }
}
