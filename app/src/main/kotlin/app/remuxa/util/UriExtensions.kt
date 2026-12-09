package app.remuxa.util

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/**
 * Opens [uri] with [mode] on [Dispatchers.IO] and runs [block] with its raw file descriptor,
 * closing the descriptor once [block] completes even across suspension boundaries.
 */
@SuppressLint("Recycle")
suspend fun <T> ContentResolver.withFileDescriptor(
    uri: Uri,
    mode: String,
    block: suspend (fd: Int) -> T,
): T {
    val descriptor = withContext(Dispatchers.IO) { openFileDescriptor(uri, mode) }
        ?: throw FileNotFoundException(uri.toString())
    return descriptor.use { block(it.fd) }
}

/** Resolves a human-readable filename for [uri], falling back to its last path segment or [fallback]. */
suspend fun ContentResolver.resolveDisplayName(uri: Uri, fallback: String): String =
    withContext(Dispatchers.IO) {
        queryDisplayName(uri)?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: fallback
    }

/** Deletes a SAF document without failing if the provider rejects or skips deletion. */
fun ContentResolver.deleteDocumentQuietly(uri: Uri) {
    try {
        DocumentsContract.deleteDocument(this, uri)
    } catch (_: Exception) {}
}

private fun ContentResolver.queryDisplayName(uri: Uri): String? =
    try {
        query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }
