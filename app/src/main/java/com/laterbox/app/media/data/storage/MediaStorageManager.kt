package com.laterbox.app.media.data.storage

import android.content.Context
import android.os.StatFs
import android.webkit.MimeTypeMap
import com.laterbox.app.media.domain.model.MediaType
import java.io.File
import java.io.FileInputStream
import java.io.IOException

data class FinalizedStorageResult(
    val relativePath: String,
    val checksum: String,
    val fileSize: Long,
    val mimeType: String,
    val isDuplicateReused: Boolean
)

class MediaStorageManager(private val context: Context) {

    private val mediaBaseDir: File
        get() = File(context.filesDir, "media").apply { if (!exists()) mkdirs() }

    private val partsBaseDir: File
        get() = File(context.filesDir, "download_parts").apply { if (!exists()) mkdirs() }

    internal val legacyPartsBaseDir: File
        get() = File(context.cacheDir, "media_parts")

    fun getCurrentPartsDir(): File = partsBaseDir

    fun getPartFile(taskId: String): File {
        val target = File(partsBaseDir, "$taskId.part")
        val legacy = File(legacyPartsBaseDir, "$taskId.part")
        if (!target.exists() && legacy.exists() && legacy.isFile) {
            moveFileSafely(legacy, target)
        }
        return target
    }

    fun deletePartFile(taskId: String): Boolean {
        val target = File(partsBaseDir, "$taskId.part")
        val legacy = File(legacyPartsBaseDir, "$taskId.part")
        val a = if (target.exists()) target.delete() else true
        val b = if (legacy.exists()) legacy.delete() else true
        return a && b
    }

    /**
     * Idempotently migrates resumable `.part` files from legacy `cacheDir/media_parts`
     * into `filesDir/download_parts`, skipping any task currently downloading/processing.
     */
    fun migrateLegacyPartFilesIfNeeded(
        activeTaskIds: Set<String> = emptySet(),
        inProgressTaskIds: Set<String> = emptySet()
    ): Int {
        val legacyDir = legacyPartsBaseDir
        if (!legacyDir.exists() || !legacyDir.isDirectory) return 0
        val legacyFiles = legacyDir.listFiles() ?: return 0
        var migrated = 0
        for (file in legacyFiles) {
            if (!file.isFile || !file.name.endsWith(".part")) continue
            val taskId = file.name.removeSuffix(".part")
            if (taskId in inProgressTaskIds) continue
            if (taskId !in activeTaskIds) {
                file.delete()
                continue
            }
            val target = File(partsBaseDir, file.name)
            if (!target.exists() || (file.length() > target.length() && target.length() == 0L)) {
                if (moveFileSafely(file, target)) {
                    migrated++
                }
            } else {
                file.delete()
            }
        }
        if (legacyDir.listFiles().isNullOrEmpty()) {
            legacyDir.delete()
        }
        return migrated
    }

