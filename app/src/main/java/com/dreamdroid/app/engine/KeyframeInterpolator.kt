package com.dreamdroid.app.engine

import com.dreamdroid.app.model.EasingType
import com.dreamdroid.app.model.TimelineClip
import com.dreamdroid.app.model.TransformState

object KeyframeInterpolator {

    fun evaluate(clip: TimelineClip, globalFrame: Int): TransformState {
        val kfs = clip.keyframes
        if (kfs.isEmpty()) return clip.baseTransform

        val localFrame = globalFrame - clip.startFrame
        if (localFrame <= kfs.first().localFrame) return kfs.first().toState()
        if (localFrame >= kfs.last().localFrame) return kfs.last().toState()

        for (i in 0 until kfs.lastIndex) {
            val k0 = kfs[i]
            val k1 = kfs[i + 1]
            if (localFrame in k0.localFrame..k1.localFrame) {
                val span = (k1.localFrame - k0.localFrame).coerceAtLeast(1).toFloat()
                val rawT = ((localFrame - k0.localFrame) / span).coerceIn(0f, 1f)
                val t = applyEasing(rawT, k0.easing)
                return TransformState(
                    x = lerp(k0.x, k1.x, t),
                    y = lerp(k0.y, k1.y, t),
                    scale = lerp(k0.scale, k1.scale, t),
                    rotation = lerp(k0.rotation, k1.rotation, t),
                    opacity = lerp(k0.opacity, k1.opacity, t).coerceIn(0f, 1f),
                    blurRadius = lerp(k0.blurRadius, k1.blurRadius, t).coerceIn(0f, 25f)
                )
            }
        }
        return clip.baseTransform
    }

    fun applyEasing(t: Float, easing: EasingType): Float {
        return when (easing) {
            EasingType.LINEAR -> t
            EasingType.EASE_IN -> t * t * t
            EasingType.EASE_OUT -> {
                val u = 1f - t
                1f - u * u * u
            }
            EasingType.EASE_IN_OUT -> {
                if (t < 0.5f) {
                    4f * t * t * t
                } else {
                    val f = -2f * t + 2f
                    1f - (f * f * f) / 2f
                }
            }
        }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
