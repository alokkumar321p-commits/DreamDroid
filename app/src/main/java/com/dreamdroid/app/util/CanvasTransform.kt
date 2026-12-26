package com.dreamdroid.app.util

import android.graphics.Matrix
import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class CanvasTransform {
    val matrix = Matrix()
    private val inverseMatrix = Matrix()
    private val matrixValues = FloatArray(9)

    private var cumulativeRotation = 0f
    private var rotationUnlocked = false

    companion object {
        private const val MIN_SCALE = 0.25f
        private const val MAX_SCALE = 8.0f
        private const val ROTATION_UNLOCK_DEGREES = 5.0f
    }

    fun beginGesture() {
        cumulativeRotation = 0f
        rotationUnlocked = false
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

        val prevDx = prevX1 - prevX0
        val prevDy = prevY1 - prevY0
        val currDx = currX1 - currX0
        val currDy = currY1 - currY0

        val prevDist = hypot(prevDx.toDouble(), prevDy.toDouble()).toFloat()
        val currDist = hypot(currDx.toDouble(), currDy.toDouble()).toFloat()

        matrix.postTranslate(currMidX - prevMidX, currMidY - prevMidY)

        if (prevDist > 12f && currDist > 12f) {
            val rawScale = currDist / prevDist
            val currentScale = getCurrentScale()
            val targetScale = (currentScale * rawScale).coerceIn(MIN_SCALE, MAX_SCALE)
            val appliedScale = targetScale / currentScale
            matrix.postScale(appliedScale, appliedScale, currMidX, currMidY)
        }

        if (prevDist > 24f && currDist > 24f) {
            val prevAngle = Math.toDegrees(atan2(prevDy.toDouble(), prevDx.toDouble())).toFloat()
            val currAngle = Math.toDegrees(atan2(currDy.toDouble(), currDx.toDouble())).toFloat()
            var deltaAngle = currAngle - prevAngle
            while (deltaAngle > 180f) deltaAngle -= 360f
            while (deltaAngle < -180f) deltaAngle += 360f

            if (!rotationUnlocked) {
                cumulativeRotation += deltaAngle
                if (abs(cumulativeRotation) >= ROTATION_UNLOCK_DEGREES) {
                    rotationUnlocked = true
                }
            }
            if (rotationUnlocked) {
                matrix.postRotate(deltaAngle, currMidX, currMidY)
            }
        }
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
