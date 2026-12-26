package com.dreamdroid.app.ui

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.dreamdroid.app.engine.DrawingEngine
import com.dreamdroid.app.model.*
import com.dreamdroid.app.util.CanvasTransform
import kotlin.math.hypot

class StageSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    var project: AnimationProject = AnimationProject()
    var brushSettings: BrushSettings = BrushSettings()
    var onionSkinEnabled: Boolean = true
    var isPlaying: Boolean = false

    var onStrokeFinished: ((Stroke) -> Unit)? = null

    private val transform = CanvasTransform()
    private var drawingEngine: DrawingEngine? = null
    private var isSurfaceReady = false
    private var hasInitialFit = false

    private var activeStroke: Stroke? = null
    private var lastVelocity = 0f

    // Gesture state
    private enum class TouchMode { NONE, DRAW, GESTURE }
    private var touchMode = TouchMode.NONE
    private var prevX0 = 0f
    private var prevY0 = 0f
    private var prevX1 = 0f
    private var prevY1 = 0f

    private val backdropColor = Color.parseColor("#111116")
    private val stageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#3A3A48")
    }
    private val stagePaperPaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    init {
        holder.addCallback(this)
    }

    fun initProject(proj: AnimationProject) {
        project = proj
        drawingEngine?.release()
        drawingEngine = DrawingEngine(proj.canvasWidth, proj.canvasHeight)
        if (width > 0 && height > 0) {
            transform.fitStageToView(width, height, proj.canvasWidth, proj.canvasHeight)
            hasInitialFit = true
        }
        renderStage()
    }

    fun resetView() {
        transform.fitStageToView(width, height, project.canvasWidth, project.canvasHeight)
        renderStage()
    }

    fun generateThumbnailFor(frame: AnimationFrame): Bitmap? {
        return drawingEngine?.generateThumbnail(frame)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        isSurfaceReady = true
        if (drawingEngine == null) {
            drawingEngine = DrawingEngine(project.canvasWidth, project.canvasHeight)
        }
        if (!hasInitialFit && width > 0 && height > 0) {
            transform.fitStageToView(width, height, project.canvasWidth, project.canvasHeight)
            hasInitialFit = true
        }
        renderStage()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!hasInitialFit && width > 0 && height > 0) {
            transform.fitStageToView(width, height, project.canvasWidth, project.canvasHeight)
            hasInitialFit = true
        }
        renderStage()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        isSurfaceReady = false
    }

    fun renderStage() {
        if (!isSurfaceReady) return
        val engine = drawingEngine ?: return
        var canvas: Canvas? = null
        try {
            canvas = holder.lockCanvas()
            if (canvas != null) {
                canvas.drawColor(backdropColor)

                canvas.save()
                canvas.concat(transform.matrix)

                val stageRect = RectF(0f, 0f, project.canvasWidth.toFloat(), project.canvasHeight.toFloat())
                canvas.drawRect(stageRect, stagePaperPaint)

                // Clip drawing strictly to the Stage bounds
                canvas.save()
                canvas.clipRect(stageRect)

                val idx = project.currentFrameIndex
                if (onionSkinEnabled && !isPlaying) {
                    if (idx > 0) {
                        engine.renderOnionFrame(canvas, project.frames[idx - 1], isPrevious = true)
                    }
                    if (idx < project.frames.lastIndex) {
                        engine.renderOnionFrame(canvas, project.frames[idx + 1], isPrevious = false)
                    }
                }

                engine.renderFrameToCanvas(canvas, project.currentFrame, activeStroke)
                canvas.restore()

                canvas.drawRect(stageRect, stageBorderPaint)
                canvas.restore()
            }
        } finally {
            if (canvas != null) {
                holder.unlockCanvasAndPost(canvas)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isPlaying && event.pointerCount < 2) {
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isPlaying) {
                    touchMode = TouchMode.DRAW
                    startStroke(event.x, event.y)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    // Cancel accidental dot if user started a 2-finger pinch/pan/rotate
                    activeStroke = null
                    touchMode = TouchMode.GESTURE
                    prevX0 = event.getX(0)
                    prevY0 = event.getY(0)
                    prevX1 = event.getX(1)
                    prevY1 = event.getY(1)
                    renderStage()
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (touchMode == TouchMode.GESTURE && event.pointerCount >= 2) {
                    val currX0 = event.getX(0)
                    val currY0 = event.getY(0)
                    val currX1 = event.getX(1)
                    val currY1 = event.getY(1)

                    transform.applyTwoFingerTransform(
                        prevX0, prevY0, prevX1, prevY1,
                        currX0, currY0, currX1, currY1
                    )

                    prevX0 = currX0
                    prevY0 = currY0
                    prevX1 = currX1
                    prevY1 = currY1
                    renderStage()
                } else if (touchMode == TouchMode.DRAW && event.pointerCount == 1) {
                    // Process historical points for ultra-smooth curves
                    for (h in 0 until event.historySize) {
                        addPointToStroke(
                            event.getHistoricalX(h),
                            event.getHistoricalY(h),
                            event.getHistoricalEventTime(h)
                        )
                    }
                    addPointToStroke(event.x, event.y, event.eventTime)
                    renderStage()
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2) {
                    touchMode = TouchMode.NONE
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touchMode == TouchMode.DRAW) {
                    finishStroke()
                }
                touchMode = TouchMode.NONE
            }
        }
        return true
    }

    private fun startStroke(screenX: Float, screenY: Float) {
        val pt = transform.screenToStage(screenX, screenY)
        lastVelocity = 0f
        val stroke = Stroke(
            toolType = brushSettings.toolType,
            color = brushSettings.color,
            opacity = brushSettings.opacity,
            baseSize = brushSettings.baseSize
        )
        stroke.points.add(
            StrokePoint(
                x = pt.x,
                y = pt.y,
                width = brushSettings.baseSize * 0.85f,
                timestamp = SystemClock.uptimeMillis()
            )
        )
        activeStroke = stroke
        renderStage()
    }

    private fun addPointToStroke(screenX: Float, screenY: Float, timestamp: Long) {
        val stroke = activeStroke ?: return
        val pt = transform.screenToStage(screenX, screenY)
        val last = stroke.points.lastOrNull() ?: return

        val dist = hypot((pt.x - last.x).toDouble(), (pt.y - last.y).toDouble()).toFloat()
        if (dist < 1.5f) return

        val dt = (timestamp - last.timestamp).coerceAtLeast(1L).toFloat()
        val velocity = dist / dt // px per ms

        // Exponential smoothing on velocity for organic line weight
        lastVelocity = lastVelocity * 0.72f + velocity * 0.28f

        val width = if (stroke.toolType == ToolType.ERASER) {
            stroke.baseSize
        } else {
            val factor = (1.15f - (lastVelocity * 0.22f)).coerceIn(0.38f, 1.12f)
            stroke.baseSize * factor
        }

        stroke.points.add(StrokePoint(pt.x, pt.y, width, timestamp))
    }

    private fun finishStroke() {
        val stroke = activeStroke ?: return
        activeStroke = null
        if (stroke.points.isNotEmpty()) {
            project.currentFrame.activeLayer.strokes.add(stroke)
            onStrokeFinished?.invoke(stroke)
        }
        renderStage()
    }

    fun releaseResources() {
        drawingEngine?.release()
        drawingEngine = null
    }
}