    private fun moveFileSafely(source: File, target: File): Boolean {
        return try {
            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
            if (source.renameTo(target)) {
                true
            } else {
                source.inputStream().use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                source.delete()
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun resolveFile(relativePath: String): File {
        return File(mediaBaseDir, relativePath)
    }

    fun getAvailableStorageBytes(): Long {
        return try {
            val stat = StatFs(context.filesDir.path)
            stat.availableBytes
        } catch (_: Exception) {
            Long.MAX_VALUE
        }
    }

    /**
     * Checks available storage space against estimated bytes + 50 MB safety margin.
     * If estimatedBytes is null, requires at least 50 MB safety margin.
     */
    fun hasSufficientSpace(estimatedBytes: Long?): Boolean {
        val available = getAvailableStorageBytes()
        if (available == Long.MAX_VALUE) return true
        val safetyMargin = 50L * 1024 * 1024 // 50 MB
        val required = (estimatedBytes ?: 0L) + safetyMargin
        return available >= required
    }

    /**
     * Finalizes a completed .part download:
     * 1. Computes SHA-256 of .part
     * 2. Checks if an existing file with the same checksum exists on disk (deduplication)
     * 3. Sniffs MIME type & extension
     * 4. Atomically moves .part into filesDir/media/<type>/<sha256>.<ext>
     */
    fun finalizeDownload(
        taskId: String,
        mediaType: MediaType,
        suggestedExt: String? = null,
        existingDuplicatePath: String? = null
    ): FinalizedStorageResult {
        val partFile = getPartFile(taskId)
        if (!partFile.exists() || partFile.length() == 0L) {
            throw IOException("Part file for task $taskId does not exist or is empty")
        }

        val checksum = ChecksumUtil.calculateSha256(partFile)
        val fileSize = partFile.length()
        val mimeType = sniffMimeType(partFile, suggestedExt, mediaType)

        // Duplicate deduplication check: if caller provided existing path and that file exists
        if (existingDuplicatePath != null) {
            val existingFile = resolveFile(existingDuplicatePath)
            if (existingFile.exists() && existingFile.length() == fileSize) {
                partFile.delete()
                return FinalizedStorageResult(
                    relativePath = existingDuplicatePath,
                    checksum = checksum,
                    fileSize = fileSize,
                    mimeType = mimeType,
                    isDuplicateReused = true
                )
            }
        }

        val ext = resolveExtension(mimeType, suggestedExt, mediaType)
        val typeDir = File(mediaBaseDir, mediaType.name.lowercase()).apply { if (!exists()) mkdirs() }
        val targetFile = File(typeDir, "$checksum.$ext")
        val relativePath = "${mediaType.name.lowercase()}/$checksum.$ext"

        if (targetFile.exists() && targetFile.length() == fileSize) {
            partFile.delete()
            return FinalizedStorageResult(
                relativePath = relativePath,
                checksum = checksum,
                fileSize = fileSize,
                mimeType = mimeType,
                isDuplicateReused = true
            )
        }

        // Move atomically
        val success = partFile.renameTo(targetFile)
        if (!success) {
            // Fallback to copy & delete
            partFile.inputStream().use { input ->
                targetFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            partFile.delete()
        }

        return FinalizedStorageResult(
            relativePath = relativePath,
            checksum = checksum,
            fileSize = fileSize,
            mimeType = mimeType,
            isDuplicateReused = false
        )
    }

    /**
     * Reference-counted physical file deletion:
     * Only deletes the file from disk if no other downloaded_asset row references the same localPath.
     * @param activeRefCount total number of asset rows pointing to this localPath (including the one being deleted)
     * @return true if the physical file was deleted, false if skipped because it is shared
     */
    fun deletePhysicalFileIfUnreferenced(relativePath: String, activeRefCount: Int): Boolean {
        if (activeRefCount <= 1) {
            val file = resolveFile(relativePath)
            if (file.exists()) {
                return file.delete()
            }
        }
        return false
    }

    fun deleteThumbnailFile(thumbnailRelativePath: String?): Boolean {
        if (thumbnailRelativePath.isNullOrBlank()) return false
        val thumbFile = File(context.filesDir, thumbnailRelativePath)
        return if (thumbFile.exists()) thumbFile.delete() else false
    }

    /**
     * Cleans up partial .part files that do not correspond to any active or paused task,
     * never touching tasks currently in progress.
     */
    fun sweepOrphanPartFiles(
        activeTaskIds: Set<String>,
        inProgressTaskIds: Set<String> = emptySet()
    ): Int {
        var deleted = 0
        val protectedIds = activeTaskIds + inProgressTaskIds
        listOf(partsBaseDir, legacyPartsBaseDir).forEach { dir ->
            if (!dir.exists() || !dir.isDirectory) return@forEach
            val files = dir.listFiles() ?: return@forEach
            for (file in files) {
                if (file.isFile && file.name.endsWith(".part")) {
                    val taskId = file.name.removeSuffix(".part")
                    if (taskId !in protectedIds) {
                        if (file.delete()) deleted++
                    }
                }
            }
        }
        return deleted
    }

    fun saveDocumentBytes(
        filename: String,
        mimeType: String,
        bytes: ByteArray
    ): FinalizedStorageResult {
        if (bytes.isEmpty()) {
            throw IOException("Cannot save empty document \"$filename\"")
        }
        val cleanFilename = sanitizeDocumentFilename(filename)
        val ext = cleanFilename.substringAfterLast('.', "").lowercase()
            .takeIf { it.isNotBlank() }
            ?: resolveExtension(mimeType, null, MediaType.DOCUMENT)
        val normalizedMime = when (ext) {
            "md", "markdown" -> "text/markdown"
            "txt" -> "text/plain"
            "pdf" -> "application/pdf"
            else -> mimeType.ifBlank { "application/octet-stream" }
        }
        val baseWithoutExt = cleanFilename.substringBeforeLast('.', cleanFilename).ifBlank { "Laterbox_Document" }
        val typeDir = File(mediaBaseDir, MediaType.DOCUMENT.name.lowercase()).apply {
            if (!exists()) mkdirs()
        }
        val targetFile = resolveUniqueDocumentFile(typeDir, baseWithoutExt, ext)
        val tempFile = File(typeDir, ".${targetFile.name}.${System.nanoTime()}.tmp")
        try {
            tempFile.writeBytes(bytes)
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
        } catch (t: Throwable) {
            try { tempFile.delete() } catch (_: Throwable) {}
            throw t
        }

        val checksum = ChecksumUtil.calculateSha256(targetFile)
        val relativePath = "${MediaType.DOCUMENT.name.lowercase()}/${targetFile.name}"
        return FinalizedStorageResult(
            relativePath = relativePath,
            checksum = checksum,
            fileSize = targetFile.length(),
            mimeType = normalizedMime,
            isDuplicateReused = false
        )
    }

    private fun sanitizeDocumentFilename(raw: String): String {
        val cleaned = raw
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
        return cleaned.ifBlank { "Laterbox_Document" }
    }

    private fun resolveUniqueDocumentFile(dir: File, baseName: String, ext: String): File {
        val safeBase = baseName.take(80).trim().trim('.').ifBlank { "Laterbox_Document" }
        val first = File(dir, "$safeBase.$ext")
        if (!first.exists()) return first
        for (i in 1..100) {
            val candidate = File(dir, "${safeBase}_($i).$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "${safeBase}_${System.currentTimeMillis()}.$ext")
    }

    internal fun resolveExtension(mimeType: String, suggestedExt: String?, mediaType: MediaType? = null): String {
        val cleanSuggested = suggestedExt?.trim()?.removePrefix(".")?.lowercase()
        if (!cleanSuggested.isNullOrBlank() && cleanSuggested.length in 2..5 && !cleanSuggested.contains("[") && !cleanSuggested.contains("/")) {
            return cleanSuggested
        }
        return when (mimeType.lowercase()) {
            "text/markdown" -> "md"
            "text/plain" -> "txt"
            "application/pdf" -> "pdf"
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "video/mp4" -> if (mediaType == MediaType.AUDIO) "m4a" else "mp4"
            "video/webm" -> "webm"
            "audio/webm" -> "webm"
            "audio/ogg" -> "ogg"
            "audio/flac" -> "flac"
            "audio/mp4", "audio/m4a" -> "m4a"
            "audio/mpeg" -> "mp3"
            else -> {
                val fromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
                if (!fromMime.isNullOrBlank()) {
                    fromMime
                } else if (mediaType == MediaType.AUDIO) {
                    "m4a"
                } else if (mediaType == MediaType.DOCUMENT) {
                    "txt"
                } else {
                    "bin"
                }
            }
        }
    }

    fun sniffMimeType(file: File, fallbackExt: String? = null, mediaType: MediaType? = null): String {
        try {
            val header = ByteArray(32)
            val bytesRead = FileInputStream(file).use { it.read(header) }
            if (bytesRead >= 4) {
                // JPEG: FF D8 FF
                if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
                    return "image/jpeg"
                }
                // PNG: 89 50 4E 47
                if (header[0] == 0x89.toByte() && header[1] == 0x50.toByte() && header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()) {
                    return "image/png"
                }
                // GIF: 47 49 46 38
                if (header[0] == 0x47.toByte() && header[1] == 0x49.toByte() && header[2] == 0x46.toByte() && header[3] == 0x38.toByte()) {
                    return "image/gif"
                }
                // PDF: 25 50 44 46 (%PDF)
                if (header[0] == 0x25.toByte() && header[1] == 0x50.toByte() && header[2] == 0x44.toByte() && header[3] == 0x46.toByte()) {
                    return "application/pdf"
                }
                // WEBP: RIFF....WEBP
                if (bytesRead >= 12 &&
                    header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
                    header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() && header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
                ) {
                    return "image/webp"
                }
                // MP4 / M4A: offset 4 ftyp
                if (bytesRead >= 8 &&
                    header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() && header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
                ) {
                    val brand = if (bytesRead >= 12) String(header, 8, 4, Charsets.US_ASCII) else ""
                    return if (brand.startsWith("M4A") || brand.startsWith("m4a") || mediaType == MediaType.AUDIO) "audio/mp4" else "video/mp4"
                }
                // Matroska / WebM: 1A 45 DF A3
                if (header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() && header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()) {
                    return if (mediaType == MediaType.AUDIO) "audio/webm" else "video/webm"
                }
                // MP3: ID3
                if (header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) {
                    return "audio/mpeg"
                }
                // OGG: OggS
                if (header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() && header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()) {
                    return "audio/ogg"
                }
                // FLAC: fLaC
                if (header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() && header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()) {
                    return "audio/flac"
                }
            }
        } catch (_: Exception) {
            // Fall through to extension
        }

        if (mediaType == MediaType.AUDIO) {
            return "audio/mp4"
        }

        if (!fallbackExt.isNullOrBlank() && !fallbackExt.contains("[") && !fallbackExt.contains("/")) {
            val ext = fallbackExt.removePrefix(".").lowercase()
            when (ext) {
                "md", "markdown" -> return "text/markdown"
                "txt" -> return "text/plain"
                "pdf" -> return "application/pdf"
            }
            val fromExt = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            if (!fromExt.isNullOrBlank()) return fromExt
        }

        return "application/octet-stream"
    }
}
