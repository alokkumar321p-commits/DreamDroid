package com.dreamdroid.app.engine

import android.graphics.PointF
import com.dreamdroid.app.model.EasingType
import com.dreamdroid.app.model.TimelineClip
import com.dreamdroid.app.model.TransformState

enum class PerformSmoothing(val label: String, val alpha: Float) {
    OFF("Smooth: Off", 1.0f),
    LOW("Smooth: Low", 0.65f),
    MED("Smooth: Med", 0.42f),
    HIGH("Smooth: High", 0.25f)
}

class PerformingEngine {
    var isArmed: Boolean = false
        private set
    var isRecording: Boolean = false
        private set
    var smoothing: PerformSmoothing = PerformSmoothing.MED

    private var liveState: TransformState = TransformState()
    val motionTrail: MutableList<PointF> = mutableListOf()

    fun arm(enable: Boolean) {
        isArmed = enable
        if (!enable) {
            stopRecording()
        }
    }

    fun startRecording(initialState: TransformState, stageCenterX: Float, stageCenterY: Float) {
        if (!isArmed) return
        isRecording = true
        liveState = initialState
        motionTrail.clear()
        motionTrail.add(PointF(stageCenterX + initialState.x, stageCenterY + initialState.y))
    }

    fun updateLiveTransform(target: TransformState, stageCenterX: Float, stageCenterY: Float): TransformState {
        val a = smoothing.alpha
        liveState = TransformState(
            x = liveState.x + (target.x - liveState.x) * a,
            y = liveState.y + (target.y - liveState.y) * a,
            scale = (liveState.scale + (target.scale - liveState.scale) * a).coerceIn(0.1f, 5.0f),
            rotation = liveState.rotation + (target.rotation - liveState.rotation) * a,
            opacity = target.opacity.coerceIn(0f, 1f)
        )
        motionTrail.add(PointF(stageCenterX + liveState.x, stageCenterY + liveState.y))
        if (motionTrail.size > 120) {
            motionTrail.removeAt(0)
        }
        return liveState
    }

    fun recordCurrentFrame(clip: TimelineClip, globalFrame: Int) {
        if (!isRecording) return
        if (!clip.containsGlobalFrame(globalFrame)) return
        clip.setOrUpdateKeyframe(globalFrame, liveState, EasingType.LINEAR)
    }

    fun getCurrentLiveState(): TransformState = liveState

    fun stopRecording() {
        isRecording = false
        motionTrail.clear()
    }

    fun cycleSmoothing(): PerformSmoothing {
        val entries = PerformSmoothing.entries
        smoothing = entries[(entries.indexOf(smoothing) + 1) % entries.size]
        return smoothing
    }
}
