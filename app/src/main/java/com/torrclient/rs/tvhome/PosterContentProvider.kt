package com.torrclient.rs.tvhome

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * Read-only exported ContentProvider serving cached TV Home poster JPEGs from `filesDir/tv_posters/`.
 */
class PosterContentProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? =
        if (validatePosterPathSegments(uri.pathSegments) != null) "image/jpeg" else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (!isReadOnlyMode(mode)) {
            throw SecurityException("PosterContentProvider is read-only")
        }
        val fileName = validatePosterPathSegments(uri.pathSegments)
            ?: throw FileNotFoundException("Invalid poster URI: $uri")
        val ctx = context ?: throw FileNotFoundException("Context unavailable")
        val postersDir = File(ctx.filesDir, POSTERS_DIR_NAME)
        val target = File(postersDir, fileName)
        val canonicalDir = postersDir.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (canonicalTarget.parentFile != canonicalDir || !canonicalTarget.isFile) {
            throw FileNotFoundException("Poster not found: $fileName")
        }
        return ParcelFileDescriptor.open(canonicalTarget, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("PosterContentProvider is read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("PosterContentProvider is read-only")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("PosterContentProvider is read-only")

    companion object {
        const val POSTERS_DIR_NAME = "tv_posters"
    }
}

private val VALID_POSTER_FILE_NAME_REGEX = Regex("^[a-zA-Z0-9_-]+\\.jpg$")

internal fun isReadOnlyMode(mode: String): Boolean = mode == "r"

internal fun validatePosterPathSegments(segments: List<String>?): String? {
    if (segments == null || segments.size != 1) return null
    val name = segments[0]
    if (name.isBlank() || name.contains("..") || name.contains('/') || name.contains('\\')) return null
    return name.takeIf { VALID_POSTER_FILE_NAME_REGEX.matches(it) }
}
