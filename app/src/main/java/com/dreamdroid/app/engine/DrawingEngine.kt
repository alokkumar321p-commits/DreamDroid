package com.dreamdroid.app.engine

import android.graphics.*
import com.dreamdroid.app.model.*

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

    private val alphaLockMode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)

    private val onionPrevPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        alpha = 65
        colorFilter = PorterDuffColorFilter(Color.parseColor("#FF4D6D"), PorterDuff.Mode.SRC_IN)
    }

    private val onionNextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        alpha = 55
        colorFilter = PorterDuffColorFilter(Color.parseColor("#00D4FF"), PorterDuff.Mode.SRC_IN)
    }

    private val blitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val composePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val layerBuffer: Bitmap = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
    private val layerCanvas = Canvas(layerBuffer)

    private val onionBuffer: Bitmap = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
    private val onionCanvas = Canvas(onionBuffer)

    private val stageCache: Bitmap = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
    private val stageCacheCanvas = Canvas(stageCache)
    private var isCacheDirty = true

    private val tempPath = Path()

    fun invalidateCache() {
        isCacheDirty = true
    }

    fun sampleStageColor(stageX: Float, stageY: Float): Int? {
        val x = stageX.toInt()
        val y = stageY.toInt()
        if (x !in 0 until stageWidth || y !in 0 until stageHeight) return null
        return stageCache.getPixel(x, y)
    }

    fun renderSingleLayerToBitmap(layer: Layer): Bitmap {
        val out = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        for (action in layer.actions) {
            drawAction(c, action)
        }
        return out
    }

    fun renderStageFast(
        targetCanvas: Canvas,
        currentFrame: AnimationFrame,
        prevFrame: AnimationFrame?,
        nextFrame: AnimationFrame?,
        showOnion: Boolean,
        activeStroke: Stroke?
    ) {
        val activeLayer = currentFrame.activeLayer
        val needsFullComposite = activeStroke != null && (
            activeStroke.toolType == ToolType.ERASER ||
            activeStroke.alphaLock ||
            activeStroke.preset == BrushPreset.AIRBRUSH ||
            activeLayer.blendMode != LayerBlendMode.NORMAL ||
            currentFrame.activeLayerIndex != currentFrame.layers.lastIndex
        )

        if (needsFullComposite) {
            // Render through software stageCacheCanvas so BlendModes, BlurMaskFilter, AlphaLock & Eraser work identically
            stageCacheCanvas.drawColor(Color.WHITE)
            if (showOnion) {
                if (prevFrame != null) renderOnionFrame(stageCacheCanvas, prevFrame, isPrevious = true)
                if (nextFrame != null) renderOnionFrame(stageCacheCanvas, nextFrame, isPrevious = false)
            }
            renderFrameToCanvas(stageCacheCanvas, currentFrame, activeStroke)
            targetCanvas.drawBitmap(stageCache, 0f, 0f, blitPaint)
            isCacheDirty = true
            return
        }

        if (isCacheDirty) {
            stageCacheCanvas.drawColor(Color.WHITE)
            if (showOnion) {
                if (prevFrame != null) renderOnionFrame(stageCacheCanvas, prevFrame, isPrevious = true)
                if (nextFrame != null) renderOnionFrame(stageCacheCanvas, nextFrame, isPrevious = false)
            }
            renderFrameToCanvas(stageCacheCanvas, currentFrame, null)
            isCacheDirty = false
        }

        // O(1) GPU blit during 2-finger zoom/pan/rotate and normal top-layer drawing
        targetCanvas.drawBitmap(stageCache, 0f, 0f, blitPaint)

        if (activeStroke != null && activeLayer.isVisible) {
            drawStroke(targetCanvas, activeStroke)
        }
    }

    fun renderFrameToCanvas(
        targetCanvas: Canvas,
        frame: AnimationFrame,
        activeStroke: Stroke? = null
    ) {
        for (layer in frame.layers) {
            if (!layer.isVisible) continue
            layerBuffer.eraseColor(Color.TRANSPARENT)

            for (action in layer.actions) {
                drawAction(layerCanvas, action)
            }
            if (activeStroke != null && layer == frame.activeLayer) {
                drawStroke(layerCanvas, activeStroke)
            }

            composePaint.reset()
            composePaint.isAntiAlias = true
            composePaint.isFilterBitmap = true
            composePaint.alpha = (layer.opacity * 255).toInt().coerceIn(0, 255)
            composePaint.xfermode = if (layer.blendMode == LayerBlendMode.NORMAL) {
                null
            } else {
                PorterDuffXfermode(layer.blendMode.porterDuff)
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

    private fun drawAction(canvas: Canvas, action: DrawAction) {
        when (action) {
            is Stroke -> drawStroke(canvas, action)
            is FillAction -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                if (action.alphaLock) p.xfermode = alphaLockMode
                canvas.drawBitmap(action.bitmap, 0f, 0f, p)
            }
        }
    }

    fun drawStroke(canvas: Canvas, stroke: Stroke) {
        val pts = stroke.points
        if (pts.isEmpty()) return

        val isEraser = stroke.toolType == ToolType.ERASER
        val linePaint = if (isEraser) eraserPaint else brushPaint
        val pointPaint = if (isEraser) eraserDotPaint else dotPaint

        if (!isEraser) {
            linePaint.color = stroke.color
            pointPaint.color = stroke.color

            val effectiveAlpha = when (stroke.preset) {
                BrushPreset.PENCIL -> (stroke.opacity * 0.65f).toInt().coerceIn(10, 255)
                BrushPreset.MARKER -> (stroke.opacity * 0.72f).toInt().coerceIn(10, 255)
                BrushPreset.AIRBRUSH -> (stroke.opacity * 0.55f).toInt().coerceIn(8, 255)
                else -> stroke.opacity
            }
            linePaint.alpha = effectiveAlpha
            pointPaint.alpha = effectiveAlpha

            linePaint.strokeCap = if (stroke.preset == BrushPreset.MARKER) Paint.Cap.SQUARE else Paint.Cap.ROUND
            linePaint.xfermode = if (stroke.alphaLock) alphaLockMode else null
            pointPaint.xfermode = if (stroke.alphaLock) alphaLockMode else null

            if (stroke.preset == BrushPreset.AIRBRUSH) {
                val blurRadius = (stroke.baseSize * 0.45f).coerceIn(3f, 28f)
                val blur = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
                linePaint.maskFilter = blur
                pointPaint.maskFilter = blur
            } else {
                linePaint.maskFilter = null
                pointPaint.maskFilter = null
            }
        }

        if (pts.size == 1) {
            val p = pts[0]
            canvas.drawCircle(p.x, p.y, p.width * 0.5f, pointPaint)
            return
        }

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

        // Reset maskFilter/xfermode cleanly
        if (!isEraser) {
            linePaint.maskFilter = null
            pointPaint.maskFilter = null
            linePaint.xfermode = null
            pointPaint.xfermode = null
        }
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

    fun generateLayerThumbnail(layer: Layer, thumbWidth: Int = 96, thumbHeight: Int = 54): Bitmap {
        val full = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(full)
        c.drawColor(Color.WHITE)
        for (action in layer.actions) {
            drawAction(c, action)
        }
        val scaled = Bitmap.createScaledBitmap(full, thumbWidth, thumbHeight, true)
        full.recycle()
        return scaled
    }

    fun release() {
        if (!layerBuffer.isRecycled) layerBuffer.recycle()
        if (!onionBuffer.isRecycled) onionBuffer.recycle()
        if (!stageCache.isRecycled) stageCache.recycle()
    }
}
