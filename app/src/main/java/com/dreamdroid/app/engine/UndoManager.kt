package com.dreamdroid.app.engine

import com.dreamdroid.app.model.DrawAction

class UndoManager(private val maxHistory: Int = 60) {
    private val undoStacks = mutableMapOf<String, ArrayDeque<DrawAction>>()
    private val redoStacks = mutableMapOf<String, ArrayDeque<DrawAction>>()

    fun keyFor(frameId: String, layerId: String): String = "${frameId}_${layerId}"

    fun recordAction(key: String, action: DrawAction) {
        val undo = undoStacks.getOrPut(key) { ArrayDeque() }
        undo.addLast(action)
        if (undo.size > maxHistory) {
            undo.removeFirst()
        }
        redoStacks[key]?.clear()
    }

    fun canUndo(currentActionCount: Int): Boolean = currentActionCount > 0

    fun canRedo(key: String): Boolean = redoStacks[key]?.isNotEmpty() == true

    fun undo(key: String, actions: MutableList<DrawAction>): Boolean {
        if (actions.isEmpty()) return false
        val removed = actions.removeAt(actions.lastIndex)
        undoStacks[key]?.removeLastOrNull()
        redoStacks.getOrPut(key) { ArrayDeque() }.addLast(removed)
        return true
    }

    fun redo(key: String, actions: MutableList<DrawAction>): Boolean {
        val redo = redoStacks[key] ?: return false
        val restored = redo.removeLastOrNull() ?: return false
        actions.add(restored)
        undoStacks.getOrPut(key) { ArrayDeque() }.addLast(restored)
        return true
    }

    fun clearKey(key: String) {
        undoStacks.remove(key)
        redoStacks.remove(key)
    }

    fun clearFrame(frameId: String) {
        val prefix = "${frameId}_"
        undoStacks.keys.removeAll { it.startsWith(prefix) }
        redoStacks.keys.removeAll { it.startsWith(prefix) }
    }
}
