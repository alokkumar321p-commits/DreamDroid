package com.dreamdroid.app.model

data class AnimationProject(
    var name: String = "Untitled Animation",
    val canvasWidth: Int = 1280,
    val canvasHeight: Int = 720,
    var fps: Int = 12,
    val frames: MutableList<AnimationFrame> = mutableListOf(AnimationFrame()),
    var currentFrameIndex: Int = 0
) {
    val currentFrame: AnimationFrame
        get() = frames[currentFrameIndex.coerceIn(0, frames.lastIndex)]
}
