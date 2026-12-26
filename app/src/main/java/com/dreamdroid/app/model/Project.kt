package com.dreamdroid.app.model

import android.graphics.Bitmap
import android.net.Uri
import kotlin.math.roundToInt

data class AnimationProject(
    var name: String = "Untitled Dream",
    val canvasWidth: Int = 1280,
    val canvasHeight: Int = 720,
    var fps: Int = 12,
    var currentPlayheadFrame: Int = 0,
    val tracks: MutableList<TimelineTrack> = mutableListOf(),
    var selectedTrackIndex: Int = 0,
    var selectedClipId: String? = null
) {
    init {
        if (tracks.isEmpty()) {
            val initialClip = TimelineClip(
                name = "Drawing 1",
                type = TrackType.DRAWING,
                startFrame = 0,
                durationFrames = 24,
                drawingFrames = mutableListOf(AnimationFrame())
            )
            tracks.add(
                TimelineTrack(
                    name = "Draw 1",
                    type = TrackType.DRAWING,
                    clips = mutableListOf(initialClip)
                )
            )
            selectedTrackIndex = 0
            selectedClipId = initialClip.id
        }
    }

    val totalFrames: Int
        get() {
            val maxEnd = tracks.flatMap { it.clips }.maxOfOrNull { it.endFrame } ?: 24
            return maxOf(48, maxEnd)
        }

    /**
     * Exact frame count to export to MP4 (ends at the last clip's endFrame).
     */
    val exportFrameCount: Int
        get() {
            val maxEnd = tracks
                .filter { it.isVisible }
                .flatMap { it.clips }
                .maxOfOrNull { it.endFrame } ?: 24
            return maxEnd.coerceAtLeast(1)
        }

    val selectedTrack: TimelineTrack
        get() = tracks[selectedTrackIndex.coerceIn(0, tracks.lastIndex)]

    val selectedClip: TimelineClip?
        get() {
            val id = selectedClipId
            if (id != null) {
                for (t in tracks) {
                    val found = t.clips.firstOrNull { it.id == id }
                    if (found != null) return found
                }
            }
            return selectedTrack.clips.firstOrNull()
        }

    val activeDrawingFrame: AnimationFrame?
        get() {
            val clip = selectedClip ?: return null
            if (clip.type != TrackType.DRAWING) return null
            if (!clip.containsGlobalFrame(currentPlayheadFrame)) return null
            return clip.getDrawingFrameAt(currentPlayheadFrame)
        }

    fun firstVisibleAudioClip(): TimelineClip? {
        for (track in tracks) {
            if (!track.isVisible || track.type != TrackType.AUDIO) continue
            val clip = track.clips.firstOrNull { it.audioUri != null }
            if (clip != null) return clip
        }
        return null
    }

    fun selectClip(trackIndex: Int, clip: TimelineClip) {
        selectedTrackIndex = trackIndex.coerceIn(0, tracks.lastIndex)
        selectedClipId = clip.id
    }

    fun addDrawingTrack(): TimelineClip {
        val drawCount = tracks.count { it.type == TrackType.DRAWING } + 1
        val clip = TimelineClip(
            name = "Drawing $drawCount",
            type = TrackType.DRAWING,
            startFrame = currentPlayheadFrame,
            durationFrames = 24,
            drawingFrames = mutableListOf(AnimationFrame())
        )
        val track = TimelineTrack(
            name = "Draw $drawCount",
            type = TrackType.DRAWING,
            clips = mutableListOf(clip)
        )
        tracks.add(track)
        selectedTrackIndex = tracks.lastIndex
        selectedClipId = clip.id
        return clip
    }

    fun addImageTrack(name: String, bitmap: Bitmap): TimelineClip {
        val imgCount = tracks.count { it.type == TrackType.IMAGE } + 1
        val clip = TimelineClip(
            name = name.ifBlank { "Image $imgCount" },
            type = TrackType.IMAGE,
            startFrame = currentPlayheadFrame,
            durationFrames = 24,
            imageBitmap = bitmap
        )
        val track = TimelineTrack(
            name = "Img $imgCount",
            type = TrackType.IMAGE,
            clips = mutableListOf(clip)
        )
        tracks.add(track)
        selectedTrackIndex = tracks.lastIndex
        selectedClipId = clip.id
        return clip
    }

    fun addAudioTrack(name: String, uri: Uri, durationMs: Long): TimelineClip {
        val audCount = tracks.count { it.type == TrackType.AUDIO } + 1
        val durFrames = if (durationMs > 0L) {
            ((durationMs / 1000.0) * fps).roundToInt().coerceIn(1, 3600)
        } else {
            48
        }
        val clip = TimelineClip(
            name = name.ifBlank { "Audio $audCount" },
            type = TrackType.AUDIO,
            startFrame = currentPlayheadFrame,
            durationFrames = durFrames,
            audioUri = uri,
            audioDurationMs = durationMs
        )
        val track = TimelineTrack(
            name = "Aud $audCount",
            type = TrackType.AUDIO,
            clips = mutableListOf(clip)
        )
        // Put audio track at the bottom (index 0) like Procreate Dreams
        tracks.add(0, track)
        selectedTrackIndex = 0
        selectedClipId = clip.id
        return clip
    }
}
