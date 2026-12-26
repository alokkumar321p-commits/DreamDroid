package com.dreamdroid.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

object FloodFillEngine {

    /**
     * Fast scanline flood fill returning a transparent Bitmap containing only the filled pixels.
     */
    fun computeFillBitmap(
        sourceLayerBitmap: Bitmap,
        startX: Int,
        startY: Int,
        fillColor: Int,
        opacity: Int,
        alphaLock: Boolean,
        tolerance: Int = 36
    ): Bitmap? {
        val w = sourceLayerBitmap.width
        val h = sourceLayerBitmap.height
        if (startX !in 0 until w || startY !in 0 until h) return null

        val srcPixels = IntArray(w * h)
        sourceLayerBitmap.getPixels(srcPixels, 0, w, 0, 0, w, h)

        val targetColor = srcPixels[startY * w + startX]
        val targetA = Color.alpha(targetColor)
        if (alphaLock && targetA == 0) return null

        val finalFill = Color.argb(
            opacity.coerceIn(0, 255),
            Color.red(fillColor),
            Color.green(fillColor),
            Color.blue(fillColor)
        )
        if (targetColor == finalFill) return null

        val targetR = Color.red(targetColor)
        val targetG = Color.green(targetColor)
        val targetB = Color.blue(targetColor)

        val outPixels = IntArray(w * h)
        val visited = BooleanArray(w * h)

        fun matches(idx: Int): Boolean {
            if (visited[idx]) return false
            val c = srcPixels[idx]
            val a = Color.alpha(c)
            if (alphaLock && a == 0) return false
            if (targetA == 0) {
                return a <= tolerance
            }
            return abs(a - targetA) <= tolerance &&
                abs(Color.red(c) - targetR) <= tolerance &&
                abs(Color.green(c) - targetG) <= tolerance &&
                abs(Color.blue(c) - targetB) <= tolerance
        }

        // Primitive IntArray stack (x, y pairs) for zero-GC speed
        var stack = IntArray(4096)
        var sp = 0

        fun push(x: Int, y: Int) {
            if (sp + 2 >= stack.size) {
                stack = stack.copyOf(stack.size * 2)
            }
            stack[sp++] = x
            stack[sp++] = y
        }

        push(startX, startY)
        var filledCount = 0

        while (sp > 0) {
            val y = stack[--sp]
            val x = stack[--sp]
            val rowOffset = y * w

            var lx = x
            while (lx > 0 && matches(rowOffset + lx - 1)) {
                lx--
            }
            var rx = x
            while (rx < w - 1 && matches(rowOffset + rx + 1)) {
                rx++
            }

            var spanAbove = false
            var spanBelow = false

            for (cx in lx..rx) {
                val idx = rowOffset + cx
                if (!matches(idx)) continue
                visited[idx] = true
                outPixels[idx] = finalFill
                filledCount++

                if (y > 0) {
                    val upMatch = matches((y - 1) * w + cx)
                    if (!spanAbove && upMatch) {
                        push(cx, y - 1)
                        spanAbove = true
                    } else if (spanAbove && !upMatch) {
                        spanAbove = false
                    }
                }

                if (y < h - 1) {
                    val downMatch = matches((y + 1) * w + cx)
                    if (!spanBelow && downMatch) {
                        push(cx, y + 1)
                        spanBelow = true
                    } else if (spanBelow && !downMatch) {
                        spanBelow = false
                    }
                }
            }
        }

        if (filledCount == 0) return null

        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(outPixels, 0, w, 0, 0, w, h)
        return result
    }
}
