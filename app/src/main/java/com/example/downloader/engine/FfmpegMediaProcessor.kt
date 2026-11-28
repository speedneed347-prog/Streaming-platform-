package com.example.downloader.engine

import android.content.Context
import android.os.Build
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.ContainerFormatChoice
import com.yausername.ffmpeg.FFmpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class FfmpegProcessResult(
    val success: Boolean,
    val outputFile: File? = null,
    val outputLog: String = "",
    val errorMessage: String? = null
)

data class FfmpegVerificationResult(
    val installed: Boolean,
    val binaryExists: Boolean,
    val binaryExecutable: Boolean,
    val sharedLibsExtracted: Boolean,
    val version: String,
    val binaryPath: String,
    val sharedLibDirPath: String,
    val detectedAbis: List<String>,
    val errorMessage: String? = null
)

data class FfmpegSelfTestResult(
    val success: Boolean,
    val versionLine: String,
    val mergeVerified: Boolean,
    val conversionVerified: Boolean,
    val summary: String,
    val detail: String
)

/**
 * Executes native Android FFmpeg operations using the bundled `libffmpeg.so` + extracted shared
 * libraries (`packages/ffmpeg/usr/lib`) packaged by `io.github.junkfood02.youtubedl-android:ffmpeg`.
 *
 * CRITICAL ANDROID LINKING DETAIL:
 * `libffmpeg.so` in `nativeLibraryDir` dynamically links against `libavcodec.so.61`,
 * `libavformat.so.61`, `libavdevice.so.61`, `libavfilter.so.10`, `libavutil.so.59`,
 * `libmp3lame.so.0`, `libx264.so.164`, `libopus.so`, etc., which `FFmpeg.getInstance().init(context)`
 * extracts from `libffmpeg.zip.so` into `noBackupFilesDir/youtubedl-android/packages/ffmpeg/usr/lib`.
 * Every `ProcessBuilder` invocation MUST configure `LD_LIBRARY_PATH` to include those extracted dirs
 * and uses strictly parameterized argument lists (never shell string interpolation).
 */
