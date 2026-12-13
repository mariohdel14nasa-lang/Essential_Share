package com.sameerasw.medrop.utils

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import com.sameerasw.medrop.R
import com.sameerasw.medrop.domain.model.SharedFileItem
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import java.util.UUID

object FileShareUtils {

    private const val ESSENTIAL_SHARE_DIR = "Essential Share"
    private const val IMPORTED_SHARE_DIR = "shared_imports"
    private const val IMPORT_CLEANUP_GRACE_MS = 10 * 60 * 1000L

    fun resolveFileInfo(context: Context, uri: Uri): SharedFileItem? {
        try {
            val hasPersistableAccess = try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                true
            } catch (_: Exception) {
                false
            }

            var displayName: String? = null
            var sizeBytes = 0L

            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) displayName = cursor.getString(nameIndex)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex)
                    }
                }
            }

            if (displayName.isNullOrBlank()) {
                displayName = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "shared_file"
            }

            if (sizeBytes <= 0L) {
                try {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        if (afd.length > 0L) sizeBytes = afd.length
                    }
                } catch (_: Exception) {}
            }

            val rawMime = context.contentResolver.getType(uri)
            val mimeType = rawMime ?: guessMimeType(displayName)
            val importedUri = if (
                !hasPersistableAccess && uri.scheme == "content" &&
                    uri.authority != "${context.packageName}.fileprovider"
            ) {
                copyToImportedStorage(context, uri, displayName)
                    ?: return null
            } else {
                uri
            }

            return SharedFileItem(
                id = UUID.randomUUID().toString(),
                uriString = importedUri.toString(),
                name = displayName,
                sizeBytes = sizeBytes.coerceAtLeast(0L),
                mimeType = mimeType,
                isSelected = true,
            )
        } catch (_: Exception) {
            return null
        }
    }

    fun extractSharedUris(intent: Intent): List<Uri> {
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(
                intent,
                Intent.EXTRA_STREAM,
                Uri::class.java,
            )?.let(uris::add)
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(
                intent,
                Intent.EXTRA_STREAM,
                Uri::class.java,
            )?.let(uris::addAll)
        }

        val clipData = intent.clipData
        if (clipData != null) {
            for (index in 0 until clipData.itemCount) {
                clipData.getItemAt(index).uri?.let(uris::add)
            }
        }
        return uris.distinctBy(Uri::toString)
    }

    fun createShareChooserIntent(
        context: Context,
        files: List<SharedFileItem>,
        chooserTitle: String,
    ): Intent? {
        if (files.isEmpty()) return null

        val uris = ArrayList(files.map { Uri.parse(it.uriString) })
        val shareIntent = Intent(
            if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE,
        ).apply {
            type = if (uris.size == 1) files.first().mimeType.ifBlank { "*/*" } else "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uris.size == 1) {
                putExtra(Intent.EXTRA_STREAM, uris.first())
            } else {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            clipData = ClipData.newUri(context.contentResolver, files.first().name, uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
        }
        return Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun cleanupImportedFiles(context: Context, retainedUris: Set<String>) {
        val directory = File(context.filesDir, IMPORTED_SHARE_DIR)
        val staleBefore = System.currentTimeMillis() - IMPORT_CLEANUP_GRACE_MS
        directory.listFiles()?.forEach { file ->
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            ).toString()
            if (uri !in retainedUris && file.lastModified() < staleBefore) file.delete()
        }
        if (directory.exists() && directory.list().isNullOrEmpty()) directory.delete()
    }

    private fun copyToImportedStorage(context: Context, source: Uri, displayName: String): Uri? {
        val directory = File(context.filesDir, IMPORTED_SHARE_DIR)
        if (!directory.exists() && !directory.mkdirs()) return null

        val file = File(
            directory,
            "${UUID.randomUUID()}_${sanitizeFileName(displayName).take(100)}",
        )
        return try {
            val input = context.contentResolver.openInputStream(source) ?: return null
            input.use { inputStream ->
                FileOutputStream(file).use { output ->
                    copyStream(inputStream, output, null)
                }
            }
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isBlank()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "pdf" -> "application/pdf"
            "json" -> "application/json"
            "md" -> "text/markdown"
            else -> "application/octet-stream"
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return if (unitIndex == 0) {
            "${bytes} B"
        } else {
            String.format(Locale.getDefault(), "%.1f %s", value, units[unitIndex])
        }
    }

    fun iconForMimeType(mimeType: String, fileName: String = ""): Int {
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        val lowerName = fileName.lowercase(Locale.ROOT)
        return when {
            lowerMime.startsWith("image/") -> R.drawable.rounded_add_photo_alternate_24
            lowerMime.startsWith("video/") -> R.drawable.rounded_movie_24
            lowerMime.startsWith("audio/") -> R.drawable.rounded_music_note_24
            lowerMime.contains("zip") ||
                lowerMime.contains("archive") ||
                lowerMime.contains("compressed") ||
                lowerMime.contains("package-archive") ||
                lowerName.endsWith(".zip") ||
                lowerName.endsWith(".rar") ||
                lowerName.endsWith(".7z") ||
                lowerName.endsWith(".apk") -> R.drawable.rounded_folder_zip_24
            lowerMime.startsWith("text/") ||
                lowerMime.contains("pdf") ||
                lowerMime.contains("document") ||
                lowerMime.contains("msword") ||
                lowerMime.contains("spreadsheet") ||
                lowerMime.contains("presentation") -> R.drawable.rounded_description_24
            else -> R.drawable.rounded_folder_24
        }
    }

    fun isImageFile(mimeType: String, fileName: String = ""): Boolean {
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        val lowerName = fileName.lowercase(Locale.ROOT)
        return lowerMime.startsWith("image/") ||
            lowerName.endsWith(".jpg") ||
            lowerName.endsWith(".jpeg") ||
            lowerName.endsWith(".png") ||
            lowerName.endsWith(".webp") ||
            lowerName.endsWith(".gif")
    }

    fun sanitizeFileName(rawName: String): String {
        val cleaned = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^a-zA-Z0-9._\\- ()]"), "_")
            .trim()
        return cleaned.ifBlank { "essential_file_${System.currentTimeMillis()}" }
    }

    fun saveStreamToDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        inputStream: InputStream,
        onBytesCopied: ((Long) -> Unit)? = null,
    ): Uri? {
        val safeName = sanitizeFileName(fileName)
        val safeMime = mimeType.ifBlank { guessMimeType(safeName) }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, safeMime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$ESSENTIAL_SHARE_DIR")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    copyStream(inputStream, out, onBytesCopied)
                } ?: throw IllegalStateException("Failed to open output stream")

                val publishValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(itemUri, publishValues, null, null)
                itemUri
            } catch (e: Exception) {
                try {
                    resolver.delete(itemUri, null, null)
                } catch (_: Exception) {}
                null
            }
        } else {
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val targetDir = File(baseDir, ESSENTIAL_SHARE_DIR).apply { mkdirs() }
            var targetFile = File(targetDir, safeName)
            var suffix = 1
            val base = safeName.substringBeforeLast('.')
            val ext = safeName.substringAfterLast('.', "")
            while (targetFile.exists()) {
                val candidate = if (ext.isNotEmpty() && base != safeName) {
                    "${base}_$suffix.$ext"
                } else {
                    "${safeName}_$suffix"
                }
                targetFile = File(targetDir, candidate)
                suffix++
            }
            try {
                FileOutputStream(targetFile).use { out ->
                    copyStream(inputStream, out, onBytesCopied)
                }
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun copyStream(
        input: InputStream,
        output: java.io.OutputStream,
        onBytesCopied: ((Long) -> Unit)?,
    ) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            total += read
            onBytesCopied?.invoke(total)
        }
        output.flush()
    }

    fun openFileUri(context: Context, uriString: String, mimeType: String): Boolean {
        return try {
            val uri = Uri.parse(uriString)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.feat_share_open_file)))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getLocalIpAddress(preferUsb: Boolean = false): String? {
        return try {
            val candidates = mutableListOf<Pair<Int, String>>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                if (!intf.isUp || intf.isLoopback) continue
                val name = intf.name.lowercase(Locale.ROOT)
                val isUsbNetwork = name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("eth")
                if (preferUsb && !isUsbNetwork) continue
                val priority = when {
                    preferUsb && isUsbNetwork -> 0
                    name.startsWith("wlan") -> 1
                    name.startsWith("ap") || name.startsWith("swlan") -> 2
                    name.startsWith("eth") -> 3
                    else -> 4
                }
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val hostAddr = addr.hostAddress ?: continue
                        if (!hostAddr.startsWith("169.254.")) {
                            candidates.add(priority to hostAddr)
                        }
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second
        } catch (_: Exception) {
            null
        }
    }
}
