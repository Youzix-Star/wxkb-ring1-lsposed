package com.wxkb.ring1sound

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 一个音效包：内置的小艺音效包，或用户通过 .wxkbpack 导入的音效包。 */
data class SoundPack(
    val id: String,
    val name: String,
    val author: String,
    val description: String,
    val builtin: Boolean,
    val sounds: List<SoundOption>,
)

/**
 * 音效包仓库。
 *
 * 音效包文件扩展名为 `.wxkbpack`，本质是一个 ZIP：
 * ```
 * manifest.json            # format / id / name / author / description / sounds
 * sounds/<soundId>.<ext>   # 音频文件
 * ```
 * 导入后解压到 `filesDir/packs/<id>/`，导出时原样打包。
 */
class PackRepository(context: Context) {

    private val appContext = context.applicationContext
    private val packsDir = File(appContext.filesDir, "packs")

    private data class Loaded(
        val packs: List<SoundPack>,
        val files: Map<String, Map<String, File>>,
    )

    private val _packs = MutableStateFlow<List<SoundPack>>(emptyList())
    val packs: StateFlow<List<SoundPack>> = _packs.asStateFlow()

    @Volatile
    private var audioIndex: Map<String, Map<String, File>> = emptyMap()

    val builtinPack: SoundPack = SoundPack(
        id = BUILTIN_ID,
        name = "小艺输入法（内置）",
        author = "华为小艺输入法",
        description = "CeliaKeyboard 内置的 17 个键盘音效，随模块 APK 自带",
        builtin = true,
        sounds = SoundCatalog.builtIn,
    )

    init {
        refresh()
    }

    @Synchronized
    fun refresh() {
        val loaded = load()
        audioIndex = loaded.files
        _packs.value = loaded.packs
    }

    /** 音效包里的某个音频文件；内置音效包返回 null（使用 APK 自带资源）。 */
    fun audioFile(packId: String, soundId: String): File? =
        audioIndex[packId]?.get(soundId)?.takeIf { it.isFile }

    @Synchronized
    fun deletePack(packId: String): Boolean {
        if (packId == BUILTIN_ID || !ID_REGEX.matches(packId)) return false
        packsDir.mkdirs()
        val dir = File(packsDir, packId)
        val ok = if (dir.exists()) dir.deleteRecursively() else false
        refresh()
        return ok
    }

