package com.dreamdroid.app.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.dreamdroid.app.model.AnimationProject
import com.dreamdroid.app.model.TimelineClip
import com.dreamdroid.app.model.TrackType
import kotlin.math.roundToInt

class MultiTrackTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var project: AnimationProject = AnimationProject()

    var onPlayheadChanged: ((Int) -> Unit)? = null
    var onClipSelected: ((Int, TimelineClip) -> Unit)? = null
    var onTrackVisibilityToggled: ((Int) -> Unit)? = null
    var onClipModified: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val headerWidth = 76f * density
    private val rulerHeight = 24f * density
    private val trackHeight = 42f * density
    private val frameWidth = 16f * density
    private val trimHandleWidth = 14f * density

    private var scrollXOffset = 0f
    private var scrollYOffset = 0f

    private enum class DragMode { NONE, SCRUB, SCROLL, MOVE_CLIP, TRIM_LEFT, TRIM_RIGHT }
    private var dragMode = DragMode.NONE
    private var activeClip: TimelineClip? = null
    private var downX = 0f
    private var downY = 0f
    private var initialScrollX = 0f
    private var initialScrollY = 0f
    private var initialClipStart = 0
    private var initialClipDuration = 0

    // Paints
    private val bgPaint = Paint().apply { color = Color.parseColor("#14141B") }
    private val headerBgPaint = Paint().apply { color = Color.parseColor("#1C1C26") }
    private val rulerBgPaint = Paint().apply { color = Color.parseColor("#191922") }
    private val laneAltPaint = Paint().apply { color = Color.parseColor("#181822") }
    private val gridPaint = Paint().apply {
        color = Color.parseColor("#262634")
        strokeWidth = 1f * density
    }
    private val dividerPaint = Paint().apply {
        color = Color.parseColor("#2E2E3A")
        strokeWidth = 1f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D1D5DB")
        textSize = 10f * density
    }
    private val clipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val drawClipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3B82F6") }
    private val imageClipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#14B8A6") }
    private val selectedBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        color = Color.WHITE
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CCFFFFFF") }
    private val keyframePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EF4444")
        strokeWidth = 2f * density
    }
    private val eyeOnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3B82F6") }
    private val eyeOffPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#555566") }

    private val diamondPath = Path()

    fun ensurePlayheadVisible() {
        val px = frameToScreenX(project.currentPlayheadFrame)
        if (px < headerWidth + 10f) {
            scrollXOffset = (project.currentPlayheadFrame * frameWidth - 24f).coerceAtLeast(0f)
        } else if (px > width - 24f) {
            scrollXOffset = (project.currentPlayheadFrame * frameWidth - (width - headerWidth) + 48f).coerceAtLeast(0f)
        }
        invalidate()
    }

    private fun frameToScreenX(frame: Int): Float = headerWidth + frame * frameWidth - scrollXOffset

    private fun screenXToFrame(sx: Float): Int {
        return ((sx - headerWidth + scrollXOffset) / frameWidth).roundToInt().coerceAtLeast(0)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val totalFrames = maxOf(project.totalFrames + 24, 96)

        // 1. Track Lanes + Clips (clipped to timeline area below ruler & right of header)
        canvas.save()
        canvas.clipRect(headerWidth, rulerHeight, width.toFloat(), height.toFloat())

        // Vertical frame grid every 5 frames
        val firstVisFrame = ((scrollXOffset / frameWidth).toInt() - 1).coerceAtLeast(0)
        val lastVisFrame = (((scrollXOffset + width) / frameWidth).toInt() + 2).coerceAtMost(totalFrames)
        for (f in firstVisFrame..lastVisFrame) {
            if (f % 5 == 0) {
                val x = frameToScreenX(f)
                canvas.drawLine(x, rulerHeight, x, height.toFloat(), gridPaint)
            }
        }

        // Draw tracks (topmost visual track at top of timeline, like Procreate Dreams)
        val trackCount = project.tracks.size
        for (visualRow in 0 until trackCount) {
            val trackIdx = trackCount - 1 - visualRow
            val track = project.tracks[trackIdx]
            val top = rulerHeight + visualRow * trackHeight - scrollYOffset
            val bottom = top + trackHeight
            if (bottom < rulerHeight || top > height) continue

            if (visualRow % 2 == 1) {
                canvas.drawRect(headerWidth, top, width.toFloat(), bottom, laneAltPaint)
            }
            canvas.drawLine(headerWidth, bottom, width.toFloat(), bottom, dividerPaint)

            // Draw clips on this track
            for (clip in track.clips) {
                val cLeft = frameToScreenX(clip.startFrame)
                val cRight = frameToScreenX(clip.endFrame)
                if (cRight < headerWidth || cLeft > width) continue

                val rect = RectF(cLeft + 2f, top + 4f * density, cRight - 2f, bottom - 4f * density)
                val paint = if (clip.type == TrackType.IMAGE) imageClipPaint else drawClipPaint
                paint.alpha = if (track.isVisible) 235 else 90
                canvas.drawRoundRect(rect, 7f * density, 7f * density, paint)

                val isSelected = clip.id == project.selectedClipId
                if (isSelected) {
                    canvas.drawRoundRect(rect, 7f * density, 7f * density, selectedBorderPaint)
                    // Left & Right trim handles
                    val hPad = 4f * density
                    canvas.drawRoundRect(
                        rect.left + 2f * density, rect.top + hPad,
                        rect.left + 6f * density, rect.bottom - hPad,
                        2f * density, 2f * density, handlePaint
                    )
                    canvas.drawRoundRect(
                        rect.right - 6f * density, rect.top + hPad,
                        rect.right - 2f * density, rect.bottom - hPad,
                        2f * density, 2f * density, handlePaint
                    )
                }

                // Clip name
                canvas.save()
                canvas.clipRect(rect.left + 8f * density, rect.top, rect.right - 8f * density, rect.bottom)
                val label = if (clip.type == TrackType.DRAWING && clip.drawingFrames.size > 1) {
                    "${clip.name} (${clip.drawingFrames.size}f)"
                } else {
                    clip.name
                }
                canvas.drawText(label, rect.left + 10f * density, rect.top + 14f * density, clipTextPaint)
                canvas.restore()

                // Keyframe diamonds along bottom of clip
                val ky = rect.bottom - 7f * density
                val r = 4.5f * density
                for (kf in clip.keyframes) {
                    val kx = frameToScreenX(clip.startFrame + kf.localFrame) + frameWidth * 0.5f
                    if (kx < rect.left || kx > rect.right) continue
                    diamondPath.reset()
                    diamondPath.moveTo(kx, ky - r)
                    diamondPath.lineTo(kx + r, ky)
                    diamondPath.lineTo(kx, ky + r)
                    diamondPath.lineTo(kx - r, ky)
                    diamondPath.close()
                    canvas.drawPath(diamondPath, keyframePaint)
                }
            }
        }
        canvas.restore()

        // 2. Left Track Headers
        canvas.save()
        canvas.clipRect(0f, rulerHeight, headerWidth, height.toFloat())
        canvas.drawRect(0f, rulerHeight, headerWidth, height.toFloat(), headerBgPaint)
        for (visualRow in 0 until trackCount) {
            val trackIdx = trackCount - 1 - visualRow
            val track = project.tracks[trackIdx]
            val top = rulerHeight + visualRow * trackHeight - scrollYOffset
            val bottom = top + trackHeight
            if (bottom < rulerHeight || top > height) continue

            // Visibility indicator dot
            val dotX = 12f * density
            val dotY = (top + bottom) * 0.5f
            canvas.drawCircle(dotX, dotY, 5f * density, if (track.isVisible) eyeOnPaint else eyeOffPaint)

            textPaint.color = if (trackIdx == project.selectedTrackIndex) Color.WHITE else Color.parseColor("#9CA3AF")
            canvas.drawText(track.name, 22f * density, dotY + 4f * density, textPaint)
            canvas.drawLine(0f, bottom, headerWidth, bottom, dividerPaint)
        }
        canvas.restore()
        canvas.drawLine(headerWidth, 0f, headerWidth, height.toFloat(), dividerPaint)

        // 3. Top Ruler
        canvas.drawRect(0f, 0f, width.toFloat(), rulerHeight, rulerBgPaint)
        canvas.drawLine(0f, rulerHeight, width.toFloat(), rulerHeight, dividerPaint)
        textPaint.color = Color.parseColor("#9CA3AF")
        canvas.drawText("Tracks", 12f * density, rulerHeight - 7f * density, textPaint)

        canvas.save()
        canvas.clipRect(headerWidth, 0f, width.toFloat(), rulerHeight)
        for (f in firstVisFrame..lastVisFrame) {
            val x = frameToScreenX(f)
            if (f % 5 == 0) {
                canvas.drawLine(x, rulerHeight - 8f * density, x, rulerHeight, dividerPaint)
                canvas.drawText("${f + 1}", x + 3f * density, rulerHeight - 9f * density, textPaint)
            } else {
                canvas.drawLine(x, rulerHeight - 4f * density, x, rulerHeight, gridPaint)
            }
        }
        canvas.restore()

        // 4. Playhead Needle & Cap
        val playheadX = frameToScreenX(project.currentPlayheadFrame) + frameWidth * 0.5f
        if (playheadX >= headerWidth) {
            canvas.drawLine(playheadX, 0f, playheadX, height.toFloat(), playheadPaint)
            val capR = 6f * density
            canvas.drawCircle(playheadX, rulerHeight * 0.5f, capR, playheadPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                initialScrollX = scrollXOffset
                initialScrollY = scrollYOffset
                activeClip = null

                // 1. Tap on Ruler -> Scrub Playhead
                if (downY <= rulerHeight && downX >= headerWidth) {
                    dragMode = DragMode.SCRUB
                    updatePlayheadFromTouch(downX)
                    return true
                }

                // 2. Tap on Track Header -> Toggle Track Visibility
                if (downX < headerWidth && downY > rulerHeight) {
                    val visualRow = ((downY - rulerHeight + scrollYOffset) / trackHeight).toInt()
                    val trackIdx = project.tracks.size - 1 - visualRow
                    if (trackIdx in project.tracks.indices) {
                        onTrackVisibilityToggled?.invoke(trackIdx)
                        invalidate()
                    }
                    dragMode = DragMode.NONE
                    return true
                }

                // 3. Tap on Clip -> Select + Detect Move or Trim Handle
                if (downX >= headerWidth && downY > rulerHeight) {
                    val visualRow = ((downY - rulerHeight + scrollYOffset) / trackHeight).toInt()
                    val trackIdx = project.tracks.size - 1 - visualRow
                    if (trackIdx in project.tracks.indices) {
                        val track = project.tracks[trackIdx]
                        for (clip in track.clips) {
                            val cLeft = frameToScreenX(clip.startFrame)
                            val cRight = frameToScreenX(clip.endFrame)
                            if (downX in cLeft..cRight) {
                                activeClip = clip
                                initialClipStart = clip.startFrame
                                initialClipDuration = clip.durationFrames
                                onClipSelected?.invoke(trackIdx, clip)

                                dragMode = when {
                                    downX <= cLeft + trimHandleWidth && (cRight - cLeft) > trimHandleWidth * 2 -> DragMode.TRIM_LEFT
                                    downX >= cRight - trimHandleWidth && (cRight - cLeft) > trimHandleWidth * 2 -> DragMode.TRIM_RIGHT
                                    else -> DragMode.MOVE_CLIP
                                }
                                invalidate()
                                return true
                            }
                        }
                    }

                    // Empty timeline space -> Scroll timeline
                    dragMode = DragMode.SCROLL
                    return true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                when (dragMode) {
                    DragMode.SCRUB -> {
                        updatePlayheadFromTouch(event.x)
                    }
                    DragMode.SCROLL -> {
                        val maxScrollX = maxOf(0f, (project.totalFrames + 24) * frameWidth - (width - headerWidth))
                        val maxScrollY = maxOf(0f, project.tracks.size * trackHeight - (height - rulerHeight))
                        scrollXOffset = (initialScrollX - dx).coerceIn(0f, maxScrollX)
                        scrollYOffset = (initialScrollY - dy).coerceIn(0f, maxScrollY)
                        invalidate()
                    }
                    DragMode.MOVE_CLIP -> {
                        val clip = activeClip ?: return true
                        val deltaFrames = (dx / frameWidth).roundToInt()
                        val newStart = (initialClipStart + deltaFrames).coerceAtLeast(0)
                        if (newStart != clip.startFrame) {
                            clip.startFrame = newStart
                            onClipModified?.invoke()
                            invalidate()
                        }
                    }
                    DragMode.TRIM_RIGHT -> {
                        val clip = activeClip ?: return true
                        val deltaFrames = (dx / frameWidth).roundToInt()
                        val newDur = (initialClipDuration + deltaFrames).coerceAtLeast(1)
                        if (newDur != clip.durationFrames) {
                            clip.durationFrames = newDur
                            onClipModified?.invoke()
                            invalidate()
                        }
                    }
                    DragMode.TRIM_LEFT -> {
                        val clip = activeClip ?: return true
                        val deltaFrames = (dx / frameWidth).roundToInt()
                        val maxDelta = initialClipDuration - 1
                        val clampedDelta = deltaFrames.coerceIn(-initialClipStart, maxDelta)
                        val newStart = initialClipStart + clampedDelta
                        val newDur = initialClipDuration - clampedDelta
                        if (newStart != clip.startFrame || newDur != clip.durationFrames) {
                            clip.startFrame = newStart
                            clip.durationFrames = newDur
                            onClipModified?.invoke()
                            invalidate()
                        }
                    }
                    DragMode.NONE -> {}
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                activeClip = null
            }
        }
        return true
    }

    private fun updatePlayheadFromTouch(screenX: Float) {
        val frame = screenXToFrame(screenX).coerceIn(0, project.totalFrames - 1)
        if (frame != project.currentPlayheadFrame) {
            project.currentPlayheadFrame = frame
            onPlayheadChanged?.invoke(frame)
            invalidate()
        }
    }
}
