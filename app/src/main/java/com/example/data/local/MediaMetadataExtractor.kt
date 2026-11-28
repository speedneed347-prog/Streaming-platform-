package com.example.data.local

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.model.VideoSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class MediaMetadataExtractor(private val context: Context) {

    suspend fun extractLocalVideo(uri: Uri): VideoSource = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val displayInfo = queryOpenableInfo(uri)
        val retriever = MediaMetadataRetriever()
        var durationMs = 0L
        var width = 0
        var height = 0
        var bitrateBps = 0L
        var mimeType = context.contentResolver.getType(uri) ?: "video/mp4"
        var fps = 30
        var codec = "H.264"
        var thumbPath: String? = null

        try {
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { mimeType = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull()?.let {
                if (it > 1f) fps = it.toInt()
            }

            val frameAtUs = if (durationMs > 2000L) 1_000_000L else 0L
            val bitmap = retriever.getFrameAtTime(frameAtUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (bitmap != null) {
                thumbPath = saveThumbnail(id, bitmap)
                bitmap.recycle()
            }
        } finally {
            runCatching { retriever.release() }
        }

        // Inspect exact video track codec & frame rate via MediaExtractor
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (trackMime.startsWith("video/")) {
                    codec = prettyCodecName(trackMime)
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        fps = format.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(1, 120)
                    }
                    if (width == 0 && format.containsKey(MediaFormat.KEY_WIDTH)) {
                        width = format.getInteger(MediaFormat.KEY_WIDTH)
                    }
                    if (height == 0 && format.containsKey(MediaFormat.KEY_HEIGHT)) {
                        height = format.getInteger(MediaFormat.KEY_HEIGHT)
                    }
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { extractor.release() }
        }

        VideoSource(
            id = id,
            title = displayInfo.first ?: "Video ${id.take(6)}",
            uriString = uri.toString(),
            isRemote = false,
            durationMs = durationMs,
            width = width,
            height = height,
            fps = fps,
            bitrateBps = bitrateBps,
            mimeType = mimeType,
            codec = codec,
            fileSizeBytes = displayInfo.second,
            thumbnailPath = thumbPath
        )
    }

    suspend fun extractRemoteVideo(
        url: String,
        detectedContentType: String,
        contentLengthBytes: Long
    ): VideoSource = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val retriever = MediaMetadataRetriever()
        var durationMs = 0L
        var width = 0
        var height = 0
        var bitrateBps = 0L
        var thumbPath: String? = null

        try {
            retriever.setDataSource(url, emptyMap())
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            val bitmap = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (bitmap != null) {
                thumbPath = saveThumbnail(id, bitmap)
                bitmap.recycle()
            }
        } catch (_: Exception) {
            // Live/HLS or slow remote sources may still play cleanly in ExoPlayer even if MetadataRetriever fails
        } finally {
            runCatching { retriever.release() }
        }

        val derivedName = Uri.parse(url).lastPathSegment
            ?.substringBefore('?')
            ?.takeIf { it.isNotBlank() }
            ?: "Remote Stream"

        VideoSource(
            id = id,
            title = derivedName,
            uriString = url,
            isRemote = true,
            durationMs = durationMs,
            width = width,
            height = height,
            fps = 30,
            bitrateBps = bitrateBps,
            mimeType = detectedContentType,
            codec = prettyCodecName(detectedContentType),
            fileSizeBytes = contentLengthBytes,
            thumbnailPath = thumbPath
        )
    }

    private fun queryOpenableInfo(uri: Uri): Pair<String?, Long> {
        var name: String? = null
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return name to size
    }

    private fun saveThumbnail(id: String, bitmap: Bitmap): String? {
        return runCatching {
            val dir = File(context.cacheDir, "thumbnails").apply { mkdirs() }
            val file = File(dir, "thumb_$id.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            file.absolutePath
        }.getOrNull()
    }

    private fun prettyCodecName(mime: String): String {
        val m = mime.lowercase()
        return when {
            m.contains("avc") || m.contains("mp4") -> "H.264/AVC"
            m.contains("hevc") -> "H.265/HEVC"
            m.contains("vp9") -> "VP9"
            m.contains("av01") -> "AV1"
            m.contains("webm") -> "WebM"
            m.contains("mpegurl") -> "HLS"
            else -> mime.uppercase()
        }
    }
}