    /**
     * 导入系统文件选择器返回的 `.wxkbpack`。
     * 校验失败时抛出 [IllegalArgumentException]，读取失败时抛出其它异常。
     */
    @Synchronized
    fun importPack(uri: Uri): SoundPack {
        packsDir.mkdirs()
        val tmpZip = File(appContext.cacheDir, "pack_import_${System.nanoTime()}.zip")
        try {
            copyUriToFile(uri, tmpZip)
            ZipFile(tmpZip).use { zip ->
                val manifestEntry = zip.getEntry(MANIFEST_FILE)
                    ?: throw IllegalArgumentException("不是有效的音效包：缺少 manifest.json")
                if (manifestEntry.size > MAX_MANIFEST_BYTES) {
                    throw IllegalArgumentException("manifest.json 过大")
                }
                val manifestText = zip.getInputStream(manifestEntry).use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                }
                val json = try {
                    JSONObject(manifestText)
                } catch (t: Throwable) {
                    throw IllegalArgumentException("manifest.json 格式错误")
                }
                val format = json.optInt("format", 0)
                if (format != FORMAT_VERSION) {
                    throw IllegalArgumentException("不支持的音效包版本（format=$format）")
                }
                val id = json.optString("id").trim()
                if (!ID_REGEX.matches(id)) {
                    throw IllegalArgumentException("音效包 ID 无效，只能使用 1-32 位小写字母、数字和下划线")
                }
                if (id == BUILTIN_ID) {
                    throw IllegalArgumentException("音效包 ID「$id」为内置音效包保留")
                }
                val name = json.optString("name").trim()
                if (name.isEmpty() || name.length > MAX_NAME_LENGTH) {
                    throw IllegalArgumentException("音效包名称不能为空，且不超过 $MAX_NAME_LENGTH 个字符")
                }
                val author = json.optString("author").trim().take(MAX_NAME_LENGTH)
                val description = json.optString("description").trim().take(MAX_DESCRIPTION_LENGTH)
                val soundsJson = json.optJSONArray("sounds")
                    ?: throw IllegalArgumentException("缺少 sounds 列表")
                if (soundsJson.length() !in 1..MAX_SOUNDS) {
                    throw IllegalArgumentException("音效数量需在 1 到 $MAX_SOUNDS 之间")
                }

                val tempDir = File(packsDir, ".import_${System.nanoTime()}")
                if (tempDir.exists()) tempDir.deleteRecursively()
                if (!tempDir.mkdirs()) throw IllegalArgumentException("无法创建音效包目录")
                try {
                    val seenIds = mutableSetOf<String>()
                    val outSounds = JSONArray()
                    var totalBytes = 0L
                    for (i in 0 until soundsJson.length()) {
                        val item = soundsJson.optJSONObject(i)
                            ?: throw IllegalArgumentException("第 ${i + 1} 个音效格式错误")
                        val soundId = item.optString("id").trim()
                        if (!ID_REGEX.matches(soundId)) {
                            throw IllegalArgumentException("第 ${i + 1} 个音效 ID 无效：$soundId")
                        }
                        if (!seenIds.add(soundId)) {
                            throw IllegalArgumentException("音效 ID 重复：$soundId")
                        }
                        val title = item.optString("title").trim().ifEmpty { soundId }.take(MAX_NAME_LENGTH)
                        val category = item.optString("category").trim().take(MAX_CATEGORY_LENGTH)
                            .ifEmpty { "音效包" }
                        val relPath = item.optString("file").trim()
                        if (!isSafeEntryPath(relPath)) {
                            throw IllegalArgumentException("音效文件路径无效：$relPath")
                        }
                        val ext = relPath.substringAfterLast('.', "").lowercase()
                        if (ext !in ALLOWED_EXTENSIONS) {
                            throw IllegalArgumentException("不支持的音频格式：$relPath")
                        }
                        val entry = zip.getEntry(relPath)
                            ?: throw IllegalArgumentException("音效包缺少文件：$relPath")
                        if (entry.isDirectory) {
                            throw IllegalArgumentException("音效文件无效：$relPath")
                        }
                        val dst = File(tempDir, "sounds/$soundId.$ext")
                        val parent = dst.parentFile
                        if (parent != null && !parent.exists() && !parent.mkdirs()) {
                            throw IllegalArgumentException("无法写入音效包目录")
                        }
                        var written = 0L
                        zip.getInputStream(entry).use { input ->
                            FileOutputStream(dst).use { output ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    written += n
                                    totalBytes += n
                                    if (written > MAX_PACK_SOUND_BYTES) {
                                        throw IllegalArgumentException("音效「$title」超过 3 MB 上限")
                                    }
                                    if (totalBytes > MAX_PACK_TOTAL_BYTES) {
                                        throw IllegalArgumentException("音效包总大小超过 20 MB 上限")
                                    }
                                    output.write(buffer, 0, n)
                                }
                            }
                        }
                        if (written <= 0L) {
                            throw IllegalArgumentException("音效「$title」是空文件")
                        }
                        val durationMs = readDuration(dst)
                        if (durationMs <= 0L) {
                            throw IllegalArgumentException("无法识别音频「$title」，请检查文件格式")
                        }
                        if (durationMs > MAX_PACK_SOUND_DURATION_MS) {
                            throw IllegalArgumentException(
                                "音效「$title」时长 ${"%.1f".format(durationMs / 1000.0)} 秒，超过 30 秒上限",
                            )
                        }
                        outSounds.put(JSONObject().apply {
                            put("id", soundId)
                            put("title", title)
                            put("category", category)
                            put("file", "sounds/$soundId.$ext")
                            put("durationMs", durationMs)
                        })
                    }

                    val outManifest = JSONObject().apply {
                        put("format", FORMAT_VERSION)
                        put("id", id)
                        put("name", name)
                        put("author", author)
                        put("description", description)
                        put("sounds", outSounds)
                    }
                    File(tempDir, MANIFEST_FILE).writeText(outManifest.toString(2))

                    val target = File(packsDir, id)
                    if (target.exists() && !target.deleteRecursively()) {
                        throw IllegalArgumentException("无法替换已有的同名音效包")
                    }
                    if (!tempDir.renameTo(target)) {
                        throw IllegalArgumentException("无法保存音效包")
                    }
                    refresh()
                    return _packs.value.firstOrNull { it.id == id }
                        ?: throw IllegalArgumentException("音效包保存后读取失败")
                } catch (t: Throwable) {
                    tempDir.deleteRecursively()
                    throw t
                }
            }
        } finally {
            tmpZip.delete()
        }
    }

    /** 将音效包导出到系统文件选择器返回的 URI。 */
    @Synchronized
    fun exportPack(pack: SoundPack, uri: Uri): Boolean {
        return try {
            val output = appContext.contentResolver.openOutputStream(uri) ?: return false
            ZipOutputStream(output).use { zos ->
                if (pack.builtin) {
                    writeBuiltinEntries(zos, pack)
                } else {
                    val dir = File(packsDir, pack.id)
                    val manifest = File(dir, MANIFEST_FILE)
                    if (!manifest.isFile) return false
                    writeEntry(zos, MANIFEST_FILE, manifest.readBytes())
                    dir.walkTopDown()
                        .filter { it.isFile && it.name != MANIFEST_FILE }
                        .sortedBy { it.invariantSeparatorsPath }
                        .forEach { file ->
                            writeEntry(zos, file.relativeTo(dir).invariantSeparatorsPath, file.readBytes())
                        }
                }
                zos.finish()
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "export pack ${pack.id} failed", t)
            false
        }
    }

    // ---------------------------------------------------------------- 内部实现

    private fun load(): Loaded {
        val packs = mutableListOf(builtinPack)
        val files = mutableMapOf<String, Map<String, File>>()
        val dirs = packsDir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
        for (dir in dirs) {
            val parsed = readPackDir(dir) ?: continue
            if (parsed.first.id == BUILTIN_ID) continue
            packs.add(parsed.first)
            files[parsed.first.id] = parsed.second
        }
        return Loaded(packs, files)
    }

    private fun readPackDir(dir: File): Pair<SoundPack, Map<String, File>>? {
        val manifestFile = File(dir, MANIFEST_FILE)
        if (!manifestFile.isFile) return null
        return try {
            val json = JSONObject(manifestFile.readText())
            if (json.optInt("format", 0) != FORMAT_VERSION) return null
            val id = json.optString("id").trim()
            if (!ID_REGEX.matches(id)) return null
            val name = json.optString("name").trim().ifEmpty { id }
            val soundsJson = json.optJSONArray("sounds") ?: return null
            val sounds = mutableListOf<SoundOption>()
            val fileMap = mutableMapOf<String, File>()
            for (i in 0 until soundsJson.length()) {
                val item = soundsJson.optJSONObject(i) ?: continue
                val soundId = item.optString("id").trim()
                if (!ID_REGEX.matches(soundId) || fileMap.containsKey(soundId)) continue
                val rel = item.optString("file").trim()
                if (!isSafeEntryPath(rel)) continue
                val file = File(dir, rel)
                if (!file.isFile) continue
                val title = item.optString("title").trim().ifEmpty { soundId }
                val category = item.optString("category").trim().ifEmpty { "音效包" }
                val durationMs = item.optLong("durationMs", 0L)
                sounds.add(
                    SoundOption(
                        id = soundId,
                        title = title,
                        category = category,
                        durationSeconds = if (durationMs > 0L) durationMs / 1000f else 0f,
                    ),
                )
                fileMap[soundId] = file
            }
            if (sounds.isEmpty()) return null
            SoundPack(
                id = id,
                name = name,
                author = json.optString("author").trim(),
                description = json.optString("description").trim(),
                builtin = false,
                sounds = sounds,
            ) to fileMap
        } catch (t: Throwable) {
            Log.w(TAG, "skip invalid pack ${dir.name}", t)
            null
        }
    }

    private fun writeBuiltinEntries(zos: ZipOutputStream, pack: SoundPack) {
        val arr = JSONArray()
        for (sound in pack.sounds) {
            val flatId = sound.id.replace('/', '_')
            val file = "sounds/$flatId.ogg"
            arr.put(JSONObject().apply {
                put("id", flatId)
                put("title", sound.title)
                put("category", sound.category)
                put("file", file)
                put("durationMs", (sound.durationSeconds * 1000).toLong())
            })
            val bytes = appContext.assets.open("sounds/${sound.id}.ogg").use { it.readBytes() }
            writeEntry(zos, file, bytes)
        }
        val manifest = JSONObject().apply {
            put("format", FORMAT_VERSION)
            // 内置音效包导出后使用可被重新导入的 id，避免与内置保留 id 冲突
            put("id", EXPORTED_BUILTIN_ID)
            put("name", "小艺输入法")
            put("author", pack.author)
            put("description", pack.description)
            put("sounds", arr)
        }
        writeEntry(zos, MANIFEST_FILE, manifest.toString(2).toByteArray(Charsets.UTF_8))
    }

    private fun copyUriToFile(uri: Uri, dst: File) {
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("无法读取所选文件")
        input.use { from ->
            FileOutputStream(dst).use { to ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_PACK_FILE_BYTES) {
                        throw IllegalArgumentException("音效包文件过大（上限 20 MB）")
                    }
                    to.write(buffer, 0, n)
                }
                if (total == 0L) throw IllegalArgumentException("所选文件为空")
            }
        }
    }

    private fun writeEntry(zos: ZipOutputStream, path: String, bytes: ByteArray) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun readDuration(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (t: Throwable) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (ignored: Throwable) {
            }
        }
    }

    private fun isSafeEntryPath(path: String): Boolean {
        if (path.isEmpty() || path.length > 160) return false
        if (path.startsWith("/") || path.startsWith(".") || path.contains("..") || path.contains('\\')) {
            return false
        }
        return ENTRY_PATH_REGEX.matches(path)
    }

    companion object {
        private const val TAG = "WxkbRing1Sound"
        const val BUILTIN_ID = "builtin_celia"
        private const val EXPORTED_BUILTIN_ID = "celia"
        const val MANIFEST_FILE = "manifest.json"
        const val FORMAT_VERSION = 1
        const val PACK_EXTENSION = "wxkbpack"
        const val MIME_TYPE = "application/zip"

        const val MAX_SOUNDS = 64
        const val MAX_NAME_LENGTH = 60
        const val MAX_CATEGORY_LENGTH = 24
        const val MAX_DESCRIPTION_LENGTH = 200
        const val MAX_MANIFEST_BYTES = 256 * 1024L
        const val MAX_PACK_SOUND_BYTES = 3 * 1024 * 1024L
        const val MAX_PACK_TOTAL_BYTES = 20 * 1024 * 1024L
        const val MAX_PACK_FILE_BYTES = 20 * 1024 * 1024L
        const val MAX_PACK_SOUND_DURATION_MS = 30_000L

        private val ID_REGEX = Regex("[a-z0-9_]{1,32}")
        private val ENTRY_PATH_REGEX = Regex("[A-Za-z0-9_][A-Za-z0-9_./-]*")
        private val ALLOWED_EXTENSIONS = setOf("ogg", "mp3", "wav", "m4a", "flac", "aac", "opus")
    }
}
