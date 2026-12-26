package com.dreamdroid.app.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.dreamdroid.app.model.AnimationProject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExportResult(
    val success: Boolean,
    val displayPath: String,
    val contentUri: Uri? = null,
    val audioIncluded: Boolean = false,
    val errorMessage: String? = null
)

class Mp4ExportEngine(private val context: Context) {

    fun export(
        project: AnimationProject,
        onProgress: (currentFrame: Int, totalFrames: Int, status: String) -> Unit
    ): ExportResult {
        val width = project.canvasWidth
        val height = project.canvasHeight
        val fps = project.fps.coerceIn(1, 60)
        val totalFrames = project.exportFrameCount
        val frameDurationUs = 1_000_000L / fps
        val totalVideoDurationUs = totalFrames * frameDurationUs

        val tempMp4 = File(context.cacheDir, "dreamdroid_export_temp.mp4")
        if (tempMp4.exists()) tempMp4.delete()

        var tempAacFile: File? = null
        var audioExtractor: MediaExtractor? = null
        var audioSourceTrackIndex = -1
        var audioFormat: MediaFormat? = null
        var audioStartOffsetUs = 0L
        var audioClipMaxDurationUs = totalVideoDurationUs

        // Step 1: Prepare background audio track (if visible audio clip exists)
        val audioClip = project.firstVisibleAudioClip()
        if (audioClip?.audioUri != null) {
            onProgress(0, totalFrames, "Preparing audio track...")
            audioStartOffsetUs = audioClip.startFrame * frameDurationUs
            audioClipMaxDurationUs = minOf(
                audioClip.durationFrames * frameDurationUs,
                (totalVideoDurationUs - audioStartOffsetUs).coerceAtLeast(0L)
            )

            if (audioClipMaxDurationUs > 0L) {
                val prepared = prepareAacExtractor(audioClip.audioUri, audioClipMaxDurationUs)
                if (prepared != null) {
                    audioExtractor = prepared.extractor
                    audioSourceTrackIndex = prepared.trackIndex
                    audioFormat = prepared.format
                    tempAacFile = prepared.tempFile
                }
            }
        }

        val drawingEngine = DrawingEngine(width, height)
        val frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)

        var videoEncoder: MediaCodec? = null
        var muxer: MediaMuxer? = null

