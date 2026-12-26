package com.dreamdroid.app.util

import android.graphics.Matrix
import android.graphics.PointF
import kotlin.math.atan2
import kotlin.math.hypot

class CanvasTransform {
    val matrix = Matrix()
    private val inverseMatrix = Matrix()
    private val matrixValues = FloatArray(9)

    companion object {
        private const val MIN_SCALE = 0.25f
        private const val MAX_SCALE = 8.0f
    }

    fun fitStageToView(viewWidth: Int, viewHeight: Int, stageWidth: Int, stageHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0 || stageWidth <= 0 || stageHeight <= 0) return
        matrix.reset()
        val padding = 0.90f
        val scaleX = (viewWidth * padding) / stageWidth.toFloat()
        val scaleY = (viewHeight * padding) / stageHeight.toFloat()
        val scale = minOf(scaleX, scaleY)

        val dx = (viewWidth - stageWidth * scale) / 2f
        val dy = (viewHeight - stageHeight * scale) / 2f

        matrix.postScale(scale, scale)
        matrix.postTranslate(dx, dy)
    }

    fun applyTwoFingerTransform(
        prevX0: Float, prevY0: Float, prevX1: Float, prevY1: Float,
        currX0: Float, currY0: Float, currX1: Float, currY1: Float
    ) {
        val prevMidX = (prevX0 + prevX1) * 0.5f
        val prevMidY = (prevY0 + prevY1) * 0.5f
        val currMidX = (currX0 + currX1) * 0.5f
        val currMidY = (currY0 + currY1) * 0.5f

        val prevDist = hypot((prevX1 - prevX0).toDouble(), (prevY1 - prevY0).toDouble()).toFloat()
        val currDist = hypot((currX1 - currX0).toDouble(), (currY1 - currY0).toDouble()).toFloat()

        val prevAngle = Math.toDegrees(atan2((prevY1 - prevY0).toDouble(), (prevX1 - prevX0).toDouble())).toFloat()
        val currAngle = Math.toDegrees(atan2((currY1 - currY0).toDouble(), (currX1 - currX0).toDouble())).toFloat()

        // Pan
        matrix.postTranslate(currMidX - prevMidX, currMidY - prevMidY)

        // Zoom (clamped)
        if (prevDist > 10f && currDist > 10f) {
            val rawScale = currDist / prevDist
            val currentScale = getCurrentScale()
            val targetScale = (currentScale * rawScale).coerceIn(MIN_SCALE, MAX_SCALE)
            val appliedScale = targetScale / currentScale
            matrix.postScale(appliedScale, appliedScale, currMidX, currMidY)
        }

        // Rotate
        val deltaAngle = currAngle - prevAngle
        matrix.postRotate(deltaAngle, currMidX, currMidY)
    }

    fun getCurrentScale(): Float {
        matrix.getValues(matrixValues)
        val sx = matrixValues[Matrix.MSCALE_X]
        val sy = matrixValues[Matrix.MSKEW_Y]
        return hypot(sx.toDouble(), sy.toDouble()).toFloat().coerceAtLeast(0.01f)
    }

    fun screenToStage(screenX: Float, screenY: Float): PointF {
        matrix.invert(inverseMatrix)
        val pts = floatArrayOf(screenX, screenY)
        inverseMatrix.mapPoints(pts)
        return PointF(pts[0], pts[1])
    }
}
