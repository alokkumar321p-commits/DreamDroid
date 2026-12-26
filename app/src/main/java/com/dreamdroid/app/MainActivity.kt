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
import com.dreamdroid.app.model.*
import com.dreamdroid.app.ui.BrushLibraryDialog
import com.dreamdroid.app.ui.ColorPickerDialog
import com.dreamdroid.app.ui.LayersAdapter
import com.dreamdroid.app.ui.TimelineAdapter

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val project = AnimationProject()
    private val undoManager = UndoManager()
    private lateinit var playbackEngine: PlaybackEngine
    private lateinit var timelineAdapter: TimelineAdapter
    private lateinit var layersAdapter: LayersAdapter

    private val fpsOptions = listOf(8, 12, 24)
    private var isTimelineVisible = true
    private var isLayersPanelVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupStage()
        setupTimeline()
        setupLayersPanel()
        setupToolbar()
        setupSliders()
        setupPlayback()

        updateSwatchColor(binding.stageSurfaceView.brushSettings.color)
        updateToolIcons()
        updateBrushPresetChip()
        updateFrameCounter()
        syncActiveLayerInspector()
    }

    private fun setupStage() {
        binding.stageSurfaceView.initProject(project)

        binding.stageSurfaceView.onActionFinished = { action ->
            val frame = project.currentFrame
            val layer = frame.activeLayer
            undoManager.recordAction(undoManager.keyFor(frame.id, layer.id), action)
            refreshCurrentThumbnails()
            updateUndoRedoTint()
        }

        binding.stageSurfaceView.onColorSampled = { sampledColor ->
            binding.stageSurfaceView.brushSettings.color = sampledColor
            binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
            updateSwatchColor(sampledColor)
            updateToolIcons()
        }

        binding.stageSurfaceView.onTwoFingerTapUndo = {
            performUndo()
        }

        binding.stageSurfaceView.onThreeFingerTapRedo = {
            performRedo()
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

        binding.stageSurfaceView.post {
            refreshCurrentThumbnails()
        }

        binding.btnAddFrame.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val insertIndex = project.currentFrameIndex + 1
            val newFrame = AnimationFrame()
            newFrame.thumbnail = binding.stageSurfaceView.generateThumbnailFor(newFrame)
            newFrame.activeLayer.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(newFrame.activeLayer)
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
                val frame = project.currentFrame
                frame.activeLayer.actions.clear()
                undoManager.clearKey(undoManager.keyFor(frame.id, frame.activeLayer.id))
                refreshCurrentThumbnails()
                binding.stageSurfaceView.invalidateStageCache()
                updateUndoRedoTint()
                Toast.makeText(this, "Active layer cleared", Toast.LENGTH_SHORT).show()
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

    private fun setupLayersPanel() {
        layersAdapter = LayersAdapter(
            layersProvider = { project.currentFrame.layers },
            activeIndexProvider = { project.currentFrame.activeLayerIndex },
            onLayerSelected = { actualIndex ->
                project.currentFrame.activeLayerIndex = actualIndex
                layersAdapter.notifyDataSetChanged()
                syncActiveLayerInspector()
                updateUndoRedoTint()
                binding.stageSurfaceView.invalidateStageCache()
            },
            onToggleVisibility = { actualIndex ->
                val layer = project.currentFrame.layers[actualIndex]
                layer.isVisible = !layer.isVisible
                layersAdapter.notifyDataSetChanged()
                refreshCurrentThumbnails()
                binding.stageSurfaceView.invalidateStageCache()
            }
        )

        binding.rvLayers.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = layersAdapter
        }

        binding.btnCloseLayers.setOnClickListener {
            toggleLayersPanel(false)
        }

        binding.btnAddLayer.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val newLayer = project.currentFrame.addLayer()
            newLayer.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(newLayer)
            layersAdapter.notifyDataSetChanged()
            syncActiveLayerInspector()
            updateUndoRedoTint()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnDuplicateLayer.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val dup = project.currentFrame.duplicateActiveLayer()
            dup.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(dup)
            layersAdapter.notifyDataSetChanged()
            syncActiveLayerInspector()
            refreshCurrentThumbnails()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnLayerUp.setOnClickListener {
            if (project.currentFrame.moveActiveLayerUp()) {
                layersAdapter.notifyDataSetChanged()
                refreshCurrentThumbnails()
                binding.stageSurfaceView.invalidateStageCache()
            }
        }

        binding.btnLayerDown.setOnClickListener {
            if (project.currentFrame.moveActiveLayerDown()) {
                layersAdapter.notifyDataSetChanged()
                refreshCurrentThumbnails()
                binding.stageSurfaceView.invalidateStageCache()
            }
        }

        binding.btnMergeDown.setOnClickListener {
            if (project.currentFrame.mergeActiveLayerDown()) {
                layersAdapter.notifyDataSetChanged()
                syncActiveLayerInspector()
                refreshCurrentThumbnails()
                updateUndoRedoTint()
                binding.stageSurfaceView.invalidateStageCache()
                Toast.makeText(this, "Merged down", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "No layer below to merge", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnDeleteLayer.setOnClickListener {
            val frame = project.currentFrame
            if (frame.layers.size <= 1) {
                val layer = frame.activeLayer
                layer.actions.clear()
                undoManager.clearKey(undoManager.keyFor(frame.id, layer.id))
                refreshCurrentThumbnails()
                binding.stageSurfaceView.invalidateStageCache()
                updateUndoRedoTint()
                Toast.makeText(this, "Layer cleared", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val removed = frame.layers.removeAt(frame.activeLayerIndex)
            undoManager.clearKey(undoManager.keyFor(frame.id, removed.id))
            frame.activeLayerIndex = (frame.activeLayerIndex - 1).coerceAtLeast(0)
            layersAdapter.notifyDataSetChanged()
            syncActiveLayerInspector()
            refreshCurrentThumbnails()
            updateUndoRedoTint()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.seekLayerOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val layer = project.currentFrame.activeLayer
                layer.opacity = progress / 100f
                binding.tvLayerOpacityValue.text = "$progress%"
                layersAdapter.notifyDataSetChanged()
                binding.stageSurfaceView.invalidateStageCache()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                refreshCurrentThumbnails()
            }
        })

        binding.btnBlendMode.setOnClickListener {
            val layer = project.currentFrame.activeLayer
            val modes = LayerBlendMode.entries
            val nextIdx = (modes.indexOf(layer.blendMode) + 1) % modes.size
            layer.blendMode = modes[nextIdx]
            syncActiveLayerInspector()
            layersAdapter.notifyDataSetChanged()
            refreshCurrentThumbnails()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnAlphaLock.setOnClickListener {
            val layer = project.currentFrame.activeLayer
            layer.isAlphaLocked = !layer.isAlphaLocked
            syncActiveLayerInspector()
            layersAdapter.notifyDataSetChanged()
        }
    }

    private fun toggleLayersPanel(show: Boolean) {
        isLayersPanelVisible = show
        binding.layersPanel.visibility = if (show) View.VISIBLE else View.GONE
        val tint = if (show) R.color.icon_active else R.color.icon_inactive
        binding.btnLayers.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, tint))
        if (show) {
            refreshAllLayerThumbnailsInCurrentFrame()
            layersAdapter.notifyDataSetChanged()
            syncActiveLayerInspector()
        }
    }

    private fun syncActiveLayerInspector() {
        val layer = project.currentFrame.activeLayer
        val pct = (layer.opacity * 100).toInt()
        binding.seekLayerOpacity.progress = pct
        binding.tvLayerOpacityValue.text = "$pct%"
        binding.btnBlendMode.text = "Blend: ${layer.blendMode.label}"
        binding.btnAlphaLock.setBackgroundResource(
            if (layer.isAlphaLocked) R.drawable.bg_tool_pill_active else R.drawable.bg_tool_pill
        )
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
            if (binding.stageSurfaceView.brushSettings.toolType == ToolType.BRUSH) {
                openBrushLibrary()
            } else {
                binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
                updateToolIcons()
            }
        }

        binding.tvBrushPresetChip.setOnClickListener {
            openBrushLibrary()
        }

        binding.btnEraser.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.ERASER
            updateToolIcons()
        }

        binding.btnFill.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.FILL
            updateToolIcons()
        }

        binding.btnEyedropper.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.EYEDROPPER
            updateToolIcons()
        }

        binding.btnColorSwatch.setOnClickListener {
            ColorPickerDialog(
                this,
                binding.stageSurfaceView.brushSettings.color
            ) { newColor ->
                binding.stageSurfaceView.brushSettings.color = newColor
                if (binding.stageSurfaceView.brushSettings.toolType == ToolType.ERASER ||
                    binding.stageSurfaceView.brushSettings.toolType == ToolType.EYEDROPPER
                ) {
                    binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
                }
                updateSwatchColor(newColor)
                updateToolIcons()
            }.show()
        }

        binding.btnUndo.setOnClickListener { performUndo() }
        binding.btnRedo.setOnClickListener { performRedo() }

        binding.btnLayers.setOnClickListener {
            toggleLayersPanel(!isLayersPanelVisible)
        }

        binding.btnOnionSkin.setOnClickListener {
            val enabled = !binding.stageSurfaceView.onionSkinEnabled
            binding.stageSurfaceView.onionSkinEnabled = enabled
            val tint = if (enabled) R.color.icon_active else R.color.icon_inactive
            binding.btnOnionSkin.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, tint))
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnToggleTimeline.setOnClickListener {
            isTimelineVisible = !isTimelineVisible
            binding.timelineContainer.visibility = if (isTimelineVisible) View.VISIBLE else View.GONE
            val tint = if (isTimelineVisible) R.color.icon_active else R.color.icon_inactive
            binding.btnToggleTimeline.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, tint))
        }
    }

    private fun openBrushLibrary() {
        BrushLibraryDialog(
            this,
            binding.stageSurfaceView.brushSettings.preset
        ) { selectedPreset ->
            binding.stageSurfaceView.brushSettings.preset = selectedPreset
            binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
            updateBrushPresetChip()
            updateToolIcons()
        }.show()
    }

    private fun performUndo() {
        if (playbackEngine.isPlaying) stopPlayback()
        val frame = project.currentFrame
        val layer = frame.activeLayer
        val key = undoManager.keyFor(frame.id, layer.id)
        if (undoManager.undo(key, layer.actions)) {
            binding.stageSurfaceView.invalidateStageCache()
            refreshCurrentThumbnails()
            updateUndoRedoTint()
        }
    }

    private fun performRedo() {
        if (playbackEngine.isPlaying) stopPlayback()
        val frame = project.currentFrame
        val layer = frame.activeLayer
        val key = undoManager.keyFor(frame.id, layer.id)
        if (undoManager.redo(key, layer.actions)) {
            binding.stageSurfaceView.invalidateStageCache()
            refreshCurrentThumbnails()
            updateUndoRedoTint()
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
            binding.stageSurfaceView.invalidateStageCache()
        }
    }

    private fun stopPlayback() {
        playbackEngine.stop()
        binding.stageSurfaceView.isPlaying = false
        binding.btnPlayPause.setImageResource(R.drawable.ic_play)
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun selectFrame(index: Int, scrollTimeline: Boolean = false) {
        project.currentFrameIndex = index.coerceIn(0, project.frames.lastIndex)
        timelineAdapter.selectedIndex = project.currentFrameIndex
        if (scrollTimeline) {
            binding.rvTimelineFrames.scrollToPosition(project.currentFrameIndex)
        }
        updateFrameCounter()
        updateUndoRedoTint()
        if (isLayersPanelVisible) {
            refreshAllLayerThumbnailsInCurrentFrame()
            layersAdapter.notifyDataSetChanged()
            syncActiveLayerInspector()
        }
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun refreshCurrentThumbnails() {
        val idx = project.currentFrameIndex
        val frame = project.frames[idx]
        frame.thumbnail = binding.stageSurfaceView.generateThumbnailFor(frame)
        timelineAdapter.notifyItemChanged(idx)

        val layer = frame.activeLayer
        layer.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(layer)
        if (isLayersPanelVisible) {
            layersAdapter.notifyDataSetChanged()
        }
    }

    private fun refreshAllLayerThumbnailsInCurrentFrame() {
        for (layer in project.currentFrame.layers) {
            layer.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(layer)
        }
    }

    private fun updateFrameCounter() {
        binding.tvFrameCounter.text = "Frame ${project.currentFrameIndex + 1} / ${project.frames.size}"
    }

    private fun updateBrushPresetChip() {
        binding.tvBrushPresetChip.text = "${binding.stageSurfaceView.brushSettings.preset.label} ▾"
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
        val tool = binding.stageSurfaceView.brushSettings.toolType

        binding.btnBrush.imageTintList = ColorStateList.valueOf(if (tool == ToolType.BRUSH) active else inactive)
        binding.btnEraser.imageTintList = ColorStateList.valueOf(if (tool == ToolType.ERASER) active else inactive)
        binding.btnFill.imageTintList = ColorStateList.valueOf(if (tool == ToolType.FILL) active else inactive)
        binding.btnEyedropper.imageTintList = ColorStateList.valueOf(if (tool == ToolType.EYEDROPPER) active else inactive)
    }

    private fun updateUndoRedoTint() {
        val frame = project.currentFrame
        val layer = frame.activeLayer
        val key = undoManager.keyFor(frame.id, layer.id)
        val canUndo = undoManager.canUndo(layer.actions.size)
        val canRedo = undoManager.canRedo(key)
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
