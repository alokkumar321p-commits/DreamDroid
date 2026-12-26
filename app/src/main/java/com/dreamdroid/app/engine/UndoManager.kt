package com.dreamdroid.app.engine

import com.dreamdroid.app.model.Stroke

class UndoManager(private val maxHistory: Int = 50) {
    private val undoStacks = mutableMapOf<String, ArrayDeque<Stroke>>()
    private val redoStacks = mutableMapOf<String, ArrayDeque<Stroke>>()

    fun recordStroke(frameId: String, stroke: Stroke) {
        val undo = undoStacks.getOrPut(frameId) { ArrayDeque() }
        undo.addLast(stroke)
        if (undo.size > maxHistory) {
            undo.removeFirst()
        }
        redoStacks[frameId]?.clear()
    }

    fun canUndo(frameId: String, currentStrokeCount: Int): Boolean {
        return currentStrokeCount > 0
    }

    fun canRedo(frameId: String): Boolean {
        return redoStacks[frameId]?.isNotEmpty() == true
    }

    fun undo(frameId: String, strokes: MutableList<Stroke>): Boolean {
        if (strokes.isEmpty()) return false
        val removed = strokes.removeAt(strokes.lastIndex)
        undoStacks[frameId]?.removeLastOrNull()
        val redo = redoStacks.getOrPut(frameId) { ArrayDeque() }
        redo.addLast(removed)
        return true
    }

    fun redo(frameId: String, strokes: MutableList<Stroke>): Boolean {
        val redo = redoStacks[frameId] ?: return false
        val restored = redo.removeLastOrNull() ?: return false
        strokes.add(restored)
        undoStacks.getOrPut(frameId) { ArrayDeque() }.addLast(restored)
        return true
    }

    fun clearFrame(frameId: String) {
        undoStacks.remove(frameId)
        redoStacks.remove(frameId)
    }
}
