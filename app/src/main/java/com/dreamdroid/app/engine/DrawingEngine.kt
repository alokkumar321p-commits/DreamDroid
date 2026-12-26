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
    private val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val transformBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#3B82F6")
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

private val pivotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#F59E0B")
    }

    private val performTrailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#CCEF4444")
        pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
    }

    private val layerBuffer: Bitmap = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
    private val layerCanvas = Canvas(layerBuffer)

    private val clipBuffer: Bitmap = Bitmap.createBitmap(stageWidth, stageHeight, Bitmap.Config.ARGB_8888)
    private val clipCanvas = Canvas(clipBuffer)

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

    /**
     * Multi-Track Stage Compositor (also reusable by Milestone 5 MP4 Exporter).
     */
    fun renderProjectToCanvas(
        targetCanvas: Canvas,
        project: AnimationProject,
        globalFrame: Int,
        showOnion: Boolean,
        activeStroke: Stroke? = null,
        showTransformOverlay: Boolean = false
    ) {
        targetCanvas.drawColor(Color.WHITE)

        val selectedClip = project.selectedClip

        for (track in project.tracks) {
            if (!track.isVisible) continue

            for (clip in track.clips) {
                if (!clip.containsGlobalFrame(globalFrame)) continue

                val tr = KeyframeInterpolator.evaluate(clip, globalFrame)
                if (tr.opacity <= 0.005f) continue

                when (clip.type) {
                    TrackType.DRAWING -> {
                        val frame = clip.getDrawingFrameAt(globalFrame) ?: continue
                        val isSelectedClip = clip.id == selectedClip?.id

                        // Optional Onion Skinning for selected drawing clip
                        if (showOnion && isSelectedClip) {
                            val local = globalFrame - clip.startFrame
                            if (local > 0 && local - 1 < clip.drawingFrames.size) {
                                val prevF = clip.drawingFrames[local - 1]
                                val prevTr = KeyframeInterpolator.evaluate(clip, globalFrame - 1)
                                targetCanvas.save()
                                applyClipTransform(targetCanvas, prevTr)
                                renderOnionFrame(targetCanvas, prevF, isPrevious = true)
                                targetCanvas.restore()
                            }
                            if (local + 1 < clip.drawingFrames.size) {
                                val nextF = clip.drawingFrames[local + 1]
                                val nextTr = KeyframeInterpolator.evaluate(clip, globalFrame + 1)
                                targetCanvas.save()
                                applyClipTransform(targetCanvas, nextTr)
                                renderOnionFrame(targetCanvas, nextF, isPrevious = false)
                                targetCanvas.restore()
                            }
                        }

                        clipBuffer.eraseColor(Color.TRANSPARENT)
                        renderFrameToCanvas(
                            clipCanvas,
                            frame,
                            if (isSelectedClip) activeStroke else null
                        )

                        targetCanvas.save()
                        applyClipTransform(targetCanvas, tr)
                        clipPaint.alpha = (tr.opacity * 255).toInt().coerceIn(0, 255)
                        targetCanvas.drawBitmap(clipBuffer, 0f, 0f, clipPaint)

                        if (showTransformOverlay && isSelectedClip) {
                            drawTransformOverlay(targetCanvas, 0f, 0f, stageWidth.toFloat(), stageHeight.toFloat())
                        }
                        targetCanvas.restore()
                    }

                    TrackType.IMAGE -> {
                        val bmp = clip.imageBitmap ?: continue
                        val isSelectedClip = clip.id == selectedClip?.id

                        // Center the image on the stage by default
                        val left = (stageWidth - bmp.width) * 0.5f
                        val top = (stageHeight - bmp.height) * 0.5f

                        targetCanvas.save()
                        applyClipTransform(targetCanvas, tr)
                        clipPaint.alpha = (tr.opacity * 255).toInt().coerceIn(0, 255)
                        targetCanvas.drawBitmap(bmp, left, top, clipPaint)

                        if (showTransformOverlay && isSelectedClip) {
                            drawTransformOverlay(targetCanvas, left, top, left + bmp.width, top + bmp.height)
                        }
                        targetCanvas.restore()
                    }

                    TrackType.AUDIO -> {
                        // Audio tracks have no visual stage output
                    }
                }
            }
        }
    }

    fun renderStageFast(
        targetCanvas: Canvas,
        project: AnimationProject,
        showOnion: Boolean,
        activeStroke: Stroke?,
        showTransformOverlay: Boolean,
        performTrail: List<PointF>? = null
    ) {
        if (activeStroke != null) {
            // Re-composite live when actively drawing so transforms, blend modes, eraser & alpha lock stay exact
            renderProjectToCanvas(
                targetCanvas = stageCacheCanvas,
                project = project,
                globalFrame = project.currentPlayheadFrame,
                showOnion = showOnion,
                activeStroke = activeStroke,
                showTransformOverlay = showTransformOverlay
            )
            targetCanvas.drawBitmap(stageCache, 0f, 0f, blitPaint)
            isCacheDirty = true
            return
        }

        if (isCacheDirty) {
            renderProjectToCanvas(
                targetCanvas = stageCacheCanvas,
                project = project,
                globalFrame = project.currentPlayheadFrame,
                showOnion = showOnion,
                activeStroke = null,
                showTransformOverlay = showTransformOverlay
            )
            isCacheDirty = false
        }

        // O(1) GPU blit during 2-finger zoom/pan/rotate
        targetCanvas.drawBitmap(stageCache, 0f, 0f, blitPaint)

        // Draw live Performing motion trail on top
        if (performTrail != null && performTrail.size >= 2) {
            tempPath.reset()
            tempPath.moveTo(performTrail[0].x, performTrail[0].y)
            for (i in 1 until performTrail.size) {
                tempPath.lineTo(performTrail[i].x, performTrail[i].y)
            }
            targetCanvas.drawPath(tempPath, performTrailPaint)
        }
    }

    private fun applyClipTransform(canvas: Canvas, tr: TransformState) {
        val cx = stageWidth * 0.5f
        val cy = stageHeight * 0.5f
        canvas.translate(cx + tr.x, cy + tr.y)
        canvas.rotate(tr.rotation)
        canvas.scale(tr.scale, tr.scale)
        canvas.translate(-cx, -cy)
    }

    private fun drawTransformOverlay(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float) {
        canvas.drawRect(left + 4f, top + 4f, right - 4f, bottom - 4f, transformBoxPaint)
        val cx = (left + right) * 0.5f
        val cy = (top + bottom) * 0.5f
        canvas.drawCircle(cx, cy, 8f, pivotPaint)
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

        if (!isEraser) {
            linePaint.maskFilter = null
            pointPaint.maskFilter = null
            linePaint.xfermode = null
            pointPaint.xfermode = null
        }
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
        if (!clipBuffer.isRecycled) clipBuffer.recycle()
        if (!onionBuffer.isRecycled) onionBuffer.recycle()
        if (!stageCache.isRecycled) stageCache.recycle()
    }
}
