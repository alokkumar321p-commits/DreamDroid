package com.dreamdroid.app

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.dreamdroid.app.databinding.ActivityMainBinding
import com.dreamdroid.app.engine.KeyframeInterpolator
import com.dreamdroid.app.engine.PerformingEngine
import com.dreamdroid.app.engine.PlaybackEngine
import com.dreamdroid.app.engine.UndoManager
import com.dreamdroid.app.model.*
import com.dreamdroid.app.ui.BrushLibraryDialog
import com.dreamdroid.app.ui.ColorPickerDialog
import com.dreamdroid.app.ui.LayersAdapter

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val project = AnimationProject()
    private val undoManager = UndoManager()
    private val performingEngine = PerformingEngine()
    private lateinit var playbackEngine: PlaybackEngine
    private lateinit var layersAdapter: LayersAdapter

    private val fpsOptions = listOf(8, 12, 24)
    private var isTimelineVisible = true
    private var isLayersPanelVisible = false
    private var currentEasing: EasingType = EasingType.EASE_IN_OUT
    private var isUpdatingKeyframeSliders = false

    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importImageFromUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupStage()
        setupMultiTrackTimeline()
        setupLayersPanel()
        setupKeyframeInspector()
        setupToolbar()
        setupSliders()
        setupPerforming()
        setupPlayback()

        updateSwatchColor(binding.stageSurfaceView.brushSettings.color)
        updateToolIcons()
        updateBrushPresetChip()
        updateFrameCounter()
        syncActiveLayerInspector()
        syncKeyframeInspector()
    }

    private fun setupStage() {
        binding.stageSurfaceView.initProject(project)
        binding.stageSurfaceView.performingEngine = performingEngine

        binding.stageSurfaceView.onActionFinished = { action ->
            val frame = project.activeDrawingFrame
            if (frame != null) {
                val layer = frame.activeLayer
                undoManager.recordAction(undoManager.keyFor(frame.id, layer.id), action)
                refreshActiveLayerThumbnail()
                updateUndoRedoTint()
            }
        }

        binding.stageSurfaceView.onColorSampled = { sampledColor ->
            binding.stageSurfaceView.brushSettings.color = sampledColor
            binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
            updateSwatchColor(sampledColor)
            updateToolIcons()
        }

        binding.stageSurfaceView.onTwoFingerTapUndo = { performUndo() }
        binding.stageSurfaceView.onThreeFingerTapRedo = { performRedo() }

        binding.stageSurfaceView.onCannotDrawHint = { msg ->
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.stageSurfaceView.onClipDragged = onClipDragged@{ newX, newY ->
            val clip = project.selectedClip ?: return@onClipDragged
            val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
            applyTransformUpdate(clip, cur.copy(x = newX, y = newY))
        }
    }

    private fun setupMultiTrackTimeline() {
        binding.multiTrackTimelineView.project = project

        binding.multiTrackTimelineView.onPlayheadChanged = { _ ->
            if (playbackEngine.isPlaying) stopPlayback()
            onPlayheadUpdated()
        }

        binding.multiTrackTimelineView.onClipSelected = { trackIdx, clip ->
            if (playbackEngine.isPlaying) stopPlayback()
            project.selectClip(trackIdx, clip)
            // If user selects an Image clip while in Brush mode, switch to Transform automatically!
            if (clip.type == TrackType.IMAGE && binding.stageSurfaceView.brushSettings.toolType != ToolType.TRANSFORM) {
                binding.stageSurfaceView.brushSettings.toolType = ToolType.TRANSFORM
                updateToolIcons()
            }
            onPlayheadUpdated()
        }

        binding.multiTrackTimelineView.onTrackVisibilityToggled = { trackIdx ->
            val track = project.tracks[trackIdx]
            track.isVisible = !track.isVisible
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.multiTrackTimelineView.onClipModified = {
            updateFrameCounter()
            syncKeyframeInspector()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnAddDrawTrack.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            project.addDrawingTrack()
            binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
            updateToolIcons()
            binding.multiTrackTimelineView.invalidate()
            onPlayheadUpdated()
            Toast.makeText(this, "Drawing track added", Toast.LENGTH_SHORT).show()
        }

        binding.btnImportImage.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            imagePickerLauncher.launch(arrayOf("image/*"))
        }

        binding.btnQuickKeyframe.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            toggleKeyframeAtPlayhead()
        }

        binding.btnAddDrawFrame.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val clip = project.selectedClip
            if (clip == null || clip.type != TrackType.DRAWING) {
                Toast.makeText(this, "Select a Drawing clip to add frames", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val nextGlobal = (project.currentPlayheadFrame + 1).coerceAtLeast(clip.startFrame)
            clip.getOrCreateDrawingFrameAt(nextGlobal)
            project.currentPlayheadFrame = nextGlobal
            binding.multiTrackTimelineView.ensurePlayheadVisible()
            onPlayheadUpdated()
        }

        binding.btnDeleteClip.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val clip = project.selectedClip ?: return@setOnClickListener
            val track = project.tracks.firstOrNull { it.clips.contains(clip) } ?: return@setOnClickListener
            if (project.tracks.size == 1 && track.clips.size == 1) {
                Toast.makeText(this, "Cannot delete the last clip", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            track.clips.remove(clip)
            if (track.clips.isEmpty() && project.tracks.size > 1) {
                project.tracks.remove(track)
            }
            project.selectedTrackIndex = project.selectedTrackIndex.coerceIn(0, project.tracks.lastIndex)
            project.selectedClipId = project.selectedTrack.clips.firstOrNull()?.id
            binding.multiTrackTimelineView.invalidate()
            onPlayheadUpdated()
        }
    }

    private fun importImageFromUri(uri: Uri) {
        try {
            val bitmap = decodeScaledBitmap(uri, maxDim = 960)
            if (bitmap == null) {
                Toast.makeText(this, "Could not decode image", Toast.LENGTH_SHORT).show()
                return
            }
            project.addImageTrack("PNG", bitmap)
            binding.stageSurfaceView.brushSettings.toolType = ToolType.TRANSFORM
            updateToolIcons()
            binding.multiTrackTimelineView.invalidate()
            onPlayheadUpdated()
            Toast.makeText(this, "Image imported! Drag on stage & add keyframes", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Import failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun decodeScaledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        }
    }

    private fun setupKeyframeInspector() {
        binding.btnResetTransform.setOnClickListener {
            val clip = project.selectedClip ?: return@setOnClickListener
            applyTransformUpdate(clip, TransformState())
        }

        binding.seekKfScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || isUpdatingKeyframeSliders) return
                val clip = project.selectedClip ?: return
                val scale = progress.coerceAtLeast(10) / 100f
                val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                applyTransformUpdate(clip, cur.copy(scale = scale))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekKfRotation.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || isUpdatingKeyframeSliders) return
                val clip = project.selectedClip ?: return
                val rot = (progress - 180).toFloat()
                val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                applyTransformUpdate(clip, cur.copy(rotation = rot))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekKfOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || isUpdatingKeyframeSliders) return
                val clip = project.selectedClip ?: return
                val op = progress / 100f
                val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                applyTransformUpdate(clip, cur.copy(opacity = op))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.btnKfEasing.setOnClickListener {
            val entries = EasingType.entries
            val nextIdx = (entries.indexOf(currentEasing) + 1) % entries.size
            currentEasing = entries[nextIdx]
            binding.btnKfEasing.text = currentEasing.label
            val clip = project.selectedClip
            clip?.findKeyframeAt(project.currentPlayheadFrame)?.easing = currentEasing
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnToggleKeyframe.setOnClickListener {
            toggleKeyframeAtPlayhead()
        }
    }

    private fun applyTransformUpdate(clip: TimelineClip, newState: TransformState) {
        if (clip.keyframes.isNotEmpty()) {
            // Auto-keyframe at current playhead when clip is already keyframed
            clip.setOrUpdateKeyframe(project.currentPlayheadFrame, newState, currentEasing)
        } else {
            clip.baseTransform = newState
        }
        syncKeyframeInspector()
        binding.multiTrackTimelineView.invalidate()
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun toggleKeyframeAtPlayhead() {
        val clip = project.selectedClip
        if (clip == null || !clip.containsGlobalFrame(project.currentPlayheadFrame)) {
            Toast.makeText(this, "Move playhead onto a selected clip first", Toast.LENGTH_SHORT).show()
            return
        }
        val existing = clip.findKeyframeAt(project.currentPlayheadFrame)
        if (existing != null) {
            clip.removeKeyframeAt(project.currentPlayheadFrame)
            Toast.makeText(this, "Keyframe removed", Toast.LENGTH_SHORT).show()
        } else {
            val state = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
            clip.setOrUpdateKeyframe(project.currentPlayheadFrame, state, currentEasing)
            Toast.makeText(this, "Keyframe added ◆", Toast.LENGTH_SHORT).show()
        }
        syncKeyframeInspector()
        binding.multiTrackTimelineView.invalidate()
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun syncKeyframeInspector() {
        val clip = project.selectedClip
        if (clip == null) {
            binding.tvKeyframeClipTitle.text = "No Clip"
            return
        }
        binding.tvKeyframeClipTitle.text = clip.name
        val st = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
        val kf = clip.findKeyframeAt(project.currentPlayheadFrame)
        if (kf != null) {
            currentEasing = kf.easing
        }

        isUpdatingKeyframeSliders = true
        binding.tvTransformPos.text = "Drag stage to Move (X: ${st.x.toInt()}, Y: ${st.y.toInt()})"
        val scalePct = (st.scale * 100).toInt().coerceIn(10, 300)
        binding.seekKfScale.progress = scalePct
        binding.tvKfScaleValue.text = "$scalePct%"

        val rotDeg = st.rotation.toInt().coerceIn(-180, 180)
        binding.seekKfRotation.progress = rotDeg + 180
        binding.tvKfRotValue.text = "${rotDeg}°"

        val opPct = (st.opacity * 100).toInt().coerceIn(0, 100)
        binding.seekKfOpacity.progress = opPct
        binding.tvKfOpacityValue.text = "$opPct%"

        binding.btnKfEasing.text = currentEasing.label
        if (kf != null) {
            binding.btnToggleKeyframe.text = "◆ Remove"
            binding.btnToggleKeyframe.setBackgroundResource(R.drawable.bg_keyframe_pill_active)
            binding.btnToggleKeyframe.setTextColor(Color.parseColor("#111116"))
        } else {
            binding.btnToggleKeyframe.text = "◆ + Key"
            binding.btnToggleKeyframe.setBackgroundResource(R.drawable.bg_tool_pill)
            binding.btnToggleKeyframe.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        }
        isUpdatingKeyframeSliders = false
    }

    private fun setupLayersPanel() {
        layersAdapter = LayersAdapter(
            layersProvider = { project.activeDrawingFrame?.layers ?: emptyList() },
            activeIndexProvider = { project.activeDrawingFrame?.activeLayerIndex ?: 0 },
            onLayerSelected = { actualIndex ->
                val frame = project.activeDrawingFrame ?: return@LayersAdapter
                frame.activeLayerIndex = actualIndex
                layersAdapter.notifyDataSetChanged()
                syncActiveLayerInspector()
                updateUndoRedoTint()
                binding.stageSurfaceView.invalidateStageCache()
            },
            onToggleVisibility = { actualIndex ->
                val frame = project.activeDrawingFrame ?: return@LayersAdapter
                val layer = frame.layers[actualIndex]
                layer.isVisible = !layer.isVisible
                layersAdapter.notifyDataSetChanged()
                binding.stageSurfaceView.invalidateStageCache()
            }
        )

        binding.rvLayers.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = layersAdapter
        }

        binding.btnCloseLayers.setOnClickListener { toggleLayersPanel(false) }

        binding.btnAddLayer.setOnClickListener {
            val frame = project.activeDrawingFrame ?: return@setOnClickListener
            val newLayer = frame.addLayer()
            newLayer.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(newLayer)
            layersAdapter.notifyDataSetChanged()
            syncActiveLayerInspector()
            updateUndoRedoTint()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnDuplicateLayer.setOnClickListener {
            val frame = project.activeDrawingFrame ?: return@setOnClickListener
            val dup = frame.duplicateActiveLayer()
            dup.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(dup)
            layersAdapter.notifyDataSetChanged()
            syncActiveLayerInspector()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnLayerUp.setOnClickListener {
            if (project.activeDrawingFrame?.moveActiveLayerUp() == true) {
                layersAdapter.notifyDataSetChanged()
                binding.stageSurfaceView.invalidateStageCache()
            }
        }

        binding.btnLayerDown.setOnClickListener {
            if (project.activeDrawingFrame?.moveActiveLayerDown() == true) {
                layersAdapter.notifyDataSetChanged()
                binding.stageSurfaceView.invalidateStageCache()
            }
        }

        binding.btnMergeDown.setOnClickListener {
            if (project.activeDrawingFrame?.mergeActiveLayerDown() == true) {
                layersAdapter.notifyDataSetChanged()
                syncActiveLayerInspector()
                updateUndoRedoTint()
                binding.stageSurfaceView.invalidateStageCache()
                Toast.makeText(this, "Merged down", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnDeleteLayer.setOnClickListener {
            val frame = project.activeDrawingFrame ?: return@setOnClickListener
            if (frame.layers.size <= 1) {
                val layer = frame.activeLayer
                layer.actions.clear()
                undoManager.clearKey(undoManager.keyFor(frame.id, layer.id))
                refreshActiveLayerThumbnail()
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
            updateUndoRedoTint()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.seekLayerOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val layer = project.activeDrawingFrame?.activeLayer ?: return
                layer.opacity = progress / 100f
                binding.tvLayerOpacityValue.text = "$progress%"
                layersAdapter.notifyDataSetChanged()
                binding.stageSurfaceView.invalidateStageCache()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.btnBlendMode.setOnClickListener {
            val layer = project.activeDrawingFrame?.activeLayer ?: return@setOnClickListener
            val modes = LayerBlendMode.entries
            layer.blendMode = modes[(modes.indexOf(layer.blendMode) + 1) % modes.size]
            syncActiveLayerInspector()
            layersAdapter.notifyDataSetChanged()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnAlphaLock.setOnClickListener {
            val layer = project.activeDrawingFrame?.activeLayer ?: return@setOnClickListener
            layer.isAlphaLocked = !layer.isAlphaLocked
            syncActiveLayerInspector()
            layersAdapter.notifyDataSetChanged()
        }
    }

    private fun toggleLayersPanel(show: Boolean) {
        if (show && project.activeDrawingFrame == null) {
            Toast.makeText(this, "Select a Drawing clip under the playhead for Layers", Toast.LENGTH_SHORT).show()
            return
        }
        isLayersPanelVisible = show
        binding.layersPanel.visibility = if (show) View.VISIBLE else View.GONE
        val tint = if (show) R.color.icon_active else R.color.icon_inactive
        binding.btnLayers.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, tint))
        if (show) {
            refreshAllLayerThumbnails()
            layersAdapter.notifyDataSetChanged()
            syncActiveLayerInspector()
        }
    }

    private fun syncActiveLayerInspector() {
        val layer = project.activeDrawingFrame?.activeLayer ?: return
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

        binding.btnResetView.setOnClickListener { binding.stageSurfaceView.resetView() }

        binding.btnBrush.setOnClickListener {
            if (performingEngine.isArmed) togglePerformMode(false)
            if (binding.stageSurfaceView.brushSettings.toolType == ToolType.BRUSH) {
                openBrushLibrary()
            } else {
                binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
                updateToolIcons()
            }
        }

        binding.tvBrushPresetChip.setOnClickListener { openBrushLibrary() }

        binding.btnEraser.setOnClickListener {
            if (performingEngine.isArmed) togglePerformMode(false)
            binding.stageSurfaceView.brushSettings.toolType = ToolType.ERASER
            updateToolIcons()
        }

        binding.btnFill.setOnClickListener {
            if (performingEngine.isArmed) togglePerformMode(false)
            binding.stageSurfaceView.brushSettings.toolType = ToolType.FILL
            updateToolIcons()
        }

        binding.btnEyedropper.setOnClickListener {
            if (performingEngine.isArmed) togglePerformMode(false)
            binding.stageSurfaceView.brushSettings.toolType = ToolType.EYEDROPPER
            updateToolIcons()
        }

        binding.btnTransform.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.TRANSFORM
            updateToolIcons()
            syncKeyframeInspector()
        }

        binding.btnColorSwatch.setOnClickListener {
            ColorPickerDialog(this, binding.stageSurfaceView.brushSettings.color) { newColor ->
                binding.stageSurfaceView.brushSettings.color = newColor
                if (binding.stageSurfaceView.brushSettings.toolType != ToolType.FILL) {
                    binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
                }
                updateSwatchColor(newColor)
                updateToolIcons()
            }.show()
        }

        binding.btnUndo.setOnClickListener { performUndo() }
        binding.btnRedo.setOnClickListener { performRedo() }

        binding.btnLayers.setOnClickListener { toggleLayersPanel(!isLayersPanelVisible) }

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
        BrushLibraryDialog(this, binding.stageSurfaceView.brushSettings.preset) { selectedPreset ->
            binding.stageSurfaceView.brushSettings.preset = selectedPreset
            binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
            updateBrushPresetChip()
            updateToolIcons()
        }.show()
    }

    private fun performUndo() {
        if (playbackEngine.isPlaying) stopPlayback()
        val frame = project.activeDrawingFrame ?: return
        val layer = frame.activeLayer
        val key = undoManager.keyFor(frame.id, layer.id)
        if (undoManager.undo(key, layer.actions)) {
            binding.stageSurfaceView.invalidateStageCache()
            refreshActiveLayerThumbnail()
            updateUndoRedoTint()
        }
    }

    private fun performRedo() {
        if (playbackEngine.isPlaying) stopPlayback()
        val frame = project.activeDrawingFrame ?: return
        val layer = frame.activeLayer
        val key = undoManager.keyFor(frame.id, layer.id)
        if (undoManager.redo(key, layer.actions)) {
            binding.stageSurfaceView.invalidateStageCache()
            refreshActiveLayerThumbnail()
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

    private fun setupPerforming() {
        binding.btnPerformMode.setOnClickListener {
            togglePerformMode(!performingEngine.isArmed)
        }

        binding.btnPerformSmoothing.setOnClickListener {
            val mode = performingEngine.cycleSmoothing()
            binding.btnPerformSmoothing.text = mode.label
        }

        binding.btnPerformClearKeys.setOnClickListener {
            val clip = project.selectedClip ?: return@setOnClickListener
            clip.keyframes.clear()
            syncKeyframeInspector()
            binding.multiTrackTimelineView.invalidate()
            binding.stageSurfaceView.invalidateStageCache()
            Toast.makeText(this, "Keyframes cleared — ready to re-perform", Toast.LENGTH_SHORT).show()
        }

        binding.stageSurfaceView.onPerformTouchStart = { initialState ->
            val clip = project.selectedClip
            if (clip != null && performingEngine.isArmed) {
                val cx = project.canvasWidth * 0.5f
                val cy = project.canvasHeight * 0.5f
                performingEngine.startRecording(initialState, cx, cy)
                performingEngine.recordCurrentFrame(clip, project.currentPlayheadFrame)
                binding.tvPerformStatus.text = "● REC F${project.currentPlayheadFrame + 1}"

                if (!playbackEngine.isPlaying) {
                    playbackEngine.start { project.fps }
                    binding.stageSurfaceView.isPlaying = true
                    binding.btnPlayPause.setImageResource(R.drawable.ic_pause)
                }
                binding.multiTrackTimelineView.invalidate()
                binding.stageSurfaceView.invalidateStageCache()
            }
        }

        binding.stageSurfaceView.onPerformTransformUpdate = { targetState ->
            val clip = project.selectedClip
            if (clip != null && performingEngine.isRecording) {
                val cx = project.canvasWidth * 0.5f
                val cy = project.canvasHeight * 0.5f
                performingEngine.updateLiveTransform(targetState, cx, cy)
                performingEngine.recordCurrentFrame(clip, project.currentPlayheadFrame)
                binding.stageSurfaceView.invalidateStageCache()
            }
        }

        binding.stageSurfaceView.onPerformTouchEnd = {
            if (performingEngine.isRecording) {
                finishPerformRecording()
            }
        }
    }

    private fun togglePerformMode(enable: Boolean) {
        if (playbackEngine.isPlaying) stopPlayback()
        performingEngine.arm(enable)
        binding.performHudPanel.visibility = if (enable) View.VISIBLE else View.GONE
        if (enable) {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.TRANSFORM
            updateToolIcons()
            binding.btnPerformMode.setBackgroundResource(R.drawable.bg_perform_active)
            binding.btnPerformMode.setTextColor(Color.WHITE)
            binding.tvPerformStatus.text = "● PERFORM READY"
            Toast.makeText(this, "Touch & drag clip on stage to record live!", Toast.LENGTH_SHORT).show()
        } else {
            binding.btnPerformMode.setBackgroundResource(R.drawable.bg_tool_pill)
            binding.btnPerformMode.setTextColor(ContextCompat.getColor(this, R.color.accent_danger))
        }
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun finishPerformRecording() {
        performingEngine.stopRecording()
        stopPlayback()
        binding.tvPerformStatus.text = "● PERFORM READY"
        syncKeyframeInspector()
        binding.multiTrackTimelineView.invalidate()
        binding.stageSurfaceView.invalidateStageCache()
        Toast.makeText(this, "Performance recorded! Tap Play to preview", Toast.LENGTH_SHORT).show()
    }

    private fun setupPlayback() {
        playbackEngine = PlaybackEngine(lifecycleScope) {
            val total = project.totalFrames.coerceAtLeast(1)
            if (performingEngine.isRecording) {
                val clip = project.selectedClip
                if (clip != null) {
                    performingEngine.recordCurrentFrame(clip, project.currentPlayheadFrame)
                    val nextFrame = project.currentPlayheadFrame + 1
                    if (nextFrame >= clip.endFrame) {
                        // Stop automatically at end of clip during live performing
                        finishPerformRecording()
                        return@PlaybackEngine
                    }
                    project.currentPlayheadFrame = nextFrame
                } else {
                    finishPerformRecording()
                    return@PlaybackEngine
                }
                binding.tvPerformStatus.text = "● REC F${project.currentPlayheadFrame + 1}"
            } else {
                project.currentPlayheadFrame = (project.currentPlayheadFrame + 1) % total
            }
            binding.multiTrackTimelineView.ensurePlayheadVisible()
            onPlayheadUpdated()
        }

        binding.btnPlayPause.setOnClickListener {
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

    private fun onPlayheadUpdated() {
        updateFrameCounter()
        updateUndoRedoTint()
        syncKeyframeInspector()
        if (isLayersPanelVisible) {
            if (project.activeDrawingFrame == null) {
                toggleLayersPanel(false)
            } else {
                refreshAllLayerThumbnails()
                layersAdapter.notifyDataSetChanged()
                syncActiveLayerInspector()
            }
        }
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun refreshActiveLayerThumbnail() {
        val layer = project.activeDrawingFrame?.activeLayer ?: return
        layer.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(layer)
        if (isLayersPanelVisible) layersAdapter.notifyDataSetChanged()
    }

    private fun refreshAllLayerThumbnails() {
        val frame = project.activeDrawingFrame ?: return
        for (layer in frame.layers) {
            layer.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(layer)
        }
    }

    private fun updateFrameCounter() {
        binding.tvFrameCounter.text = "F ${project.currentPlayheadFrame + 1} / ${project.totalFrames}"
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
        binding.btnTransform.imageTintList = ColorStateList.valueOf(if (tool == ToolType.TRANSFORM) active else inactive)

        // Toggle left floating panel between Brush Controls and Transform/Keyframe Inspector
        val isTransform = tool == ToolType.TRANSFORM
        binding.brushControlPanel.visibility = if (isTransform) View.GONE else View.VISIBLE
        binding.keyframePanel.visibility = if (isTransform) View.VISIBLE else View.GONE
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun updateUndoRedoTint() {
        val frame = project.activeDrawingFrame
        val enabledColor = ContextCompat.getColor(this, R.color.text_primary)
        val disabledColor = Color.parseColor("#555566")
        if (frame == null) {
            binding.btnUndo.imageTintList = ColorStateList.valueOf(disabledColor)
            binding.btnRedo.imageTintList = ColorStateList.valueOf(disabledColor)
            return
        }
        val layer = frame.activeLayer
        val key = undoManager.keyFor(frame.id, layer.id)
        val canUndo = undoManager.canUndo(layer.actions.size)
        val canRedo = undoManager.canRedo(key)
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
