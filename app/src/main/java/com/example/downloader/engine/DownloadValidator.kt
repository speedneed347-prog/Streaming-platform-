package com.example.downloader.engine

import com.example.downloader.security.DownloadSecurityValidator
import java.io.File

sealed class DownloadValidationOutcome {
    data class Valid(val fileSizeBytes: Long) : DownloadValidationOutcome()
    data class Invalid(val reason: String) : DownloadValidationOutcome()
}

/**
 * Validates downloaded staging files before marking a task COMPLETED or importing into Media Library.
 */
class DownloadValidator(
    private val securityValidator: DownloadSecurityValidator = DownloadSecurityValidator()
) {
    fun validateCompletedFile(
        file: File,
        expectedTotalBytes: Long,
        expectedMimeType: String
    ): DownloadValidationOutcome {
        if (!file.exists() || !file.isFile) {
            return DownloadValidationOutcome.Invalid("Downloaded file is missing on disk.")
        }
        val actualSize = file.length()
        if (actualSize <= 0L) {
            return DownloadValidationOutcome.Invalid("Downloaded file is empty (0 bytes).")
        }
        if (expectedTotalBytes > 0L && actualSize < expectedTotalBytes) {
            return DownloadValidationOutcome.Invalid(
                "Incomplete download: received $actualSize of $expectedTotalBytes bytes."
            )
        }
        val magicError = securityValidator.validateDownloadedFileMagicBytes(file, expectedMimeType)
        if (magicError != null) {
            return DownloadValidationOutcome.Invalid(magicError)
        }
        return DownloadValidationOutcome.Valid(actualSize)
    }
}
