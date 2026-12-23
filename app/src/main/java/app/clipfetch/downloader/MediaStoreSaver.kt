package app.clipfetch.downloader

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class SavedMedia(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val folderLabel: String,
    val sizeBytes: Long,
)

object MediaStoreSaver {

    fun mimeForExtension(ext: String): String = when (ext.lowercase()) {
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        else -> "video/mp4"
    }

    fun sanitizeFileName(rawTitle: String, ext: String): String {
        val cleanExt = ext.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "mp4" }
        val cleanBase = rawTitle
            .replace("\uFF5C", " ")
            .replace("\uFF02", " ")
            .replace("…", " ")
            .replace(Regex("""[<>:"/\\|?*\x00-\x1F]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '·', '-', '_')
            .take(80)
            .trim(' ', '.', '·', '-', '_')
            .ifBlank { "clipfetch-video" }
        return "$cleanBase.$cleanExt"
    }

    fun saveToGallery(context: Context, sourceFile: File, desiredName: String, isAudio: Boolean): SavedMedia {
        val ext = desiredName.substringAfterLast('.', if (isAudio) "mp3" else "mp4")
        val mime = mimeForExtension(ext)
        val size = sourceFile.length()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val subFolder = if (isAudio) "${Environment.DIRECTORY_MUSIC}/ClipFetch" else "${Environment.DIRECTORY_MOVIES}/ClipFetch"
            val collection = if (isAudio) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, desiredName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, subFolder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val itemUri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Could not create media file in storage.")

            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Could not open output stream for saving.")

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
            } catch (t: Throwable) {
                resolver.delete(itemUri, null, null)
                throw t
            }

            val folderLabel = if (isAudio) "Music/ClipFetch" else "Movies/ClipFetch"
            return SavedMedia(itemUri, desiredName, mime, folderLabel, size)
        } else {
            val rootDir = Environment.getExternalStoragePublicDirectory(
                if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
            )
            val targetDir = File(rootDir, "ClipFetch").apply { mkdirs() }
            var dest = File(targetDir, desiredName)
            var counter = 1
            val base = desiredName.substringBeforeLast('.')
            while (dest.exists()) {
                dest = File(targetDir, "$base ($counter).$ext")
                counter++
            }
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(dest).use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(dest.absolutePath),
                arrayOf(mime),
                null
            )
            val folderLabel = if (isAudio) "Music/ClipFetch" else "Movies/ClipFetch"
            return SavedMedia(Uri.fromFile(dest), dest.name, mime, folderLabel, size)
        }
    }
}
