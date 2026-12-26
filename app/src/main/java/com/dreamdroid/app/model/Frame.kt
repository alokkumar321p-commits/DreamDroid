package com.dreamdroid.app.model

import android.graphics.Bitmap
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

    fun deepCopy(): AnimationFrame {
        return AnimationFrame(
            layers = layers.map { it.deepCopy() }.toMutableList(),
            activeLayerIndex = activeLayerIndex,
            thumbnail = thumbnail?.copy(Bitmap.Config.ARGB_8888, false)
        )
    }
}
