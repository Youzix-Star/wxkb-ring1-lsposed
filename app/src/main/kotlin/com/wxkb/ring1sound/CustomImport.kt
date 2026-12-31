package com.wxkb.ring1sound

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream

/** 读取并校验用户通过系统文件选择器挑出的音频。校验失败时抛出 [IllegalArgumentException]。 */
object CustomImport {

    data class Result(val name: String, val bytes: ByteArray, val durationMs: Long)

    fun readAudio(context: Context, uri: Uri): Result {
        var name = "custom_audio"
        var declaredSize = -1L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    declaredSize = cursor.getLong(sizeIndex)
                }
            }
        }
        if (declaredSize > SoundCatalog.MAX_CUSTOM_BYTES) {
            throw IllegalArgumentException(
                "文件大小为 ${formatSize(declaredSize)}，超过 2 MB 上限",
            )
        }

        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > SoundCatalog.MAX_CUSTOM_BYTES) {
                    throw IllegalArgumentException("文件超过 2 MB 上限")
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: throw IllegalArgumentException("无法读取所选文件")

        if (bytes.isEmpty()) {
            throw IllegalArgumentException("所选文件为空")
        }

        val durationMs = readDuration(context, uri)
        if (durationMs <= 0L) {
            throw IllegalArgumentException("无法识别该音频文件，请换一个文件")
        }
        if (durationMs > SoundCatalog.MAX_CUSTOM_DURATION_MS) {
            throw IllegalArgumentException(
                "音频时长为 ${"%.1f".format(durationMs / 1000.0)} 秒，超过 10 秒上限",
            )
        }
        return Result(name = name, bytes = bytes, durationMs = durationMs)
    }

    private fun readDuration(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (t: Throwable) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}
