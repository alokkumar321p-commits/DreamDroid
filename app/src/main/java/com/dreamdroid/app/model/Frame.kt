package com.dreamdroid.app.model

import android.graphics.Bitmap
import java.util.UUID

data class AnimationFrame(
    val id: String = UUID.randomUUID().toString(),
    val layers: MutableList<Layer> = mutableListOf(Layer()),
    var activeLayerIndex: Int = 0,
    var thumbnail: Bitmap? = null
) {
    val activeLayer: Layer
        get() = layers[activeLayerIndex.coerceIn(0, layers.lastIndex)]

    fun deepCopy(): AnimationFrame {
        return AnimationFrame(
            layers = layers.map { it.deepCopy() }.toMutableList(),
            activeLayerIndex = activeLayerIndex,
            thumbnail = thumbnail?.copy(Bitmap.Config.ARGB_8888, false)
        )
    }
}
