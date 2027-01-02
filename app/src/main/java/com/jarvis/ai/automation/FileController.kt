package com.jarvis.ai.automation

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.jarvis.ai.gemini.ToolExecutionResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Real file operations within Android's scoped-storage rules.
 *
 * Two zones, both honest:
 *  - **Writable zone** (`resolveWritable`): app-specific storage
 *    (internal + external app dirs) where JARVIS always has full
 *    read/write access, plus the public external storage root ONLY
 *    when the user granted "All files access"
 *    ([Environment.isExternalStorageManager]). Every mutating
 *    operation is confined to this zone by canonical-path checks —
 *    traversal outside it is refused, never silently followed.
 *  - **MediaStore zone** (search): names/paths/sizes of media files via
 *    the public MediaStore API (subject to media permissions). Opening
 *    a found item goes through its content URI, which Android permits
 *    for media the user can see.
 *
 * Destructive/moving operations are gated by ConfirmationGate in
 * JarvisActionEngine before they ever reach this class.
 */
class FileController(private val context: Context) {

    private val appContext: Context get() = context.applicationContext

    // ---------- zones ----------

    private fun writableRoots(): List<File> {
        val roots = mutableListOf<File>()
        fun add(f: File?) {
            if (f != null) roots += f.canonicalFile
        }
        add(appContext.filesDir)
        add(appContext.cacheDir)
        add(appContext.getExternalFilesDir(null))
        add(appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS))
        add(appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS))
        add(appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES))
        add(appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC))
        add(appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES))
        add(appContext.getExternalCacheDir())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            Environment.isExternalStorageManager()
        ) {
            add(Environment.getExternalStorageDirectory())
        }
        return roots.distinctBy { it.path }
    }

    private fun resolveWritable(path: String): File? {
        val candidate = File(path).canonicalFile
        return if (writableRoots().any { isUnderRoot(candidate.path, it.path) }) candidate else null
    }

    private fun defaultDocsDir(): File =
        File(appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: appContext.filesDir, "JARVIS")
            .apply { mkdirs() }

    // ---------- read operations ----------

    fun listFiles(path: String): ToolExecutionResult {
        val dir = if (path.isBlank()) {
            defaultDocsDir()
        } else {
            resolveWritable(path.trim()) ?: return ToolExecutionResult(
                false,
                "That path is outside the storage JARVIS may access. JARVIS works in its own storage " +
                    "folders (and, with All-files access granted, public folders). Nothing was listed."
            )
        }
        if (!dir.exists()) {
            return ToolExecutionResult(false, "Folder not found: ${dir.path}")
        }
        if (!dir.isDirectory) {
            return ToolExecutionResult(true, describeFile(dir))
        }
        val entries = dir.listFiles()?.sortedWith(
            compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() }
        ).orEmpty()
        if (entries.isEmpty()) {
            return ToolExecutionResult(true, "Folder ${dir.path} is empty.")
        }
        val body = entries.take(MAX_LIST).joinToString("\n") { entry ->
            if (entry.isDirectory) "📁 ${entry.name}/" else "📄 ${entry.name} (${sizeLabel(entry.length())})"
        }
        val more = if (entries.size > MAX_LIST) "\n… and ${entries.size - MAX_LIST} more." else ""
        return ToolExecutionResult(true, "Contents of ${dir.path}:\n$body$more")
    }

    fun searchFiles(query: String): ToolExecutionResult {
        val q = query.trim()
        if (q.isBlank()) return ToolExecutionResult(false, "A file name to search for is required.")
        val uri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            // RELATIVE_PATH exists on API 29+; DATA (legacy path) on older ones.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Files.FileColumns.RELATIVE_PATH
            } else {
                MediaStore.Files.FileColumns.DATA
            }
        )
        val results = mutableListOf<String>()
        try {
            appContext.contentResolver.query(
                uri,
                projection,
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("%$q%"),
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val pathIdx = cursor.getColumnIndex(projection.last())
                val sizeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val mimeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
                while (cursor.moveToNext() && results.size < MAX_LIST) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    if (name.isBlank()) continue
                    val where = cursor.getString(pathIdx)?.trim().orEmpty()
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                    val full = if (where.isBlank()) name else where.trimEnd('/') + "/" + name
                    results += "$full (${sizeLabel(size)}${if (mime.isBlank()) "" else ", $mime"})"
                }
            }
        } catch (e: SecurityException) {
            return ToolExecutionResult(
                false,
                "Media/storage permission is not granted, so files cannot be searched. " +
                    "Grant Photos/Videos/Music or Storage in App permissions (or All-files access), then try again."
            )
        } catch (e: Exception) {
            return ToolExecutionResult(false, "File search failed: ${e.message}")
        }
        if (results.isEmpty()) {
            return ToolExecutionResult(false, "No files matched '$q' in media storage.")
        }
        return ToolExecutionResult(
            true,
            "Found ${results.size} file(s) matching '$q':\n" + results.joinToString("\n")
        )
    }

    // ---------- mutating operations (zone-confined) ----------

    fun createFolder(folderName: String, parentPath: String): ToolExecutionResult {
        val name = folderName.trim()
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name == "." || name == "..") {
            return ToolExecutionResult(false, "Invalid folder name: '$folderName'.")
        }
        val parent = if (parentPath.isBlank()) {
            defaultDocsDir()
        } else {
            resolveWritable(parentPath.trim()) ?: return outsideZoneResult()
        }
        if (!parent.exists() && !parent.mkdirs()) {
            return ToolExecutionResult(false, "Parent folder could not be created: ${parent.path}")
        }
        val target = File(parent, name)
        if (target.exists()) {
            return if (target.isDirectory) {
                ToolExecutionResult(true, "Folder already exists: ${target.path}")
            } else {
                ToolExecutionResult(false, "A file with that name already exists: ${target.path}")
            }
        }
        val created = target.mkdirs()
        return if (created && target.isDirectory) {
            ToolExecutionResult(true, "Folder created: ${target.path}")
        } else {
            ToolExecutionResult(false, "Folder could not be created at ${target.path} (storage permission may be missing).")
        }
    }

    fun copyFile(sourcePath: String, destPath: String): ToolExecutionResult {
        val source = resolveWritable(sourcePath.trim()) ?: return outsideZoneResult()
        if (!source.isFile) {
            return ToolExecutionResult(false, "Source is not a readable file in accessible storage: ${source.path}")
        }
        val dest = resolveDest(source, destPath) ?: return outsideZoneResult()
        if (source.canonicalPath == dest.canonicalPath) {
            return ToolExecutionResult(false, "Source and destination are the same file.")
        }
        return try {
            dest.parentFile?.mkdirs()
            copyStream(source, dest)
            if (dest.length() == source.length()) {
                ToolExecutionResult(true, "Copied ${source.name} (${sizeLabel(source.length())}) to ${dest.path}.")
            } else {
                ToolExecutionResult(false, "Copy verification failed: destination size differs from source. Source left untouched.")
            }
        } catch (e: Exception) {
            ToolExecutionResult(false, "Copy failed: ${e.message}")
        }
    }

    fun moveFile(sourcePath: String, destPath: String): ToolExecutionResult {
        val source = resolveWritable(sourcePath.trim()) ?: return outsideZoneResult()
        if (!source.isFile) {
            return ToolExecutionResult(false, "Source is not a readable file in accessible storage: ${source.path}")
        }
        val dest = resolveDest(source, destPath) ?: return outsideZoneResult()
        if (source.canonicalPath == dest.canonicalPath) {
            return ToolExecutionResult(false, "Source and destination are the same file.")
        }
        return try {
            dest.parentFile?.mkdirs()
            copyStream(source, dest)
            if (dest.length() != source.length()) {
                return ToolExecutionResult(false, "Move aborted: copy verification failed, source left untouched.")
            }
            if (source.delete() && dest.isFile && !source.exists()) {
                ToolExecutionResult(true, "Moved ${source.name} to ${dest.path}.")
            } else {
                ToolExecutionResult(false, "Copied to ${dest.path} but the source could not be removed; both copies now exist.")
            }
        } catch (e: Exception) {
            ToolExecutionResult(false, "Move failed: ${e.message}")
        }
    }

    fun renameFile(path: String, newName: String): ToolExecutionResult {
        val target = resolveWritable(path.trim()) ?: return outsideZoneResult()
        val name = newName.trim()
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name == "." || name == "..") {
            return ToolExecutionResult(false, "Invalid new name: '$newName'.")
        }
        if (!target.exists()) {
            return ToolExecutionResult(false, "Nothing exists at ${target.path}.")
        }
        val dest = File(target.parentFile, name)
        if (dest.exists()) {
            return ToolExecutionResult(false, "A file or folder named '$name' already exists there.")
        }
        val renamed = try {
            target.renameTo(dest)
        } catch (_: Exception) {
            false
        }
        if (renamed && dest.exists()) {
            return ToolExecutionResult(true, "Renamed to ${dest.path}.")
        }
        // Cross-filesystem fallback (same volume in practice): copy + delete for files.
        if (target.isFile) {
            return try {
                copyStream(target, dest)
                if (dest.length() == target.length() && target.delete()) {
                    ToolExecutionResult(true, "Renamed to ${dest.path}.")
                } else {
                    ToolExecutionResult(false, "Rename could not be completed safely; original kept.")
                }
            } catch (e: Exception) {
                ToolExecutionResult(false, "Rename failed: ${e.message}")
            }
        }
        return ToolExecutionResult(false, "Rename failed for ${target.path}.")
    }

    fun deleteFile(path: String): ToolExecutionResult {
        val target = resolveWritable(path.trim()) ?: return outsideZoneResult()
        if (!target.exists()) {
            return ToolExecutionResult(false, "Nothing exists at ${target.path}.")
        }
        // Refuse to delete a storage root itself, whatever the caller asked.
        if (writableRoots().any { it.canonicalPath == target.canonicalPath }) {
            return ToolExecutionResult(false, "Refusing to delete a storage root folder.")
        }
        val label = target.path
        return try {
            val removed = if (target.isDirectory) target.deleteRecursively() else target.delete()
            if (removed && !target.exists()) {
                ToolExecutionResult(true, "Deleted: $label")
            } else {
                ToolExecutionResult(false, "Delete did not complete at $label (it may be in use or unfoldered).")
            }
        } catch (e: Exception) {
            ToolExecutionResult(false, "Delete failed at $label: ${e.message}")
        }
    }

    fun openFile(path: String): ToolExecutionResult {
        val raw = path.trim()
        if (raw.isBlank()) return ToolExecutionResult(false, "A file path or name is required.")
        val direct = resolveWritable(raw)
        if (direct != null && direct.isFile) {
            return openViaProvider(direct)
        }
        // MediaStore fallback: treat the argument as a file name/path from search results.
        val nameOnly = File(raw).name
        val uri = MediaStore.Files.getContentUri("external")
        try {
            appContext.contentResolver.query(
                uri,
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MIME_TYPE),
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} = ?",
                arrayOf(nameOnly),
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    val mime = cursor.getString(1)?.takeIf { it.isNotBlank() }
                        ?: mimeForName(nameOnly)
                    val contentUri = ContentUris.withAppendedId(uri, id)
                    return openUri(contentUri, mime)
                }
            }
        } catch (_: Exception) {
            // Fall through to honest failure below.
        }
        return ToolExecutionResult(
            false,
            "Could not open '$raw': not found in accessible storage or media. Use search_files first for the exact name/path."
        )
    }

    // ---------- internals ----------

    private fun resolveDest(source: File, destPath: String): File? {
        val raw = destPath.trim()
        if (raw.isBlank()) return null
        val asFile = File(raw)
        val dest = when {
            asFile.isDirectory -> File(asFile, source.name)
            raw.endsWith("/") -> File(asFile, source.name)
            else -> asFile
        }.canonicalFile
        return if (writableRoots().any { isUnderRoot(dest.path, it.path) }) dest else null
    }

    private fun copyStream(source: File, dest: File) {
        source.inputStream().use { input ->
            dest.outputStream().use { output ->
                input.copyTo(output)
            }
        }
    }

    private fun openViaProvider(file: File): ToolExecutionResult {
        val uri = try {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
        } catch (e: Exception) {
            return ToolExecutionResult(false, "Could not share/open the file safely: ${e.message}")
        }
        return openUri(uri, mimeForName(file.name))
    }

    private fun openUri(uri: Uri, mime: String): ToolExecutionResult {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            appContext.startActivity(intent)
            ToolExecutionResult(true, "Opening $uri.")
        } catch (e: Exception) {
            ToolExecutionResult(false, "No installed app could open that file (${e.message}).")
        }
    }

    private fun describeFile(file: File): String {
        val modified = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.US).format(file.lastModified())
        return "${file.path} — ${if (file.isDirectory) "folder" else sizeLabel(file.length())}, modified $modified"
    }

    private fun mimeForName(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private fun outsideZoneResult(): ToolExecutionResult = ToolExecutionResult(
        false,
        "That path is outside the storage JARVIS may write to. JARVIS writes in its own storage " +
            "folders (Documents/JARVIS under app storage), and in public folders only with " +
            "All-files access granted. Nothing was changed."
    )

    companion object {
        private const val MAX_LIST = 30

        /** True when [childPath] equals [rootPath] or sits underneath it. Pure — unit-tested. */
        fun isUnderRoot(childPath: String, rootPath: String): Boolean {
            val child = childPath.trimEnd('/')
            val root = rootPath.trimEnd('/')
            return child == root || child.startsWith("$root/")
        }

        fun sizeLabel(bytes: Long): String = when {
            bytes < 0 -> "unknown size"
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(Locale.US, bytes / 1_048_576.0)
            else -> "%.2f GB".format(Locale.US, bytes / 1_073_741_824.0)
        }
    }
}
