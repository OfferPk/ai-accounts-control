package pk.offer.aiaccounts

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
 * Serves exactly one file — the backup JSON in the app cache — so sharing a
 * backup sends a real file instead of long text that other apps can cut off.
 * Framework only (no AndroidX FileProvider). Read-only, not exported; the
 * receiving app gets a one-time read grant from the share intent.
 */
class BackupFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r" || uri.lastPathSegment != BACKUP_NAME) {
            throw FileNotFoundException("Only the backup file is shared")
        }
        val ctx = context ?: throw FileNotFoundException("No context")
        val file = File(ctx.cacheDir, BACKUP_NAME)
        if (!file.isFile) throw FileNotFoundException("Backup file not ready")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "application/json"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        // Receivers like Drive/Files ask for the name and size first.
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        val file = context?.let { File(it.cacheDir, BACKUP_NAME) }
        if (file != null && file.isFile) {
            cursor.addRow(arrayOf<Any>(BACKUP_NAME, file.length()))
        }
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val BACKUP_NAME = "ai-accounts-control-backup.json"
        const val AUTHORITY = "pk.offer.aiaccounts.backup"
    }
}
