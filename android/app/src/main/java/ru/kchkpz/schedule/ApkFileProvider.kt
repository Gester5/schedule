package ru.kchkpz.schedule

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Безопасный ContentProvider для передачи скачанного APK системному установщику
 * через content:// URI (без подключения внешних библиотек).
 */
class ApkFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun apkFile(): File {
        val ctx = context ?: throw FileNotFoundException("No context")
        return File(File(ctx.cacheDir, "update"), "schedule-chkpz.apk")
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = apkFile()
        if (!f.exists()) throw FileNotFoundException("APK not found")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val f = apkFile()
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> "schedule-chkpz.apk"
                OpenableColumns.SIZE -> if (f.exists()) f.length() else 0L
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
