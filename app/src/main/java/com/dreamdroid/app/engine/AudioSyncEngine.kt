package com.dreamdroid.app.engine

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import com.dreamdroid.app.model.AnimationProject
import kotlin.math.abs

class AudioSyncEngine(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null
    private var preparedUri: Uri? = null
    private var isPrepared = false

    private fun ensurePrepared(uri: Uri): Boolean {
        if (preparedUri == uri && isPrepared && mediaPlayer != null) {
            return true
        }
        release()
        return try {
            val mp = MediaPlayer()
            mp.setDataSource(context, uri)
            mp.prepare()
            mediaPlayer = mp
            preparedUri = uri
            isPrepared = true
            true
        } catch (_: Exception) {
            release()
            false
        }
    }

    fun syncAndPlay(project: AnimationProject) {
        val clip = project.firstVisibleAudioClip()
        val uri = clip?.audioUri
        if (clip == null || uri == null) {
            pause()
            return
        }
        if (!ensurePrepared(uri)) return
        val mp = mediaPlayer ?: return

        val playhead = project.currentPlayheadFrame
        if (clip.containsGlobalFrame(playhead)) {
            val offsetMs = ((playhead - clip.startFrame) * 1000L / project.fps.coerceAtLeast(1)).toInt()
            val safeOffset = offsetMs.coerceIn(0, (mp.duration - 50).coerceAtLeast(0))
            try {
                mp.seekTo(safeOffset)
                if (!mp.isPlaying) mp.start()
            } catch (_: Exception) {}
        } else {
            pause()
        }
    }

    fun onFrameTick(project: AnimationProject) {
        val clip = project.firstVisibleAudioClip()
        val uri = clip?.audioUri
        if (clip == null || uri == null) {
            pause()
            return
        }
        if (!ensurePrepared(uri)) return
        val mp = mediaPlayer ?: return

        val playhead = project.currentPlayheadFrame
        if (!clip.containsGlobalFrame(playhead)) {
            pause()
            return
        }

        val expectedMs = ((playhead - clip.startFrame) * 1000L / project.fps.coerceAtLeast(1)).toInt()
        if (expectedMs >= mp.duration) {
            pause()
            return
        }

        try {
            if (!mp.isPlaying) {
                mp.seekTo(expectedMs.coerceIn(0, (mp.duration - 50).coerceAtLeast(0)))
                mp.start()
            } else {
                // Re-sync if drift exceeds 280ms (e.g., after timeline loop wrap)
                val drift = abs(mp.currentPosition - expectedMs)
                if (drift > 280) {
                    mp.seekTo(expectedMs.coerceIn(0, (mp.duration - 50).coerceAtLeast(0)))
                }
            }
        } catch (_: Exception) {}
    }

    fun pause() {
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
            }
        } catch (_: Exception) {}
    }

    fun release() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {}
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        preparedUri = null
        isPrepared = false
    }
}
