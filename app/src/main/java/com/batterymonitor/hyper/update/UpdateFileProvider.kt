package com.batterymonitor.hyper.update

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Minimal FileProvider replacement (no AndroidX): exposes only the downloaded
 * update APK from cacheDir/updates to the system package installer through a
 * temporary read grant on a content:// URI.
 */
class UpdateFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = Updater.MIME_APK

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val file = resolve(uri) ?: return null
        if (!file.isFile) return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = arrayOfNulls<Any>(cols.size)
        for (i in cols.indices) {
            row[i] = when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("UpdateFileProvider is read-only")
        val file = resolve(uri) ?: throw FileNotFoundException("Update file not found")
        if (!file.isFile) throw FileNotFoundException("Update file not found")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("UpdateFileProvider is read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("UpdateFileProvider is read-only")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = throw UnsupportedOperationException("UpdateFileProvider is read-only")

    private fun resolve(uri: Uri): File? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment ?: return null
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
        if (!name.endsWith(".apk", ignoreCase = true)) return null
        return try {
            val dir = File(ctx.cacheDir, Updater.UPDATES_DIR).canonicalFile
            val file = File(dir, name).canonicalFile
            if (file.parentFile != dir) null else file
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        fun uriFor(ctx: Context, file: File): Uri = Uri.Builder()
            .scheme("content")
            .authority("${ctx.packageName}.updates")
            .appendPath(file.name)
            .build()
    }
}
