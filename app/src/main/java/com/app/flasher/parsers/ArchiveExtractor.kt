package com.app.flasher.parsers

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.github.junrar.Archive
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ExtractionResult(
    val sourceName: String,
    val workspaceDir: File,
    val firmwareFiles: List<File>,
    val skippedFilesCount: Int
)

class ArchiveExtractor(private val context: Context) {

    companion object {
        private val SUPPORTED_FIRMWARE_EXTENSIONS = setOf("vbf", "bin", "phf")
        private val ARCHIVE_EXTENSIONS = setOf("zip", "rar")
        private const val MAX_RECURSION_DEPTH = 4
    }

    suspend fun extractFromUri(uri: Uri): ExtractionResult = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "firmware_package"
        val sessionDir = File(context.cacheDir, "firmware_extract/${System.currentTimeMillis()}").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        val collected = mutableListOf<File>()
        var skipped = 0

        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        context.contentResolver.openInputStream(uri)?.use { rawStream ->
            when (extension) {
                "zip" -> {
                    val tempZip = copyToTempFile(rawStream, sessionDir, displayName)
                    val stats = extractZipFile(tempZip, File(sessionDir, "unzipped"), depth = 0)
                    collected += stats.first
                    skipped += stats.second
                    tempZip.delete()
                }
                "rar" -> {
                    val tempRar = copyToTempFile(rawStream, sessionDir, displayName)
                    val stats = extractRarFile(tempRar, File(sessionDir, "unrared"), depth = 0)
                    collected += stats.first
                    skipped += stats.second
                    tempRar.delete()
                }
                in SUPPORTED_FIRMWARE_EXTENSIONS -> {
                    val target = copyToTempFile(rawStream, sessionDir, displayName)
                    collected += target
                }
                else -> {
                    val buffered = BufferedInputStream(rawStream)
                    buffered.mark(16)
                    val magic = ByteArray(8)
                    val read = buffered.read(magic)
                    buffered.reset()
                    when {
                        read >= 4 && magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte() -> {
                            val tempZip = copyToTempFile(buffered, sessionDir, "$displayName.zip")
                            val stats = extractZipFile(tempZip, File(sessionDir, "unzipped"), depth = 0)
                            collected += stats.first
                            skipped += stats.second
                            tempZip.delete()
                        }
                        read >= 4 && magic[0] == 'R'.code.toByte() && magic[1] == 'a'.code.toByte() &&
                            magic[2] == 'r'.code.toByte() && magic[3] == '!'.code.toByte() -> {
                            val tempRar = copyToTempFile(buffered, sessionDir, "$displayName.rar")
                            val stats = extractRarFile(tempRar, File(sessionDir, "unrared"), depth = 0)
                            collected += stats.first
                            skipped += stats.second
                            tempRar.delete()
                        }
                        else -> {
                            val fallback = copyToTempFile(buffered, sessionDir, displayName)
                            if (looksLikeFirmwareHeader(fallback)) {
                                collected += fallback
                            } else {
                                fallback.delete()
                                skipped++
                            }
                        }
                    }
                }
            }
        } ?: throw IllegalStateException("No se pudo abrir el flujo de entrada para: $displayName")

        val uniqueSorted = collected
            .distinctBy { it.canonicalPath }
            .sortedWith(compareBy({ it.extension.lowercase(Locale.ROOT) }, { it.name.lowercase(Locale.ROOT) }))

