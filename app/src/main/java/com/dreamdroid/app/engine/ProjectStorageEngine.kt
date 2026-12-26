package com.dreamdroid.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.dreamdroid.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

class ProjectStorageEngine(private val context: Context) {

    private val projectsDir: File
        get() = File(context.filesDir, "dream_projects").apply { if (!exists()) mkdirs() }

    fun listSavedProjects(): List<String> {
        return projectsDir.listFiles()
            ?.filter { it.extension == "dream" }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.nameWithoutExtension }
            ?: emptyList()
    }

    fun saveProject(project: AnimationProject, saveName: String): Boolean {
        return try {
            val safeName = saveName.replace(Regex("[^a-zA-Z0-9_\\- ]"), "").trim().ifBlank { "DreamProject" }
            project.name = safeName
            val root = JSONObject().apply {
                put("name", project.name)
                put("canvasWidth", project.canvasWidth)
                put("canvasHeight", project.canvasHeight)
                put("fps", project.fps)
                put("backgroundColor", project.backgroundColor)
                put("symmetryMode", project.symmetryMode.name)
                val tracksArr = JSONArray()
                for (track in project.tracks) {
                    tracksArr.put(serializeTrack(track))
                }
                put("tracks", tracksArr)
            }
            File(projectsDir, "$safeName.dream").writeText(root.toString())
            true
        } catch (_: Exception) {
            false
        }
    }

    fun loadProject(saveName: String): AnimationProject? {
        return try {
            val file = File(projectsDir, "$saveName.dream")
            if (!file.exists()) return null
            val root = JSONObject(file.readText())
            val tracksArr = root.getJSONArray("tracks")
            val tracks = mutableListOf<TimelineTrack>()
            for (i in 0 until tracksArr.length()) {
                tracks.add(deserializeTrack(tracksArr.getJSONObject(i)))
            }
            val proj = AnimationProject(
                name = root.optString("name", saveName),
                canvasWidth = root.optInt("canvasWidth", 1920),
                canvasHeight = root.optInt("canvasHeight", 1080),
                fps = root.optInt("fps", 12),
                backgroundColor = root.optInt("backgroundColor", android.graphics.Color.WHITE),
                symmetryMode = SymmetryMode.entries.firstOrNull { it.name == root.optString("symmetryMode") } ?: SymmetryMode.OFF,
                tracks = tracks
            )
            proj.selectedTrackIndex = (tracks.lastIndex).coerceAtLeast(0)
            proj.selectedClipId = tracks.lastOrNull()?.clips?.firstOrNull()?.id
            proj
        } catch (_: Exception) {
            null
        }
    }

    private fun serializeTrack(track: TimelineTrack): JSONObject = JSONObject().apply {
        put("name", track.name)
        put("type", track.type.name)
        put("isVisible", track.isVisible)
        val clipsArr = JSONArray()
        for (clip in track.clips) clipsArr.put(serializeClip(clip))
        put("clips", clipsArr)
    }

    private fun serializeClip(clip: TimelineClip): JSONObject = JSONObject().apply {
        put("name", clip.name)
        put("type", clip.type.name)
        put("startFrame", clip.startFrame)
        put("durationFrames", clip.durationFrames)
        put("textContent", clip.textContent)
        put("textColor", clip.textColor)
        put("textSizeSp", clip.textSizeSp.toDouble())
        put("textBold", clip.textBold)
        if (clip.audioUri != null) put("audioUri", clip.audioUri.toString())
        put("audioDurationMs", clip.audioDurationMs)
        if (clip.imageBitmap != null) put("imageB64", bitmapToBase64(clip.imageBitmap))

        put("baseTransform", JSONObject().apply {
            put("x", clip.baseTransform.x.toDouble())
            put("y", clip.baseTransform.y.toDouble())
            put("scale", clip.baseTransform.scale.toDouble())
            put("rotation", clip.baseTransform.rotation.toDouble())
            put("opacity", clip.baseTransform.opacity.toDouble())
            put("blur", clip.baseTransform.blurRadius.toDouble())
        })

        val kfsArr = JSONArray()
        for (kf in clip.keyframes) {
            kfsArr.put(JSONObject().apply {
                put("f", kf.localFrame)
                put("x", kf.x.toDouble())
                put("y", kf.y.toDouble())
                put("s", kf.scale.toDouble())
                put("r", kf.rotation.toDouble())
                put("o", kf.opacity.toDouble())
                put("b", kf.blurRadius.toDouble())
                put("e", kf.easing.name)
            })
        }
        put("keyframes", kfsArr)

        val framesArr = JSONArray()
        for (frame in clip.drawingFrames) {
            val layersArr = JSONArray()
            for (layer in frame.layers) {
                val actionsArr = JSONArray()
                for (action in layer.actions) {
                    when (action) {
                        is Stroke -> {
                            val ptsArr = JSONArray()
                            for (p in action.points) {
                                ptsArr.put(JSONArray().apply {
                                    put(p.x.toDouble()); put(p.y.toDouble()); put(p.width.toDouble())
                                })
                            }
                            actionsArr.put(JSONObject().apply {
                                put("kind", "stroke")
                                put("tool", action.toolType.name)
                                put("preset", action.preset.name)
                                put("color", action.color)
                                put("opacity", action.opacity)
                                put("size", action.baseSize.toDouble())
                                put("alphaLock", action.alphaLock)
                                put("pts", ptsArr)
                            })
                        }
                        is ShapeAction -> {
                            actionsArr.put(JSONObject().apply {
                                put("kind", "shape")
                                put("shape", action.shapeType.name)
                                put("x1", action.x1.toDouble()); put("y1", action.y1.toDouble())
                                put("x2", action.x2.toDouble()); put("y2", action.y2.toDouble())
                                put("color", action.color)
                                put("opacity", action.opacity)
                                put("width", action.strokeWidth.toDouble())
                                put("alphaLock", action.alphaLock)
                            })
                        }
                        is FillAction -> {
                            actionsArr.put(JSONObject().apply {
                                put("kind", "fill")
                                put("b64", bitmapToBase64(action.bitmap))
                                put("alphaLock", action.alphaLock)
                            })
                        }
                    }
                }
                layersArr.put(JSONObject().apply {
                    put("name", layer.name)
                    put("visible", layer.isVisible)
                    put("opacity", layer.opacity.toDouble())
                    put("blend", layer.blendMode.name)
                    put("alphaLock", layer.isAlphaLocked)
                    put("clipMask", layer.isClippingMask)
                    put("actions", actionsArr)
                })
            }
            framesArr.put(JSONObject().apply { put("layers", layersArr) })
        }
        put("drawingFrames", framesArr)
    }

    private fun deserializeTrack(obj: JSONObject): TimelineTrack {
        val type = TrackType.entries.firstOrNull { it.name == obj.optString("type") } ?: TrackType.DRAWING
        val clipsArr = obj.getJSONArray("clips")
        val clips = mutableListOf<TimelineClip>()
        for (i in 0 until clipsArr.length()) {
            clips.add(deserializeClip(clipsArr.getJSONObject(i)))
        }
        return TimelineTrack(
            name = obj.optString("name", "Track"),
            type = type,
            isVisible = obj.optBoolean("isVisible", true),
            clips = clips
        )
    }

    private fun deserializeClip(obj: JSONObject): TimelineClip {
        val type = TrackType.entries.firstOrNull { it.name == obj.optString("type") } ?: TrackType.DRAWING
        val bt = obj.optJSONObject("baseTransform")
        val baseTr = if (bt != null) TransformState(
            x = bt.optDouble("x", 0.0).toFloat(),
            y = bt.optDouble("y", 0.0).toFloat(),
            scale = bt.optDouble("scale", 1.0).toFloat(),
            rotation = bt.optDouble("rotation", 0.0).toFloat(),
            opacity = bt.optDouble("opacity", 1.0).toFloat(),
            blurRadius = bt.optDouble("blur", 0.0).toFloat()
        ) else TransformState()

        val kfs = mutableListOf<TransformKeyframe>()
        val kfsArr = obj.optJSONArray("keyframes")
        if (kfsArr != null) {
            for (i in 0 until kfsArr.length()) {
                val k = kfsArr.getJSONObject(i)
                kfs.add(TransformKeyframe(
                    localFrame = k.optInt("f", 0),
                    x = k.optDouble("x", 0.0).toFloat(),
                    y = k.optDouble("y", 0.0).toFloat(),
                    scale = k.optDouble("s", 1.0).toFloat(),
                    rotation = k.optDouble("r", 0.0).toFloat(),
                    opacity = k.optDouble("o", 1.0).toFloat(),
                    blurRadius = k.optDouble("b", 0.0).toFloat(),
                    easing = EasingType.entries.firstOrNull { it.name == k.optString("e") } ?: EasingType.EASE_IN_OUT
                ))
            }
        }

        val frames = mutableListOf<AnimationFrame>()
        val framesArr = obj.optJSONArray("drawingFrames")
        if (framesArr != null) {
            for (i in 0 until framesArr.length()) {
                val fObj = framesArr.getJSONObject(i)
                val layersArr = fObj.getJSONArray("layers")
                val layers = mutableListOf<Layer>()
                for (l in 0 until layersArr.length()) {
                    val lObj = layersArr.getJSONObject(l)
                    val actions = mutableListOf<DrawAction>()
                    val actionsArr = lObj.optJSONArray("actions")
                    if (actionsArr != null) {
                        for (a in 0 until actionsArr.length()) {
                            val aObj = actionsArr.getJSONObject(a)
                            when (aObj.optString("kind")) {
                                "stroke" -> {
                                    val pts = mutableListOf<StrokePoint>()
                                    val pArr = aObj.getJSONArray("pts")
                                    for (pi in 0 until pArr.length()) {
                                        val pa = pArr.getJSONArray(pi)
                                        pts.add(StrokePoint(pa.getDouble(0).toFloat(), pa.getDouble(1).toFloat(), pa.getDouble(2).toFloat(), pi.toLong()))
                                    }
                                    actions.add(Stroke(
                                        toolType = ToolType.entries.firstOrNull { it.name == aObj.optString("tool") } ?: ToolType.BRUSH,
                                        preset = BrushPreset.entries.firstOrNull { it.name == aObj.optString("preset") } ?: BrushPreset.STUDIO_PEN,
                                        color = aObj.optInt("color", android.graphics.Color.BLACK),
                                        opacity = aObj.optInt("opacity", 255),
                                        baseSize = aObj.optDouble("size", 14.0).toFloat(),
                                        alphaLock = aObj.optBoolean("alphaLock", false),
                                        points = pts
                                    ))
                                }
                                "shape" -> {
                                    actions.add(ShapeAction(
                                        shapeType = QuickShapeType.entries.firstOrNull { it.name == aObj.optString("shape") } ?: QuickShapeType.LINE,
                                        x1 = aObj.optDouble("x1").toFloat(), y1 = aObj.optDouble("y1").toFloat(),
                                        x2 = aObj.optDouble("x2").toFloat(), y2 = aObj.optDouble("y2").toFloat(),
                                        color = aObj.optInt("color", android.graphics.Color.BLACK),
                                        opacity = aObj.optInt("opacity", 255),
                                        strokeWidth = aObj.optDouble("width", 10.0).toFloat(),
                                        alphaLock = aObj.optBoolean("alphaLock", false)
                                    ))
                                }
                                "fill" -> {
                                    val bmp = base64ToBitmap(aObj.optString("b64"))
                                    if (bmp != null) actions.add(FillAction(bmp, aObj.optBoolean("alphaLock", false)))
                                }
                            }
                        }
                    }
                    layers.add(Layer(
                        name = lObj.optString("name", "Layer 1"),
                        isVisible = lObj.optBoolean("visible", true),
                        opacity = lObj.optDouble("opacity", 1.0).toFloat(),
                        blendMode = LayerBlendMode.entries.firstOrNull { it.name == lObj.optString("blend") } ?: LayerBlendMode.NORMAL,
                        isAlphaLocked = lObj.optBoolean("alphaLock", false),
                        isClippingMask = lObj.optBoolean("clipMask", false),
                        actions = actions
                    ))
                }
                frames.add(AnimationFrame(layers = if (layers.isEmpty()) mutableListOf(Layer()) else layers))
            }
        }

        val imgBmp = if (obj.has("imageB64")) base64ToBitmap(obj.optString("imageB64")) else null
        val audUri = if (obj.has("audioUri")) Uri.parse(obj.optString("audioUri")) else null

        return TimelineClip(
            name = obj.optString("name", "Clip"),
            type = type,
            startFrame = obj.optInt("startFrame", 0),
            durationFrames = obj.optInt("durationFrames", 24),
            drawingFrames = frames,
            imageBitmap = imgBmp,
            textContent = obj.optString("textContent", ""),
            textColor = obj.optInt("textColor", android.graphics.Color.BLACK),
            textSizeSp = obj.optDouble("textSizeSp", 96.0).toFloat(),
            textBold = obj.optBoolean("textBold", true),
            audioUri = audUri,
            audioDurationMs = obj.optLong("audioDurationMs", 0L),
            baseTransform = baseTr,
            keyframes = kfs
        )
    }

    private fun bitmapToBase64(bitmap: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 90, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun base64ToBitmap(b64: String): Bitmap? {
        if (b64.isBlank()) return null
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
