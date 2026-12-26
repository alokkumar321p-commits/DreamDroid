package com.dreamdroid.app.model

import android.graphics.Color

enum class ToolType {
    BRUSH,
    ERASER
}

data class BrushSettings(
    var toolType: ToolType = ToolType.BRUSH,
    var color: Int = Color.parseColor("#111111"),
    var baseSize: Float = 14f,
    var opacity: Int = 255
)

data class StrokePoint(
    val x: Float,
    val y: Float,
    val width: Float,
    val timestamp: Long
)

data class Stroke(
    val toolType: ToolType,
    val color: Int,
    val opacity: Int,
    val baseSize: Float,
    val points: MutableList<StrokePoint> = mutableListOf()
) {
    fun deepCopy(): Stroke {
        return Stroke(
            toolType = toolType,
            color = color,
            opacity = opacity,
            baseSize = baseSize,
            points = points.map { it.copy() }.toMutableList()
        )
    }
}
