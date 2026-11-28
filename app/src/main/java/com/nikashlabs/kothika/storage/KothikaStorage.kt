package com.nikashlabs.kothika.storage

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.nikashlabs.kothika.data.Entry
import com.nikashlabs.kothika.ui.formatTimestamp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Finished entries live in the shared Documents/Kothika folder, so any file manager can open
 * or back them up. Documents (unlike Recordings) also accepts the text transcripts that will
 * sit beside each recording with the same base name.
 *
 * An entry's stored location is one of:
 * - `content://…` a MediaStore item in Documents/Kothika (Android 10+),
 * - `/storage/…`  an absolute file path in Documents/Kothika (Android 8–9),
 * - `recordings/…` relative to the app's private files: drafts, and the fallback when the
 *   shared folder can't be written.
 */
object KothikaStorage {
    private const val TAG = "KothikaStorage"
    const val FOLDER = "Kothika"
    private val RELATIVE_PATH = "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER"
    private const val MAX_NAME_LENGTH = 100

    /** Where finished entries are saved, for display. Same location [publish] writes to. */
    fun displayPath(): String = File(Environment.getExternalStorageDirectory(), RELATIVE_PATH).absolutePath

    /** Android 8–9 need a permission to write shared folders; 10+ write through MediaStore without one. */
    val needsWritePermission: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    fun canWrite(context: Context): Boolean = !needsWritePermission ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
        PackageManager.PERMISSION_GRANTED

