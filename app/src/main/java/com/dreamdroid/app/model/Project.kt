package com.dreamdroid.app.model

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import kotlin.math.roundToInt

enum class CanvasAspectRatio(val label: String, val shortLabel: String, val wRatio: Float, val hRatio: Float) {
    RATIO_16_9("16:9 (YouTube / Landscape)", "16:9", 16f, 9f),
    RATIO_9_16("9:16 (Reels / Shorts / TikTok)", "9:16", 9f, 16f),
    RATIO_1_1("1:1 (Instagram Square)", "1:1", 1f, 1f),
    RATIO_4_5("4:5 (Instagram Portrait)", "4:5", 4f, 5f),
    RATIO_4_3("4:3 (Classic / iPad)", "4:3", 4f, 3f),
    RATIO_21_9("21:9 (Cinematic Widescreen)", "21:9", 21f, 9f),
    CUSTOM("Custom Ratio / Size", "Custom", 16f, 9f)
}

enum class ResolutionTier(val label: String, val shortLabel: String, val shortEdgePx: Int, val bitrateBps: Int) {
    HD_720("720p HD", "720p", 720, 6_000_000),
    FHD_1080("1080p Full HD", "1080p", 1080, 12_000_000),
    QHD_1440("1440p 2K QHD", "1440p", 1440, 20_000_000),
    UHD_4K("2160p 4K UHD", "4K", 2160, 35_000_000)
}

object DimensionCalculator {
    /**
     * Computes H.264-safe (divisible by 16) width & height for any aspect ratio and quality tier up to 4K.
     */
    fun resolve(ratio: CanvasAspectRatio, tier: ResolutionTier, customW: Int = 1920, customH: Int = 1080): Pair<Int, Int> {
        if (ratio == CanvasAspectRatio.CUSTOM) {
            return Pair(align16(customW.coerceIn(256, 3840)), align16(customH.coerceIn(256, 3840)))
        }
        val base = tier.shortEdgePx.toFloat()
        val rawW: Float
        val rawH: Float
        if (ratio.wRatio >= ratio.hRatio) {
            rawH = base
            rawW = base * (ratio.wRatio / ratio.hRatio)
        } else {
            rawW = base
            rawH = base * (ratio.hRatio / ratio.wRatio)
        }
        // Cap longest edge at 3840 (4K UHD) for MediaCodec safety
        val maxEdge = maxOf(rawW, rawH)
        val scale = if (maxEdge > 3840f) 3840f / maxEdge else 1f
        return Pair(
            align16((rawW * scale).roundToInt().coerceIn(256, 3840)),
            align16((rawH * scale).roundToInt().coerceIn(256, 3840))
        )
    }

    fun align16(v: Int): Int {
        val rounded = ((v + 8) / 16) * 16
        return rounded.coerceAtLeast(16)
    }

    fun inferRatioLabel(w: Int, h: Int): String {
        val r = w.toFloat() / h.coerceAtLeast(1).toFloat()
        return when {
            kotlin.math.abs(r - 16f / 9f) < 0.05f -> "16:9"
            kotlin.math.abs(r - 9f / 16f) < 0.05f -> "9:16"
            kotlin.math.abs(r - 1f) < 0.05f -> "1:1"
            kotlin.math.abs(r - 4f / 5f) < 0.05f -> "4:5"
            kotlin.math.abs(r - 4f / 3f) < 0.05f -> "4:3"
            kotlin.math.abs(r - 21f / 9f) < 0.08f -> "21:9"
            else -> "${w}x${h}"
        }
    }

    fun inferQualityLabel(w: Int, h: Int): String {
        val shortEdge = minOf(w, h)
        return when {
            shortEdge >= 2100 -> "4K"
            shortEdge >= 1400 -> "1440p"
            shortEdge >= 1000 -> "1080p"
            else -> "720p"
        }
    }
}

data class AnimationProject(
    var name: String = "Untitled Dream",
    var canvasWidth: Int = 1920,
    var canvasHeight: Int = 1080,
    var fps: Int = 12,
    var backgroundColor: Int = Color.WHITE,
    var symmetryMode: SymmetryMode = SymmetryMode.OFF,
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

    fun addTextTrack(text: String, color: Int, sizeSp: Float = 96f): TimelineClip {
        val txtCount = tracks.count { it.type == TrackType.TEXT } + 1
        val clip = TimelineClip(
            name = text.take(10).ifBlank { "Text $txtCount" },
            type = TrackType.TEXT,
            startFrame = currentPlayheadFrame,
            durationFrames = 24,
            textContent = text,
            textColor = color,
            textSizeSp = sizeSp
        )
        val track = TimelineTrack(
            name = "Txt $txtCount",
            type = TrackType.TEXT,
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
        tracks.add(0, track)
        selectedTrackIndex = 0
        selectedClipId = clip.id
        return clip
    }
}
