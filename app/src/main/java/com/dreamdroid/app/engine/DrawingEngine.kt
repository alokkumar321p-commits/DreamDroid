package com.dreamdroid.app.engine

import android.graphics.*
import com.dreamdroid.app.model.*
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class DrawingEngine(
    private val stageWidth: Int,
    private val stageHeight: Int,
    private val maxBufferEdge: Int = 1920
) {
    // Scale down internal preview buffers cleanly for 4K canvases to guarantee zero OOM on mobile
    private val bufferScale: Float = run {
        val longest = maxOf(stageWidth, stageHeight).toFloat()
        if (longest > maxBufferEdge) maxBufferEdge / longest else 1f
    }
    private val bufW: Int = (stageWidth * bufferScale).roundToInt().coerceAtLeast(64)
    private val bufH: Int = (stageHeight * bufferScale).roundToInt().coerceAtLeast(64)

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
    private val clipMaskMode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)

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

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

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

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#883B82F6")
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }

    private val layerBuffer: Bitmap = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
    private val layerCanvas = Canvas(layerBuffer)

    private val prevLayerBuffer: Bitmap = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
    private val prevLayerCanvas = Canvas(prevLayerBuffer)

    private val clipBuffer: Bitmap = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
    private val clipCanvas = Canvas(clipBuffer)

    private val onionBuffer: Bitmap = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
    private val onionCanvas = Canvas(onionBuffer)

    private val stageCache: Bitmap = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
    private val stageCacheCanvas = Canvas(stageCache)
    private var isCacheDirty = true

    private val tempPath = Path()
    private val fullStageRect = RectF(0f, 0f, stageWidth.toFloat(), stageHeight.toFloat())
    private val bufRect = Rect(0, 0, bufW, bufH)

    fun invalidateCache() {
        isCacheDirty = true
    }

    fun sampleStageColor(stageX: Float, stageY: Float): Int? {
        val bx = (stageX * bufferScale).toInt()
        val by = (stageY * bufferScale).toInt()
        if (bx !in 0 until bufW || by !in 0 until bufH) return null
        return stageCache.getPixel(bx, by)
    }

    fun renderSingleLayerToBitmap(layer: Layer): Bitmap {
        val out = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.scale(bufferScale, bufferScale)
        for (action in layer.actions) {
            drawAction(c, action)
        }
        return out
    }

    fun getBufferScale(): Float = bufferScale

    /**
     * Multi-Track Stage Compositor (used for both live preview and full-res 4K MP4/PNG export).
     */
    fun renderProjectToCanvas(
        targetCanvas: Canvas,
        project: AnimationProject,
        globalFrame: Int,
        showOnion: Boolean,
        activeStroke: Stroke? = null,
        activePreviewShape: ShapeAction? = null,
        showTransformOverlay: Boolean = false,
        showGuides: Boolean = false
    ) {
        targetCanvas.drawColor(project.backgroundColor)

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
                        clipCanvas.save()
                        clipCanvas.scale(bufferScale, bufferScale)
                        renderFrameToCanvas(
                            clipCanvas,
                            frame,
                            if (isSelectedClip) activeStroke else null,
                            if (isSelectedClip) activePreviewShape else null
                        )
                        clipCanvas.restore()

                        targetCanvas.save()
                        applyClipTransform(targetCanvas, tr)
                        clipPaint.reset()
                        clipPaint.isAntiAlias = true
                        clipPaint.isFilterBitmap = true
                        clipPaint.alpha = (tr.opacity * 255).toInt().coerceIn(0, 255)
                        if (tr.blurRadius > 0.5f) {
                            clipPaint.maskFilter = BlurMaskFilter(tr.blurRadius, BlurMaskFilter.Blur.NORMAL)
                        }
                        targetCanvas.drawBitmap(clipBuffer, bufRect, fullStageRect, clipPaint)

                        if (showTransformOverlay && isSelectedClip) {
                            drawTransformOverlay(targetCanvas, 0f, 0f, stageWidth.toFloat(), stageHeight.toFloat())
                        }
                        targetCanvas.restore()
                    }

                    TrackType.IMAGE -> {
                        val bmp = clip.imageBitmap ?: continue
                        val isSelectedClip = clip.id == selectedClip?.id

                        val left = (stageWidth - bmp.width) * 0.5f
                        val top = (stageHeight - bmp.height) * 0.5f

                        targetCanvas.save()
                        applyClipTransform(targetCanvas, tr)
                        clipPaint.reset()
                        clipPaint.isAntiAlias = true
                        clipPaint.isFilterBitmap = true
                        clipPaint.alpha = (tr.opacity * 255).toInt().coerceIn(0, 255)
                        if (tr.blurRadius > 0.5f) {
                            clipPaint.maskFilter = BlurMaskFilter(tr.blurRadius, BlurMaskFilter.Blur.NORMAL)
                        }
                        targetCanvas.drawBitmap(bmp, left, top, clipPaint)

                        if (showTransformOverlay && isSelectedClip) {
                            drawTransformOverlay(targetCanvas, left, top, left + bmp.width, top + bmp.height)
                        }
                        targetCanvas.restore()
                    }

                    TrackType.TEXT -> {
                        val isSelectedClip = clip.id == selectedClip?.id
                        val text = clip.textContent.ifBlank { "DreamDroid" }
                        targetCanvas.save()
                        applyClipTransform(targetCanvas, tr)

                        textPaint.color = clip.textColor
                        textPaint.alpha = (tr.opacity * 255).toInt().coerceIn(0, 255)
                        textPaint.textSize = clip.textSizeSp * (stageHeight / 720f)
                        textPaint.typeface = if (clip.textBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        textPaint.maskFilter = if (tr.blurRadius > 0.5f) {
                            BlurMaskFilter(tr.blurRadius, BlurMaskFilter.Blur.NORMAL)
                        } else null

                        val cx = stageWidth * 0.5f
                        val cy = stageHeight * 0.5f
                        val lines = text.split("\n")
                        val lineH = textPaint.textSize * 1.2f
                        val startY = cy - ((lines.size - 1) * lineH) * 0.5f + textPaint.textSize * 0.35f
                        var maxW = 0f
                        for (i in lines.indices) {
                            val w = textPaint.measureText(lines[i])
                            if (w > maxW) maxW = w
                            targetCanvas.drawText(lines[i], cx, startY + i * lineH, textPaint)
                        }
                        textPaint.maskFilter = null

                        if (showTransformOverlay && isSelectedClip) {
                            val halfW = (maxW * 0.5f + 24f).coerceAtLeast(80f)
                            val halfH = (lines.size * lineH * 0.5f + 20f).coerceAtLeast(48f)
                            drawTransformOverlay(targetCanvas, cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                        }
                        targetCanvas.restore()
                    }

                    TrackType.AUDIO -> {}
                }
            }
        }

        if (showGuides && project.symmetryMode != SymmetryMode.OFF) {
            drawSymmetryGuides(targetCanvas, project.symmetryMode)
        }
    }

    private fun drawSymmetryGuides(canvas: Canvas, mode: SymmetryMode) {
        val w = stageWidth.toFloat()
        val h = stageHeight.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f

        when (mode) {
            SymmetryMode.GRID -> {
                val step = (minOf(w, h) / 10f).coerceAtLeast(40f)
                var x = step
                while (x < w) {
                    canvas.drawLine(x, 0f, x, h, guidePaint)
                    x += step
                }
                var y = step
                while (y < h) {
                    canvas.drawLine(0f, y, w, y, guidePaint)
                    y += step
                }
            }
            SymmetryMode.VERTICAL -> {
                canvas.drawLine(cx, 0f, cx, h, guidePaint)
            }
            SymmetryMode.HORIZONTAL -> {
                canvas.drawLine(0f, cy, w, cy, guidePaint)
            }
            SymmetryMode.QUADRANT -> {
                canvas.drawLine(cx, 0f, cx, h, guidePaint)
                canvas.drawLine(0f, cy, w, cy, guidePaint)
            }
            SymmetryMode.RADIAL -> {
                val radius = maxOf(w, h)
                for (i in 0 until 4) {
                    val angleRad = Math.toRadians(i * 45.0)
                    val dx = (cos(angleRad) * radius).toFloat()
                    val dy = (sin(angleRad) * radius).toFloat()
                    canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, guidePaint)
                }
            }
            SymmetryMode.OFF -> {}
        }
    }

    fun renderStageFast(
        targetCanvas: Canvas,
        project: AnimationProject,
        showOnion: Boolean,
        activeStroke: Stroke?,
        activePreviewShape: ShapeAction?,
        showTransformOverlay: Boolean,
        showGuides: Boolean,
        performTrail: List<PointF>? = null
    ) {
        if (activeStroke != null || activePreviewShape != null) {
            stageCacheCanvas.save()
            stageCacheCanvas.scale(bufferScale, bufferScale)
            renderProjectToCanvas(
                targetCanvas = stageCacheCanvas,
                project = project,
                globalFrame = project.currentPlayheadFrame,
                showOnion = showOnion,
                activeStroke = activeStroke,
                activePreviewShape = activePreviewShape,
                showTransformOverlay = showTransformOverlay,
                showGuides = showGuides
            )
            stageCacheCanvas.restore()
            targetCanvas.drawBitmap(stageCache, bufRect, fullStageRect, blitPaint)
            isCacheDirty = true
            return
        }

        if (isCacheDirty) {
            stageCacheCanvas.save()
            stageCacheCanvas.scale(bufferScale, bufferScale)
            renderProjectToCanvas(
                targetCanvas = stageCacheCanvas,
                project = project,
                globalFrame = project.currentPlayheadFrame,
                showOnion = showOnion,
                activeStroke = null,
                activePreviewShape = null,
                showTransformOverlay = showTransformOverlay,
                showGuides = showGuides
            )
            stageCacheCanvas.restore()
            isCacheDirty = false
        }

        targetCanvas.drawBitmap(stageCache, bufRect, fullStageRect, blitPaint)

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
        activeStroke: Stroke? = null,
        activePreviewShape: ShapeAction? = null
    ) {
        var hasBaseForClip = false
        prevLayerBuffer.eraseColor(Color.TRANSPARENT)

        for (i in frame.layers.indices) {
            val layer = frame.layers[i]
            if (!layer.isVisible) continue

            layerBuffer.eraseColor(Color.TRANSPARENT)
            layerCanvas.save()
            layerCanvas.scale(bufferScale, bufferScale)

            for (action in layer.actions) {
                drawAction(layerCanvas, action)
            }
            if (layer == frame.activeLayer) {
                if (activePreviewShape != null) {
                    drawShapeAction(layerCanvas, activePreviewShape)
                } else if (activeStroke != null) {
                    drawStroke(layerCanvas, activeStroke)
                }
            }
            layerCanvas.restore()

            // Clipping Mask: mask current layer to the alpha of the base layer directly below
            if (layer.isClippingMask && hasBaseForClip) {
                val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = clipMaskMode }
                layerCanvas.drawBitmap(prevLayerBuffer, 0f, 0f, maskPaint)
            } else {
                prevLayerBuffer.eraseColor(Color.TRANSPARENT)
                prevLayerCanvas.drawBitmap(layerBuffer, 0f, 0f, null)
                hasBaseForClip = true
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
            targetCanvas.drawBitmap(layerBuffer, bufRect, fullStageRect, composePaint)
        }
    }

    fun renderOnionFrame(targetCanvas: Canvas, frame: AnimationFrame, isPrevious: Boolean) {
        onionBuffer.eraseColor(Color.TRANSPARENT)
        onionCanvas.save()
        onionCanvas.scale(bufferScale, bufferScale)
        renderFrameToCanvas(onionCanvas, frame, null, null)
        onionCanvas.restore()
        targetCanvas.drawBitmap(
            onionBuffer,
            bufRect,
            fullStageRect,
            if (isPrevious) onionPrevPaint else onionNextPaint
        )
    }

    private fun drawAction(canvas: Canvas, action: DrawAction) {
        when (action) {
            is Stroke -> drawStroke(canvas, action)
            is ShapeAction -> drawShapeAction(canvas, action)
            is FillAction -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                if (action.alphaLock) p.xfermode = alphaLockMode
                canvas.drawBitmap(action.bitmap, null, fullStageRect, p)
            }
        }
    }

    private fun drawShapeAction(canvas: Canvas, shape: ShapeAction) {
        brushPaint.reset()
        brushPaint.isAntiAlias = true
        brushPaint.style = Paint.Style.STROKE
        brushPaint.strokeCap = Paint.Cap.ROUND
        brushPaint.strokeJoin = Paint.Join.ROUND
        brushPaint.color = shape.color
        brushPaint.alpha = shape.opacity
        brushPaint.strokeWidth = shape.strokeWidth
        brushPaint.xfermode = if (shape.alphaLock) alphaLockMode else null

        when (shape.shapeType) {
            QuickShapeType.LINE -> canvas.drawLine(shape.x1, shape.y1, shape.x2, shape.y2, brushPaint)
            QuickShapeType.OVAL -> canvas.drawOval(shape.x1, shape.y1, shape.x2, shape.y2, brushPaint)
            QuickShapeType.RECT -> canvas.drawRect(shape.x1, shape.y1, shape.x2, shape.y2, brushPaint)
        }
        brushPaint.xfermode = null
    }

    fun drawStroke(canvas: Canvas, stroke: Stroke) {
        val pts = stroke.points
        if (pts.isEmpty()) return

        val isEraser = stroke.toolType == ToolType.ERASER
        val linePaint = if (isEraser) eraserPaint else brushPaint
        val pointPaint = if (isEraser) eraserDotPaint else dotPaint

        if (!isEraser) {
            linePaint.pathEffect = null
            linePaint.maskFilter = null
            pointPaint.maskFilter = null
            linePaint.color = stroke.color
            pointPaint.color = stroke.color

            val effectiveAlpha = when (stroke.preset) {
                BrushPreset.PENCIL -> (stroke.opacity * 0.65f).toInt().coerceIn(10, 255)
                BrushPreset.MARKER -> (stroke.opacity * 0.72f).toInt().coerceIn(10, 255)
                BrushPreset.AIRBRUSH -> (stroke.opacity * 0.55f).toInt().coerceIn(8, 255)
                BrushPreset.SMUDGE -> (stroke.opacity * 0.28f).toInt().coerceIn(6, 180)
                else -> stroke.opacity
            }
            linePaint.alpha = effectiveAlpha
            pointPaint.alpha = effectiveAlpha

            linePaint.strokeCap = when (stroke.preset) {
                BrushPreset.MARKER, BrushPreset.CALLIGRAPHY -> Paint.Cap.SQUARE
                else -> Paint.Cap.ROUND
            }
            linePaint.xfermode = if (stroke.alphaLock) alphaLockMode else null
            pointPaint.xfermode = if (stroke.alphaLock) alphaLockMode else null

            when (stroke.preset) {
                BrushPreset.AIRBRUSH, BrushPreset.SMUDGE -> {
                    val blurRadius = (stroke.baseSize * 0.48f).coerceIn(3f, 30f)
                    val blur = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
                    linePaint.maskFilter = blur
                    pointPaint.maskFilter = blur
                }
                BrushPreset.DASHED -> {
                    val dash = (stroke.baseSize * 1.8f).coerceAtLeast(8f)
                    linePaint.pathEffect = DashPathEffect(floatArrayOf(dash, dash * 1.1f), 0f)
                }
                BrushPreset.SPRAY -> {
                    drawSprayStroke(canvas, stroke, pointPaint)
                    pointPaint.xfermode = null
                    return
                }
                BrushPreset.NEON_GLOW -> {
                    drawNeonStroke(canvas, stroke)
                    return
                }
                else -> {}
            }
        }

        if (pts.size == 1) {
            val p = pts[0]
            canvas.drawCircle(p.x, p.y, p.width * 0.5f, pointPaint)
            if (!isEraser) {
                pointPaint.maskFilter = null
                pointPaint.xfermode = null
            }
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
            linePaint.pathEffect = null
            linePaint.xfermode = null
            pointPaint.xfermode = null
        }
    }

    private fun drawSprayStroke(canvas: Canvas, stroke: Stroke, paint: Paint) {
        val radius = (stroke.baseSize * 1.4f).coerceAtLeast(6f)
        val dotR = (stroke.baseSize * 0.12f).coerceIn(1.2f, 4.5f)
        for (i in stroke.points.indices) {
            val p = stroke.points[i]
            val rng = Random(p.timestamp.toInt() xor (i * 7919))
            for (d in 0 until 8) {
                val angle = rng.nextFloat() * 6.28318f
                val dist = rng.nextFloat() * radius
                val sx = p.x + cos(angle) * dist
                val sy = p.y + sin(angle) * dist
                canvas.drawCircle(sx, sy, dotR, paint)
            }
        }
    }

    private fun drawNeonStroke(canvas: Canvas, stroke: Stroke) {
        val pts = stroke.points
        if (pts.isEmpty()) return
        tempPath.reset()
        tempPath.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) {
            val p0 = pts[i - 1]
            val p1 = pts[i]
            tempPath.quadTo(p0.x, p0.y, (p0.x + p1.x) * 0.5f, (p0.y + p1.y) * 0.5f)
        }
        tempPath.lineTo(pts.last().x, pts.last().y)

        // Outer neon halo
        brushPaint.color = stroke.color
        brushPaint.alpha = stroke.opacity
        brushPaint.strokeCap = Paint.Cap.ROUND
        brushPaint.strokeWidth = stroke.baseSize * 1.7f
        brushPaint.maskFilter = BlurMaskFilter((stroke.baseSize * 0.7f).coerceIn(4f, 26f), BlurMaskFilter.Blur.NORMAL)
        brushPaint.xfermode = if (stroke.alphaLock) alphaLockMode else null
        canvas.drawPath(tempPath, brushPaint)

        // Bright white core
        brushPaint.color = Color.WHITE
        brushPaint.alpha = stroke.opacity
        brushPaint.strokeWidth = (stroke.baseSize * 0.45f).coerceAtLeast(2f)
        brushPaint.maskFilter = null
        canvas.drawPath(tempPath, brushPaint)
        brushPaint.xfermode = null
    }

    fun generateLayerThumbnail(layer: Layer, thumbWidth: Int = 96, thumbHeight: Int = 54): Bitmap {
        val full = Bitmap.createBitmap(thumbWidth, thumbHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(full)
        c.drawColor(Color.WHITE)
        c.scale(thumbWidth.toFloat() / stageWidth, thumbHeight.toFloat() / stageHeight)
        for (action in layer.actions) {
            drawAction(c, action)
        }
        return full
    }

    fun release() {
        if (!layerBuffer.isRecycled) layerBuffer.recycle()
        if (!prevLayerBuffer.isRecycled) prevLayerBuffer.recycle()
        if (!clipBuffer.isRecycled) clipBuffer.recycle()
        if (!onionBuffer.isRecycled) onionBuffer.recycle()
        if (!stageCache.isRecycled) stageCache.recycle()
    }
}
