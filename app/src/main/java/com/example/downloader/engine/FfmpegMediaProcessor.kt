package com.example.downloader.engine

import android.content.Context
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.ContainerFormatChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class FfmpegProcessResult(
    val success: Boolean,
    val outputFile: File? = null,
    val outputLog: String = "",
    val errorMessage: String? = null
)

/**
 * Executes native Android FFmpeg operations using the bundled libffmpeg.so binary
 * packaged by youtubedl-android:ffmpeg. Always uses parameterized ProcessBuilder arguments
 * (never shell string interpolation) to prevent command injection.
 */
class FfmpegMediaProcessor(
    private val context: Context
) {
    private val ffmpegBinary: File
        get() = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")

    fun isInstalled(): Boolean = ffmpegBinary.exists() && ffmpegBinary.canExecute()

    suspend fun probeFfmpegVersion(): String = withContext(Dispatchers.IO) {
        if (!ffmpegBinary.exists()) return@withContext "Not installed"
        runCatching {
            val proc = ProcessBuilder(listOf(ffmpegBinary.absolutePath, "-version"))
                .redirectErrorStream(true)
                .start()
            val firstLine = proc.inputStream.bufferedReader().readLine().orEmpty()
            proc.waitFor()
            firstLine.ifBlank { "Bundled FFmpeg" }
        }.getOrElse { "Bundled FFmpeg (init pending)" }
    }

    suspend fun mergeVideoAndAudio(
        videoFile: File,
        audioFile: File,
        outputFile: File
    ): FfmpegProcessResult = runCommand(
        args = listOf(
            "-y",
            "-i", videoFile.absolutePath,
            "-i", audioFile.absolutePath,
            "-c", "copy",
            "-movflags", "+faststart",
            outputFile.absolutePath
        ),
        expectedOutput = outputFile
    )

    suspend fun convertContainer(
        inputFile: File,
        outputFile: File,
        container: ContainerFormatChoice
    ): FfmpegProcessResult {
        val args = when (container) {
            ContainerFormatChoice.MP4, ContainerFormatChoice.AUTO -> listOf(
                "-y", "-i", inputFile.absolutePath,
                "-c:v", "copy", "-c:a", "aac", "-movflags", "+faststart",
                outputFile.absolutePath
            )
            ContainerFormatChoice.MKV -> listOf(
                "-y", "-i", inputFile.absolutePath,
                "-c", "copy",
                outputFile.absolutePath
            )
            ContainerFormatChoice.WEBM -> listOf(
                "-y", "-i", inputFile.absolutePath,
                "-c:v", "libvpx-vp9", "-crf", "30", "-b:v", "0",
                "-c:a", "libopus",
                outputFile.absolutePath
            )
        }
        return runCommand(args, outputFile)
    }

    suspend fun extractOrConvertAudio(
        inputFile: File,
        outputFile: File,
        format: AudioOutputFormat,
        bitrateKbps: Int = 192
    ): FfmpegProcessResult {
        val safeBitrate = "${bitrateKbps.coerceIn(64, 320)}k"
        val args = when (format) {
            AudioOutputFormat.MP3 -> listOf(
                "-y", "-i", inputFile.absolutePath, "-vn",
                "-c:a", "libmp3lame", "-b:a", safeBitrate,
                outputFile.absolutePath
            )
            AudioOutputFormat.M4A -> listOf(
                "-y", "-i", inputFile.absolutePath, "-vn",
                "-c:a", "aac", "-b:a", safeBitrate,
                outputFile.absolutePath
            )
            AudioOutputFormat.WAV -> listOf(
                "-y", "-i", inputFile.absolutePath, "-vn",
                "-c:a", "pcm_s16le",
                outputFile.absolutePath
            )
            AudioOutputFormat.FLAC -> listOf(
                "-y", "-i", inputFile.absolutePath, "-vn",
                "-c:a", "flac",
                outputFile.absolutePath
            )
            AudioOutputFormat.OPUS -> listOf(
                "-y", "-i", inputFile.absolutePath, "-vn",
                "-c:a", "libopus", "-b:a", safeBitrate,
                outputFile.absolutePath
            )
            AudioOutputFormat.ORIGINAL -> listOf(
                "-y", "-i", inputFile.absolutePath, "-vn",
                "-c:a", "copy",
                outputFile.absolutePath
            )
        }
        return runCommand(args, outputFile)
    }

    suspend fun compressOrScaleVideo(
        inputFile: File,
        outputFile: File,
        targetHeightPx: Int? = null,
        crf: Int = 26,
        videoBitrateKbps: Int? = null
    ): FfmpegProcessResult {
        val args = mutableListOf("-y", "-i", inputFile.absolutePath)
        if (targetHeightPx != null && targetHeightPx in 144..4320) {
            args.addAll(listOf("-vf", "scale=-2:$targetHeightPx"))
        }
        args.addAll(listOf("-c:v", "libx264", "-preset", "veryfast"))
        if (videoBitrateKbps != null && videoBitrateKbps > 100) {
            args.addAll(listOf("-b:v", "${videoBitrateKbps}k"))
        } else {
            args.addAll(listOf("-crf", crf.coerceIn(18, 35).toString()))
        }
        args.addAll(listOf("-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", outputFile.absolutePath))
        return runCommand(args, outputFile)
    }

    suspend fun trimVideo(
        inputFile: File,
        outputFile: File,
        startSec: Int,
        endSec: Int
    ): FfmpegProcessResult {
        val safeStart = startSec.coerceAtLeast(0)
        val safeEnd = endSec.coerceAtLeast(safeStart + 1)
        return runCommand(
            args = listOf(
                "-y",
                "-ss", safeStart.toString(),
                "-to", safeEnd.toString(),
                "-i", inputFile.absolutePath,
                "-c", "copy",
                outputFile.absolutePath
            ),
            expectedOutput = outputFile
        )
    }

    suspend fun extractThumbnail(
        inputFile: File,
        outputJpg: File,
        atSeconds: Int = 1
    ): FfmpegProcessResult = runCommand(
        args = listOf(
            "-y",
            "-ss", atSeconds.coerceAtLeast(0).toString(),
            "-i", inputFile.absolutePath,
            "-vframes", "1",
            "-q:v", "3",
            outputJpg.absolutePath
        ),
        expectedOutput = outputJpg
    )

    suspend fun embedSubtitlesAndMetadata(
        inputFile: File,
        subtitleFile: File?,
        outputFile: File,
        title: String? = null,
        artist: String? = null
    ): FfmpegProcessResult {
        val args = mutableListOf("-y", "-i", inputFile.absolutePath)
        if (subtitleFile != null && subtitleFile.exists()) {
            args.addAll(listOf("-i", subtitleFile.absolutePath, "-c:s", "mov_text"))
        }
        args.addAll(listOf("-c:v", "copy", "-c:a", "copy"))
        if (!title.isNullOrBlank()) {
            args.addAll(listOf("-metadata", "title=$title"))
        }
        if (!artist.isNullOrBlank()) {
            args.addAll(listOf("-metadata", "artist=$artist"))
        }
        args.add(outputFile.absolutePath)
        return runCommand(args, outputFile)
    }

    private suspend fun runCommand(
        args: List<String>,
        expectedOutput: File
    ): FfmpegProcessResult = withContext(Dispatchers.IO) {
        if (!ffmpegBinary.exists()) {
            return@withContext FfmpegProcessResult(
                success = false,
                errorMessage = "Bundled FFmpeg binary not found in native library directory."
            )
        }
        try {
            expectedOutput.parentFile?.mkdirs()
            val fullCmd = listOf(ffmpegBinary.absolutePath) + args
            val pb = ProcessBuilder(fullCmd).redirectErrorStream(true)
            pb.environment()["LD_LIBRARY_PATH"] = context.applicationInfo.nativeLibraryDir
            val process = pb.start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            if (exitCode == 0 && expectedOutput.exists() && expectedOutput.length() > 0L) {
                FfmpegProcessResult(success = true, outputFile = expectedOutput, outputLog = output.takeLast(1500))
            } else {
                FfmpegProcessResult(
                    success = false,
                    outputLog = output.takeLast(1500),
                    errorMessage = "FFmpeg exited with code $exitCode."
                )
            }
        } catch (e: Exception) {
            FfmpegProcessResult(
                success = false,
                errorMessage = "FFmpeg execution failed: ${e.message ?: "unknown error"}"
            )
        }
    }
}
