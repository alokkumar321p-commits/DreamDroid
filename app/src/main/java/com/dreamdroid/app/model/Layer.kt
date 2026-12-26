package com.dreamdroid.app.model

import java.util.UUID

/**
 * Modular Layer model.
 * Milestone 1 uses 1 default drawing layer per frame;
 * Milestone 2 will expose multi-layer creation, reordering, visibility, and blend modes.
 */
data class Layer(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "Layer 1",
    var isVisible: Boolean = true,
    var opacity: Float = 1f,
    val strokes: MutableList<Stroke> = mutableListOf()
) {
    fun deepCopy(): Layer {
        return Layer(
            name = name,
            isVisible = isVisible,
            opacity = opacity,
            strokes = strokes.map { it.deepCopy() }.toMutableList()
        )
    }
}
