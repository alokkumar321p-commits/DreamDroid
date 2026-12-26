package com.dreamdroid.app.model

import android.graphics.Bitmap
import android.graphics.Color

enum class ToolType {
    BRUSH,
    ERASER,
    FILL,
    EYEDROPPER,
    TRANSFORM
}

enum class BrushPreset(val label: String, val subtitle: String) {
    STUDIO_PEN("Studio Pen", "Crisp velocity-tapered ink line"),
    MONOLINE("Monoline", "Clean uniform outline for animation"),
    AIRBRUSH("Soft Airbrush", "Feathered soft shading & glow"),
    PENCIL("Sketch Pencil", "Light textured rough sketching"),
    MARKER("Marker", "Smooth flat semi-translucent fill")
}

data class BrushSettings(
    var toolType: ToolType = ToolType.BRUSH,
    var preset: BrushPreset = BrushPreset.STUDIO_PEN,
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

sealed class DrawAction {
    abstract fun deepCopy(): DrawAction
}

data class Stroke(
    val toolType: ToolType,
    val preset: BrushPreset = BrushPreset.STUDIO_PEN,
    val color: Int,
    val opacity: Int,
    val baseSize: Float,
    val alphaLock: Boolean = false,
    val points: MutableList<StrokePoint> = mutableListOf()
) : DrawAction() {
    override fun deepCopy(): Stroke {
        return Stroke(
            toolType = toolType,
            preset = preset,
            color = color,
            opacity = opacity,
            baseSize = baseSize,
            alphaLock = alphaLock,
            points = points.map { it.copy() }.toMutableList()
        )
    }
}

data class FillAction(
    val bitmap: Bitmap,
    val alphaLock: Boolean = false
) : DrawAction() {
    override fun deepCopy(): FillAction {
        return FillAction(
            bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false),
            alphaLock = alphaLock
        )
    }
}