        ExtractionResult(
            sourceName = displayName,
            workspaceDir = sessionDir,
            firmwareFiles = uniqueSorted,
            skippedFilesCount = skipped
        )
    }

    private fun extractZipFile(
        zipFile: File,
        destDir: File,
        depth: Int
    ): Pair<List<File>, Int> {
        if (depth > MAX_RECURSION_DEPTH) return emptyList<File>() to 1
        destDir.mkdirs()
        val found = mutableListOf<File>()
        var skipped = 0

        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val safeFile = resolveSafeChild(destDir, entry.name)
                    safeFile.parentFile?.mkdirs()
                    FileOutputStream(safeFile).use { fos ->
                        zis.copyTo(fos)
                    }
                    val ext = safeFile.extension.lowercase(Locale.ROOT)
                    when (ext) {
                        in SUPPORTED_FIRMWARE_EXTENSIONS -> found += safeFile
                        in ARCHIVE_EXTENSIONS -> {
                            val nestedDir = File(safeFile.parentFile, "${safeFile.nameWithoutExtension}_nested")
                            val nested = if (ext == "zip") {
                                extractZipFile(safeFile, nestedDir, depth + 1)
                            } else {
                                extractRarFile(safeFile, nestedDir, depth + 1)
                            }
                            found += nested.first
                            skipped += nested.second
                            safeFile.delete()
                        }
                        else -> {
                            safeFile.delete()
                            skipped++
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return found to skipped
    }

    private fun extractRarFile(
        rarFile: File,
        destDir: File,
        depth: Int
    ): Pair<List<File>, Int> {
        if (depth > MAX_RECURSION_DEPTH) return emptyList<File>() to 1
        destDir.mkdirs()
        val found = mutableListOf<File>()
        var skipped = 0

        Archive(rarFile).use { archive ->
            var header = archive.nextFileHeader()
            while (header != null) {
                if (!header.isDirectory) {
                    val entryName = header.fileName.replace('\\', '/')
                    val safeFile = resolveSafeChild(destDir, entryName)
                    safeFile.parentFile?.mkdirs()
                    FileOutputStream(safeFile).use { fos ->
                        archive.extractFile(header, fos)
                    }
                    val ext = safeFile.extension.lowercase(Locale.ROOT)
                    when (ext) {
                        in SUPPORTED_FIRMWARE_EXTENSIONS -> found += safeFile
                        in ARCHIVE_EXTENSIONS -> {
                            val nestedDir = File(safeFile.parentFile, "${safeFile.nameWithoutExtension}_nested")
                            val nested = if (ext == "zip") {
                                extractZipFile(safeFile, nestedDir, depth + 1)
                            } else {
                                extractRarFile(safeFile, nestedDir, depth + 1)
                            }
                            found += nested.first
                            skipped += nested.second
                            safeFile.delete()
                        }
                        else -> {
                            safeFile.delete()
                            skipped++
                        }
                    }
                }
                header = archive.nextFileHeader()
            }
        }
        return found to skipped
    }

    private fun resolveSafeChild(destDir: File, relativePath: String): File {
        val sanitized = relativePath.replace('\\', '/').trimStart('/')
        val target = File(destDir, sanitized)
        val canonicalDest = destDir.canonicalPath + File.separator
        val canonicalTarget = target.canonicalPath
        if (!canonicalTarget.startsWith(canonicalDest)) {
            throw SecurityException("Entrada de archivo comprimido fuera del directorio permitido: $relativePath")
        }
        return target
    }

    private fun copyToTempFile(input: InputStream, dir: File, fileName: String): File {
        val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\')
            .ifBlank { "firmware_${System.currentTimeMillis()}" }
        val target = resolveSafeChild(dir, cleanName)
        target.parentFile?.mkdirs()
        FileOutputStream(target).use { fos ->
            input.copyTo(fos)
        }
        return target
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.lastPathSegment
        }
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    private fun looksLikeFirmwareHeader(file: File): Boolean {
        if (!file.exists() || file.length() == 0L) return false
        val head = file.inputStream().use {
            val buf = ByteArray(128)
            val n = it.read(buf)
            if (n > 0) String(buf, 0, n, Charsets.ISO_8859_1) else ""
        }
        return head.contains("vbf_version", ignoreCase = true) ||
            head.startsWith(":") ||
            head.startsWith("S0") ||
            head.contains("PHF", ignoreCase = true)
    }
}
