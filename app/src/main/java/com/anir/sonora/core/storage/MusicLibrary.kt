package dev.sonora.player.core.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/** The device's public Music/Sonora folder. */
class MusicLibrary(private val context: Context) {

    fun publish(source: File, displayName: String): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) publishScoped(source, displayName)
        else publishLegacy(source, displayName)

    private fun publishScoped(source: File, displayName: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "$displayName.mp3")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Sonora")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("Unable to create file in Music/Sonora")
        try {
            resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("Unable to write to Music/Sonora")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    @Suppress("DEPRECATION")
    private fun publishLegacy(source: File, displayName: String): Uri {
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Sonora")
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Unable to create Music/Sonora")
        var target = File(folder, "$displayName.mp3")
        var copy = 1
        while (target.exists()) target = File(folder, "$displayName (${copy++}).mp3")
        source.copyTo(target)
        scan(target)
        return Uri.fromFile(target)
    }

    fun size(uri: Uri): Long? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
    }.getOrNull()?.takeIf { it > 0 }

    fun delete(uri: Uri) {
        runCatching {
            if (uri.scheme == "file") {
                val file = File(uri.path!!)
                if (file.delete()) scan(file)
            } else {
                context.contentResolver.delete(uri, null, null)
            }
        }
    }

    private fun scan(file: File) =
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("audio/mpeg"), null)
}