    /** File name (without extension) for an entry finished at [finishedAt]. Transcripts will reuse it. */
    fun baseName(finishedAt: Long): String =
        "Kothika " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date(finishedAt))

    /**
     * File name (without extension) for [entry]: its title, or the finish-time name while it
     * still has the default title. Characters file systems reject become "_".
     */
    fun baseName(entry: Entry): String {
        if (entry.title == formatTimestamp(entry.createdAt)) return baseName(entry.createdAt)
        val clean = entry.title
            .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
            .take(MAX_NAME_LENGTH)
            .trim()
            .trimEnd('.')
        return clean.ifEmpty { baseName(entry.createdAt) }
    }

    /**
     * Renames a shared file to `[baseName].[extension]`, adding " (1)", " (2)"… if the name is
     * taken. Returns the new location (unchanged on Android 10+), or null if it couldn't be
     * renamed, e.g. the file was moved or Kothika was reinstalled and no longer owns it.
     */
    fun rename(context: Context, location: String, baseName: String, extension: String, mimeType: String): String? =
        try {
            when {
                location.startsWith("content://") -> renameInMediaStore(context, Uri.parse(location), baseName, extension)
                location.startsWith("/") -> renameFile(context, File(location), baseName, extension, mimeType)
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not rename $location", e)
            null
        }

    private fun renameInMediaStore(context: Context, uri: Uri, baseName: String, extension: String): String? {
        val resolver = context.contentResolver
        val current = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
        for (name in candidateNames(baseName, extension)) {
            if (name == current) return uri.toString()
            if (nameTaken(context, name)) continue
            // Fails if another app's file (invisible to us) already has the name; try the next one.
            val ok = runCatching {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) > 0
            }.getOrDefault(false)
            if (ok) return uri.toString()
        }
        return null
    }

    private fun nameTaken(context: Context, displayName: String): Boolean =
        context.contentResolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf("$RELATIVE_PATH/", displayName),
            null,
        )?.use { it.count > 0 } ?: false

    private fun renameFile(context: Context, file: File, baseName: String, extension: String, mimeType: String): String? {
        if (!file.exists()) return null
        for (name in candidateNames(baseName, extension)) {
            val dst = File(file.parentFile, name)
            if (dst == file) return file.absolutePath
            if (dst.exists()) continue
            if (!file.renameTo(dst)) return null
            MediaScannerConnection.scanFile(context, arrayOf(file.path, dst.path), arrayOf(mimeType, mimeType), null)
            return dst.absolutePath
        }
        return null
    }

    private fun candidateNames(baseName: String, extension: String) =
        sequenceOf("$baseName.$extension") + (1..99).asSequence().map { "$baseName ($it).$extension" }

    /**
     * Copies [src] into Documents/Kothika as `[baseName].[extension]`.
     * Returns the stored location, or null if the shared folder can't be written.
     */
    fun publish(context: Context, src: File, baseName: String, extension: String, mimeType: String): String? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishToMediaStore(context, src, "$baseName.$extension", mimeType)
            } else {
                publishToFile(context, src, "$baseName.$extension", mimeType)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not save to $RELATIVE_PATH", e)
            null
        }

    /** Saves [text] into Documents/Kothika as `[baseName].txt` (a transcript beside its audio). */
    fun publishText(context: Context, text: String, baseName: String): String? {
        val tmp = File.createTempFile("transcript", ".txt", context.cacheDir)
        return try {
            tmp.writeText(text)
            publish(context, tmp, baseName, extension = "txt", mimeType = "text/plain")
        } finally {
            tmp.delete()
        }
    }

    /** The file's current name without extension, e.g. "Kothika 2026-11-25 21-37-20". Null if gone. */
    fun fileBaseName(context: Context, location: String): String? = when {
        location.startsWith("content://") -> runCatching {
            context.contentResolver.query(
                Uri.parse(location), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()?.substringBeforeLast('.')
        location.startsWith("/") -> File(location).takeIf { it.exists() }?.nameWithoutExtension
        else -> null
    }

    private fun publishToMediaStore(context: Context, src: File, displayName: String, mimeType: String): String? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$RELATIVE_PATH/")
            // Hidden from other apps until fully written.
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: return null
        try {
            resolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri.toString()
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION") // Public directory paths are the API on Android 8–9.
    private fun publishToFile(context: Context, src: File, displayName: String, mimeType: String): String? {
        if (!canWrite(context)) return null
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), FOLDER)
        if (!dir.isDirectory && !dir.mkdirs()) return null
        var dst = File(dir, displayName)
        var n = 1
        while (dst.exists()) dst = File(dir, "${displayName.substringBeforeLast('.')} ($n).${displayName.substringAfterLast('.')}").also { n++ }
        src.copyTo(dst)
        MediaScannerConnection.scanFile(context, arrayOf(dst.path), arrayOf(mimeType), null)
        return dst.absolutePath
    }

    /**
     * Opens Documents/Kothika in the phone's file manager, as a separate app so Kothika stays as it
     * was in the background. Returns false if no file manager can open a folder directly.
     */
    fun openFolder(context: Context): Boolean {
        File(Environment.getExternalStorageDirectory(), RELATIVE_PATH).mkdirs()
        val folder = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:$RELATIVE_PATH",
        )
        val attempts = listOf(
            // Android's own Files app (also present on Samsung, behind My Files).
            Intent(Intent.ACTION_VIEW).setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR),
            // Samsung My Files.
            Intent("samsung.myfiles.intent.action.LAUNCH_MY_FILES")
                .putExtra("samsung.myfiles.intent.extra.START_PATH", displayPath()),
        )
        for (intent in attempts) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                return true
            } catch (e: ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
        }
        return false
    }

    fun isPrivate(location: String): Boolean = !location.startsWith("content://") && !location.startsWith("/")

    fun uri(context: Context, location: String): Uri = when {
        location.startsWith("content://") -> Uri.parse(location)
        location.startsWith("/") -> Uri.fromFile(File(location))
        else -> Uri.fromFile(File(context.filesDir, location))
    }

    /** False if the file was deleted or moved outside Kothika (or is no longer ours to read). */
    fun exists(context: Context, location: String): Boolean = when {
        location.startsWith("content://") -> runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(location), "r")?.use { true } ?: false
        }.getOrDefault(false)
        location.startsWith("/") -> File(location).exists()
        else -> File(context.filesDir, location).exists()
    }

    fun delete(context: Context, location: String) {
        runCatching {
            when {
                location.startsWith("content://") -> context.contentResolver.delete(Uri.parse(location), null, null)
                location.startsWith("/") -> File(location).delete()
                else -> File(context.filesDir, location).delete()
            }
        }.onFailure { Log.w(TAG, "Could not delete $location", it) }
    }
}
