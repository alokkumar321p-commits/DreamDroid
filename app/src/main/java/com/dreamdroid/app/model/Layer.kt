package com.dreamdroid.app.model

import android.graphics.Bitmap
import android.graphics.PorterDuff
import java.util.UUID

enum class LayerBlendMode(val label: String, val shortCode: String, val porterDuff: PorterDuff.Mode) {
    NORMAL("Normal", "N", PorterDuff.Mode.SRC_OVER),
    MULTIPLY("Multiply", "M", PorterDuff.Mode.MULTIPLY),
    SCREEN("Screen", "S", PorterDuff.Mode.SCREEN),
    OVERLAY("Overlay", "O", PorterDuff.Mode.OVERLAY),
    DARKEN("Darken", "D", PorterDuff.Mode.DARKEN),
    LIGHTEN("Lighten", "L", PorterDuff.Mode.LIGHTEN)
}

data class Layer(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "Layer 1",
    var isVisible: Boolean = true,
    var opacity: Float = 1f,
    var blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    var isAlphaLocked: Boolean = false,
    var isClippingMask: Boolean = false,
    val actions: MutableList<DrawAction> = mutableListOf(),
    var thumbnail: Bitmap? = null
) {
    fun deepCopy(newName: String = name): Layer {
        return Layer(
            name = newName,
            isVisible = isVisible,
            opacity = opacity,
            blendMode = blendMode,
            isAlphaLocked = isAlphaLocked,
            isClippingMask = isClippingMask,
            actions = actions.map { it.deepCopy() }.toMutableList(),
            thumbnail = thumbnail?.copy(Bitmap.Config.ARGB_8888, false)
        )
    }
}
