package com.wxkb.ring1sound

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import java.io.File

/** 设置页里试听音效用的轻量播放器，只保留一个 MediaPlayer 实例。 */
class SoundPreview(context: Context) {

    private val appContext = context.applicationContext
    private var player: MediaPlayer? = null

    fun playAsset(soundId: String) {
        stop()
        val option = SoundCatalog.find(soundId) ?: return
        try {
            val afd = appContext.assets.openFd("sounds/${option.id}.ogg")
            val mp = newPlayer()
            afd.use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            start(mp)
        } catch (t: Throwable) {
            Log.w(TAG, "preview asset $soundId failed", t)
        }
    }

    fun playFile(file: File?) {
        stop()
        if (file == null || !file.exists()) return
        try {
            val mp = newPlayer()
            mp.setDataSource(file.absolutePath)
            start(mp)
        } catch (t: Throwable) {
            Log.w(TAG, "preview file failed", t)
        }
    }

    private fun newPlayer(): MediaPlayer = MediaPlayer().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
    }

    private fun start(mp: MediaPlayer) {
        mp.setOnCompletionListener { finished ->
            if (player === finished) player = null
            runCatching { finished.release() }
        }
        mp.setOnErrorListener { failed, _, _ ->
            if (player === failed) player = null
            runCatching { failed.release() }
            true
        }
        mp.prepare()
        mp.start()
        player = mp
    }

    fun stop() {
        val current = player ?: return
        player = null
        runCatching { current.stop() }
        runCatching { current.release() }
    }

    fun release() = stop()

    private companion object {
        const val TAG = "WxkbRing1Sound"
    }
}
