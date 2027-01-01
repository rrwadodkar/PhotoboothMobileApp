package com.photobooth.client.worker

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import javax.inject.Inject
import javax.inject.Singleton

data class SafMediaFile(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val folderAlbumTitle: String,
    val relativePath: String,
    val isVideo: Boolean
)

data class SafScanResult(
    val rootFolderName: String,
    val files: List<SafMediaFile>
)

@Singleton
class SafUsbFolderScanner @Inject constructor() {

    fun scanTree(contentResolver: ContentResolver, treeUri: Uri): SafScanResult {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val rootName = queryRootDisplayName(contentResolver, rootDocUri)
            ?: rootDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { DEFAULT_USB_ALBUM }

        val results = mutableListOf<SafMediaFile>()
        val queue = ArrayDeque<Pair<String, List<String>>>()
        queue.add(rootDocId to emptyList())

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )

        while (queue.isNotEmpty()) {
            val (dirDocId, relSegments) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId)
            runCatching {
                contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                    while (cursor.moveToNext()) {
                        val docId = if (idCol >= 0) cursor.getString(idCol) else continue
                        if (docId.isNullOrBlank()) continue
                        val name = (if (nameCol >= 0) cursor.getString(nameCol) else null)
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() } ?: continue
                        val mime = (if (mimeCol >= 0) cursor.getString(mimeCol) else null).orEmpty()
                        val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) {
                            cursor.getLong(sizeCol).coerceAtLeast(0L)
                        } else {
                            0L
                        }

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (!isIgnoredUsbFolder(name)) {
                                queue.add(docId to (relSegments + name))
                            }
                        } else if (isSupportedUsbMedia(name)) {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            val resolvedSize = if (size > 0L) {
                                size
                            } else {
                                ContentUriRequestBody.querySizeBytes(contentResolver, fileUri).coerceAtLeast(0L)
                            }
                            val resolvedMime = mime.takeIf { it.isNotBlank() }
                                ?: guessMimeFromExtension(name)
                            val ext = name.substringAfterLast('.', "").lowercase()
                            val albumTitle = resolveAlbumTitleFromSegments(rootName, relSegments)
                            val relPath = (relSegments + name).joinToString("/")
                            results += SafMediaFile(
                                uri = fileUri,
                                displayName = name,
                                mimeType = resolvedMime,
                                sizeBytes = resolvedSize,
                                folderAlbumTitle = albumTitle,
                                relativePath = relPath,
                                isVideo = ext in VIDEO_EXTENSIONS
                            )
                        }
                    }
                }
            }
        }

        return SafScanResult(
            rootFolderName = rootName,
            files = results.sortedBy { it.relativePath.lowercase() }
        )
    }

    private fun queryRootDisplayName(contentResolver: ContentResolver, docUri: Uri): String? {
        return runCatching {
            contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() } else null
                } else null
            }
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_USB_ALBUM = "USB Import"

        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif")
        val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp", "avi")
        val SUPPORTED_MEDIA_EXTENSIONS = IMAGE_EXTENSIONS + VIDEO_EXTENSIONS

        private val IGNORED_DIRS = setOf(
            "\$recycle.bin",
            "system volume information",
            "lost+found"
        )

        private val DCIM_WRAPPERS = setOf("dcim", "private", "misc")

        fun isIgnoredUsbFolder(name: String): Boolean {
            val clean = name.trim()
            if (clean.isEmpty()) return true
            if (clean.startsWith(".")) return true
            return clean.lowercase() in IGNORED_DIRS
        }

        fun isSupportedUsbMedia(filename: String): Boolean {
            val ext = filename.substringAfterLast('.', "").lowercase()
            return ext in SUPPORTED_MEDIA_EXTENSIONS
        }

        fun resolveAlbumTitleFromSegments(rootName: String, relSegments: List<String>): String {
            val meaningful = relSegments
                .map { it.trim() }
                .filter { it.isNotEmpty() && it.lowercase() !in DCIM_WRAPPERS }
            if (meaningful.isNotEmpty()) {
                return meaningful.last()
            }
            val cleanRoot = rootName.trim()
            if (cleanRoot.isNotEmpty() && cleanRoot.lowercase() !in DCIM_WRAPPERS && !cleanRoot.equals("usb", ignoreCase = true)) {
                return cleanRoot
            }
            return DEFAULT_USB_ALBUM
        }

        fun guessMimeFromExtension(filename: String): String {
            return when (filename.substringAfterLast('.', "").lowercase()) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "mp4", "m4v" -> "video/mp4"
                "mov" -> "video/quicktime"
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                "3gp" -> "video/3gpp"
                "avi" -> "video/x-msvideo"
                else -> "application/octet-stream"
            }
        }
    }
}
