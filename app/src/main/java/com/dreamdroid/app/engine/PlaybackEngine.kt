package com.dreamdroid.app.engine

import kotlinx.coroutines.*

class PlaybackEngine(
    private val scope: CoroutineScope,
    private val onAdvanceFrame: () -> Unit
) {
    private var job: Job? = null
    var isPlaying: Boolean = false
        private set

    fun start(fpsProvider: () -> Int) {
        if (isPlaying) return
        isPlaying = true
        job = scope.launch(Dispatchers.Main) {
            while (isActive && isPlaying) {
                val fps = fpsProvider().coerceIn(1, 60)
                val frameDelayMs = 1000L / fps
                onAdvanceFrame()
                delay(frameDelayMs)
            }
        }
    }

    fun stop() {
        isPlaying = false
        job?.cancel()
        job = null
    }

    fun toggle(fpsProvider: () -> Int): Boolean {
        if (isPlaying) stop() else start(fpsProvider)
        return isPlaying
    }
}
