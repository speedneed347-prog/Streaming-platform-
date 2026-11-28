package com.example.downloader.storage

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.StorageInfo
import com.example.downloader.security.DownloadSecurityValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

data class SavedMediaLocation(
    val uriString: String,
    val displayLocation: String,
    val finalFileName: String
)

/**
 * Manages staging files, available storage checks, and zero-broad-permission final persistence into:
 * 1) User-selected Storage Access Framework folder (when configured), or
 * 2) MediaStore Movies/LoopCast Live/ (Android 10+ / API 29+), or
 * 3) App-scoped Movies/LoopCast Live/ directory (API 26-28).
 */
class DownloadStorageManager(
    private val context: Context,
    private val securityValidator: DownloadSecurityValidator = DownloadSecurityValidator()
) {
    fun getStagingDirectory(): File {
        return File(context.cacheDir, "download_staging").apply { mkdirs() }
    }

    fun getStagingFile(taskId: String, extension: String = "part"): File {
        val safeId = taskId.replace(Regex("[^A-Za-z0-9\\-_]"), "")
        return File(getStagingDirectory(), "${safeId}.${extension}")
    }

    fun getTaskWorkspaceDirectory(taskId: String): File {
        val safeId = taskId.replace(Regex("[^A-Za-z0-9\\-_]"), "")
        return File(getStagingDirectory(), "job_$safeId").apply { mkdirs() }
    }

    fun deleteTaskWorkspace(taskId: String) {
        runCatching {
            val dir = getTaskWorkspaceDirectory(taskId)
            if (dir.canonicalPath.startsWith(getStagingDirectory().canonicalPath + File.separator)) {
                dir.deleteRecursively()
            }
        }
    }

    fun deleteStagingFile(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val file = File(path)
            if (file.canonicalPath.startsWith(getStagingDirectory().canonicalPath + File.separator)) {
                if (file.isDirectory) file.deleteRecursively() else file.delete()
            }
        }
    }

    fun getAvailableBytes(): Long {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        baseDir.mkdirs()
        return runCatching {
            StatFs(baseDir.absolutePath).availableBytes
        }.getOrDefault(0L)
    }

    fun getTotalStorageBytes(): Long {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        baseDir.mkdirs()
        return runCatching {
            StatFs(baseDir.absolutePath).totalBytes
        }.getOrDefault(0L)
    }

    fun getStorageInfo(totalDownloadedBytes: Long, folderDisplay: String): StorageInfo {
        return StorageInfo(
            availableBytes = getAvailableBytes(),
            totalBytes = getTotalStorageBytes(),
            totalDownloadedBytes = totalDownloadedBytes,
            folderDisplay = folderDisplay
        )
    }

    fun hasEnoughSpace(requiredBytes: Long, safetyBufferBytes: Long = MIN_FREE_SPACE_BUFFER_BYTES): Boolean {
        val available = getAvailableBytes()
        if (requiredBytes <= 0L) return available > safetyBufferBytes
        return available >= (requiredBytes + safetyBufferBytes)
    }

    suspend fun finalizeDownloadToStorage(
        stagingFile: File,
        requestedFileName: String,
        mimeType: String,
        customFolderTreeUri: String?,
        customFolderDisplay: String
    ): SavedMediaLocation = withContext(Dispatchers.IO) {
        val ext = requestedFileName.substringAfterLast('.', stagingFile.extension.ifBlank { "mp4" })
        val safeFileName = securityValidator.sanitizeFileName(requestedFileName, ext)

        // 1. Custom SAF Folder if user picked one and permission is still valid
        if (!customFolderTreeUri.isNullOrBlank()) {
            val safSaved = trySaveToSafTree(
                stagingFile = stagingFile,
                fileName = safeFileName,
                mimeType = mimeType,
                treeUri = Uri.parse(customFolderTreeUri),
                folderDisplay = customFolderDisplay
            )
            if (safSaved != null) return@withContext safSaved
        }

        // 2. Android 10+ (API 29+) MediaStore Movies/Music/Downloads (no broad permissions required)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val mediaStoreSaved = trySaveToMediaStore(
                stagingFile = stagingFile,
                fileName = safeFileName,
                mimeType = mimeType
            )
            if (mediaStoreSaved != null) return@withContext mediaStoreSaved
        }

        // 3. Fallback / API 26-28: App-scoped Movies or Music/LoopCast Live/
        saveToAppScopedDirectory(stagingFile, safeFileName, mimeType)
    }

    private fun trySaveToSafTree(
        stagingFile: File,
        fileName: String,
        mimeType: String,
        treeUri: Uri,
        folderDisplay: String
    ): SavedMediaLocation? {
        return runCatching {
            val treeDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return null
            if (!treeDoc.canWrite()) return null
            val uniqueName = makeUniqueDocumentName(treeDoc, fileName)
            val created = treeDoc.createFile(mimeType, uniqueName) ?: return null
            val outStream = context.contentResolver.openOutputStream(created.uri)
                ?: throw IOException("Cannot open output stream for selected folder.")
            outStream.use { out ->
                FileInputStream(stagingFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            SavedMediaLocation(
                uriString = created.uri.toString(),
                displayLocation = "$folderDisplay/$uniqueName",
                finalFileName = uniqueName
            )
        }.getOrNull()
    }

    private fun trySaveToMediaStore(
        stagingFile: File,
        fileName: String,
        mimeType: String
    ): SavedMediaLocation? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val isAudio = mimeType.startsWith("audio/", ignoreCase = true)
        val isVideo = mimeType.startsWith("video/", ignoreCase = true)

        val (collection, relativePath, displayPrefix) = when {
            isAudio -> Triple(
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                "${Environment.DIRECTORY_MUSIC}/LoopCast Live",
                "Music/LoopCast Live/"
            )
            isVideo -> Triple(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                "${Environment.DIRECTORY_MOVIES}/LoopCast Live",
                DownloadTask.DEFAULT_FOLDER_DISPLAY
            )
            else -> Triple(
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                "${Environment.DIRECTORY_DOWNLOADS}/LoopCast Live",
                "Download/LoopCast Live/"
            )
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val itemUri = resolver.insert(collection, values) ?: return null
        return try {
            val out = resolver.openOutputStream(itemUri)
                ?: throw IOException("Unable to open MediaStore output stream.")
            out.use { outputStream ->
                FileInputStream(stagingFile).use { inputStream ->
                    inputStream.copyTo(outputStream, bufferSize = 64 * 1024)
                }
            }
            val completeValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(itemUri, completeValues, null, null)
            SavedMediaLocation(
                uriString = itemUri.toString(),
                displayLocation = "$displayPrefix$fileName",
                finalFileName = fileName
            )
        } catch (e: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            null
        }
    }

    private fun saveToAppScopedDirectory(
        stagingFile: File,
        fileName: String,
        mimeType: String
    ): SavedMediaLocation {
        val dirType = when {
            mimeType.startsWith("audio/", ignoreCase = true) -> Environment.DIRECTORY_MUSIC
            mimeType.startsWith("video/", ignoreCase = true) -> Environment.DIRECTORY_MOVIES
            else -> Environment.DIRECTORY_DOWNLOADS
        }
        val baseDir = context.getExternalFilesDir(dirType) ?: context.filesDir
        val targetDir = File(baseDir, "LoopCast Live").apply { mkdirs() }
        val targetFile = makeUniqueFile(targetDir, fileName)
        FileInputStream(stagingFile).use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            targetFile
        )
        val prefix = when (dirType) {
            Environment.DIRECTORY_MUSIC -> "Music/LoopCast Live/"
            Environment.DIRECTORY_DOWNLOADS -> "Download/LoopCast Live/"
            else -> DownloadTask.DEFAULT_FOLDER_DISPLAY
        }
        return SavedMediaLocation(
            uriString = contentUri.toString(),
            displayLocation = "$prefix${targetFile.name}",
            finalFileName = targetFile.name
        )
    }

    fun deleteStoredMedia(uriString: String?) {
        if (uriString.isNullOrBlank()) return
        runCatching {
            val uri = Uri.parse(uriString)
            when (uri.scheme) {
                "content" -> {
                    val doc = DocumentFile.fromSingleUri(context, uri)
                    if (doc != null && doc.exists()) {
                        doc.delete()
                    } else {
                        context.contentResolver.delete(uri, null, null)
                    }
                }
                "file" -> uri.path?.let { File(it).delete() }
            }
        }
    }

    fun buildOpenIntent(uriString: String, mimeType: String): Intent {
        val uri = Uri.parse(uriString)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType.ifBlank { "video/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildShareIntent(uriString: String, mimeType: String, title: String): Intent {
        val uri = Uri.parse(uriString)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "video/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(share, "Share $title").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun makeUniqueDocumentName(parent: DocumentFile, fileName: String): String {
        if (parent.findFile(fileName) == null) return fileName
        val stem = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "mp4")
        for (i in 1..999) {
            val candidate = "${stem}_$i.$ext"
            if (parent.findFile(candidate) == null) return candidate
        }
        return "${stem}_${System.currentTimeMillis()}.$ext"
    }

    private fun makeUniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val stem = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "mp4")
        for (i in 1..999) {
            candidate = File(dir, "${stem}_$i.$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "${stem}_${System.currentTimeMillis()}.$ext")
    }

    companion object {
        const val MIN_FREE_SPACE_BUFFER_BYTES: Long = 50L * 1024L * 1024L // 50 MB safety buffer
    }
}
