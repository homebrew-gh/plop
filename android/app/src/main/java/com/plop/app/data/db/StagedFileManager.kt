package com.plop.app.data.db

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.plop.app.data.model.Formatters
import com.plop.app.data.model.StagedUploadFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Copies Android `content://` URIs into app-private `filesDir/outbox/<batchId>/` before the
 * Share Sheet closes so `WorkManager` can reliably upload them later even after transient URI
 * read grants expire.
 */
class StagedFileManager(private val context: Context) {
    private val outboxRoot: File
        get() = File(context.filesDir, "outbox").apply { mkdirs() }

    suspend fun stageUris(uris: List<Uri>, batchId: String = UUID.randomUUID().toString()): List<StagedUploadFile> =
        withContext(Dispatchers.IO) {
            val batchDir = File(outboxRoot, batchId).apply { mkdirs() }
            val staged = mutableListOf<StagedUploadFile>()
            for (uri in uris) {
                val info = queryMetadata(uri)
                val rawName = info.name.ifBlank { "shared_${System.currentTimeMillis()}" }
                val safeName = Formatters.sanitizeFilename(rawName)
                val mime = Formatters.inferUploadMime(safeName, context.contentResolver.getType(uri))
                if (info.size > Formatters.MAX_UPLOAD_BYTES) {
                    throw IllegalArgumentException("\"$safeName\" exceeds the 64 MB per-file limit.")
                }
                val dest = uniqueFile(batchDir, safeName)
                var copied = 0L
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not read \"$safeName\".")
                input.use { stream ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = stream.read(buf)
                            if (n <= 0) break
                            copied += n
                            if (copied > Formatters.MAX_UPLOAD_BYTES) {
                                dest.delete()
                                throw IllegalArgumentException("\"$safeName\" exceeds the 64 MB per-file limit.")
                            }
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (copied <= 0L) {
                    dest.delete()
                    throw IllegalArgumentException("Empty file \"$safeName\" cannot be uploaded.")
                }
                staged.add(
                    StagedUploadFile(
                        localPath = dest.absolutePath,
                        name = safeName,
                        mime = mime,
                        bytes = copied,
                    ),
                )
            }
            staged
        }

    suspend fun stageLocalFile(file: File, displayName: String, mime: String?): StagedUploadFile =
        withContext(Dispatchers.IO) {
            val safeName = Formatters.sanitizeFilename(displayName)
            val len = file.length()
            if (len <= 0L) throw IllegalArgumentException("Empty file \"$safeName\" cannot be uploaded.")
            if (len > Formatters.MAX_UPLOAD_BYTES) {
                throw IllegalArgumentException("\"$safeName\" exceeds the 64 MB per-file limit.")
            }
            val batchDir = File(outboxRoot, UUID.randomUUID().toString()).apply { mkdirs() }
            val dest = uniqueFile(batchDir, safeName)
            file.copyTo(dest, overwrite = true)
            StagedUploadFile(
                localPath = dest.absolutePath,
                name = safeName,
                mime = Formatters.inferUploadMime(safeName, mime),
                bytes = len,
            )
        }

    fun cleanupFiles(files: List<StagedUploadFile>) {
        val dirs = mutableSetOf<File>()
        for (f in files) {
            val target = File(f.localPath)
            target.parentFile?.let(dirs::add)
            runCatching { target.delete() }
        }
        for (dir in dirs) {
            if (dir.parentFile == outboxRoot && dir.listFiles().isNullOrEmpty()) {
                runCatching { dir.delete() }
            }
        }
    }

    fun clearAll() {
        runCatching { outboxRoot.deleteRecursively() }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_$n$ext")
            n++
        }
        return candidate
    }

    private data class UriInfo(val name: String, val size: Long)

    private fun queryMetadata(uri: Uri): UriInfo {
        if (uri.scheme == "file") {
            val f = File(uri.path ?: "")
            return UriInfo(f.name, f.length())
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    val name = if (nameIdx >= 0 && !c.isNull(nameIdx)) c.getString(nameIdx) else ""
                    val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else -1L
                    UriInfo(name, size)
                } else UriInfo("", -1L)
            } ?: UriInfo("", -1L)
        }.getOrDefault(UriInfo("", -1L))
    }
}
