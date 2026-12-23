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
 * Serves exactly the verified update APK from the app cache so the
 * system installer can install it over the old app (v1.31).
 * Framework only (no AndroidX FileProvider), read-only, not
 * exported; the installer gets a one-time read grant from the
 * install intent. Only a file named like this app's own release
 * APK inside the updates cache folder can ever be served.
 */
class UpdateFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun updateFile(uri: Uri): File {
        val name = uri.lastPathSegment ?: ""
        if (!NAME_PATTERN.matches(name)) {
            throw FileNotFoundException("Only the update APK is served")
        }
        val ctx = context ?: throw FileNotFoundException("No context")
        val file = File(File(ctx.cacheDir, UPDATE_DIR), name)
        if (!file.isFile) throw FileNotFoundException("Update file not ready")
        return file
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw FileNotFoundException("Only reading is allowed")
        }
        return ParcelFileDescriptor.open(
            updateFile(uri), ParcelFileDescriptor.MODE_READ_ONLY
        )
    }

    override fun getType(uri: Uri): String = APK_MIME

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        // The installer asks for the name and size first.
        val cursor = MatrixCursor(
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        )
        try {
            val file = updateFile(uri)
            cursor.addRow(arrayOf<Any>(file.name, file.length()))
        } catch (e: FileNotFoundException) {
            // Empty cursor: nothing ready to install.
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
        const val AUTHORITY = "pk.offer.aiaccounts.update"
        const val UPDATE_DIR = "updates"
        const val APK_MIME = "application/vnd.android.package-archive"
        private val NAME_PATTERN =
            Regex("""ai-accounts-control-v\d+\.\d+(\.\d+)?\.apk""")
    }
}
