package com.smmehrab.murmur.storage

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Finished murmurs live in the shared Documents/Murmur folder, so any file manager can open
 * or back them up. Documents (unlike Recordings) also accepts the text transcripts that will
 * sit beside each recording with the same base name.
 *
 * An entry's stored location is one of:
 * - `content://…` a MediaStore item in Documents/Murmur (Android 10+),
 * - `/storage/…`  an absolute file path in Documents/Murmur (Android 8–9),
 * - `recordings/…` relative to the app's private files: drafts, and the fallback when the
 *   shared folder can't be written.
 */
object MurmurStorage {
    private const val TAG = "MurmurStorage"
    const val FOLDER = "Murmur"
    private val RELATIVE_PATH = "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER"

    /** Where finished murmurs are saved, for display. Same location [publish] writes to. */
    fun displayPath(): String = File(Environment.getExternalStorageDirectory(), RELATIVE_PATH).absolutePath

    /** Android 8–9 need a permission to write shared folders; 10+ write through MediaStore without one. */
    val needsWritePermission: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    fun canWrite(context: Context): Boolean = !needsWritePermission ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
        PackageManager.PERMISSION_GRANTED

    /** File name (without extension) for a murmur finished at [finishedAt]. Transcripts will reuse it. */
    fun baseName(finishedAt: Long): String =
        "Murmur " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date(finishedAt))

    /**
     * Copies [src] into Documents/Murmur as `[baseName].[extension]`.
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

    fun isPrivate(location: String): Boolean = !location.startsWith("content://") && !location.startsWith("/")

    fun uri(context: Context, location: String): Uri = when {
        location.startsWith("content://") -> Uri.parse(location)
        location.startsWith("/") -> Uri.fromFile(File(location))
        else -> Uri.fromFile(File(context.filesDir, location))
    }

    /** False if the file was deleted or moved outside Murmur (or is no longer ours to read). */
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
