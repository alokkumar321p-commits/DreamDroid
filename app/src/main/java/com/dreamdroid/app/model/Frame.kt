package com.dreamdroid.app.model

import android.graphics.Bitmap
import android.graphics.Matrix
import java.util.UUID

data class AnimationFrame(
    val id: String = UUID.randomUUID().toString(),
    val layers: MutableList<Layer> = mutableListOf(Layer(name = "Layer 1")),
    var activeLayerIndex: Int = 0,
    var thumbnail: Bitmap? = null
) {
    val activeLayer: Layer
        get() = layers[activeLayerIndex.coerceIn(0, layers.lastIndex)]

    fun addLayer(): Layer {
        val nextNum = layers.size + 1
        val newLayer = Layer(name = "Layer $nextNum")
        val insertIdx = (activeLayerIndex + 1).coerceIn(0, layers.size)
        layers.add(insertIdx, newLayer)
        activeLayerIndex = insertIdx
        return newLayer
    }

    fun duplicateActiveLayer(): Layer {
        val src = activeLayer
        val copy = src.deepCopy(newName = "${src.name} Copy")
        val insertIdx = (activeLayerIndex + 1).coerceIn(0, layers.size)
        layers.add(insertIdx, copy)
        activeLayerIndex = insertIdx
        return copy
    }

    fun moveActiveLayerUp(): Boolean {
        if (activeLayerIndex >= layers.lastIndex) return false
        val layer = layers.removeAt(activeLayerIndex)
        activeLayerIndex += 1
        layers.add(activeLayerIndex, layer)
        return true
    }

    fun moveActiveLayerDown(): Boolean {
        if (activeLayerIndex <= 0) return false
        val layer = layers.removeAt(activeLayerIndex)
        activeLayerIndex -= 1
        layers.add(activeLayerIndex, layer)
        return true
    }

    fun mergeActiveLayerDown(): Boolean {
        if (activeLayerIndex <= 0) return false
        val upper = layers.removeAt(activeLayerIndex)
        val lower = layers[activeLayerIndex - 1]
        lower.actions.addAll(upper.actions)
        activeLayerIndex -= 1
        return true
    }

    fun flipActiveLayer(horizontal: Boolean, stageWidth: Int, stageHeight: Int) {
        val layer = activeLayer
        val newActions = layer.actions.map { action ->
            when (action) {
                is Stroke -> action.copy(
                    points = action.points.map { p ->
                        p.copy(
                            x = if (horizontal) stageWidth - p.x else p.x,
                            y = if (!horizontal) stageHeight - p.y else p.y
                        )
                    }.toMutableList()
                )
                is ShapeAction -> action.copy(
                    x1 = if (horizontal) stageWidth - action.x1 else action.x1,
                    y1 = if (!horizontal) stageHeight - action.y1 else action.y1,
                    x2 = if (horizontal) stageWidth - action.x2 else action.x2,
                    y2 = if (!horizontal) stageHeight - action.y2 else action.y2
                )
                is FillAction -> {
                    val m = Matrix().apply {
                        if (horizontal) postScale(-1f, 1f, action.bitmap.width * 0.5f, action.bitmap.height * 0.5f)
                        else postScale(1f, -1f, action.bitmap.width * 0.5f, action.bitmap.height * 0.5f)
                    }
                    val flipped = Bitmap.createBitmap(
                        action.bitmap, 0, 0, action.bitmap.width, action.bitmap.height, m, true
                    )
                    action.copy(bitmap = flipped)
                }
            }
        }
        layer.actions.clear()
        layer.actions.addAll(newActions)
    }

    fun deepCopy(): AnimationFrame {
        return AnimationFrame(
            layers = layers.map { it.deepCopy() }.toMutableList(),
            activeLayerIndex = activeLayerIndex,
            thumbnail = thumbnail?.copy(Bitmap.Config.ARGB_8888, false)
        )
    }
}
