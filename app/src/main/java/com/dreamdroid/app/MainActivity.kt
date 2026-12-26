package com.dreamdroid.app

import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.dreamdroid.app.databinding.ActivityMainBinding
import com.dreamdroid.app.engine.*
import com.dreamdroid.app.model.*
import com.dreamdroid.app.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var project = AnimationProject()
    private val undoManager = UndoManager()
    private val performingEngine = PerformingEngine()
    private lateinit var audioSyncEngine: AudioSyncEngine
    private lateinit var mp4ExportEngine: Mp4ExportEngine
    private lateinit var storageEngine: ProjectStorageEngine
    private lateinit var playbackEngine: PlaybackEngine
    private lateinit var layersAdapter: LayersAdapter

    private val fpsOptions = listOf(8, 12, 16, 24, 30, 60)
    private var isTimelineVisible = true
    private var isLayersPanelVisible = false
    private var isExporting = false
    private var currentEasing: EasingType = EasingType.EASE_IN_OUT
    private var isUpdatingKeyframeSliders = false

    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) importImageFromUri(uri)
    }

    private val audioPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) importAudioFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        audioSyncEngine = AudioSyncEngine(this)
        mp4ExportEngine = Mp4ExportEngine(this)
        storageEngine = ProjectStorageEngine(this)

        setupStage()
        setupMultiTrackTimeline()
        setupLayersPanel()
        setupKeyframeInspector()
        setupToolbar()
        setupSliders()
        setupPerforming()
        setupPlayback()

        updateCanvasBadge()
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

        binding.stageSurfaceView.onQuickShapeSnapped = { shapeName ->
            Toast.makeText(this, "QuickShape: $shapeName", Toast.LENGTH_SHORT).show()
        }

        binding.stageSurfaceView.onCannotDrawHint = { msg ->
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.stageSurfaceView.onClipDragged = { newX, newY ->
            val clip = project.selectedClip
            if (clip != null) {
                val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                applyTransformUpdate(clip, cur.copy(x = newX, y = newY))
            }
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
            if ((clip.type == TrackType.IMAGE || clip.type == TrackType.TEXT) &&
                binding.stageSurfaceView.brushSettings.toolType != ToolType.TRANSFORM
            ) {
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

        binding.btnAddTextTrack.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            openAddTextDialog()
        }

        binding.btnImportAudio.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            audioPickerLauncher.launch(arrayOf("audio/*"))
        }

        binding.btnQuickKeyframe.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            toggleKeyframeAtPlayhead()
        }

        binding.btnAddDrawFrame.setOnClickListener { addDrawingFrame(duplicatePrev = false) }
        binding.btnDupDrawFrame.setOnClickListener { addDrawingFrame(duplicatePrev = true) }

        binding.btnSplitClip.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val clip = project.selectedClip ?: return@setOnClickListener
            val track = project.tracks.firstOrNull { it.clips.contains(clip) } ?: return@setOnClickListener
            val rightClip = clip.splitAt(project.currentPlayheadFrame)
            if (rightClip != null) {
                track.clips.add(rightClip)
                project.selectedClipId = rightClip.id
                binding.multiTrackTimelineView.invalidate()
                onPlayheadUpdated()
                Toast.makeText(this, "Clip split!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Move playhead inside the clip to split", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnDupClip.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val clip = project.selectedClip ?: return@setOnClickListener
            val track = project.tracks.firstOrNull { it.clips.contains(clip) } ?: return@setOnClickListener
            val copy = clip.deepCopy(newStartFrame = clip.endFrame)
            track.clips.add(copy)
            project.selectedClipId = copy.id
            binding.multiTrackTimelineView.invalidate()
            onPlayheadUpdated()
            Toast.makeText(this, "Clip duplicated", Toast.LENGTH_SHORT).show()
        }

        binding.btnTimelineZoomIn.setOnClickListener { binding.multiTrackTimelineView.zoomIn() }
        binding.btnTimelineZoomOut.setOnClickListener { binding.multiTrackTimelineView.zoomOut() }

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

    private fun addDrawingFrame(duplicatePrev: Boolean) {
        if (playbackEngine.isPlaying) stopPlayback()
        val clip = project.selectedClip
        if (clip == null || clip.type != TrackType.DRAWING) {
            Toast.makeText(this, "Select a Drawing clip to add frames", Toast.LENGTH_SHORT).show()
            return
        }
        val nextGlobal = (project.currentPlayheadFrame + 1).coerceAtLeast(clip.startFrame)
        clip.getOrCreateDrawingFrameAt(nextGlobal, duplicatePrev = duplicatePrev)
        project.currentPlayheadFrame = nextGlobal
        binding.multiTrackTimelineView.ensurePlayheadVisible()
        onPlayheadUpdated()
    }

    private fun openAddTextDialog() {
        val input = EditText(this).apply {
            hint = "Enter animated text..."
            setText("DreamDroid")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(40, 30, 40, 30)
        }
        AlertDialog.Builder(this)
            .setTitle("Add Text Track")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val txt = input.text.toString().trim().ifBlank { "DreamDroid" }
                val textColor = binding.stageSurfaceView.brushSettings.color
                project.addTextTrack(txt, textColor, sizeSp = 96f)
                binding.stageSurfaceView.brushSettings.toolType = ToolType.TRANSFORM
                updateToolIcons()
                binding.multiTrackTimelineView.invalidate()
                onPlayheadUpdated()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openProjectsDialog() {
        val saved = storageEngine.listSavedProjects()
        val items = (listOf("💾 Save Current Project...") + saved.map { "📂 Load: $it" }).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Projects (.dream)")
            .setItems(items) { _, which ->
                if (which == 0) {
                    promptSaveProject()
                } else {
                    val name = saved[which - 1]
                    val loaded = storageEngine.loadProject(name)
                    if (loaded != null) {
                        if (playbackEngine.isPlaying) stopPlayback()
                        project = loaded
                        undoManager.clearAll()
                        binding.stageSurfaceView.initProject(project)
                        binding.multiTrackTimelineView.project = project
                        binding.multiTrackTimelineView.invalidate()
                        updateCanvasBadge()
                        onPlayheadUpdated()
                        Toast.makeText(this, "Loaded $name", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Could not load $name", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun promptSaveProject() {
        val input = EditText(this).apply {
            setText(project.name)
            setPadding(40, 30, 40, 30)
        }
        AlertDialog.Builder(this)
            .setTitle("Save Project")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "MyDream" }
                val ok = storageEngine.saveProject(project, name)
                Toast.makeText(this, if (ok) "Saved: $name.dream" else "Save failed", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun importImageFromUri(uri: Uri) {
        try {
            val bitmap = decodeScaledBitmap(uri, maxDim = 1440)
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
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2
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
                val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                applyTransformUpdate(clip, cur.copy(scale = progress.coerceAtLeast(10) / 100f))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekKfRotation.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || isUpdatingKeyframeSliders) return
                val clip = project.selectedClip ?: return
                val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                applyTransformUpdate(clip, cur.copy(rotation = (progress - 180).toFloat()))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekKfOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || isUpdatingKeyframeSliders) return
                val clip = project.selectedClip ?: return
                val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                applyTransformUpdate(clip, cur.copy(opacity = progress / 100f))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekKfBlur.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || isUpdatingKeyframeSliders) return
                val clip = project.selectedClip ?: return
                val cur = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
                applyTransformUpdate(clip, cur.copy(blurRadius = progress.toFloat()))
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.btnKfEasing.setOnClickListener {
            val entries = EasingType.entries
            currentEasing = entries[(entries.indexOf(currentEasing) + 1) % entries.size]
            binding.btnKfEasing.text = currentEasing.label
            project.selectedClip?.findKeyframeAt(project.currentPlayheadFrame)?.easing = currentEasing
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnToggleKeyframe.setOnClickListener { toggleKeyframeAtPlayhead() }
    }

    private fun applyTransformUpdate(clip: TimelineClip, newState: TransformState) {
        if (clip.keyframes.isNotEmpty()) {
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
        if (kf != null) currentEasing = kf.easing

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

        val blurPx = st.blurRadius.toInt().coerceIn(0, 25)
        binding.seekKfBlur.progress = blurPx
        binding.tvKfBlurValue.text = "$blurPx px"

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

        binding.btnFlipH.setOnClickListener {
            project.activeDrawingFrame?.flipActiveLayer(true, project.canvasWidth, project.canvasHeight)
            refreshActiveLayerThumbnail()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnFlipV.setOnClickListener {
            project.activeDrawingFrame?.flipActiveLayer(false, project.canvasWidth, project.canvasHeight)
            refreshActiveLayerThumbnail()
            binding.stageSurfaceView.invalidateStageCache()
        }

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

        binding.btnClippingMask.setOnClickListener {
            val frame = project.activeDrawingFrame ?: return@setOnClickListener
            if (frame.activeLayerIndex == 0) {
                Toast.makeText(this, "Clipping Mask needs a layer below it", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val layer = frame.activeLayer
            layer.isClippingMask = !layer.isClippingMask
            syncActiveLayerInspector()
            layersAdapter.notifyDataSetChanged()
            binding.stageSurfaceView.invalidateStageCache()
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
        binding.btnClippingMask.setBackgroundResource(
            if (layer.isClippingMask) R.drawable.bg_tool_pill_active else R.drawable.bg_tool_pill
        )
    }

    private fun setupToolbar() {
        binding.btnCanvasSetup.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            CanvasSetupDialog(
                this,
                project.canvasWidth,
                project.canvasHeight,
                project.fps,
                project.backgroundColor
            ) { newW, newH, newFps, newBg ->
                project.canvasWidth = newW
                project.canvasHeight = newH
                project.fps = newFps
                project.backgroundColor = newBg
                binding.stageSurfaceView.initProject(project)
                updateCanvasBadge()
                Toast.makeText(this, "Canvas updated: ${newW}x${newH} @ ${newFps} FPS", Toast.LENGTH_SHORT).show()
            }.show()
        }

        binding.tvFpsBadge.setOnClickListener {
            val nextIdx = (fpsOptions.indexOf(project.fps) + 1) % fpsOptions.size
            project.fps = fpsOptions[nextIdx]
            binding.tvFpsBadge.text = "${project.fps} FPS"
        }

        binding.btnSaveLoad.setOnClickListener { openProjectsDialog() }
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
                val clip = project.selectedClip
                if (clip?.type == TrackType.TEXT) {
                    clip.textColor = newColor
                    binding.stageSurfaceView.invalidateStageCache()
                } else if (binding.stageSurfaceView.brushSettings.toolType != ToolType.FILL) {
                    binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
                }
                updateSwatchColor(newColor)
                updateToolIcons()
            }.show()
        }

        binding.btnSymmetry.setOnClickListener {
            val modes = SymmetryMode.entries
            project.symmetryMode = modes[(modes.indexOf(project.symmetryMode) + 1) % modes.size]
            val active = project.symmetryMode != SymmetryMode.OFF
            val tint = if (active) R.color.icon_active else R.color.icon_inactive
            binding.btnSymmetry.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, tint))
            binding.stageSurfaceView.invalidateStageCache()
            Toast.makeText(this, project.symmetryMode.label, Toast.LENGTH_SHORT).show()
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

        binding.btnExport.setOnClickListener { openExportDialog() }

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

        binding.seekStreamline.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.stageSurfaceView.brushSettings.streamline = progress / 100f
                binding.tvStreamlineValue.text = "$progress%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.btnQuickShapeToggle.setOnClickListener {
            val enabled = !binding.stageSurfaceView.brushSettings.quickShapeEnabled
            binding.stageSurfaceView.brushSettings.quickShapeEnabled = enabled
            binding.btnQuickShapeToggle.text = if (enabled) "QuickShape: ON" else "QuickShape: OFF"
            binding.btnQuickShapeToggle.setBackgroundResource(
                if (enabled) R.drawable.bg_tool_pill_active else R.drawable.bg_tool_pill
            )
        }
    }

    private fun setupPerforming() {
        binding.btnPerformMode.setOnClickListener { togglePerformMode(!performingEngine.isArmed) }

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
                    audioSyncEngine.syncAndPlay(project)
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
            if (performingEngine.isRecording) finishPerformRecording()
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
            audioSyncEngine.onFrameTick(project)
            binding.multiTrackTimelineView.ensurePlayheadVisible()
            onPlayheadUpdated()
        }

        binding.btnPlayPause.setOnClickListener {
            val nowPlaying = playbackEngine.toggle { project.fps }
            binding.stageSurfaceView.isPlaying = nowPlaying
            if (nowPlaying) audioSyncEngine.syncAndPlay(project) else audioSyncEngine.pause()
            binding.btnPlayPause.setImageResource(if (nowPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            binding.stageSurfaceView.invalidateStageCache()
        }
    }

    private fun stopPlayback() {
        playbackEngine.stop()
        audioSyncEngine.pause()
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

    private fun updateCanvasBadge() {
        val r = DimensionCalculator.inferRatioLabel(project.canvasWidth, project.canvasHeight)
        val q = DimensionCalculator.inferQualityLabel(project.canvasWidth, project.canvasHeight)
        binding.btnCanvasSetup.text = "$r • $q"
        binding.tvFpsBadge.text = "${project.fps} FPS"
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
        binding.btnUndo.imageTintList = ColorStateList.valueOf(if (undoManager.canUndo(layer.actions.size)) enabledColor else disabledColor)
        binding.btnRedo.imageTintList = ColorStateList.valueOf(if (undoManager.canRedo(key)) enabledColor else disabledColor)
    }

    private fun importAudioFromUri(uri: Uri) {
        try {
            val name = queryDisplayName(uri)?.substringBeforeLast(".") ?: "Audio"
            var durationMs = 0L
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(this, uri)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } catch (_: Exception) {
            } finally {
                try { retriever.release() } catch (_: Exception) {}
            }

            project.addAudioTrack(name.take(12), uri, durationMs)
            binding.multiTrackTimelineView.invalidate()
            onPlayheadUpdated()
            Toast.makeText(this, "Audio added (${String.format("%.1f", durationMs / 1000f)}s)", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Audio import failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun openExportDialog() {
        if (isExporting) return
        if (playbackEngine.isPlaying) stopPlayback()
        if (performingEngine.isArmed) togglePerformMode(false)

        ExportDialog(
            this,
            project.canvasWidth,
            project.canvasHeight,
            project.fps
        ) { config ->
            runExport(config)
        }.show()
    }

    private fun runExport(config: ExportConfig) {
        isExporting = true
        val dialog = Dialog(this).apply {
            setContentView(R.layout.dialog_export_progress)
            setCancelable(false)
            window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.85f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            show()
        }

        val tvTitle = dialog.findViewById<TextView>(R.id.tvExportTitle)
        val tvStatus = dialog.findViewById<TextView>(R.id.tvExportStatus)
        val progressBar = dialog.findViewById<ProgressBar>(R.id.progressExport)
        val tvPercent = dialog.findViewById<TextView>(R.id.tvExportPercent)
        tvTitle.text = "Exporting ${config.width}x${config.height}"

        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                mp4ExportEngine.export(project, config) { current, total, status ->
                    val pct = if (total > 0) ((current * 100) / total).coerceIn(0, 100) else 0
                    runOnUiThread {
                        tvStatus.text = status
                        progressBar.progress = pct
                        tvPercent.text = "$pct%"
                    }
                }
            }

            dialog.dismiss()
            isExporting = false

            if (result.success) {
                val extra = if (config.format == ExportFormat.MP4_VIDEO) {
                    if (result.audioIncluded) " (with audio)" else " (video only)"
                } else ""
                val msg = "Saved$extra to:\n${result.displayPath}"
                val builder = AlertDialog.Builder(this@MainActivity)
                    .setTitle("Export Complete!")
                    .setMessage(msg)
                    .setPositiveButton("OK", null)

                if (result.contentUri != null) {
                    builder.setNeutralButton("Open") { _, _ ->
                        try {
                            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(result.contentUri, result.mimeType)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(viewIntent)
                        } catch (_: Exception) {
                            Toast.makeText(this@MainActivity, "Check Gallery -> DreamDroid", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                builder.show()
            } else {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Export Failed")
                    .setMessage(result.errorMessage ?: "Unknown error")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (playbackEngine.isPlaying) stopPlayback()
    }

    override fun onDestroy() {
        super.onDestroy()
        audioSyncEngine.release()
        binding.stageSurfaceView.releaseResources()
    }
}
