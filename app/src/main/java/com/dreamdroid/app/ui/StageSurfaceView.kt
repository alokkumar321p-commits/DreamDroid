package com.dreamdroid.app.ui

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.dreamdroid.app.engine.*
import com.dreamdroid.app.model.*
import com.dreamdroid.app.util.CanvasTransform
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class StageSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    var project: AnimationProject = AnimationProject()
    var brushSettings: BrushSettings = BrushSettings()
    var onionSkinEnabled: Boolean = true
    var isPlaying: Boolean = false
    var performingEngine: PerformingEngine? = null

    var onActionFinished: ((DrawAction) -> Unit)? = null
    var onColorSampled: ((Int) -> Unit)? = null
    var onTwoFingerTapUndo: (() -> Unit)? = null
    var onThreeFingerTapRedo: (() -> Unit)? = null
    var onClipDragged: ((Float, Float) -> Unit)? = null
    var onCannotDrawHint: ((String) -> Unit)? = null
    var onQuickShapeSnapped: ((String) -> Unit)? = null

    // Live Performing callbacks
    var onPerformTouchStart: ((TransformState) -> Unit)? = null
    var onPerformTransformUpdate: ((TransformState) -> Unit)? = null
    var onPerformTouchEnd: (() -> Unit)? = null

    private val transform = CanvasTransform()
    private var drawingEngine: DrawingEngine? = null
    private var isSurfaceReady = false
    private var hasInitialFit = false

    private var activeStroke: Stroke? = null
    private var activeQuickShape: ShapeAction? = null
    private var lastVelocity = 0f

    // StreamLine smoothed cursor
    private var smoothX = 0f
    private var smoothY = 0f

    // QuickShape Hold-to-Snap timer (Procreate signature feature!)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val quickShapeHoldRunnable = Runnable {
        val stroke = activeStroke ?: return@Runnable
        if (touchMode == TouchMode.DRAW && brushSettings.quickShapeEnabled && stroke.toolType == ToolType.BRUSH) {
            val detected = QuickShapeDetector.detect(stroke)
            if (detected != null) {
                activeQuickShape = detected
                onQuickShapeSnapped?.invoke(detected.shapeType.name)
                requestRender()
            }
        }
    }

    // Direct clip drag state
    private var dragStartStageX = 0f
    private var dragStartStageY = 0f
    private var dragInitialState = TransformState()

    // 2-finger Perform scale/rotate state
    private var perform2FStartDist = 1f
    private var perform2FStartAngle = 0f
    private var perform2FStartMidX = 0f
    private var perform2FStartMidY = 0f
    private var perform2FBaseState = TransformState()

    // VSync frame coalescing
    private var renderScheduled = false
    private val frameCallback = Choreographer.FrameCallback {
        renderScheduled = false
        renderStageNow()
    }

    private enum class TouchMode { NONE, DRAW, GESTURE, TRANSFORM_DRAG, PERFORM_1F, PERFORM_2F }
    private var touchMode = TouchMode.NONE
    private var gesturePointerId0 = MotionEvent.INVALID_POINTER_ID
    private var gesturePointerId1 = MotionEvent.INVALID_POINTER_ID
    private var prevX0 = 0f
    private var prevY0 = 0f
    private var prevX1 = 0f
    private var prevY1 = 0f

    private var maxPointersInGesture = 0
    private var gestureStartTime = 0L
    private var gestureTotalMovement = 0f

    private val backdropColor = Color.parseColor("#111116")
    private val stageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#3A3A48")
    }
    private val performBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.parseColor("#EF4444")
    }

    init {
        holder.addCallback(this)
    }

    fun initProject(proj: AnimationProject) {
        project = proj
        drawingEngine?.release()
        drawingEngine = DrawingEngine(proj.canvasWidth, proj.canvasHeight, maxBufferEdge = 1920)
        if (width > 0 && height > 0) {
            transform.fitStageToView(width, height, proj.canvasWidth, proj.canvasHeight)
            hasInitialFit = true
        }
        invalidateStageCache()
    }

    fun invalidateStageCache() {
        drawingEngine?.invalidateCache()
        requestRender()
    }

    fun resetView() {
        transform.fitStageToView(width, height, project.canvasWidth, project.canvasHeight)
        requestRender()
    }

    fun generateLayerThumbnailFor(layer: Layer): Bitmap? {
        return drawingEngine?.generateLayerThumbnail(layer)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        isSurfaceReady = true
        if (drawingEngine == null) {
            drawingEngine = DrawingEngine(project.canvasWidth, project.canvasHeight, maxBufferEdge = 1920)
        }
        if (!hasInitialFit && width > 0 && height > 0) {
            transform.fitStageToView(width, height, project.canvasWidth, project.canvasHeight)
            hasInitialFit = true
        }
        invalidateStageCache()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!hasInitialFit && width > 0 && height > 0) {
            transform.fitStageToView(width, height, project.canvasWidth, project.canvasHeight)
            hasInitialFit = true
        }
        requestRender()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        isSurfaceReady = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        mainHandler.removeCallbacks(quickShapeHoldRunnable)
        renderScheduled = false
    }

    private fun requestRender() {
        if (!isSurfaceReady || renderScheduled) return
        renderScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun renderStageNow() {
        if (!isSurfaceReady) return
        val engine = drawingEngine ?: return
        val perf = performingEngine
        var canvas: Canvas? = null
        try {
            canvas = try {
                holder.lockHardwareCanvas()
            } catch (_: Throwable) {
                holder.lockCanvas()
            }
            if (canvas != null) {
                canvas.drawColor(backdropColor)

                canvas.save()
                canvas.concat(transform.matrix)

                val stageRect = RectF(0f, 0f, project.canvasWidth.toFloat(), project.canvasHeight.toFloat())
                canvas.save()
                canvas.clipRect(stageRect)

                val showOnion = onionSkinEnabled && !isPlaying
                val showOverlay = (brushSettings.toolType == ToolType.TRANSFORM || perf?.isArmed == true) &&
                    (!isPlaying || perf?.isRecording == true)

                engine.renderStageFast(
                    targetCanvas = canvas,
                    project = project,
                    showOnion = showOnion,
                    activeStroke = activeStroke,
                    activePreviewShape = activeQuickShape,
                    showTransformOverlay = showOverlay,
                    showGuides = !isPlaying,
                    performTrail = if (perf?.isRecording == true) perf.motionTrail else null
                )
                canvas.restore()

                val borderPaint = if (perf?.isArmed == true) performBorderPaint else stageBorderPaint
                canvas.drawRect(stageRect, borderPaint)
                canvas.restore()
            }
        } finally {
            if (canvas != null) {
                holder.unlockCanvasAndPost(canvas)
            }
        }
    }

    private fun screenToActiveClipLocal(screenX: Float, screenY: Float): PointF {
        val stagePt = transform.screenToStage(screenX, screenY)
        val clip = project.selectedClip ?: return stagePt
        val tr = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)

        val clipMatrix = Matrix()
        val cx = project.canvasWidth * 0.5f
        val cy = project.canvasHeight * 0.5f
        clipMatrix.postTranslate(-cx, -cy)
        clipMatrix.postScale(tr.scale, tr.scale)
        clipMatrix.postRotate(tr.rotation)
        clipMatrix.postTranslate(cx + tr.x, cy + tr.y)

        val inv = Matrix()
        if (clipMatrix.invert(inv)) {
            val pts = floatArrayOf(stagePt.x, stagePt.y)
            inv.mapPoints(pts)
            return PointF(pts[0], pts[1])
        }
        return stagePt
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val perf = performingEngine
        if (perf != null && perf.isArmed) {
            return handlePerformTouchEvent(event, perf)
        }

        if (isPlaying && event.pointerCount < 2) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                maxPointersInGesture = 1
                gestureStartTime = SystemClock.uptimeMillis()
                gestureTotalMovement = 0f

                if (!isPlaying) {
                    when (brushSettings.toolType) {
                        ToolType.BRUSH, ToolType.ERASER -> {
                            val frame = project.activeDrawingFrame
                            if (frame == null) {
                                onCannotDrawHint?.invoke("Select a Drawing clip under the playhead to draw")
                                touchMode = TouchMode.NONE
                            } else {
                                touchMode = TouchMode.DRAW
                                startStroke(event.x, event.y, frame)
                            }
                        }
                        ToolType.FILL -> {
                            touchMode = TouchMode.NONE
                            performFloodFill(event.x, event.y)
                        }
                        ToolType.EYEDROPPER -> {
                            touchMode = TouchMode.NONE
                            sampleColorAtScreen(event.x, event.y)
                        }
                        ToolType.TRANSFORM -> {
                            val clip = project.selectedClip
                            if (clip != null && clip.containsGlobalFrame(project.currentPlayheadFrame)) {
                                val st = transform.screenToStage(event.x, event.y)
                                dragInitialState = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                                dragStartStageX = st.x
                                dragStartStageY = st.y
                                touchMode = TouchMode.TRANSFORM_DRAG
                            } else {
                                touchMode = TouchMode.NONE
                            }
                        }
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPointersInGesture = maxOf(maxPointersInGesture, event.pointerCount)
                if (event.pointerCount >= 2 && touchMode != TouchMode.GESTURE) {
                    mainHandler.removeCallbacks(quickShapeHoldRunnable)
                    activeStroke = null
                    activeQuickShape = null
                    touchMode = TouchMode.GESTURE
                    gesturePointerId0 = event.getPointerId(0)
                    gesturePointerId1 = event.getPointerId(1)
                    prevX0 = event.getX(0)
                    prevY0 = event.getY(0)
                    prevX1 = event.getX(1)
                    prevY1 = event.getY(1)
                    transform.beginGesture()
                    requestRender()
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (touchMode == TouchMode.GESTURE && event.pointerCount >= 2) {
                    val idx0 = event.findPointerIndex(gesturePointerId0)
                    val idx1 = event.findPointerIndex(gesturePointerId1)
                    if (idx0 != -1 && idx1 != -1) {
                        val currX0 = event.getX(idx0)
                        val currY0 = event.getY(idx0)
                        val currX1 = event.getX(idx1)
                        val currY1 = event.getY(idx1)

                        gestureTotalMovement += hypot((currX0 - prevX0).toDouble(), (currY0 - prevY0).toDouble()).toFloat()
                        gestureTotalMovement += hypot((currX1 - prevX1).toDouble(), (currY1 - prevY1).toDouble()).toFloat()

                        transform.applyTwoFingerTransform(
                            prevX0, prevY0, prevX1, prevY1,
                            currX0, currY0, currX1, currY1
                        )

                        prevX0 = currX0
                        prevY0 = currY0
                        prevX1 = currX1
                        prevY1 = currY1
                        requestRender()
                    }
                } else if (touchMode == TouchMode.TRANSFORM_DRAG && event.pointerCount == 1) {
                    val st = transform.screenToStage(event.x, event.y)
                    val newX = dragInitialState.x + (st.x - dragStartStageX)
                    val newY = dragInitialState.y + (st.y - dragStartStageY)
                    onClipDragged?.invoke(newX, newY)
                } else if (touchMode == TouchMode.DRAW && event.pointerCount == 1) {
                    if (activeQuickShape != null) {
                        // Allow adjusting QuickShape endpoint while holding!
                        val pt = screenToActiveClipLocal(event.x, event.y)
                        val qs = activeQuickShape!!
                        activeQuickShape = qs.copy(x2 = pt.x, y2 = pt.y)
                        requestRender()
                    } else {
                        for (h in 0 until event.historySize) {
                            addPointToStroke(
                                event.getHistoricalX(h),
                                event.getHistoricalY(h),
                                event.getHistoricalEventTime(h)
                            )
                        }
                        addPointToStroke(event.x, event.y, event.eventTime)
                        requestRender()
                    }
                } else if (brushSettings.toolType == ToolType.EYEDROPPER && event.pointerCount == 1) {
                    sampleColorAtScreen(event.x, event.y)
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val liftedId = event.getPointerId(event.actionIndex)
                if (touchMode == TouchMode.GESTURE &&
                    (liftedId == gesturePointerId0 || liftedId == gesturePointerId1)
                ) {
                    gesturePointerId0 = MotionEvent.INVALID_POINTER_ID
                    gesturePointerId1 = MotionEvent.INVALID_POINTER_ID
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(quickShapeHoldRunnable)
                val duration = SystemClock.uptimeMillis() - gestureStartTime
                if (touchMode == TouchMode.GESTURE && duration < 260L && gestureTotalMovement < 32f) {
                    if (maxPointersInGesture == 2) onTwoFingerTapUndo?.invoke()
                    else if (maxPointersInGesture >= 3) onThreeFingerTapRedo?.invoke()
                } else if (touchMode == TouchMode.DRAW) {
                    finishStroke()
                }
                touchMode = TouchMode.NONE
                maxPointersInGesture = 0
                gesturePointerId0 = MotionEvent.INVALID_POINTER_ID
                gesturePointerId1 = MotionEvent.INVALID_POINTER_ID
            }
        }
        return true
    }

    private fun handlePerformTouchEvent(event: MotionEvent, perf: PerformingEngine): Boolean {
        val clip = project.selectedClip
        if (clip == null) {
            onCannotDrawHint?.invoke("Select a clip to Perform")
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!clip.containsGlobalFrame(project.currentPlayheadFrame)) {
                    onCannotDrawHint?.invoke("Move playhead onto the selected clip to Perform")
                    return true
                }
                val st = transform.screenToStage(event.x, event.y)
                dragStartStageX = st.x
                dragStartStageY = st.y
                dragInitialState = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                touchMode = TouchMode.PERFORM_1F
                onPerformTouchStart?.invoke(dragInitialState)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2 && (touchMode == TouchMode.PERFORM_1F || touchMode == TouchMode.PERFORM_2F)) {
                    val p0 = transform.screenToStage(event.getX(0), event.getY(0))
                    val p1 = transform.screenToStage(event.getX(1), event.getY(1))
                    perform2FStartMidX = (p0.x + p1.x) * 0.5f
                    perform2FStartMidY = (p0.y + p1.y) * 0.5f
                    perform2FStartDist = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat().coerceAtLeast(10f)
                    perform2FStartAngle = Math.toDegrees(atan2((p1.y - p0.y).toDouble(), (p1.x - p0.x).toDouble())).toFloat()
                    perform2FBaseState = perf.getCurrentLiveState()
                    touchMode = TouchMode.PERFORM_2F
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (touchMode == TouchMode.PERFORM_1F && event.pointerCount == 1) {
                    val st = transform.screenToStage(event.x, event.y)
                    val cur = perf.getCurrentLiveState()
                    val target = cur.copy(
                        x = dragInitialState.x + (st.x - dragStartStageX),
                        y = dragInitialState.y + (st.y - dragStartStageY)
                    )
                    onPerformTransformUpdate?.invoke(target)
                } else if (touchMode == TouchMode.PERFORM_2F && event.pointerCount >= 2) {
                    val p0 = transform.screenToStage(event.getX(0), event.getY(0))
                    val p1 = transform.screenToStage(event.getX(1), event.getY(1))
                    val midX = (p0.x + p1.x) * 0.5f
                    val midY = (p0.y + p1.y) * 0.5f
                    val dist = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat().coerceAtLeast(10f)
                    val angle = Math.toDegrees(atan2((p1.y - p0.y).toDouble(), (p1.x - p0.x).toDouble())).toFloat()

                    var deltaAngle = angle - perform2FStartAngle
                    while (deltaAngle > 180f) deltaAngle -= 360f
                    while (deltaAngle < -180f) deltaAngle += 360f

                    val scaleRatio = dist / perform2FStartDist
                    val target = perform2FBaseState.copy(
                        x = perform2FBaseState.x + (midX - perform2FStartMidX),
                        y = perform2FBaseState.y + (midY - perform2FStartMidY),
                        scale = (perform2FBaseState.scale * scaleRatio).coerceIn(0.15f, 4.0f),
                        rotation = perform2FBaseState.rotation + deltaAngle
                    )
                    onPerformTransformUpdate?.invoke(target)
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (touchMode == TouchMode.PERFORM_2F && event.pointerCount == 2) {
                    val remainingIdx = if (event.actionIndex == 0) 1 else 0
                    val st = transform.screenToStage(event.getX(remainingIdx), event.getY(remainingIdx))
                    dragStartStageX = st.x
                    dragStartStageY = st.y
                    dragInitialState = perf.getCurrentLiveState()
                    touchMode = TouchMode.PERFORM_1F
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touchMode == TouchMode.PERFORM_1F || touchMode == TouchMode.PERFORM_2F) {
                    onPerformTouchEnd?.invoke()
                }
                touchMode = TouchMode.NONE
            }
        }
        return true
    }

    private fun performFloodFill(screenX: Float, screenY: Float) {
        val engine = drawingEngine ?: return
        val frame = project.activeDrawingFrame ?: run {
            onCannotDrawHint?.invoke("Select a Drawing clip under the playhead to fill")
            return
        }
        val layer = frame.activeLayer
        if (!layer.isVisible) return

        val pt = screenToActiveClipLocal(screenX, screenY)
        val bScale = engine.getBufferScale()
        val layerBmp = engine.renderSingleLayerToBitmap(layer)
        val filledBmp = FloodFillEngine.computeFillBitmap(
            sourceLayerBitmap = layerBmp,
            startX = (pt.x * bScale).toInt(),
            startY = (pt.y * bScale).toInt(),
            fillColor = brushSettings.color,
            opacity = brushSettings.opacity,
            alphaLock = layer.isAlphaLocked
        )
        layerBmp.recycle()

        if (filledBmp != null) {
            val fillAction = FillAction(bitmap = filledBmp, alphaLock = layer.isAlphaLocked)
            layer.actions.add(fillAction)
            onActionFinished?.invoke(fillAction)
            invalidateStageCache()
        }
    }

    private fun sampleColorAtScreen(screenX: Float, screenY: Float) {
        val pt = transform.screenToStage(screenX, screenY)
        val color = drawingEngine?.sampleStageColor(pt.x, pt.y) ?: return
        onColorSampled?.invoke(color)
    }

    private fun startStroke(screenX: Float, screenY: Float, frame: AnimationFrame) {
        val layer = frame.activeLayer
        if (!layer.isVisible) return

        val pt = screenToActiveClipLocal(screenX, screenY)
        smoothX = pt.x
        smoothY = pt.y
        lastVelocity = 0f
        activeQuickShape = null

        val stroke = Stroke(
            toolType = brushSettings.toolType,
            preset = brushSettings.preset,
            color = brushSettings.color,
            opacity = brushSettings.opacity,
            baseSize = brushSettings.baseSize,
            alphaLock = layer.isAlphaLocked && brushSettings.toolType == ToolType.BRUSH
        )
        val startWidth = if (brushSettings.preset == BrushPreset.MONOLINE || brushSettings.toolType == ToolType.ERASER) {
            brushSettings.baseSize
        } else {
            brushSettings.baseSize * 0.85f
        }
        stroke.points.add(StrokePoint(pt.x, pt.y, startWidth, SystemClock.uptimeMillis()))
        activeStroke = stroke
        requestRender()
    }

    private fun addPointToStroke(screenX: Float, screenY: Float, timestamp: Long) {
        val stroke = activeStroke ?: return
        val rawPt = screenToActiveClipLocal(screenX, screenY)
        val last = stroke.points.lastOrNull() ?: return

        // StreamLine smoothing (0.0 = raw, 1.0 = ultra smooth)
        val factorSmooth = (1.0f - brushSettings.streamline * 0.78f).coerceIn(0.18f, 1.0f)
        smoothX += (rawPt.x - smoothX) * factorSmooth
        smoothY += (rawPt.y - smoothY) * factorSmooth

        val dist = hypot((smoothX - last.x).toDouble(), (smoothY - last.y).toDouble()).toFloat()
        if (dist < 1.5f) return

        // Reset QuickShape hold timer whenever finger is moving
        if (brushSettings.quickShapeEnabled && stroke.toolType == ToolType.BRUSH) {
            mainHandler.removeCallbacks(quickShapeHoldRunnable)
            mainHandler.postDelayed(quickShapeHoldRunnable, 460L)
        }

        val dt = (timestamp - last.timestamp).coerceAtLeast(1L).toFloat()
        val velocity = dist / dt
        lastVelocity = lastVelocity * 0.72f + velocity * 0.28f

        val width = when {
            stroke.toolType == ToolType.ERASER -> stroke.baseSize
            stroke.preset == BrushPreset.MONOLINE || stroke.preset == BrushPreset.DASHED -> stroke.baseSize
            stroke.preset == BrushPreset.AIRBRUSH || stroke.preset == BrushPreset.SMUDGE -> stroke.baseSize * 1.15f
            stroke.preset == BrushPreset.MARKER -> stroke.baseSize * 1.1f
            stroke.preset == BrushPreset.CALLIGRAPHY -> {
                val dx = smoothX - last.x
                val dy = smoothY - last.y
                val angleFactor = kotlin.math.abs(sin(atan2(dy.toDouble(), dx.toDouble()) - 0.785)).toFloat()
                (stroke.baseSize * (0.28f + 0.88f * angleFactor)).coerceAtLeast(2f)
            }
            stroke.preset == BrushPreset.PENCIL -> {
                val factor = (1.0f - (lastVelocity * 0.14f)).coerceIn(0.55f, 1.0f)
                (stroke.baseSize * 0.55f * factor).coerceAtLeast(2f)
            }
            else -> {
                val factor = (1.15f - (lastVelocity * 0.24f)).coerceIn(0.35f, 1.12f)
                stroke.baseSize * factor
            }
        }

        stroke.points.add(StrokePoint(smoothX, smoothY, width, timestamp))
    }

    private fun finishStroke() {
        val qs = activeQuickShape
        val stroke = activeStroke
        activeQuickShape = null
        activeStroke = null

        val frame = project.activeDrawingFrame ?: return
        val layer = frame.activeLayer

        if (qs != null) {
            layer.actions.add(qs)
            onActionFinished?.invoke(qs)
            invalidateStageCache()
            return
        }

        if (stroke != null && stroke.points.isNotEmpty()) {
            val generated = expandSymmetryStrokes(stroke, project.symmetryMode)
            for (s in generated) {
                layer.actions.add(s)
                onActionFinished?.invoke(s)
            }
        }
        invalidateStageCache()
    }

    private fun expandSymmetryStrokes(stroke: Stroke, mode: SymmetryMode): List<Stroke> {
        if (mode == SymmetryMode.OFF || mode == SymmetryMode.GRID) return listOf(stroke)
        val w = project.canvasWidth.toFloat()
        val h = project.canvasHeight.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f

        fun mirrorStroke(transformPt: (StrokePoint) -> StrokePoint): Stroke {
            return stroke.copy(points = stroke.points.map(transformPt).toMutableList())
        }

        return when (mode) {
            SymmetryMode.VERTICAL -> listOf(
                stroke,
                mirrorStroke { it.copy(x = w - it.x) }
            )
            SymmetryMode.HORIZONTAL -> listOf(
                stroke,
                mirrorStroke { it.copy(y = h - it.y) }
            )
            SymmetryMode.QUADRANT -> listOf(
                stroke,
                mirrorStroke { it.copy(x = w - it.x) },
                mirrorStroke { it.copy(y = h - it.y) },
                mirrorStroke { it.copy(x = w - it.x, y = h - it.y) }
            )
            SymmetryMode.RADIAL -> {
                val out = mutableListOf<Stroke>()
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val cosA = cos(rad).toFloat()
                    val sinA = sin(rad).toFloat()
                    out.add(mirrorStroke { p ->
                        val dx = p.x - cx
                        val dy = p.y - cy
                        p.copy(x = cx + dx * cosA - dy * sinA, y = cy + dx * sinA + dy * cosA)
                    })
                }
                out
            }
            else -> listOf(stroke)
        }
    }

    fun releaseResources() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        mainHandler.removeCallbacks(quickShapeHoldRunnable)
        drawingEngine?.release()
        drawingEngine = null
    }
}
