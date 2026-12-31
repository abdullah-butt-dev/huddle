package com.huddle.app.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.huddle.core.model.Attachment
import com.huddle.core.model.LocalFile
import com.huddle.core.port.FileVault
import com.huddle.core.protocol.toHex
import com.huddle.core.rules.FileRules
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface ImportResult {
    data class Ok(val file: LocalFile) : ImportResult
    data object TooLarge : ImportResult
    data object Unsupported : ImportResult
    data object Unreadable : ImportResult
}

/** Owns every shared file. All of them live in private app storage, one folder per message. */
class FileStore(private val context: Context) : FileVault {
    private val root = File(context.filesDir, "shared")

    override fun incomingTarget(roomId: String, messageId: String, safeName: String): File {
        // The message id came from another phone, so it is never used as a path as is.
        val folder = MessageDigest.getInstance("SHA-256").digest(messageId.toByteArray()).copyOf(12).toHex()
        return File(root, "$roomId/$folder/$safeName")
    }

    /** Copies the picked file, because access to the original can disappear at any time. */
    suspend fun import(uri: Uri, roomId: String): ImportResult = withContext(Dispatchers.IO) {
        val name = displayName(uri)
        if (FileRules.mimeFor(name) == null) return@withContext ImportResult.Unsupported
        val folder = File(root, "$roomId/${UUID.randomUUID()}")
        val target = File(folder, name)
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            folder.mkdirs()
            val input = context.contentResolver.openInputStream(uri) ?: return@withContext ImportResult.Unreadable
            input.use { source ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > FileRules.MAX_BYTES) {
                            folder.deleteRecursively()
                            return@withContext ImportResult.TooLarge
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
        } catch (e: IOException) {
            folder.deleteRecursively()
            return@withContext ImportResult.Unreadable
        } catch (e: SecurityException) {
            folder.deleteRecursively()
            return@withContext ImportResult.Unreadable
        }
        if (total == 0L) {
            folder.deleteRecursively()
            return@withContext ImportResult.Unreadable
        }
        ImportResult.Ok(
            LocalFile(target.path, name, FileRules.mimeFor(name).orEmpty(), total, digest.digest().toHex()),
        )
    }

    /** For a picked file that was never sent. */
    suspend fun discard(file: LocalFile) {
        withContext(Dispatchers.IO) { File(file.path).parentFile?.deleteRecursively() }
    }

    suspend fun deleteRooms(roomIds: List<String>) {
        withContext(Dispatchers.IO) { roomIds.forEach { File(root, it).deleteRecursively() } }
    }

    /** Returns false when no installed app can open this type. */
    fun open(activity: Context, attachment: Attachment): Boolean {
        val path = attachment.path ?: return false
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", File(path))
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, attachment.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            activity.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    private fun displayName(uri: Uri): String {
        val shown = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor: Cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        } catch (e: RuntimeException) {
            null
        }
        val name = FileRules.safeName(shown ?: "file")
        if (FileRules.mimeFor(name) != null) return name
        // Some pickers hide the extension. Fall back to the type the provider reports.
        val extension = context.contentResolver.getType(uri)?.let(FileRules::extensionFor) ?: return name
        return "$name.$extension"
    }
}
