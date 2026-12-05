package com.vislupus.omnichat.data.files

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.model.AttachmentKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

data class NewAttachment(
    val kind: AttachmentKind,
    val mimeType: String,
    val fileName: String,
    val relPath: String,
    val sizeBytes: Long,
    val width: Int?,
    val height: Int?,
)

class AttachmentException(val reason: Reason, val detail: String? = null) : Exception(reason.name) {
    enum class Reason { UNREADABLE, TOO_LARGE, UNSUPPORTED_TYPE, LOW_STORAGE }
}

/**
 * Owns every user file in app-private storage:
 *   files/attachments  – images/PDF/text attached to messages (also model-generated images in chat)
 *   files/images       – Image Studio results
 *   cache/camera, cache/share, cache/voice – temporary
 * Database rows store paths relative to filesDir; resolution rejects traversal.
 */
class FileStore(context: Context) {
    private val app = context.applicationContext
    private val filesRoot: File = app.filesDir
    private val attachmentsDir = File(filesRoot, "attachments")
    private val imagesDir = File(filesRoot, "images")
    private val cameraDir = File(app.cacheDir, "camera")
    private val shareDir = File(app.cacheDir, "share")
    private val voiceDir = File(app.cacheDir, "voice")
    val authority = app.packageName + ".files"

    fun resolve(relPath: String): File {
        val f = File(filesRoot, relPath).canonicalFile
        require(f.path.startsWith(filesRoot.canonicalPath + File.separator)) { "Invalid path" }
        return f
    }

    suspend fun delete(relPaths: List<String>) = withContext(Dispatchers.IO) {
        for (p in relPaths) runCatching { resolve(p).delete() }
    }

    // ----------------------------------- Import -----------------------------------

    suspend fun importImage(uri: Uri): NewAttachment = withContext(Dispatchers.IO) {
        val name = displayName(uri) ?: "image"
        importBitmap({ app.contentResolver.openInputStream(uri) ?: throw AttachmentException(AttachmentException.Reason.UNREADABLE) }, name)
    }

    suspend fun importCameraFile(file: File): NewAttachment = withContext(Dispatchers.IO) {
        try {
            importBitmap({ file.inputStream() }, "photo.jpg")
        } finally {
            file.delete()
        }
    }

    suspend fun importDocument(uri: Uri): NewAttachment = withContext(Dispatchers.IO) {
        val resolver = app.contentResolver
        val name = displayName(uri) ?: "file"
        val size = sizeOf(uri)
        val mime = resolver.getType(uri) ?: mimeFromName(name)
        when {
            mime.startsWith("image/") -> importImage(uri)
            mime == "application/pdf" || name.endsWith(".pdf", ignoreCase = true) -> {
                if (size != null && size > AppConfig.MAX_PDF_BYTES) throw AttachmentException(AttachmentException.Reason.TOO_LARGE, name)
                copyLimited(uri, name, "pdf", AttachmentKind.PDF, "application/pdf", AppConfig.MAX_PDF_BYTES)
            }
            isTextLike(mime, name) -> {
                if (size != null && size > AppConfig.MAX_TEXT_FILE_BYTES) throw AttachmentException(AttachmentException.Reason.TOO_LARGE, name)
                copyLimited(uri, name, "txt", AttachmentKind.TEXT, "text/plain", AppConfig.MAX_TEXT_FILE_BYTES)
            }
            else -> throw AttachmentException(AttachmentException.Reason.UNSUPPORTED_TYPE, name)
        }
    }

    /** Stores a model-generated image (chat output) as an attachment. */
    suspend fun saveGeneratedAttachment(bytes: ByteArray, mime: String): NewAttachment = withContext(Dispatchers.IO) {
        val ext = extFor(mime)
        val rel = "attachments/" + UUID.randomUUID() + "." + ext
        val f = resolve(rel)
        ensureDir(attachmentsDir)
        f.writeBytes(bytes)
        val (w, h) = bounds(f)
        NewAttachment(AttachmentKind.IMAGE, mime, "generated.$ext", rel, f.length(), w, h)
    }

    /** Stores an Image Studio result. Returns relative path, width, height. */
    suspend fun saveStudioImage(bytes: ByteArray, mime: String): Triple<String, Int?, Int?> = withContext(Dispatchers.IO) {
        ensureDir(imagesDir)
        val rel = "images/" + UUID.randomUUID() + "." + extFor(mime)
        val f = resolve(rel)
        f.writeBytes(bytes)
        val (w, h) = bounds(f)
        Triple(rel, w, h)
    }

    // ----------------------------------- Export -----------------------------------

    /** Content Uri with a temporary read grant target (used for share sheets). */
    fun shareUri(relPath: String): Uri = FileProvider.getUriForFile(app, authority, resolve(relPath))

    suspend fun copyTo(relPath: String, target: Uri) = withContext(Dispatchers.IO) {
        val out = app.contentResolver.openOutputStream(target, "w") ?: throw IOException("Cannot write")
        out.use { o -> resolve(relPath).inputStream().use { it.copyTo(o) } }
    }