        try {
            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = videoEncoder.createInputSurface()
            videoEncoder.start()

            muxer = MediaMuxer(tempMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            var muxerVideoTrack = -1
            var muxerAudioTrack = -1
            var muxerStarted = false
            var encodedVideoFrames = 0L
            val bufferInfo = MediaCodec.BufferInfo()

            fun drainVideoEncoder(endOfStream: Boolean) {
                if (endOfStream) {
                    videoEncoder.signalEndOfInputStream()
                }
                while (true) {
                    val outIndex = videoEncoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxerStarted) throw RuntimeException("Video format changed twice")
                            muxerVideoTrack = muxer.addTrack(videoEncoder.outputFormat)
                            if (audioFormat != null) {
                                try {
                                    muxerAudioTrack = muxer.addTrack(audioFormat)
                                } catch (_: Exception) {
                                    muxerAudioTrack = -1
                                }
                            }
                            muxer.start()
                            muxerStarted = true
                        }
                        outIndex >= 0 -> {
                            val encodedData = videoEncoder.getOutputBuffer(outIndex)
                                ?: throw RuntimeException("Encoder output buffer was null")

                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                bufferInfo.size = 0
                            }

                            if (bufferInfo.size > 0 && muxerStarted) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                // Assign exact synthetic PTS so playback FPS matches project FPS precisely
                                bufferInfo.presentationTimeUs = encodedVideoFrames * frameDurationUs
                                muxer.writeSampleData(muxerVideoTrack, encodedData, bufferInfo)
                                encodedVideoFrames++
                            }

                            videoEncoder.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                break
                            }
                        }
                    }
                }
            }

            // Step 2: Render and encode every animation frame
            for (f in 0 until totalFrames) {
                onProgress(f + 1, totalFrames, "Encoding frame ${f + 1} / $totalFrames...")

                drawingEngine.renderProjectToCanvas(
                    targetCanvas = frameCanvas,
                    project = project,
                    globalFrame = f,
                    showOnion = false,
                    activeStroke = null,
                    showTransformOverlay = false
                )

                val surfaceCanvas = inputSurface.lockCanvas(null)
                try {
                    surfaceCanvas.drawBitmap(frameBitmap, 0f, 0f, null)
                } finally {
                    inputSurface.unlockCanvasAndPost(surfaceCanvas)
                }

                drainVideoEncoder(endOfStream = false)
            }

            drainVideoEncoder(endOfStream = true)
            inputSurface.release()

            // Step 3: Mux audio samples into the MP4 (if audio track was added)
            var audioIncluded = false
            if (muxerStarted && muxerAudioTrack >= 0 && audioExtractor != null) {
                onProgress(totalFrames, totalFrames, "Muxing audio track...")
                val audioBuf = ByteBuffer.allocate(256 * 1024)
                val audioInfo = MediaCodec.BufferInfo()
                audioExtractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

                while (true) {
                    val sampleSize = audioExtractor.readSampleData(audioBuf, 0)
                    if (sampleSize < 0) break
                    val sampleTimeUs = audioExtractor.sampleTime
                    if (sampleTimeUs > audioClipMaxDurationUs) break

                    audioInfo.offset = 0
                    audioInfo.size = sampleSize
                    audioInfo.presentationTimeUs = sampleTimeUs + audioStartOffsetUs
                    audioInfo.flags = if ((audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }

                    muxer.writeSampleData(muxerAudioTrack, audioBuf, audioInfo)
                    audioIncluded = true
                    audioExtractor.advance()
                }
            }

            if (muxerStarted) {
                muxer.stop()
            }
            muxer.release()
            muxer = null

            videoEncoder.stop()
            videoEncoder.release()
            videoEncoder = null

            // Step 4: Save final MP4 to device Movies/DreamDroid
            onProgress(totalFrames, totalFrames, "Saving MP4 to Gallery...")
            val (savedPath, savedUri) = saveToMoviesGallery(tempMp4)

            return ExportResult(
                success = true,
                displayPath = savedPath,
                contentUri = savedUri,
                audioIncluded = audioIncluded
            )
        } catch (e: Exception) {
            return ExportResult(
                success = false,
                displayPath = "",
                errorMessage = e.message ?: "Export failed"
            )
        } finally {
            try { videoEncoder?.stop() } catch (_: Exception) {}
            try { videoEncoder?.release() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { audioExtractor?.release() } catch (_: Exception) {}
            if (!frameBitmap.isRecycled) frameBitmap.recycle()
            drawingEngine.release()
            if (tempMp4.exists()) tempMp4.delete()
            tempAacFile?.delete()
        }
    }

    private data class PreparedAudio(
        val extractor: MediaExtractor,
        val trackIndex: Int,
        val format: MediaFormat,
        val tempFile: File?
    )

    private fun prepareAacExtractor(uri: Uri, maxDurationUs: Long): PreparedAudio? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIdx = i
                    format = fmt
                    break
                }
            }
            if (trackIdx < 0 || format == null) {
                extractor.release()
                return null
            }

            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                extractor.selectTrack(trackIdx)
                return PreparedAudio(extractor, trackIdx, format, null)
            }

            // Transcode non-AAC audio (e.g. MP3/WAV/OGG) to temp AAC (.m4a) for guaranteed MP4 compatibility
            extractor.selectTrack(trackIdx)
            val tempAac = transcodeAudioToAac(extractor, format, maxDurationUs)
            extractor.release()
            if (tempAac == null) return null

            val aacExtractor = MediaExtractor()
            aacExtractor.setDataSource(tempAac.absolutePath)
            if (aacExtractor.trackCount > 0) {
                aacExtractor.selectTrack(0)
                return PreparedAudio(aacExtractor, 0, aacExtractor.getTrackFormat(0), tempAac)
            }
            aacExtractor.release()
            tempAac.delete()
            return null
        } catch (_: Exception) {
            try { extractor.release() } catch (_: Exception) {}
            return null
        }
    }

    private fun transcodeAudioToAac(
        extractor: MediaExtractor,
        inputFormat: MediaFormat,
        maxDurationUs: Long
    ): File? {
        val tempFile = File(context.cacheDir, "dreamdroid_audio_temp.m4a")
        if (tempFile.exists()) tempFile.delete()

        val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return null
        val sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else 44100
        val channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else 2

        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null

        return try {
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            val encFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                channelCount
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerTrack = -1
            var muxerStarted = false

            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var extractorDone = false
            var decoderDone = false
            var encoderDone = false
            var totalPcmBytes = 0L
            val bytesPerSec = sampleRate * channelCount * 2L

            while (!encoderDone) {
                // 1. Feed extractor -> decoder
                if (!extractorDone) {
                    val inIdx = decoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        val pts = extractor.sampleTime
                        if (sampleSize < 0 || pts > maxDurationUs) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            extractorDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                // 2. Drain decoder -> feed encoder
                if (!decoderDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000L)
                    if (outIdx >= 0) {
                        val pcmBuf = decoder.getOutputBuffer(outIdx)!!
                        val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (decInfo.size > 0) {
                            val pcmData = ByteArray(decInfo.size)
                            pcmBuf.position(decInfo.offset)
                            pcmBuf.get(pcmData)
                            var offset = 0
                            while (offset < pcmData.size) {
                                val encInIdx = encoder.dequeueInputBuffer(10_000L)
                                if (encInIdx >= 0) {
                                    val encInBuf = encoder.getInputBuffer(encInIdx)!!
                                    encInBuf.clear()
                                    val chunk = minOf(encInBuf.remaining(), pcmData.size - offset)
                                    encInBuf.put(pcmData, offset, chunk)
                                    val pcmPtsUs = (totalPcmBytes * 1_000_000L) / bytesPerSec.coerceAtLeast(1L)
                                    encoder.queueInputBuffer(encInIdx, 0, chunk, pcmPtsUs, 0)
                                    totalPcmBytes += chunk
                                    offset += chunk
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if (isEos) {
                            val encInIdx = encoder.dequeueInputBuffer(10_000L)
                            if (encInIdx >= 0) {
                                encoder.queueInputBuffer(encInIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            }
                            decoderDone = true
                        }
                    }
                }

                // 3. Drain encoder -> muxer
                while (true) {
                    val encOutIdx = encoder.dequeueOutputBuffer(encInfo, 5_000L)
                    if (encOutIdx == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxerTrack = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if (encOutIdx >= 0) {
                        val encOutBuf = encoder.getOutputBuffer(encOutIdx)!!
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            encInfo.size = 0
                        }
                        if (encInfo.size > 0 && muxerStarted) {
                            encOutBuf.position(encInfo.offset)
                            encOutBuf.limit(encInfo.offset + encInfo.size)
                            muxer.writeSampleData(muxerTrack, encOutBuf, encInfo)
                        }
                        encoder.releaseOutputBuffer(encOutIdx, false)
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoderDone = true
                            break
                        }
                    }
                }
            }

            if (muxerStarted) muxer.stop()
            muxer.release()
            muxer = null
            if (tempFile.exists() && tempFile.length() > 0L) tempFile else null
        } catch (_: Exception) {
            if (tempFile.exists()) tempFile.delete()
            null
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun saveToMoviesGallery(sourceFile: File): Pair<String, Uri?> {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "DreamDroid_$timestamp.mp4"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/DreamDroid")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out)
                    }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return Pair("Movies/DreamDroid/$fileName", uri)
            }
        }

        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "DreamDroid")
        if (!outDir.exists()) outDir.mkdirs()
        val destFile = File(outDir, fileName)
        FileInputStream(sourceFile).use { input ->
            FileOutputStream(destFile).use { out ->
                input.copyTo(out)
            }
        }
        return Pair(destFile.absolutePath, Uri.fromFile(destFile))
    }
}
