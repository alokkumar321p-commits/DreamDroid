package com.dreamdroid.app.model

enum class EasingType(val label: String) {
    LINEAR("Linear"),
    EASE_IN("Ease In"),
    EASE_OUT("Ease Out"),
    EASE_IN_OUT("Ease In-Out")
}

data class TransformState(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val opacity: Float = 1f,
    val blurRadius: Float = 0f
)

data class TransformKeyframe(
    val localFrame: Int,
    var x: Float = 0f,
    var y: Float = 0f,
    var scale: Float = 1f,
    var rotation: Float = 0f,
    var opacity: Float = 1f,
    var blurRadius: Float = 0f,
    var easing: EasingType = EasingType.EASE_IN_OUT
) {
    fun toState(): TransformState = TransformState(x, y, scale, rotation, opacity, blurRadius)
}
