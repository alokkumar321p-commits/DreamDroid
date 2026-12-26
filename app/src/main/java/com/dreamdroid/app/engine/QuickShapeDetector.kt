package com.dreamdroid.app.engine

import com.dreamdroid.app.model.QuickShapeType
import com.dreamdroid.app.model.ShapeAction
import com.dreamdroid.app.model.Stroke
import kotlin.math.abs
import kotlin.math.hypot

object QuickShapeDetector {

    /**
     * Analyzes a hand-drawn stroke when the user holds at the end of a stroke (Procreate QuickShape).
     * Detects Straight Line, Circle/Ellipse, or Rectangle.
     */
    fun detect(stroke: Stroke): ShapeAction? {
        val pts = stroke.points
        if (pts.size < 6) return null

        val first = pts.first()
        val last = pts.last()

        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var pathLen = 0f

        for (i in pts.indices) {
            val p = pts[i]
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
            if (i > 0) {
                pathLen += hypot((p.x - pts[i - 1].x).toDouble(), (p.y - pts[i - 1].y).toDouble()).toFloat()
            }
        }

        val bboxW = (maxX - minX).coerceAtLeast(1f)
        val bboxH = (maxY - minY).coerceAtLeast(1f)
        val diag = hypot(bboxW.toDouble(), bboxH.toDouble()).toFloat()
        if (diag < 25f) return null

        val endDist = hypot((last.x - first.x).toDouble(), (last.y - first.y).toDouble()).toFloat()

        // 1. Straight Line check: path length closely matches start-to-end distance
        if (endDist > 25f && pathLen / endDist < 1.18f) {
            return ShapeAction(
                shapeType = QuickShapeType.LINE,
                x1 = first.x,
                y1 = first.y,
                x2 = last.x,
                y2 = last.y,
                color = stroke.color,
                opacity = stroke.opacity,
                strokeWidth = stroke.baseSize,
                preset = stroke.preset,
                alphaLock = stroke.alphaLock
            )
        }

        // 2. Closed shape check (Circle/Ellipse vs Rectangle)
        if (endDist < diag * 0.42f && bboxW > 20f && bboxH > 20f) {
            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val rx = bboxW * 0.5f
            val ry = bboxH * 0.5f

            var ovalErrorSum = 0f
            var rectErrorSum = 0f
            for (p in pts) {
                // Normalized distance to ellipse boundary: (dx/rx)^2 + (dy/ry)^2 == 1
                val nx = (p.x - cx) / rx
                val ny = (p.y - cy) / ry
                val rad = hypot(nx.toDouble(), ny.toDouble()).toFloat()
                ovalErrorSum += abs(rad - 1f)

                // Normalized distance to nearest bounding box edge
                val dEdgeX = minOf(abs(p.x - minX), abs(maxX - p.x)) / rx
                val dEdgeY = minOf(abs(p.y - minY), abs(maxY - p.y)) / ry
                rectErrorSum += minOf(dEdgeX, dEdgeY)
            }

            val ovalErr = ovalErrorSum / pts.size
            val rectErr = rectErrorSum / pts.size

            val shapeType = if (ovalErr <= rectErr * 1.15f) QuickShapeType.OVAL else QuickShapeType.RECT
            return ShapeAction(
                shapeType = shapeType,
                x1 = minX,
                y1 = minY,
                x2 = maxX,
                y2 = maxY,
                color = stroke.color,
                opacity = stroke.opacity,
                strokeWidth = stroke.baseSize,
                preset = stroke.preset,
                alphaLock = stroke.alphaLock
            )
        }

        return null
    }
}
