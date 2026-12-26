package com.dreamdroid.app.engine

import android.graphics.*
import com.dreamdroid.app.model.AnimationFrame
import com.dreamdroid.app.model.Stroke
import com.dreamdroid.app.model.ToolType

class DrawingEngine(
    private val stageWidth: Int,
    private val stageHeight: Int
) {
    private val brushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val eraserDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val onionPrevPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        alpha = 65
        colorFilter = PorterDuffColorFilter(Color.parseColor("#FF4D6D"), PorterDuff.Mode.SRC_IN)
    }

    private val onionNextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        alpha = 55
        colorFilter = PorterDuffColorFilter(Color.parseColor("#00D4FF"), PorterDuff.Mode.SRC_IN)
    }

    private val layerBuffer: Bitmap = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
    private val layerCanvas = Canvas(layerBuffer)

    private val onionBuffer: Bitmap = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
    private val onionCanvas = Canvas(onionBuffer)

    private val tempPath = Path()

    fun renderFrameToCanvas(
        targetCanvas: Canvas,
        frame: AnimationFrame,
        activeStroke: Stroke? = null
    ) {
        for (layer in frame.layers) {
            if (!layer.isVisible) continue
            layerBuffer.eraseColor(Color.TRANSPARENT)

            for (stroke in layer.strokes) {
                drawStroke(layerCanvas, stroke)
            }
            if (activeStroke != null && layer == frame.activeLayer) {
                drawStroke(layerCanvas, activeStroke)
            }

            val composePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                alpha = (layer.opacity * 255).toInt().coerceIn(0, 255)
            }
            targetCanvas.drawBitmap(layerBuffer, 0f, 0f, composePaint)
        }
    }

    fun renderOnionFrame(targetCanvas: Canvas, frame: AnimationFrame, isPrevious: Boolean) {
        onionBuffer.eraseColor(Color.TRANSPARENT)
        renderFrameToCanvas(onionCanvas, frame, null)
        targetCanvas.drawBitmap(
            onionBuffer,
            0f,
            0f,
            if (isPrevious) onionPrevPaint else onionNextPaint
        )
    }

    fun drawStroke(canvas: Canvas, stroke: Stroke) {
        val pts = stroke.points
        if (pts.isEmpty()) return

        val isEraser = stroke.toolType == ToolType.ERASER
        val linePaint = if (isEraser) eraserPaint else brushPaint
        val pointPaint = if (isEraser) eraserDotPaint else dotPaint

        if (!isEraser) {
            linePaint.color = stroke.color
            linePaint.alpha = stroke.opacity
            pointPaint.color = stroke.color
            pointPaint.alpha = stroke.opacity
        }

        if (pts.size == 1) {
            val p = pts[0]
            canvas.drawCircle(p.x, p.y, p.width * 0.5f, pointPaint)
            return
        }

        // Smooth velocity-variable quadratic Bezier stroke rendering
        var prevMidX = pts[0].x
        var prevMidY = pts[0].y

        for (i in 1 until pts.size) {
            val p0 = pts[i - 1]
            val p1 = pts[i]
            val midX = (p0.x + p1.x) * 0.5f
            val midY = (p0.y + p1.y) * 0.5f

            tempPath.reset()
            tempPath.moveTo(prevMidX, prevMidY)
            tempPath.quadTo(p0.x, p0.y, midX, midY)

            linePaint.strokeWidth = ((p0.width + p1.width) * 0.5f).coerceAtLeast(1.5f)
            canvas.drawPath(tempPath, linePaint)

            prevMidX = midX
            prevMidY = midY
        }

        val last = pts.last()
        tempPath.reset()
        tempPath.moveTo(prevMidX, prevMidY)
        tempPath.lineTo(last.x, last.y)
        linePaint.strokeWidth = last.width.coerceAtLeast(1.5f)
        canvas.drawPath(tempPath, linePaint)
    }

    fun generateThumbnail(frame: AnimationFrame, thumbWidth: Int = 192, thumbHeight: Int = 108): Bitmap {
        val full = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(full)
        c.drawColor(Color.WHITE)
        renderFrameToCanvas(c, frame, null)
        val scaled = Bitmap.createScaledBitmap(full, thumbWidth, thumbHeight, true)
        full.recycle()
        return scaled
    }

    fun release() {
        if (!layerBuffer.isRecycled) layerBuffer.recycle()
        if (!onionBuffer.isRecycled) onionBuffer.recycle()
    }
}
