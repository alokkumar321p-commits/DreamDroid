package com.dreamdroid.app

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.dreamdroid.app.databinding.ActivityMainBinding
import com.dreamdroid.app.engine.PlaybackEngine
import com.dreamdroid.app.engine.UndoManager
import com.dreamdroid.app.model.AnimationFrame
import com.dreamdroid.app.model.AnimationProject
import com.dreamdroid.app.model.ToolType
import com.dreamdroid.app.ui.ColorPickerDialog
import com.dreamdroid.app.ui.TimelineAdapter

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val project = AnimationProject()
    private val undoManager = UndoManager()
    private lateinit var playbackEngine: PlaybackEngine
    private lateinit var timelineAdapter: TimelineAdapter

    private val fpsOptions = listOf(8, 12, 24)
    private var isTimelineVisible = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupStage()
        setupTimeline()
        setupToolbar()
        setupSliders()
        setupPlayback()

        updateSwatchColor(binding.stageSurfaceView.brushSettings.color)
        updateToolIcons()
        updateFrameCounter()
    }

    private fun setupStage() {
        binding.stageSurfaceView.initProject(project)
        binding.stageSurfaceView.onStrokeFinished = { stroke ->
            val frame = project.currentFrame
            undoManager.recordStroke(frame.id, stroke)
            refreshCurrentThumbnail()
            updateUndoRedoTint()
        }
    }

    private fun setupTimeline() {
        timelineAdapter = TimelineAdapter(project.frames) { index ->
            if (playbackEngine.isPlaying) stopPlayback()
            selectFrame(index)
        }
        binding.rvTimelineFrames.apply {
            layoutManager = LinearLayoutManager(this@MainActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = timelineAdapter
        }

        // Generate initial blank thumbnail once surface is laid out
        binding.stageSurfaceView.post {
            refreshCurrentThumbnail()
        }

        binding.btnAddFrame.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val insertIndex = project.currentFrameIndex + 1
            val newFrame = AnimationFrame()
            newFrame.thumbnail = binding.stageSurfaceView.generateThumbnailFor(newFrame)
            project.frames.add(insertIndex, newFrame)
            timelineAdapter.notifyItemInserted(insertIndex)
            selectFrame(insertIndex)
            binding.rvTimelineFrames.smoothScrollToPosition(insertIndex)
        }

        binding.btnDuplicateFrame.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val insertIndex = project.currentFrameIndex + 1
            val copied = project.currentFrame.deepCopy()
            copied.thumbnail = binding.stageSurfaceView.generateThumbnailFor(copied)
            project.frames.add(insertIndex, copied)
            timelineAdapter.notifyItemInserted(insertIndex)
            selectFrame(insertIndex)
            binding.rvTimelineFrames.smoothScrollToPosition(insertIndex)
        }

        binding.btnDeleteFrame.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            if (project.frames.size <= 1) {
                // Clear strokes on the single remaining frame
                val frame = project.currentFrame
                frame.activeLayer.strokes.clear()
                undoManager.clearFrame(frame.id)
                refreshCurrentThumbnail()
                binding.stageSurfaceView.renderStage()
                updateUndoRedoTint()
                Toast.makeText(this, "Frame cleared", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val removeIndex = project.currentFrameIndex
            val removed = project.frames.removeAt(removeIndex)
            undoManager.clearFrame(removed.id)
            timelineAdapter.notifyItemRemoved(removeIndex)
            val nextIndex = (removeIndex - 1).coerceAtLeast(0)
            selectFrame(nextIndex)
        }
    }

    private fun setupToolbar() {
        binding.tvFpsBadge.setOnClickListener {
            val nextIdx = (fpsOptions.indexOf(project.fps) + 1) % fpsOptions.size
            project.fps = fpsOptions[nextIdx]
            binding.tvFpsBadge.text = "${project.fps} FPS"
        }

        binding.btnResetView.setOnClickListener {
            binding.stageSurfaceView.resetView()
        }

        binding.btnBrush.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
            updateToolIcons()
        }

        binding.btnEraser.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.ERASER
            updateToolIcons()
        }

        binding.btnColorSwatch.setOnClickListener {
            ColorPickerDialog(
                this,
                binding.stageSurfaceView.brushSettings.color
            ) { newColor ->
                binding.stageSurfaceView.brushSettings.color = newColor
                binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
                updateSwatchColor(newColor)
                updateToolIcons()
            }.show()
        }

        binding.btnUndo.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val frame = project.currentFrame
            if (undoManager.undo(frame.id, frame.activeLayer.strokes)) {
                binding.stageSurfaceView.renderStage()
                refreshCurrentThumbnail()
                updateUndoRedoTint()
            }
        }

        binding.btnRedo.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val frame = project.currentFrame
            if (undoManager.redo(frame.id, frame.activeLayer.strokes)) {
                binding.stageSurfaceView.renderStage()
                refreshCurrentThumbnail()
                updateUndoRedoTint()
            }
        }

        binding.btnOnionSkin.setOnClickListener {
            val enabled = !binding.stageSurfaceView.onionSkinEnabled
            binding.stageSurfaceView.onionSkinEnabled = enabled
            val tint = if (enabled) R.color.icon_active else R.color.icon_inactive
            binding.btnOnionSkin.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, tint))
            binding.stageSurfaceView.renderStage()
        }

        binding.btnToggleTimeline.setOnClickListener {
            isTimelineVisible = !isTimelineVisible
            binding.timelineContainer.visibility = if (isTimelineVisible) View.VISIBLE else View.GONE
            val tint = if (isTimelineVisible) R.color.icon_active else R.color.icon_inactive
            binding.btnToggleTimeline.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, tint))
        }
    }

    private fun setupSliders() {
        binding.seekBrushSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val size = progress.coerceAtLeast(2).toFloat()
                binding.stageSurfaceView.brushSettings.baseSize = size
                binding.tvSizeValue.text = "${size.toInt()} px"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekBrushOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = progress.coerceAtLeast(5)
                binding.stageSurfaceView.brushSettings.opacity = (pct * 255) / 100
                binding.tvOpacityValue.text = "$pct%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun setupPlayback() {
        playbackEngine = PlaybackEngine(lifecycleScope) {
            if (project.frames.size > 1) {
                val next = (project.currentFrameIndex + 1) % project.frames.size
                selectFrame(next, scrollTimeline = true)
            }
        }

        binding.btnPlayPause.setOnClickListener {
            if (project.frames.size <= 1) {
                Toast.makeText(this, "Add more frames to play", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val nowPlaying = playbackEngine.toggle { project.fps }
            binding.stageSurfaceView.isPlaying = nowPlaying
            binding.btnPlayPause.setImageResource(
                if (nowPlaying) R.drawable.ic_pause else R.drawable.ic_play
            )
            binding.stageSurfaceView.renderStage()
        }
    }

    private fun stopPlayback() {
        playbackEngine.stop()
        binding.stageSurfaceView.isPlaying = false
        binding.btnPlayPause.setImageResource(R.drawable.ic_play)
        binding.stageSurfaceView.renderStage()
    }

    private fun selectFrame(index: Int, scrollTimeline: Boolean = false) {
        project.currentFrameIndex = index.coerceIn(0, project.frames.lastIndex)
        timelineAdapter.selectedIndex = project.currentFrameIndex
        if (scrollTimeline) {
            binding.rvTimelineFrames.scrollToPosition(project.currentFrameIndex)
        }
        updateFrameCounter()
        updateUndoRedoTint()
        binding.stageSurfaceView.renderStage()
    }

    private fun refreshCurrentThumbnail() {
        val idx = project.currentFrameIndex
        val frame = project.frames[idx]
        frame.thumbnail = binding.stageSurfaceView.generateThumbnailFor(frame)
        timelineAdapter.notifyItemChanged(idx)
    }

    private fun updateFrameCounter() {
        binding.tvFrameCounter.text = "Frame ${project.currentFrameIndex + 1} / ${project.frames.size}"
    }

    private fun updateSwatchColor(color: Int) {
        binding.btnColorSwatch.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(4, Color.WHITE)
        }
    }

    private fun updateToolIcons() {
        val active = ContextCompat.getColor(this, R.color.icon_active)
        val inactive = ContextCompat.getColor(this, R.color.icon_inactive)
        val isBrush = binding.stageSurfaceView.brushSettings.toolType == ToolType.BRUSH
        binding.btnBrush.imageTintList = ColorStateList.valueOf(if (isBrush) active else inactive)
        binding.btnEraser.imageTintList = ColorStateList.valueOf(if (!isBrush) active else inactive)
    }

    private fun updateUndoRedoTint() {
        val frame = project.currentFrame
        val canUndo = undoManager.canUndo(frame.id, frame.activeLayer.strokes.size)
        val canRedo = undoManager.canRedo(frame.id)
        val enabledColor = ContextCompat.getColor(this, R.color.text_primary)
        val disabledColor = Color.parseColor("#555566")
        binding.btnUndo.imageTintList = ColorStateList.valueOf(if (canUndo) enabledColor else disabledColor)
        binding.btnRedo.imageTintList = ColorStateList.valueOf(if (canRedo) enabledColor else disabledColor)
    }

    override fun onPause() {
        super.onPause()
        if (playbackEngine.isPlaying) stopPlayback()
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.stageSurfaceView.releaseResources()
    }
}
