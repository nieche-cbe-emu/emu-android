package com.nieche.emu

import android.media.AudioAttributes
import android.media.MediaPlayer
import org.json.JSONObject

class AudioOut {
    private var mp: MediaPlayer? = null
    private var curPath: String? = null
    private var active = false
    private var gamePaused = false
    private var bgm: String? = null
    private var bgmPaused = false

    private val logged = mutableSetOf<String>()

    var enabled = true
        set(v) {
            if (field == v) return
            field = v
            if (!v) halt()
            else if (!bgmPaused) bgm?.let { play(it, true) }
        }

    var held = false
        set(v) {
            if (field == v) return
            field = v
            refresh()
        }

    fun handle(ev: JSONObject) {
        when (ev.optString("op")) {
            "stop" -> { bgm = null; silence() }
            "pause" -> { bgmPaused = true; if (active) { gamePaused = true; refresh() } }
            "resume" -> {
                bgmPaused = false
                val b = bgm
                if (enabled && mp == null && b != null) play(b, true)
                else if (gamePaused) { gamePaused = false; refresh() }
            }
            "play" -> {
                val path = ev.optString("path").takeIf { it.isNotEmpty() && it != "null" } ?: return
                val loop = ev.optBoolean("loop")
                bgm = if (loop) path else null
                bgmPaused = false
                if (enabled) play(path, loop)
            }
        }
    }

    private fun refresh() {
        val p = mp ?: return
        val want = active && !gamePaused && !held
        try {
            if (want && !p.isPlaying) p.start()
            else if (!want && p.isPlaying) p.pause()
        } catch (_: IllegalStateException) {
            halt()
        }
    }

    private fun play(path: String, loop: Boolean) {
        val p = mp
        if (p != null && curPath == path) {
            try {
                p.isLooping = loop
                p.seekTo(0)
                active = true
                gamePaused = false
                refresh()
                return
            } catch (_: IllegalStateException) {

            }
        }
        halt()
        try {
            val n = MediaPlayer()
            mp = n
            curPath = path
            n.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            n.setDataSource(path)
            n.isLooping = loop
            n.setOnCompletionListener { if (mp === it && !it.isLooping) active = false }
            n.setOnErrorListener { bad, what, extra ->
                android.util.Log.w("nieche", "音频出错 what=$what extra=$extra")
                if (mp === bad) halt()
                true
            }
            n.prepare()
            active = true
            refresh()

            if (logged.add(path)) {
                android.util.Log.i("nieche", "音频开始播放 $path loop=$loop")
            }
        } catch (e: Throwable) {
            android.util.Log.w("nieche", "放不了 $path: ${e.message}")
            halt()
        }
    }

    private fun silence() {
        active = false
        gamePaused = false
        val p = mp ?: return
        try {
            if (p.isPlaying) p.pause()
            p.seekTo(0)
        } catch (_: IllegalStateException) {
            halt()
        }
    }

    fun stop() {
        bgm = null
        halt()
    }

    private fun halt() {
        active = false
        gamePaused = false
        curPath = null
        val p = mp ?: return
        mp = null
        try { p.stop() } catch (_: IllegalStateException) {}
        p.release()
    }
}
