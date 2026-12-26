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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.dreamdroid.app.databinding.ActivityMainBinding
import com.dreamdroid.app.engine.*
import com.dreamdroid.app.model.*
import com.dreamdroid.app.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class TimelineMode { COMPOSE, KEYFRAME, PERFORM }

    private lateinit var binding: ActivityMainBinding
    private var project = AnimationProject()
    private val undoManager = UndoManager()
    private val performingEngine = PerformingEngine()
    private lateinit var audioSyncEngine: AudioSyncEngine
    private lateinit var mp4ExportEngine: Mp4ExportEngine
    private lateinit var storageEngine: ProjectStorageEngine
    private lateinit var playbackEngine: PlaybackEngine
    private lateinit var layersAdapter: LayersAdapter
    private lateinit var theaterAdapter: TheaterAdapter

    private var savedProjects = listOf<String>()
    private var timelineMode = TimelineMode.COMPOSE
    private var isDrawMode = false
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

        setupTheater()
        setupStage()
        setupDraggableDivider()
        setupMultiTrackTimeline()
        setupLayersPanel()
        setupKeyframeInspector()
        setupTimelineTopBar()
        setupDrawModeUI()
        setupPerforming()
        setupPlayback()

        // Launch cleanly into Procreate Dreams 2.0 Theater Gallery!
        showTheater()
    }

    // =========================================================
    // 1. THEATER HOME GALLERY
    // =========================================================
    private fun setupTheater() {
        theaterAdapter = TheaterAdapter(
            itemsProvider = { savedProjects },
            onOpen = { name ->
                val loaded = storageEngine.loadProject(name)
                if (loaded != null) {
                    openProjectInEditor(loaded, enterDrawImmediately = false)
                } else {
                    Toast.makeText(this, "Could not open $name", Toast.LENGTH_SHORT).show()
                }
            },
            onLongPress = { name ->
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setMessage("Delete this movie from Theater?")
                    .setPositiveButton("Delete") { _, _ ->
                        File(File(filesDir, "dream_projects"), "$name.dream").delete()
                        refreshTheaterList()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        )

        binding.rvTheaterProjects.apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            adapter = theaterAdapter
        }

        binding.btnTheaterNewMovie.setOnClickListener {
            NewMovieDialog(this) { name, w, h, fps, bgColor, startAsFlipbook ->
                val newProj = AnimationProject(
                    name = name,
                    canvasWidth = w,
                    canvasHeight = h,
                    fps = fps,
                    backgroundColor = bgColor
                )
                storageEngine.saveProject(newProj, name)
                openProjectInEditor(newProj, enterDrawImmediately = startAsFlipbook)
            }.show()
        }
    }

    private fun refreshTheaterList() {
        savedProjects = storageEngine.listSavedProjects()
        theaterAdapter.notifyDataSetChanged()
        binding.tvTheaterEmptyHint.visibility = if (savedProjects.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showTheater() {
        if (::playbackEngine.isInitialized && playbackEngine.isPlaying) stopPlayback()
        if (performingEngine.isArmed) togglePerformMode(false)
        if (isDrawMode) setDrawMode(false)
        refreshTheaterList()
        binding.editorContainer.visibility = View.GONE
        binding.theaterContainer.visibility = View.VISIBLE
    }

    private fun openProjectInEditor(proj: AnimationProject, enterDrawImmediately: Boolean) {
        project = proj
        undoManager.clearAll()
        binding.theaterContainer.visibility = View.GONE
        binding.editorContainer.visibility = View.VISIBLE

        binding.stageSurfaceView.initProject(project)
        binding.multiTrackTimelineView.project = project
        binding.multiTrackTimelineView.invalidate()

        updateMovieTitleBadge()
        updateSwatchColor(binding.stageSurfaceView.brushSettings.color)
        updateBrushPresetChip()
        setTimelineMode(TimelineMode.COMPOSE)
        setDrawMode(enterDrawImmediately)
        onPlayheadUpdated()
    }

    // =========================================================
    // 2. DRAGGABLE STAGE / TIMELINE DIVIDER (Procreate Dreams 2.0)
    // =========================================================
    private fun setupDraggableDivider() {
        var startY = 0f
        var startHeight = 0
        val density = resources.displayMetrics.density
        val minH = (110 * density).toInt()
        val maxH = (380 * density).toInt()

        binding.timelineDivider.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    startHeight = binding.timelineContainer.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (startY - event.rawY).toInt()
                    val newH = (startHeight + dy).coerceIn(minH, maxH)
                    val lp = binding.timelineContainer.layoutParams
                    lp.height = newH
                    binding.timelineContainer.layoutParams = lp
                    true
                }
                else -> false
            }
        }
    }

    // =========================================================
    // 3. TIMELINE TOP BAR (+ ADD MEDIA & MOVIE SETTINGS)
    // =========================================================
    private fun setupTimelineTopBar() {
        binding.btnBackTheater.setOnClickListener {
            // Auto-save current movie when returning to Theater
            storageEngine.saveProject(project, project.name)
            showTheater()
        }

        binding.btnMovieSettings.setOnClickListener { openMovieSettingsMenu() }
        binding.btnResetView.setOnClickListener { binding.stageSurfaceView.resetView() }
        binding.btnAddMedia.setOnClickListener { openAddMediaMenu() }
    }

    private fun openMovieSettingsMenu() {
        val r = DimensionCalculator.inferRatioLabel(project.canvasWidth, project.canvasHeight)
        val q = DimensionCalculator.inferQualityLabel(project.canvasWidth, project.canvasHeight)
        val options = arrayOf(
            "🎬 Canvas & Stage ($r • $q • ${project.fps} FPS)",
            "💾 Save Movie (${project.name}.dream)",
            "📤 Share / Export (720p–4K MP4 / PNG)"
        )
        AlertDialog.Builder(this)
            .setTitle("Movie Settings")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openCanvasSetupDialog()
                    1 -> {
                        val ok = storageEngine.saveProject(project, project.name)
                        Toast.makeText(this, if (ok) "Saved ${project.name}" else "Save failed", Toast.LENGTH_SHORT).show()
                    }
                    2 -> openExportDialog()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openCanvasSetupDialog() {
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
            updateMovieTitleBadge()
            Toast.makeText(this, "Stage updated: ${newW}x${newH} @ ${newFps} FPS", Toast.LENGTH_SHORT).show()
        }.show()
    }

    private fun openAddMediaMenu() {
        if (playbackEngine.isPlaying) stopPlayback()
        val options = arrayOf(
            "📖 Flipbook (Frame-by-Frame)",
            "🎨 Drawing (Static / Background)",
            "🔤 Text Track",
            "🖼 Photo / PNG Import",
            "🎵 Audio Track"
        )
        AlertDialog.Builder(this)
            .setTitle("Add to Timeline")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        project.addDrawingTrack()
                        binding.multiTrackTimelineView.invalidate()
                        setDrawMode(true)
                        onPlayheadUpdated()
                    }
                    1 -> {
                        val clip = project.addDrawingTrack()
                        clip.name = "Drawing"
                        binding.multiTrackTimelineView.invalidate()
                        setDrawMode(true)
                        onPlayheadUpdated()
                    }
                    2 -> openAddTextDialog()
                    3 -> imagePickerLauncher.launch(arrayOf("image/*"))
                    4 -> audioPickerLauncher.launch(arrayOf("audio/*"))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // =========================================================
    // 4. FULL-SCREEN DRAW & MINI-FLIPBOOK MODE
    // =========================================================
    private fun setDrawMode(enable: Boolean) {
        if (enable && project.activeDrawingFrame == null) {
            // Ensure a drawing clip is selected under playhead
            val existingDraw = project.tracks.flatMap { it.clips }.firstOrNull {
                it.type == TrackType.DRAWING && it.containsGlobalFrame(project.currentPlayheadFrame)
            }
            if (existingDraw != null) {
                val tIdx = project.tracks.indexOfFirst { it.clips.contains(existingDraw) }
                project.selectClip(tIdx, existingDraw)
            } else {
                project.addDrawingTrack()
                binding.multiTrackTimelineView.invalidate()
            }
        }

        isDrawMode = enable
        if (enable) {
            if (performingEngine.isArmed) togglePerformMode(false)
            binding.timelineTopBar.visibility = View.GONE
            binding.timelineDivider.visibility = View.GONE
            binding.timelineContainer.visibility = View.GONE
            binding.keyframePanel.visibility = View.GONE

            binding.drawTopBarScroll.visibility = View.VISIBLE
            binding.brushControlPanel.visibility = View.VISIBLE
            binding.miniFlipbookBar.visibility = View.VISIBLE

            binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
            updateDrawToolIcons()
            updateMiniFlipbookCounter()
        } else {
            if (isLayersPanelVisible) toggleLayersPanel(false)
            binding.drawTopBarScroll.visibility = View.GONE
            binding.brushControlPanel.visibility = View.GONE
            binding.miniFlipbookBar.visibility = View.GONE

            binding.timelineTopBar.visibility = View.VISIBLE
            binding.timelineDivider.visibility = View.VISIBLE
            binding.timelineContainer.visibility = View.VISIBLE

            setTimelineMode(timelineMode)
        }
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun setTimelineMode(mode: TimelineMode) {
        timelineMode = mode
        if (isDrawMode) return

        if (mode != TimelineMode.PERFORM && performingEngine.isArmed) {
            togglePerformMode(false)
        }

        // Update 3 mode pills
        binding.btnModeCompose.setBackgroundResource(if (mode == TimelineMode.COMPOSE) R.drawable.bg_tool_pill_active else R.drawable.bg_tool_pill)
        binding.btnModeCompose.setTextColor(if (mode == TimelineMode.COMPOSE) Color.WHITE else ContextCompat.getColor(this, R.color.text_secondary))

        binding.btnModeKeyframe.setBackgroundResource(if (mode == TimelineMode.KEYFRAME) R.drawable.bg_keyframe_pill_active else R.drawable.bg_tool_pill)
        binding.btnModeKeyframe.setTextColor(if (mode == TimelineMode.KEYFRAME) Color.parseColor("#111116") else ContextCompat.getColor(this, R.color.accent_amber))

        binding.btnModePerform.setBackgroundResource(if (mode == TimelineMode.PERFORM) R.drawable.bg_perform_active else R.drawable.bg_tool_pill)
        binding.btnModePerform.setTextColor(if (mode == TimelineMode.PERFORM) Color.WHITE else ContextCompat.getColor(this, R.color.accent_danger))

        when (mode) {
            TimelineMode.COMPOSE -> {
                binding.keyframePanel.visibility = View.GONE
                binding.stageSurfaceView.brushSettings.toolType = ToolType.TRANSFORM
            }
            TimelineMode.KEYFRAME -> {
                binding.keyframePanel.visibility = View.VISIBLE
                binding.stageSurfaceView.brushSettings.toolType = ToolType.TRANSFORM
                syncKeyframeInspector()
            }
            TimelineMode.PERFORM -> {
                binding.keyframePanel.visibility = View.GONE
                togglePerformMode(true)
            }
        }
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun setupDrawModeUI() {
        binding.btnDoneDrawing.setOnClickListener { setDrawMode(false) }

        binding.btnBrush.setOnClickListener {
            if (binding.stageSurfaceView.brushSettings.toolType == ToolType.BRUSH) openBrushLibrary()
            else {
                binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
                updateDrawToolIcons()
            }
        }
        binding.tvBrushPresetChip.setOnClickListener { openBrushLibrary() }

        binding.btnEraser.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.ERASER
            updateDrawToolIcons()
        }
        binding.btnFill.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.FILL
            updateDrawToolIcons()
        }
        binding.btnEyedropper.setOnClickListener {
            binding.stageSurfaceView.brushSettings.toolType = ToolType.EYEDROPPER
            updateDrawToolIcons()
        }
        binding.btnColorSwatch.setOnClickListener {
            ColorPickerDialog(this, binding.stageSurfaceView.brushSettings.color) { newColor ->
                binding.stageSurfaceView.brushSettings.color = newColor
                if (binding.stageSurfaceView.brushSettings.toolType != ToolType.FILL) {
                    binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
                }
                updateSwatchColor(newColor)
                updateDrawToolIcons()
            }.show()
        }
        binding.btnSymmetry.setOnClickListener {
            val modes = SymmetryMode.entries
            project.symmetryMode = modes[(modes.indexOf(project.symmetryMode) + 1) % modes.size]
            val active = project.symmetryMode != SymmetryMode.OFF
            binding.btnSymmetry.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, if (active) R.color.icon_active else R.color.icon_inactive))
            binding.stageSurfaceView.invalidateStageCache()
            Toast.makeText(this, project.symmetryMode.label, Toast.LENGTH_SHORT).show()
        }
        binding.btnOnionSkin.setOnClickListener {
            val enabled = !binding.stageSurfaceView.onionSkinEnabled
            binding.stageSurfaceView.onionSkinEnabled = enabled
            binding.btnOnionSkin.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, if (enabled) R.color.icon_active else R.color.icon_inactive))
            binding.stageSurfaceView.invalidateStageCache()
        }
        binding.btnUndo.setOnClickListener { performUndo() }
        binding.btnRedo.setOnClickListener { performRedo() }
        binding.btnLayers.setOnClickListener { toggleLayersPanel(!isLayersPanelVisible) }

        // Brush sliders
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
            binding.btnQuickShapeToggle.setBackgroundResource(if (enabled) R.drawable.bg_tool_pill_active else R.drawable.bg_tool_pill)
        }

        // Procreate Dreams 2.1 Mini-Flipbook Bar
        binding.btnMiniPlay.setOnClickListener { togglePlayback() }
        binding.btnMiniPrev.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val clip = project.selectedClip ?: return@setOnClickListener
            project.currentPlayheadFrame = (project.currentPlayheadFrame - 1).coerceAtLeast(clip.startFrame)
            onPlayheadUpdated()
        }
        binding.btnMiniNext.setOnClickListener {
            if (playbackEngine.isPlaying) stopPlayback()
            val clip = project.selectedClip ?: return@setOnClickListener
            project.currentPlayheadFrame = (project.currentPlayheadFrame + 1).coerceAtMost((clip.endFrame - 1).coerceAtLeast(clip.startFrame))
            onPlayheadUpdated()
        }
        binding.btnMiniAddFrame.setOnClickListener { addDrawingFrame(duplicatePrev = false) }
        binding.btnMiniDupFrame.setOnClickListener { addDrawingFrame(duplicatePrev = true) }
    }

    // =========================================================
    // 5. STAGE, TIMELINE, LAYERS, KEYFRAMES, PERFORM & EXPORT
    // =========================================================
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
            updateDrawToolIcons()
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
            onPlayheadUpdated()
        }
        binding.multiTrackTimelineView.onTrackVisibilityToggled = { trackIdx ->
            project.tracks[trackIdx].isVisible = !project.tracks[trackIdx].isVisible
            binding.stageSurfaceView.invalidateStageCache()
        }
        binding.multiTrackTimelineView.onClipModified = {
            updateTimecode()
            syncKeyframeInspector()
            binding.stageSurfaceView.invalidateStageCache()
        }

        binding.btnModeCompose.setOnClickListener { setTimelineMode(TimelineMode.COMPOSE) }
        binding.btnModeKeyframe.setOnClickListener { setTimelineMode(TimelineMode.KEYFRAME) }
        binding.btnModePerform.setOnClickListener { setTimelineMode(TimelineMode.PERFORM) }
        binding.btnEnterDrawMode.setOnClickListener { setDrawMode(true) }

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
            if (track.clips.isEmpty() && project.tracks.size > 1) project.tracks.remove(track)
            project.selectedTrackIndex = project.selectedTrackIndex.coerceIn(0, project.tracks.lastIndex)
            project.selectedClipId = project.selectedTrack.clips.firstOrNull()?.id
            binding.multiTrackTimelineView.invalidate()
            onPlayheadUpdated()
        }
    }

    private fun addDrawingFrame(duplicatePrev: Boolean) {
        if (playbackEngine.isPlaying) stopPlayback()
        val clip = project.selectedClip
        if (clip == null || clip.type != TrackType.DRAWING) return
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
            setPadding(40, 30, 40, 30)
        }
        AlertDialog.Builder(this)
            .setTitle("Add Text Track")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val txt = input.text.toString().trim().ifBlank { "DreamDroid" }
                project.addTextTrack(txt, binding.stageSurfaceView.brushSettings.color, sizeSp = 96f)
                binding.multiTrackTimelineView.invalidate()
                onPlayheadUpdated()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun importImageFromUri(uri: Uri) {
        try {
            val bitmap = decodeScaledBitmap(uri, maxDim = 1440) ?: return
            project.addImageTrack("PNG", bitmap)
            binding.multiTrackTimelineView.invalidate()
            onPlayheadUpdated()
            Toast.makeText(this, "Image added to Timeline!", Toast.LENGTH_SHORT).show()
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
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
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
        if (timelineMode == TimelineMode.KEYFRAME || clip.keyframes.isNotEmpty()) {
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
        if (clip.findKeyframeAt(project.currentPlayheadFrame) != null) {
            clip.removeKeyframeAt(project.currentPlayheadFrame)
        } else {
            val state = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
            clip.setOrUpdateKeyframe(project.currentPlayheadFrame, state, currentEasing)
        }
        syncKeyframeInspector()
        binding.multiTrackTimelineView.invalidate()
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun syncKeyframeInspector() {
        val clip = project.selectedClip ?: return
        binding.tvKeyframeClipTitle.text = clip.name
        val st = KeyframeInterpolator.evaluate(clip, project.currentPlayheadFrame)
        val kf = clip.findKeyframeAt(project.currentPlayheadFrame)
        if (kf != null) currentEasing = kf.easing

        isUpdatingKeyframeSliders = true
        binding.tvTransformPos.text = "Drag stage to Move (X: ${st.x.toInt()}, Y: ${st.y.toInt()})"
        val scalePct = (st.scale * 100).toInt().coerceIn(10, 300)
        binding.seekKfScale.progress = scalePct; binding.tvKfScaleValue.text = "$scalePct%"
        val rotDeg = st.rotation.toInt().coerceIn(-180, 180)
        binding.seekKfRotation.progress = rotDeg + 180; binding.tvKfRotValue.text = "${rotDeg}°"
        val opPct = (st.opacity * 100).toInt().coerceIn(0, 100)
        binding.seekKfOpacity.progress = opPct; binding.tvKfOpacityValue.text = "$opPct%"
        val blurPx = st.blurRadius.toInt().coerceIn(0, 25)
        binding.seekKfBlur.progress = blurPx; binding.tvKfBlurValue.text = "$blurPx px"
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
            onLayerSelected = { idx ->
                val frame = project.activeDrawingFrame ?: return@LayersAdapter
                frame.activeLayerIndex = idx
                layersAdapter.notifyDataSetChanged()
                syncActiveLayerInspector()
                updateUndoRedoTint()
                binding.stageSurfaceView.invalidateStageCache()
            },
            onToggleVisibility = { idx ->
                val frame = project.activeDrawingFrame ?: return@LayersAdapter
                frame.layers[idx].isVisible = !frame.layers[idx].isVisible
                layersAdapter.notifyDataSetChanged()
                binding.stageSurfaceView.invalidateStageCache()
            }
        )
        binding.rvLayers.apply { layoutManager = LinearLayoutManager(this@MainActivity); adapter = layersAdapter }
        binding.btnCloseLayers.setOnClickListener { toggleLayersPanel(false) }
        binding.btnFlipH.setOnClickListener {
            project.activeDrawingFrame?.flipActiveLayer(true, project.canvasWidth, project.canvasHeight)
            refreshActiveLayerThumbnail(); binding.stageSurfaceView.invalidateStageCache()
        }
        binding.btnFlipV.setOnClickListener {
            project.activeDrawingFrame?.flipActiveLayer(false, project.canvasWidth, project.canvasHeight)
            refreshActiveLayerThumbnail(); binding.stageSurfaceView.invalidateStageCache()
        }
        binding.btnAddLayer.setOnClickListener {
            val frame = project.activeDrawingFrame ?: return@setOnClickListener
            val l = frame.addLayer()
            l.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(l)
            layersAdapter.notifyDataSetChanged(); syncActiveLayerInspector(); updateUndoRedoTint()
            binding.stageSurfaceView.invalidateStageCache()
        }
        binding.btnDuplicateLayer.setOnClickListener {
            val frame = project.activeDrawingFrame ?: return@setOnClickListener
            val l = frame.duplicateActiveLayer()
            l.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(l)
            layersAdapter.notifyDataSetChanged(); syncActiveLayerInspector()
            binding.stageSurfaceView.invalidateStageCache()
        }
        binding.btnLayerUp.setOnClickListener {
            if (project.activeDrawingFrame?.moveActiveLayerUp() == true) {
                layersAdapter.notifyDataSetChanged(); binding.stageSurfaceView.invalidateStageCache()
            }
        }
        binding.btnLayerDown.setOnClickListener {
            if (project.activeDrawingFrame?.moveActiveLayerDown() == true) {
                layersAdapter.notifyDataSetChanged(); binding.stageSurfaceView.invalidateStageCache()
            }
        }
        binding.btnMergeDown.setOnClickListener {
            if (project.activeDrawingFrame?.mergeActiveLayerDown() == true) {
                layersAdapter.notifyDataSetChanged(); syncActiveLayerInspector(); updateUndoRedoTint()
                binding.stageSurfaceView.invalidateStageCache()
            }
        }
        binding.btnDeleteLayer.setOnClickListener {
            val frame = project.activeDrawingFrame ?: return@setOnClickListener
            if (frame.layers.size <= 1) {
                val l = frame.activeLayer; l.actions.clear()
                undoManager.clearKey(undoManager.keyFor(frame.id, l.id))
                refreshActiveLayerThumbnail(); binding.stageSurfaceView.invalidateStageCache(); updateUndoRedoTint()
                return@setOnClickListener
            }
            val removed = frame.layers.removeAt(frame.activeLayerIndex)
            undoManager.clearKey(undoManager.keyFor(frame.id, removed.id))
            frame.activeLayerIndex = (frame.activeLayerIndex - 1).coerceAtLeast(0)
            layersAdapter.notifyDataSetChanged(); syncActiveLayerInspector(); updateUndoRedoTint()
            binding.stageSurfaceView.invalidateStageCache()
        }
        binding.seekLayerOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val l = project.activeDrawingFrame?.activeLayer ?: return
                l.opacity = progress / 100f; binding.tvLayerOpacityValue.text = "$progress%"
                layersAdapter.notifyDataSetChanged(); binding.stageSurfaceView.invalidateStageCache()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        binding.btnBlendMode.setOnClickListener {
            val l = project.activeDrawingFrame?.activeLayer ?: return@setOnClickListener
            val modes = LayerBlendMode.entries
            l.blendMode = modes[(modes.indexOf(l.blendMode) + 1) % modes.size]
            syncActiveLayerInspector(); layersAdapter.notifyDataSetChanged(); binding.stageSurfaceView.invalidateStageCache()
        }
        binding.btnAlphaLock.setOnClickListener {
            val l = project.activeDrawingFrame?.activeLayer ?: return@setOnClickListener
            l.isAlphaLocked = !l.isAlphaLocked
            syncActiveLayerInspector(); layersAdapter.notifyDataSetChanged()
        }
        binding.btnClippingMask.setOnClickListener {
            val frame = project.activeDrawingFrame ?: return@setOnClickListener
            if (frame.activeLayerIndex == 0) {
                Toast.makeText(this, "Clipping Mask needs a layer below it", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            frame.activeLayer.isClippingMask = !frame.activeLayer.isClippingMask
            syncActiveLayerInspector(); layersAdapter.notifyDataSetChanged(); binding.stageSurfaceView.invalidateStageCache()
        }
    }

    private fun toggleLayersPanel(show: Boolean) {
        if (show && project.activeDrawingFrame == null) return
        isLayersPanelVisible = show
        binding.layersPanel.visibility = if (show) View.VISIBLE else View.GONE
        binding.btnLayers.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, if (show) R.color.icon_active else R.color.icon_inactive))
        if (show) {
            refreshAllLayerThumbnails(); layersAdapter.notifyDataSetChanged(); syncActiveLayerInspector()
        }
    }

    private fun syncActiveLayerInspector() {
        val l = project.activeDrawingFrame?.activeLayer ?: return
        val pct = (l.opacity * 100).toInt()
        binding.seekLayerOpacity.progress = pct; binding.tvLayerOpacityValue.text = "$pct%"
        binding.btnBlendMode.text = "Blend: ${l.blendMode.label}"
        binding.btnAlphaLock.setBackgroundResource(if (l.isAlphaLocked) R.drawable.bg_tool_pill_active else R.drawable.bg_tool_pill)
        binding.btnClippingMask.setBackgroundResource(if (l.isClippingMask) R.drawable.bg_tool_pill_active else R.drawable.bg_tool_pill)
    }

    private fun openBrushLibrary() {
        BrushLibraryDialog(this, binding.stageSurfaceView.brushSettings.preset) { selected ->
            binding.stageSurfaceView.brushSettings.preset = selected
            binding.stageSurfaceView.brushSettings.toolType = ToolType.BRUSH
            updateBrushPresetChip(); updateDrawToolIcons()
        }.show()
    }

    private fun performUndo() {
        if (playbackEngine.isPlaying) stopPlayback()
        val frame = project.activeDrawingFrame ?: return
        val layer = frame.activeLayer
        if (undoManager.undo(undoManager.keyFor(frame.id, layer.id), layer.actions)) {
            binding.stageSurfaceView.invalidateStageCache(); refreshActiveLayerThumbnail(); updateUndoRedoTint()
        }
    }

    private fun performRedo() {
        if (playbackEngine.isPlaying) stopPlayback()
        val frame = project.activeDrawingFrame ?: return
        val layer = frame.activeLayer
        if (undoManager.redo(undoManager.keyFor(frame.id, layer.id), layer.actions)) {
            binding.stageSurfaceView.invalidateStageCache(); refreshActiveLayerThumbnail(); updateUndoRedoTint()
        }
    }

    private fun setupPerforming() {
        binding.btnPerformSmoothing.setOnClickListener {
            binding.btnPerformSmoothing.text = performingEngine.cycleSmoothing().label
        }
        binding.btnPerformClearKeys.setOnClickListener {
            val clip = project.selectedClip ?: return@setOnClickListener
            clip.keyframes.clear(); syncKeyframeInspector()
            binding.multiTrackTimelineView.invalidate(); binding.stageSurfaceView.invalidateStageCache()
            Toast.makeText(this, "Keyframes cleared", Toast.LENGTH_SHORT).show()
        }
        binding.stageSurfaceView.onPerformTouchStart = { initialState ->
            val clip = project.selectedClip
            if (clip != null && performingEngine.isArmed) {
                performingEngine.startRecording(initialState, project.canvasWidth * 0.5f, project.canvasHeight * 0.5f)
                performingEngine.recordCurrentFrame(clip, project.currentPlayheadFrame)
                binding.tvPerformStatus.text = "● REC F${project.currentPlayheadFrame + 1}"
                if (!playbackEngine.isPlaying) {
                    playbackEngine.start { project.fps }
                    audioSyncEngine.syncAndPlay(project)
                    binding.stageSurfaceView.isPlaying = true
                    binding.btnPlayPause.setImageResource(R.drawable.ic_pause)
                }
                binding.multiTrackTimelineView.invalidate(); binding.stageSurfaceView.invalidateStageCache()
            }
        }
        binding.stageSurfaceView.onPerformTransformUpdate = { targetState ->
            val clip = project.selectedClip
            if (clip != null && performingEngine.isRecording) {
                performingEngine.updateLiveTransform(targetState, project.canvasWidth * 0.5f, project.canvasHeight * 0.5f)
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
            binding.tvPerformStatus.text = "● PERFORM READY"
            Toast.makeText(this, "Touch & drag clip on stage to record live!", Toast.LENGTH_SHORT).show()
        }
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun finishPerformRecording() {
        performingEngine.stopRecording(); stopPlayback()
        binding.tvPerformStatus.text = "● PERFORM READY"
        syncKeyframeInspector(); binding.multiTrackTimelineView.invalidate(); binding.stageSurfaceView.invalidateStageCache()
    }

    private fun setupPlayback() {
        playbackEngine = PlaybackEngine(lifecycleScope) {
            val total = project.totalFrames.coerceAtLeast(1)
            if (performingEngine.isRecording) {
                val clip = project.selectedClip
                if (clip != null) {
                    performingEngine.recordCurrentFrame(clip, project.currentPlayheadFrame)
                    val next = project.currentPlayheadFrame + 1
                    if (next >= clip.endFrame) { finishPerformRecording(); return@PlaybackEngine }
                    project.currentPlayheadFrame = next
                } else { finishPerformRecording(); return@PlaybackEngine }
                binding.tvPerformStatus.text = "● REC F${project.currentPlayheadFrame + 1}"
            } else if (isDrawMode && project.selectedClip != null) {
                val clip = project.selectedClip!!
                val next = project.currentPlayheadFrame + 1
                project.currentPlayheadFrame = if (next >= clip.endFrame) clip.startFrame else next
            } else {
                project.currentPlayheadFrame = (project.currentPlayheadFrame + 1) % total
            }
            audioSyncEngine.onFrameTick(project)
            binding.multiTrackTimelineView.ensurePlayheadVisible()
            onPlayheadUpdated()
        }
        binding.btnPlayPause.setOnClickListener { togglePlayback() }
    }

    private fun togglePlayback() {
        val nowPlaying = playbackEngine.toggle { project.fps }
        binding.stageSurfaceView.isPlaying = nowPlaying
        if (nowPlaying) audioSyncEngine.syncAndPlay(project) else audioSyncEngine.pause()
        val icon = if (nowPlaying) R.drawable.ic_pause else R.drawable.ic_play
        binding.btnPlayPause.setImageResource(icon)
        binding.btnMiniPlay.setImageResource(icon)
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun stopPlayback() {
        playbackEngine.stop(); audioSyncEngine.pause()
        binding.stageSurfaceView.isPlaying = false
        binding.btnPlayPause.setImageResource(R.drawable.ic_play)
        binding.btnMiniPlay.setImageResource(R.drawable.ic_play)
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun onPlayheadUpdated() {
        updateTimecode()
        updateMiniFlipbookCounter()
        updateUndoRedoTint()
        syncKeyframeInspector()
        if (isLayersPanelVisible) {
            if (project.activeDrawingFrame == null) toggleLayersPanel(false)
            else { refreshAllLayerThumbnails(); layersAdapter.notifyDataSetChanged(); syncActiveLayerInspector() }
        }
        binding.stageSurfaceView.invalidateStageCache()
    }

    private fun updateTimecode() {
        val fps = project.fps.coerceAtLeast(1)
        val f = project.currentPlayheadFrame
        val totalSec = f / fps
        val mins = totalSec / 60
        val secs = totalSec % 60
        val remF = f % fps
        binding.tvTimecode.text = String.format(Locale.US, "%02d:%02d:%02d", mins, secs, remF)
    }

    private fun updateMiniFlipbookCounter() {
        val clip = project.selectedClip
        if (clip != null) {
            val local = (project.currentPlayheadFrame - clip.startFrame + 1).coerceIn(1, clip.durationFrames.coerceAtLeast(1))
            binding.tvMiniFrameCounter.text = "F $local / ${clip.durationFrames}"
        }
    }

    private fun updateMovieTitleBadge() {
        binding.btnMovieSettings.text = "${project.name} ▾"
    }

    private fun refreshActiveLayerThumbnail() {
        val l = project.activeDrawingFrame?.activeLayer ?: return
        l.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(l)
        if (isLayersPanelVisible) layersAdapter.notifyDataSetChanged()
    }

    private fun refreshAllLayerThumbnails() {
        val frame = project.activeDrawingFrame ?: return
        for (l in frame.layers) l.thumbnail = binding.stageSurfaceView.generateLayerThumbnailFor(l)
    }

    private fun updateBrushPresetChip() {
        binding.tvBrushPresetChip.text = "${binding.stageSurfaceView.brushSettings.preset.label} ▾"
    }

    private fun updateSwatchColor(color: Int) {
        binding.btnColorSwatch.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL; setColor(color); setStroke(4, Color.WHITE)
        }
    }

    private fun updateDrawToolIcons() {
        val active = ContextCompat.getColor(this, R.color.icon_active)
        val inactive = ContextCompat.getColor(this, R.color.icon_inactive)
        val tool = binding.stageSurfaceView.brushSettings.toolType
        binding.btnBrush.imageTintList = ColorStateList.valueOf(if (tool == ToolType.BRUSH) active else inactive)
        binding.btnEraser.imageTintList = ColorStateList.valueOf(if (tool == ToolType.ERASER) active else inactive)
        binding.btnFill.imageTintList = ColorStateList.valueOf(if (tool == ToolType.FILL) active else inactive)
        binding.btnEyedropper.imageTintList = ColorStateList.valueOf(if (tool == ToolType.EYEDROPPER) active else inactive)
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
        val l = frame.activeLayer
        val key = undoManager.keyFor(frame.id, l.id)
        binding.btnUndo.imageTintList = ColorStateList.valueOf(if (undoManager.canUndo(l.actions.size)) enabledColor else disabledColor)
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
            } finally { try { retriever.release() } catch (_: Exception) {} }
            project.addAudioTrack(name.take(12), uri, durationMs)
            binding.multiTrackTimelineView.invalidate(); onPlayheadUpdated()
            Toast.makeText(this, "Audio added (${String.format("%.1f", durationMs / 1000f)}s)", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Audio import failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null }

    private fun openExportDialog() {
        if (isExporting) return
        if (playbackEngine.isPlaying) stopPlayback()
        if (performingEngine.isArmed) togglePerformMode(false)
        ExportDialog(this, project.canvasWidth, project.canvasHeight, project.fps) { config -> runExport(config) }.show()
    }

    private fun runExport(config: ExportConfig) {
        isExporting = true
        val dialog = Dialog(this).apply {
            setContentView(R.layout.dialog_export_progress)
            setCancelable(false)
            window?.setLayout((resources.displayMetrics.widthPixels * 0.85f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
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
                    runOnUiThread { tvStatus.text = status; progressBar.progress = pct; tvPercent.text = "$pct%" }
                }
            }
            dialog.dismiss(); isExporting = false
            if (result.success) {
                val extra = if (config.format == ExportFormat.MP4_VIDEO) { if (result.audioIncluded) " (with audio)" else " (video only)" } else ""
                val builder = AlertDialog.Builder(this@MainActivity)
                    .setTitle("Export Complete!")
                    .setMessage("Saved$extra to:\n${result.displayPath}")
                    .setPositiveButton("OK", null)
                if (result.contentUri != null) {
                    builder.setNeutralButton("Open") { _, _ ->
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(result.contentUri, result.mimeType)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                        } catch (_: Exception) {
                            Toast.makeText(this@MainActivity, "Check Gallery -> DreamDroid", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                builder.show()
            } else {
                AlertDialog.Builder(this@MainActivity).setTitle("Export Failed").setMessage(result.errorMessage ?: "Unknown error").setPositiveButton("OK", null).show()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (::playbackEngine.isInitialized && playbackEngine.isPlaying) stopPlayback()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::audioSyncEngine.isInitialized) audioSyncEngine.release()
        binding.stageSurfaceView.releaseResources()
    }
}
