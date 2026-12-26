package com.dreamdroid.app.model

import android.graphics.Bitmap
import android.net.Uri
import java.util.UUID

enum class TrackType {
    DRAWING,
    IMAGE,
    AUDIO
}

data class TimelineClip(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val type: TrackType,
    var startFrame: Int = 0,
    var durationFrames: Int = 24,
    // For DRAWING clips: 1 or more AnimationFrames (last frame holds if duration > frames.size)
    val drawingFrames: MutableList<AnimationFrame> = mutableListOf(),
    // For IMAGE clips: imported PNG/JPEG bitmap
    val imageBitmap: Bitmap? = null,
    // For AUDIO clips: imported audio file URI & duration
    val audioUri: Uri? = null,
    val audioDurationMs: Long = 0L,
    // Base transform when no keyframes exist
    var baseTransform: TransformState = TransformState(),
    // Keyframes sorted by localFrame (0 .. durationFrames - 1)
    val keyframes: MutableList<TransformKeyframe> = mutableListOf()
) {
    val endFrame: Int
        get() = startFrame + durationFrames

    fun containsGlobalFrame(globalFrame: Int): Boolean {
        return globalFrame in startFrame until endFrame
    }

    fun getDrawingFrameAt(globalFrame: Int): AnimationFrame? {
        if (type != TrackType.DRAWING || drawingFrames.isEmpty()) return null
        val local = (globalFrame - startFrame).coerceAtLeast(0)
        return drawingFrames[local.coerceIn(0, drawingFrames.lastIndex)]
    }

    fun getOrCreateDrawingFrameAt(globalFrame: Int): AnimationFrame? {
        if (type != TrackType.DRAWING) return null
        val local = (globalFrame - startFrame).coerceAtLeast(0)
        while (drawingFrames.size <= local) {
            drawingFrames.add(AnimationFrame())
        }
        if (local >= durationFrames) {
            durationFrames = local + 1
        }
        return drawingFrames[local]
    }

    fun findKeyframeAt(globalFrame: Int): TransformKeyframe? {
        val local = globalFrame - startFrame
        return keyframes.firstOrNull { it.localFrame == local }
    }

    fun setOrUpdateKeyframe(globalFrame: Int, state: TransformState, easing: EasingType): TransformKeyframe {
        val local = (globalFrame - startFrame).coerceIn(0, (durationFrames - 1).coerceAtLeast(0))
        val existing = keyframes.firstOrNull { it.localFrame == local }
        if (existing != null) {
            existing.x = state.x
            existing.y = state.y
            existing.scale = state.scale
            existing.rotation = state.rotation
            existing.opacity = state.opacity
            existing.easing = easing
            return existing
        }
        val kf = TransformKeyframe(
            localFrame = local,
            x = state.x,
            y = state.y,
            scale = state.scale,
            rotation = state.rotation,
            opacity = state.opacity,
            easing = easing
        )
        keyframes.add(kf)
        keyframes.sortBy { it.localFrame }
        return kf
    }

    fun removeKeyframeAt(globalFrame: Int): Boolean {
        val local = globalFrame - startFrame
        return keyframes.removeAll { it.localFrame == local }
    }
}

data class TimelineTrack(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val type: TrackType,
    var isVisible: Boolean = true,
    val clips: MutableList<TimelineClip> = mutableListOf()
)