class FfmpegMediaProcessor(
    private val context: Context,
    private val logBuffer: EngineLogBuffer = EngineLogBuffer()
) {
    private val initMutex = Mutex()
    @Volatile private var verifiedInstalled: Boolean = false
    @Volatile private var verifiedVersion: String = "Not verified"
    @Volatile private var verifiedCapabilities: Boolean = false
    @Volatile private var lastError: String? = null

    val nativeLibraryDir: File
        get() = File(context.applicationInfo.nativeLibraryDir)

    val ffmpegBinary: File
        get() = File(nativeLibraryDir, "libffmpeg.so")

    val ffprobeBinary: File
        get() = File(nativeLibraryDir, "libffprobe.so")

    val ffmpegArchive: File
        get() = File(nativeLibraryDir, "libffmpeg.zip.so")

    val runtimeRootDir: File
        get() = File(context.noBackupFilesDir, "youtubedl-android")

    val ffmpegSharedLibDir: File
        get() = File(runtimeRootDir, "packages/ffmpeg/usr/lib")

    private val pythonSharedLibDir: File
        get() = File(runtimeRootDir, "packages/python/usr/lib")

    private val aria2cSharedLibDir: File
        get() = File(runtimeRootDir, "packages/aria2c/usr/lib")

    fun detectedAbis(): List<String> = runCatching {
        Build.SUPPORTED_ABIS?.toList().orEmpty()
    }.getOrDefault(emptyList())

    fun isVerifiedInstalled(): Boolean = verifiedInstalled
    fun isCapabilitiesVerified(): Boolean = verifiedCapabilities
    fun getCachedVersion(): String = verifiedVersion
    fun getLastError(): String? = lastError

    /**
     * Backward-compatible check: true ONLY when binary exists, is executable, AND version execution succeeded.
     */
    fun isInstalled(): Boolean = verifiedInstalled && ffmpegBinary.exists() && ffmpegBinary.canExecute()

    fun buildLibraryPath(): String {
        val dirs = listOf(
            ffmpegSharedLibDir.absolutePath,
            pythonSharedLibDir.absolutePath,
            aria2cSharedLibDir.absolutePath,
            nativeLibraryDir.absolutePath
        ).distinct()
        return dirs.joinToString(":")
    }

    /**
     * Unpacks `libffmpeg.zip.so` via `FFmpeg.getInstance().init(context)`, verifies binary permissions
     * and extracted shared libraries, and executes an ACTUAL `libffmpeg.so -version` process test.
     * Never reports installed unless the actual execution succeeds with exit code 0.
     */
    suspend fun ensureInitialized(forceReverify: Boolean = false): FfmpegVerificationResult =
        withContext(Dispatchers.IO) {
            initMutex.withLock {
                if (!forceReverify && verifiedInstalled && hasExtractedSharedLibs()) {
                    return@withLock FfmpegVerificationResult(
                        installed = true,
                        binaryExists = ffmpegBinary.exists(),
                        binaryExecutable = ffmpegBinary.canExecute(),
                        sharedLibsExtracted = true,
                        version = verifiedVersion,
                        binaryPath = ffmpegBinary.absolutePath,
                        sharedLibDirPath = ffmpegSharedLibDir.absolutePath,
                        detectedAbis = detectedAbis(),
                        errorMessage = null
                    )
                }

                val abis = detectedAbis()
                logBuffer.log(
                    "INFO",
                    "FFmpeg",
                    "Initializing FFmpeg for ABI=${abis.firstOrNull() ?: "unknown"} (all=${abis.joinToString(",")}). Binary=${ffmpegBinary.absolutePath}"
                )

                val binExists = ffmpegBinary.exists()
                val archiveExists = ffmpegArchive.exists()
                val binExec = binExists && ffmpegBinary.canExecute()

                if (!binExists) {
                    val msg = "Bundled libffmpeg.so missing in ${nativeLibraryDir.absolutePath} (ABI=${abis.firstOrNull()})."
                    verifiedInstalled = false
                    verifiedVersion = "Unavailable"
                    lastError = msg
                    logBuffer.log("ERROR", "FFmpeg", msg)
                    return@withLock FfmpegVerificationResult(
                        installed = false,
                        binaryExists = false,
                        binaryExecutable = false,
                        sharedLibsExtracted = false,
                        version = "Unavailable",
                        binaryPath = ffmpegBinary.absolutePath,
                        sharedLibDirPath = ffmpegSharedLibDir.absolutePath,
                        detectedAbis = abis,
                        errorMessage = msg
                    )
                }

                if (!binExec) {
                    runCatching { ffmpegBinary.setExecutable(true, false) }
                }

                if (!archiveExists) {
                    logBuffer.log("WARN", "FFmpeg", "libffmpeg.zip.so not found in ${nativeLibraryDir.absolutePath}; checking existing extracted libs.")
                }

                // Extract shared libraries into persistent noBackupFilesDir/youtubedl-android/packages/ffmpeg/usr/lib
                try {
                    logBuffer.log("INFO", "FFmpeg", "Extracting FFmpeg shared libraries into ${ffmpegSharedLibDir.absolutePath}...")
                    FFmpeg.getInstance().init(context)
                } catch (e: Throwable) {
                    val msg = "FFmpeg package extraction failed: ${e.message ?: e::class.java.simpleName}"
                    logBuffer.log("ERROR", "FFmpeg", msg)
                    lastError = msg
                }

                val libsOk = hasExtractedSharedLibs()
                val libCount = ffmpegSharedLibDir.listFiles()?.size ?: 0
                logBuffer.log(
                    if (libsOk) "INFO" else "ERROR",
                    "FFmpeg",
                    "FFmpeg shared lib check: exists=${ffmpegSharedLibDir.exists()}, files=$libCount, coreLibsPresent=$libsOk"
                )

                // Execute ACTUAL `libffmpeg.so -version` command with full LD_LIBRARY_PATH
                val probe = executeVersionCommand()
                if (probe.first) {
                    verifiedInstalled = true
                    verifiedVersion = probe.second
                    lastError = null
                    logBuffer.log("INFO", "FFmpeg", "Verified FFmpeg execution: ${probe.second}")
                } else {
                    verifiedInstalled = false
                    verifiedVersion = "Unavailable"
                    lastError = probe.second
                    logBuffer.log("ERROR", "FFmpeg", "FFmpeg -version execution failed: ${probe.second}")
                }

                FfmpegVerificationResult(
                    installed = verifiedInstalled,
                    binaryExists = ffmpegBinary.exists(),
                    binaryExecutable = ffmpegBinary.canExecute(),
                    sharedLibsExtracted = libsOk,
                    version = verifiedVersion,
                    binaryPath = ffmpegBinary.absolutePath,
                    sharedLibDirPath = ffmpegSharedLibDir.absolutePath,
                    detectedAbis = abis,
                    errorMessage = lastError
                )
            }
        }

    suspend fun probeFfmpegVersion(): String = withContext(Dispatchers.IO) {
        val verification = ensureInitialized(forceReverify = false)
        if (verification.installed) verification.version else "Unavailable"
    }

    /**
     * Executes an ACTUAL functional self-test using the real bundled `libffmpeg.so`:
     * 1) Runs `libffmpeg.so -version`
     * 2) Generates a tiny 0.2s test video + 0.2s test audio via lavfi and merges them into an MP4
     * 3) Converts/extracts audio from the merged MP4 into an MP3/M4A file
     * 4) Verifies non-empty output files and cleans up temp workspace.
     */
    suspend fun runFunctionalSelfTest(baseTempDir: File): FfmpegSelfTestResult = withContext(Dispatchers.IO) {
        val initRes = ensureInitialized(forceReverify = true)
        if (!initRes.installed) {
            return@withContext FfmpegSelfTestResult(
                success = false,
                versionLine = initRes.version,
                mergeVerified = false,
                conversionVerified = false,
                summary = "FFmpeg execution failed",
                detail = initRes.errorMessage ?: "libffmpeg.so failed -version check."
            )
        }

        val testDir = File(baseTempDir, "ffmpeg_selftest_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val videoIn = File(testDir, "sample_video.mp4")
            val audioIn = File(testDir, "sample_audio.m4a")
            val mergedOut = File(testDir, "sample_merged.mp4")
            val convertedOut = File(testDir, "sample_converted.mp3")

            // Step 1: Generate tiny 0.2s synthetic video (H.264 or mpeg4 fallback)
            var genVideo = runCommand(
                args = listOf(
                    "-y",
                    "-f", "lavfi", "-i", "color=c=blue:s=64x64:d=0.2:r=10",
                    "-c:v", "libx264", "-pix_fmt", "yuv420p", "-t", "0.2",
                    videoIn.absolutePath
                ),
                expectedOutput = videoIn,
                timeoutSeconds = 20
            )
            if (!genVideo.success) {
                genVideo = runCommand(
                    args = listOf(
                        "-y",
                        "-f", "lavfi", "-i", "color=c=blue:s=64x64:d=0.2:r=10",
                        "-c:v", "mpeg4", "-t", "0.2",
                        videoIn.absolutePath
                    ),
                    expectedOutput = videoIn,
                    timeoutSeconds = 20
                )
            }

            // Step 2: Generate tiny 0.2s synthetic AAC audio
            val genAudio = runCommand(
                args = listOf(
                    "-y",
                    "-f", "lavfi", "-i", "sine=frequency=440:duration=0.2",
                    "-c:a", "aac", "-b:a", "64k", "-t", "0.2",
                    audioIn.absolutePath
                ),
                expectedOutput = audioIn,
                timeoutSeconds = 20
            )

            if (!genVideo.success || !genAudio.success) {
                val err = listOfNotNull(genVideo.errorMessage, genAudio.errorMessage).joinToString(" | ")
                logBuffer.log("ERROR", "FFmpeg", "Self-test media synthesis failed: $err")
                verifiedCapabilities = false
                return@withContext FfmpegSelfTestResult(
                    success = false,
                    versionLine = initRes.version,
                    mergeVerified = false,
                    conversionVerified = false,
                    summary = "FFmpeg ran -version, but codec synthesis failed",
                    detail = "$err\n${genVideo.outputLog.takeLast(300)}\n${genAudio.outputLog.takeLast(300)}".trim()
                )
            }

            // Step 3: Verify real Video + Audio Merging
            val mergeRes = mergeVideoAndAudio(videoIn, audioIn, mergedOut)
            val mergeOk = mergeRes.success && mergedOut.exists() && mergedOut.length() > 100L

            // Step 4: Verify real Audio Conversion (MP3 via libmp3lame, fallback to M4A/AAC)
            var convRes = extractOrConvertAudio(mergedOut, convertedOut, AudioOutputFormat.MP3, 128)
            var convFormatLabel = "MP3 (libmp3lame)"
            if (!convRes.success) {
                val fallbackM4a = File(testDir, "sample_converted.m4a")
                convRes = extractOrConvertAudio(mergedOut, fallbackM4a, AudioOutputFormat.M4A, 128)
                convFormatLabel = "M4A (AAC)"
            }
            val convOk = convRes.success && (convRes.outputFile?.length() ?: 0L) > 100L

            val allOk = mergeOk && convOk
            verifiedCapabilities = allOk
            val summary = if (allOk) {
                "Verified ${initRes.version.take(48)} • Merge & $convFormatLabel conversion PASS"
            } else {
                "Merge=${if (mergeOk) "PASS" else "FAIL"}, Convert=${if (convOk) "PASS" else "FAIL"}"
            }
            val detail = buildString {
                appendLine("Binary: ${initRes.binaryPath} (exec=${initRes.binaryExecutable})")
                appendLine("Shared libs: ${initRes.sharedLibDirPath}")
                appendLine("Version: ${initRes.version}")
                appendLine("A/V Merge MP4: ${if (mergeOk) "PASS (${mergedOut.length()} bytes)" else "FAIL: ${mergeRes.errorMessage}"}")
                append("Audio Convert ($convFormatLabel): ${if (convOk) "PASS (${convRes.outputFile?.length() ?: 0} bytes)" else "FAIL: ${convRes.errorMessage}"}")
            }
            logBuffer.log(if (allOk) "INFO" else "ERROR", "FFmpeg", "Self-test result: $summary")
            FfmpegSelfTestResult(
                success = allOk,
                versionLine = initRes.version,
                mergeVerified = mergeOk,
                conversionVerified = convOk,
                summary = summary,
                detail = detail
            )
        } finally {
            runCatching { testDir.deleteRecursively() }
        }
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

    private fun hasExtractedSharedLibs(): Boolean {
        if (!ffmpegSharedLibDir.exists() || !ffmpegSharedLibDir.isDirectory) return false
        val files = ffmpegSharedLibDir.listFiles()?.map { it.name }.orEmpty()
        return files.any { it.startsWith("libavcodec.so") } &&
            files.any { it.startsWith("libavformat.so") } &&
            files.any { it.startsWith("libavutil.so") }
    }

    private fun configureProcessEnvironment(pb: ProcessBuilder) {
        val env = pb.environment()
        env["LD_LIBRARY_PATH"] = buildLibraryPath()
        env["TMPDIR"] = context.cacheDir.absolutePath
        val existingPath = env["PATH"] ?: "/system/bin"
        env["PATH"] = "${nativeLibraryDir.absolutePath}:$existingPath"
    }

    private fun executeVersionCommand(): Pair<Boolean, String> {
        return try {
            val pb = ProcessBuilder(listOf(ffmpegBinary.absolutePath, "-version"))
                .redirectErrorStream(true)
            configureProcessEnvironment(pb)
            val process = pb.start()
            val output = process.inputStream.bufferedReader().readText()
            val finished = process.waitFor(15, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return false to "FFmpeg -version timed out after 15s."
            }
            val exitCode = process.exitValue()
            val firstLine = output.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (exitCode == 0 && firstLine.contains("ffmpeg", ignoreCase = true)) {
                true to firstLine
            } else {
                val errDetail = output.trim().take(320).ifBlank { "Exit code $exitCode with empty output." }
                false to "Exit $exitCode: $errDetail"
            }
        } catch (e: Throwable) {
            false to "Execution error: ${e.message ?: e::class.java.simpleName}"
        }
    }

    private suspend fun runCommand(
        args: List<String>,
        expectedOutput: File,
        timeoutSeconds: Long = 180
    ): FfmpegProcessResult = withContext(Dispatchers.IO) {
        if (!ffmpegBinary.exists()) {
            val msg = "Bundled libffmpeg.so not found in ${nativeLibraryDir.absolutePath}."
            logBuffer.log("ERROR", "FFmpeg", msg)
            return@withContext FfmpegProcessResult(success = false, errorMessage = msg)
        }
        if (!hasExtractedSharedLibs()) {
            ensureInitialized(forceReverify = false)
        }
        try {
            expectedOutput.parentFile?.mkdirs()
            val fullCmd = listOf(ffmpegBinary.absolutePath) + args
            val pb = ProcessBuilder(fullCmd).redirectErrorStream(true)
            configureProcessEnvironment(pb)
            val process = pb.start()
            val output = process.inputStream.bufferedReader().readText()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                val msg = "FFmpeg timed out after ${timeoutSeconds}s."
                logBuffer.log("ERROR", "FFmpeg", msg)
                return@withContext FfmpegProcessResult(
                    success = false,
                    outputLog = output.takeLast(1500),
                    errorMessage = msg
                )
            }
            val exitCode = process.exitValue()
            if (exitCode == 0 && expectedOutput.exists() && expectedOutput.length() > 0L) {
                FfmpegProcessResult(success = true, outputFile = expectedOutput, outputLog = output.takeLast(1500))
            } else {
                val tail = output.lines().filter { it.isNotBlank() }.takeLast(4).joinToString(" | ").take(260)
                val msg = "FFmpeg exited with code $exitCode${if (tail.isNotBlank()) ": $tail" else "."}"
                logBuffer.log("ERROR", "FFmpeg", msg)
                FfmpegProcessResult(
                    success = false,
                    outputLog = output.takeLast(1500),
                    errorMessage = msg
                )
            }
        } catch (e: Exception) {
            val msg = "FFmpeg execution failed: ${e.message ?: e::class.java.simpleName}"
            logBuffer.log("ERROR", "FFmpeg", msg)
            FfmpegProcessResult(success = false, errorMessage = msg)
        }
    }
}
