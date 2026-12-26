package com.dreamdroid.app.model

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import java.util.UUID

enum class TrackType {
    DRAWING,
    IMAGE,
    TEXT,
    AUDIO
}

data class TimelineClip(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val type: TrackType,
    var startFrame: Int = 0,
    var durationFrames: Int = 24,
    // For DRAWING clips
    val drawingFrames: MutableList<AnimationFrame> = mutableListOf(),
    // For IMAGE clips
    val imageBitmap: Bitmap? = null,
    // For TEXT clips
    var textContent: String = "",
    var textColor: Int = Color.parseColor("#111111"),
    var textSizeSp: Float = 96f,
    var textBold: Boolean = true,
    // For AUDIO clips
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

    fun getOrCreateDrawingFrameAt(globalFrame: Int, duplicatePrev: Boolean = false): AnimationFrame? {
        if (type != TrackType.DRAWING) return null
        val local = (globalFrame - startFrame).coerceAtLeast(0)
        while (drawingFrames.size <= local) {
            val nextFrame = if (duplicatePrev && drawingFrames.isNotEmpty()) {
                drawingFrames.last().deepCopy()
            } else {
                AnimationFrame()
            }
            drawingFrames.add(nextFrame)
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
            existing.blurRadius = state.blurRadius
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
            blurRadius = state.blurRadius,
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

    fun deepCopy(newStartFrame: Int = endFrame): TimelineClip {
        return TimelineClip(
            name = "$name Copy",
            type = type,
            startFrame = newStartFrame,
            durationFrames = durationFrames,
            drawingFrames = drawingFrames.map { it.deepCopy() }.toMutableList(),
            imageBitmap = imageBitmap,
            textContent = textContent,
            textColor = textColor,
            textSizeSp = textSizeSp,
            textBold = textBold,
            audioUri = audioUri,
            audioDurationMs = audioDurationMs,
            baseTransform = baseTransform.copy(),
            keyframes = keyframes.map { it.copy() }.toMutableList()
        )
    }

    fun splitAt(globalFrame: Int): TimelineClip? {
        if (globalFrame <= startFrame || globalFrame >= endFrame) return null
        val leftDur = globalFrame - startFrame
        val rightDur = endFrame - globalFrame

        val rightFrames = mutableListOf<AnimationFrame>()
        if (type == TrackType.DRAWING && drawingFrames.isNotEmpty()) {
            for (i in leftDur until drawingFrames.size) {
                rightFrames.add(drawingFrames[i].deepCopy())
            }
            if (rightFrames.isEmpty()) {
                rightFrames.add(drawingFrames.last().deepCopy())
            }
            while (drawingFrames.size > leftDur) {
                drawingFrames.removeAt(drawingFrames.lastIndex)
            }
        }

        val rightKfs = keyframes
            .filter { it.localFrame >= leftDur }
            .map { it.copy(localFrame = it.localFrame - leftDur) }
            .toMutableList()
        keyframes.removeAll { it.localFrame >= leftDur }

        durationFrames = leftDur

        return TimelineClip(
            name = "$name (2)",
            type = type,
            startFrame = globalFrame,
            durationFrames = rightDur,
            drawingFrames = rightFrames,
            imageBitmap = imageBitmap,
            textContent = textContent,
            textColor = textColor,
            textSizeSp = textSizeSp,
            textBold = textBold,
            audioUri = audioUri,
            audioDurationMs = audioDurationMs,
            baseTransform = baseTransform.copy(),
            keyframes = rightKfs
        )
    }
}

data class TimelineTrack(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val type: TrackType,
    var isVisible: Boolean = true,
    val clips: MutableList<TimelineClip> = mutableListOf()
)