    fun newCameraTarget(): Pair<File, Uri> {
        ensureDir(cameraDir)
        val f = File(cameraDir, "capture-" + UUID.randomUUID() + ".jpg")
        return f to FileProvider.getUriForFile(app, authority, f)
    }

    fun newVoiceFile(): File {
        ensureDir(voiceDir)
        voiceDir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000 }?.forEach { it.delete() }
        return File(voiceDir, "rec-" + UUID.randomUUID() + ".wav")
    }

    /** Copies text to cache/share for sharing a conversation export. */
    fun shareTextFile(name: String, text: String): Uri {
        ensureDir(shareDir)
        val f = File(shareDir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        f.writeText(text)
        return FileProvider.getUriForFile(app, authority, f)
    }

    fun readText(relPath: String): String = resolve(relPath).readText()

    fun usableSpaceBytes(): Long = filesRoot.usableSpace

    // ----------------------------------- Internals ----------------------------------

    private fun importBitmap(open: () -> java.io.InputStream, name: String): NewAttachment {
        if (usableSpaceBytes() < 20L * 1024 * 1024) throw AttachmentException(AttachmentException.Reason.LOW_STORAGE)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) throw AttachmentException(AttachmentException.Reason.UNREADABLE, name)
        val maxEdge = AppConfig.IMAGE_MAX_EDGE_PX
        var sample = 1
        while (boundsOpts.outWidth / (sample * 2) >= maxEdge || boundsOpts.outHeight / (sample * 2) >= maxEdge) sample *= 2
        val decoded = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw AttachmentException(AttachmentException.Reason.UNREADABLE, name)
        val orientation = runCatching { open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        var bmp = rotate(decoded, orientation)
        val longEdge = maxOf(bmp.width, bmp.height)
        if (longEdge > maxEdge) {
            val scale = maxEdge.toFloat() / longEdge
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        val png = bmp.hasAlpha()
        val ext = if (png) "png" else "jpg"
        val mime = if (png) "image/png" else "image/jpeg"
        ensureDir(attachmentsDir)
        val rel = "attachments/" + UUID.randomUUID() + "." + ext
        val target = resolve(rel)
        FileOutputStream(target).use { out ->
            bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, AppConfig.IMAGE_JPEG_QUALITY, out)
        }
        val w = bmp.width
        val h = bmp.height
        bmp.recycle()
        val baseName = name.substringBeforeLast('.').ifBlank { "image" }
        return NewAttachment(AttachmentKind.IMAGE, mime, "$baseName.$ext", rel, target.length(), w, h)
    }

    private fun rotate(src: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            else -> return src
        }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }

    private fun copyLimited(uri: Uri, name: String, defaultExt: String, kind: AttachmentKind, mime: String, limit: Long): NewAttachment {
        ensureDir(attachmentsDir)
        val ext = name.substringAfterLast('.', defaultExt).take(8).lowercase().filter { it.isLetterOrDigit() }.ifEmpty { defaultExt }
        val rel = "attachments/" + UUID.randomUUID() + "." + ext
        val target = resolve(rel)
        val input = app.contentResolver.openInputStream(uri) ?: throw AttachmentException(AttachmentException.Reason.UNREADABLE, name)
        var total = 0L
        try {
            input.use { inp ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limit) throw AttachmentException(AttachmentException.Reason.TOO_LARGE, name)
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        if (kind == AttachmentKind.TEXT && !looksLikeText(target)) {
            target.delete()
            throw AttachmentException(AttachmentException.Reason.UNSUPPORTED_TYPE, name)
        }
        return NewAttachment(kind, mime, name, rel, total, null, null)
    }

    private fun looksLikeText(f: File): Boolean {
        val head = f.inputStream().use { s -> ByteArray(4096).let { b -> val n = s.read(b); if (n <= 0) ByteArray(0) else b.copyOf(n) } }
        return head.none { it == 0.toByte() }
    }

    private fun displayName(uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.lastPathSegment
        return runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun sizeOf(uri: Uri): Long? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    private fun bounds(f: File): Pair<Int?, Int?> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        return (o.outWidth.takeIf { it > 0 }) to (o.outHeight.takeIf { it > 0 })
    }

    private fun ensureDir(d: File) {
        if (!d.isDirectory && !d.mkdirs()) throw IOException("Cannot create ${d.name}")
    }

    companion object {
        private val textExtensions = setOf(
            "txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml", "html", "htm", "css", "js", "ts",
            "kt", "kts", "java", "py", "rb", "go", "rs", "c", "h", "cpp", "hpp", "cs", "swift", "sh", "bat", "ps1",
            "sql", "ini", "toml", "gradle", "properties", "log", "srt", "tex",
        )

        fun isTextLike(mime: String, name: String): Boolean {
            if (mime.startsWith("text/")) return true
            if (mime in setOf("application/json", "application/xml", "application/x-yaml", "application/javascript", "application/x-sh")) return true
            return name.substringAfterLast('.', "").lowercase() in textExtensions
        }

        fun mimeFromName(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }

        fun extFor(mime: String) = when (mime.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
    }
}
