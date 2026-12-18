@file:Suppress("DEPRECATION")

package one.mixin.android.extension

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Base64
import android.util.Size
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.os.EnvironmentCompat
import androidx.exifinterface.media.ExifInterface
import one.mixin.android.Constants.Storage.AUDIO
import one.mixin.android.Constants.Storage.DATA
import one.mixin.android.Constants.Storage.IMAGE
import one.mixin.android.Constants.Storage.VIDEO
import one.mixin.android.MixinApplication
import one.mixin.android.session.Session
import one.mixin.android.util.blurhash.Base83
import one.mixin.android.util.blurhash.BlurHashDecoder
import one.mixin.android.util.blurhash.BlurHashEncoder
import one.mixin.android.util.reportException
import one.mixin.android.widget.gallery.MimeType
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun isAvailable(): Boolean {
    val state = Environment.getExternalStorageState()
    if (Environment.MEDIA_MOUNTED == state || Environment.MEDIA_MOUNTED_READ_ONLY == state) {
        return true
    }
    return false
}

fun hasWritePermission(): Boolean {
    return ContextCompat.checkSelfPermission(
        MixinApplication.appContext,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    ) == PackageManager.PERMISSION_GRANTED
}

fun Context.checkStorageNotLow(
    lowAction: () -> Unit,
    defaultAction: () -> Unit,
) {
    if (isLowDisk()) { // 100MB
        lowAction()
    } else {
        defaultAction()
    }
}

fun Context.isLowDisk(): Boolean {
    return cacheDir.freeSpace < 100 * 1024 * 1024
}

private fun Context.getAppPath(legacy: Boolean = false): File? {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !legacy -> {
            externalMediaDirs.first()
        }
        hasWritePermission() && isAvailable() -> {
            File(
                "${Environment.getExternalStorageDirectory()}${File.separator}Mixin${File.separator}",
            )
        }
        else -> {
            null
        }
    }
}

fun Context.getMediaPath(legacy: Boolean = false): File? {
    val path = getAppPath(legacy) ?: return null
    val identityNumber = Session.getAccount()?.identityNumber ?: return null
    return File("${path.absolutePath}${File.separator}$identityNumber${File.separator}Media")
}

fun Context.getAncientMediaPath(): File? {
    val path = getAppPath() ?: return null
    val f = File("${path.absolutePath}${File.separator}Media")
    if (f.exists()) {
        return f
    }
    return null
}

fun Context.getLegacyBackupPath(
    create: Boolean = false,
    legacy: Boolean = false,
): File? {
    val path = getAppPath(legacy) ?: return null
    val identityNumber = Session.getAccount()?.identityNumber ?: return null
    val f = File("${path.absolutePath}${File.separator}$identityNumber${File.separator}Backup")
    if (create && (!f.exists() || !f.isDirectory)) {
        f.delete()
        f.mkdirs()
    }
    return f
}

fun Context.getOldBackupPath(
    create: Boolean = false,
    legacy: Boolean = false,
): File? {
    val path = getAppPath(legacy) ?: return null
    val identityNumber = Session.getAccount()?.identityNumber ?: return null
    val f = File("${path.absolutePath}${File.separator}Backup${File.separator}$identityNumber")
    if (create && (!f.exists() || !f.isDirectory)) {
        f.delete()
        f.mkdirs()
    }
    return f
}

fun Context.getCacheMediaPath(): File {
    return File("${getBestAvailableCacheRoot().absolutePath}${File.separator}Media${File.separator}")
}

fun getMimeType(
    uri: Uri,
    isImage: Boolean = false,
): String? {
    var type: String? = null
    if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
        type = MixinApplication.get().contentResolver.getType(uri)
    } else {
        val path = uri.getFilePath()
        val extension =
            try {
                MimeTypeMap.getFileExtensionFromUrl(path)
            } catch (e: Exception) {
                null
            }
        if (extension != null) {
            type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        }
        if (isImage && type == null && path != null) {
            type =
                try {
                    val options = BitmapFactory.Options()
                    options.inJustDecodeBounds = true
                    FileInputStream(path).use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                    options.outMimeType
                } catch (e: Exception) {
                    null
                }
        }
    }
    return type
}

fun String.isImageSupport(): Boolean {
    return this.equals(MimeType.GIF.toString(), true) ||
        this.equals(MimeType.JPEG.toString(), true) ||
        this.equals(MimeType.JPG.toString(), true) ||
        this.equals(MimeType.PNG.toString(), true) ||
        this.equals(MimeType.HEIC.toString(), true)
}

fun String.isStickerSupport(): Boolean {
    return this.equals(MimeType.GIF.toString(), true) ||
        this.equals(MimeType.JPEG.toString(), true) ||
        this.equals(MimeType.JPG.toString(), true) ||
        this.equals(MimeType.WEBP.toString(), true) ||
        this.equals(MimeType.PNG.toString(), true)
}

fun getImageSize(file: File): Size {
    val options = BitmapFactory.Options()
    options.inJustDecodeBounds = true
    BitmapFactory.decodeFile(file.absolutePath, options)
    val height = options.outHeight
    val width = options.outWidth
    when (getOrientationFromExif(file.absolutePath)) {
        90, 270 -> {
            return Size(height, width)
        }
    }
    return Size(width, height)
}

fun String.fileExists(): Boolean {
    val path = this.toUri().getFilePath(MixinApplication.appContext) ?: return false
    return File(path).exists()
}

private fun getOrientationFromExif(imagePath: String): Int {
    var orientation = -1
    val exif = ExifInterface(imagePath)
    val exifOrientation =
        exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    when (exifOrientation) {
        ExifInterface.ORIENTATION_ROTATE_270 -> orientation = 270
        ExifInterface.ORIENTATION_ROTATE_180 -> orientation = 180
        ExifInterface.ORIENTATION_ROTATE_90 -> orientation = 90
        ExifInterface.ORIENTATION_NORMAL -> orientation = 0
    }
    return orientation
}

private fun Context.getBestAvailableCacheRoot(): File {
    val roots = ContextCompat.getExternalCacheDirs(this)
    roots.filter { it != null && Environment.MEDIA_MOUNTED == EnvironmentCompat.getStorageState(it) }
        .forEach { return it }
    return this.cacheDir
}

fun File.generateConversationPath(conversationId: String): File {
    return File("$this${File.separator}$conversationId")
}

fun Context.getImagePath(legacy: Boolean = false): File {
    val root = getMediaPath(legacy)
    return File("$root${File.separator}Images")
}

fun Context.getOtherPath(legacy: Boolean = false): File {
    val root = getMediaPath(legacy)
    return File("$root${File.separator}Others")
}

fun Context.getDocumentPath(legacy: Boolean = false): File {
    val root = getMediaPath(legacy)
    return File("$root${File.separator}Files")
}

fun Context.getVideoPath(legacy: Boolean = false): File {
    val root = getMediaPath(legacy)
    return File("$root${File.separator}Videos")
}

fun Context.getAudioPath(legacy: Boolean = false): File {
    val root = getMediaPath(legacy)
    return File("${root}${File.separator}Audios")
}

fun Context.getTranscriptFile(
    name: String,
    type: String,
    legacy: Boolean = false,
): File {
    return getTranscriptDirPath(legacy).newTempFile(
        name,
        type,
        true,
    )
}

fun Context.getTranscriptDirPath(legacy: Boolean = false): File {
    val root = getMediaPath(legacy)
    return File("$root${File.separator}Transcripts${File.separator}")
}

fun Context.getStorageTypePath(type: String): File? {
    val root = getMediaPath() ?: return null
    val name =
        when (type) {
            IMAGE -> "Images"
            VIDEO -> "Videos"
            AUDIO -> "Audios"
            DATA -> "Files"
            else -> return null
        }
    return File(root, name)
}

class FileStats(val count: Int, val size: Long)

// Single in-process walk with one stat per file; avoids spawning du for every directory.
fun File.fileStats(): FileStats {
    if (!isDirectory) return FileStats(0, 0L)
    var count = 0
    var size = 0L
    Files.walkFileTree(
        toPath(),
        object : SimpleFileVisitor<Path>() {
            override fun visitFile(
                file: Path,
                attrs: BasicFileAttributes,
            ): FileVisitResult {
                if (attrs.isRegularFile) {
                    count++
                    size += attrs.size()
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(
                file: Path,
                exc: IOException,
            ): FileVisitResult = FileVisitResult.CONTINUE

            override fun postVisitDirectory(
                dir: Path,
                exc: IOException?,
            ): FileVisitResult = FileVisitResult.CONTINUE
        },
    )
    return FileStats(count, size)
}

fun Context.getPublicPicturePath(): File {
    return File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Mixin")
}

fun Context.getPublicDownloadPath(): File {
    return File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Mixin")
}

fun Context.getPublicMusicPath(): File {
    return File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Mixin")
}

fun Context.getPublicDocumentPath(): File {
    return File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Mixin")
}

fun Context.getImageCachePath(): File {
    val root = getBestAvailableCacheRoot()
    return File("$root${File.separator}Images")
}

fun Context.getGroupAvatarPath(
    name: String,
    create: Boolean = true,
): File {
    val root = getBestAvailableCacheRoot()
    val file = File("$root${File.separator}$name.png")
    if (create && !file.exists()) {
        file.createNewFile()
    }
    return file
}

fun Context.getWallpaperFile(): File {
    val root = getBestAvailableCacheRoot()
    return File("$root${File.separator}wallpaper.jpge")
}

fun File.createNoMediaDir() {
    val no = File(this, ".nomedia")
    if (!exists()) {
        mkdirs()
    }
    if (!no.exists()) {
        try {
            no.createNewFile()
        } catch (e: IOException) {
            Timber.e(e)
        }
    }
}

fun File.createImageTemp(
    conversationId: String,
    messageId: String,
    type: String? = null,
    noMedia: Boolean = true,
): File {
    val conversationPath = generateConversationPath(conversationId)
    return conversationPath.newTempFile(messageId, type ?: ".jpg", noMedia)
}

fun File.createImageTemp(noMedia: Boolean = true): File {
    val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    return newTempFile("IMAGE_$time", ".jpg", noMedia)
}

fun File.createImagePngTemp(noMedia: Boolean = true): File {
    val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    return newTempFile("IMAGE_$time", ".png", noMedia)
}

fun File.createPostTemp(
    prefix: String? = null,
    type: String? = null,
): File {
    val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    return if (prefix != null) {
        newTempFile("${prefix}_POST_$time", type ?: ".md", false)
    } else {
        newTempFile("POST_$time", type ?: ".md", false)
    }
}

fun File.createPdfTemp(prefix: String? = null): File {
    val time = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
    return if (prefix != null) {
        newTempFile("${prefix}_POST_$time", ".pdf", false)
    } else {
        newTempFile("POST_$time", ".pdf", false)
    }
}

fun File.createGifTemp(
    conversationId: String,
    messageId: String,
    noMedia: Boolean = true,
): File {
    val path = generateConversationPath(conversationId)
    return path.newTempFile(messageId, ".gif", noMedia)
}

fun File.createGifTemp(noMedia: Boolean = true): File {
    val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    return newTempFile(time, ".gif", noMedia)
}

fun File.createPngTemp(noMedia: Boolean = true): File {
    val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    return newTempFile("IMAGE_$time", ".png", noMedia)
}

fun File.createWebpTemp(noMedia: Boolean = true): File {
    val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    return newTempFile("IMAGE_$time", ".webp", noMedia)
}

fun File.createWebpTemp(
    conversationId: String,
    messageId: String,
    noMedia: Boolean = true,
): File {
    val path = generateConversationPath(conversationId)
    return path.newTempFile(messageId, ".webp", noMedia)
}

fun File.createEmptyTemp(
    conversationId: String,
    messageId: String,
    noMedia: Boolean = true,
): File {
    val path = generateConversationPath(conversationId)
    return path.newTempFile(messageId, "", noMedia)
}

fun File.createDocumentTemp(
    conversationId: String,
    messageId: String,
    type: String?,
    noMedia: Boolean = true,
): File {
    val path = generateConversationPath(conversationId)
    return path.newTempFile(
        messageId,
        if (type == null) {
            ""
        } else {
            ".$type"
        },
        noMedia,
    )
}

private fun File.createDocumentFile(
    noMedia: Boolean = true,
    name: String? = null,
    extensionName: String? = null,
): File {
    val defaultName = "FILE_${
        SimpleDateFormat(
            "yyyyMMdd_HHmmss_SSS",
            Locale.US,
        ).format(Date())
    }${
        if (extensionName == null) {
            ""
        } else {
            ".$extensionName"
        }
    }"
    val fileName = name?.toValidFileName() ?: defaultName
    if (!this.exists()) {
        this.mkdirs()
    }
    if (noMedia) {
        createNoMediaDir()
    }
    return File(this, fileName)
}

fun File.createVideoTemp(
    conversationId: String,
    messageId: String,
    type: String,
    noMedia: Boolean = true,
): File {
    val path = generateConversationPath(conversationId)
    return path.newTempFile(messageId, ".$type", noMedia)
}

fun File.createVideoTemp(
    type: String,
    noMedia: Boolean = true,
): File {
    val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    return newTempFile("VIDEO_$time", ".$type", noMedia)
}

fun File.createAudioTemp(
    conversationId: String,
    messageId: String,
    type: String,
    noMedia: Boolean = true,
): File {
    val path = generateConversationPath(conversationId)
    return path.newTempFile(messageId, ".$type", noMedia)
}

fun File.createAudioPreviewTemp(conversationId: String): File {
    val path = generateConversationPath(conversationId)
    return path.newTempFile("audio-preview", "", true)
}

fun File.getAudioPreviewTemp(conversationId: String): File {
    val path = generateConversationPath(conversationId)
    return File(path, "audio-preview")
}

fun File.newTempFile(
    name: String,
    type: String,
    noMedia: Boolean,
): File {
    if (!this.exists()) {
        this.mkdirs()
    }
    if (noMedia) {
        createNoMediaDir()
    }
    val parent = canonicalFile
    val file = File(parent, "$name$type").canonicalFile
    require(file.parentFile == parent) { "Invalid file name" }
    return file
}

fun File.processing(to: File) {
    val inStream = FileInputStream(this)
    val outStream = FileOutputStream(to)
    val inChannel = inStream.channel
    inChannel.transferTo(0, inChannel.size(), outStream.channel)
    inStream.close()
    outStream.close()
}

fun String.getFilePath(): String? = Uri.parse(this).getFilePath()

@Deprecated("Don’t get the file path on the URI")
fun Uri.getFilePath(context: Context = MixinApplication.appContext): String? {
    val scheme = this.scheme
    var data: String? = null
    var reportException: Exception? = null
    when (scheme) {
        null -> data = this.toString()
        ContentResolver.SCHEME_FILE -> data = this.path
        ContentResolver.SCHEME_CONTENT -> {
            var cursor: Cursor? = null
            try {
                cursor = context.contentResolver.query(this, arrayOf(MediaStore.Images.Media.DATA), null, null, null)
                if (null != cursor) {
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                        if (index > -1) {
                            data = cursor.getString(index)
                            if (data == null) {
                                data = copyFileUrlWithAuthority(context)
                            }
                        } else if (index == -1) {
                            data = copyFileUrlWithAuthority(context)
                        }
                    }
                } else {
                    data = copyFileUrlWithAuthority(context)
                }
            } catch (e: SecurityException) {
                Timber.w(e)
                reportException = e
            } catch (e: UnsupportedOperationException) {
                cursor = context.contentResolver.query(this, null, null, null, null)
                val name =
                    try {
                        if (cursor != null && cursor.moveToFirst()) {
                            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            cursor.getString(index)
                        } else {
                            null
                        }
                    } catch (e: Exception) {
                        null
                    }
                data = copyFileUrlWithAuthority(context, name)
            } finally {
                cursor?.close()
            }
        }
    }
    if (data == null) {
        if (reportException == null) {
            reportException = IllegalStateException("Uri.getFilePath data == null")
        }
        reportException("Uri.getFilePath uri: $this", reportException)
    }
    return data
}

fun Uri.getFileName(context: Context = MixinApplication.appContext): String {
    try {
        var result: String? = null
        if (scheme.equals(ContentResolver.SCHEME_CONTENT)) {
            var cursor: Cursor? = null
            try {
                cursor = context.contentResolver.query(this, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                cursor?.let { c ->
                    if (c.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        result = c.getString(index)
                    }
                }
            } catch (e: Exception) {
                Timber.e(e)
            } finally {
                cursor?.close()
            }
        }
        if (result == null) {
            val filePath = path.orEmpty()
            val cut = filePath.lastIndexOf('/')
            result = if (cut != -1) filePath.substring(cut + 1) else filePath
        }
        return result.orEmpty()
    } catch (e: java.lang.Exception) {
        Timber.e(e)
    }
    return ""
}

fun Uri.copyFileUrlWithAuthority(
    context: Context,
    name: String? = null,
): String? {
    if (this.authority != null) {
        var input: InputStream? = null
        return try {
            val extensionName = getFileName(context).getExtensionName()
            input = context.contentResolver.openInputStream(this) ?: return null
            val outFile = context.getDocumentPath().createDocumentFile(name = name, extensionName = extensionName)
            outFile.copyFromInputStream(input)
            outFile.absolutePath
        } catch (e: Exception) {
            reportException("Uri.copyFileUrlWithAuthority name: $name", e)
            null
        } finally {
            input?.closeSilently()
        }
    }
    return null
}

fun Uri.getOrCreate(
    context: Context = MixinApplication.appContext,
    name: String,
): String? {
    val file = File(context.getDocumentPath(), name)
    if (!file.exists()) {
        context.contentResolver.openInputStream(this)?.use {
            file.copyFromInputStream(it)
        }
    }
    return file.absolutePath
}

fun File.copyFromInputStream(inputStream: InputStream) {
    inputStream.use { input ->
        this.outputStream().use { output ->
            input.copyTo(output)
        }
    }
}

fun File.deleteOnExists() {
    if (exists()) {
        delete()
    }
}

fun Uri.copyFromInputStream(inputStream: InputStream) {
    inputStream.use { input ->
        MixinApplication.appContext.contentResolver.openOutputStream(this, "w")?.use { output ->
            input.copyTo(output)
        }
    }
}

fun File.copy(destFile: File) {
    if (!destFile.exists()) {
        destFile.createNewFile()
    }
    val src = FileInputStream(this).channel
    val dest = FileOutputStream(destFile).channel
    dest.transferFrom(src, 0, src.size())
    src.closeSilently()
    dest.closeSilently()
}

fun File.moveTo(target: File) {
    if (!exists()) {
        throw FileNotFoundException("$absolutePath does not exist.")
    }
    if (target.exists()) {
        delete()
        return
    }
    val renamed = renameTo(target)
    if (!renamed) {
        throw IOException("Failed to move file $absolutePath to ${target.absolutePath}.")
    }
}

fun File.blurThumbnail(size: Size): Bitmap? {
    var scale = 1
    do {
        if (maxOf(size.width, size.height) / scale > 48) {
            scale++
        } else {
            break
        }
    } while (true)
    return blurThumbnail(size.width / scale, size.height / scale)
}

fun File.encodeBlurHash(): String? {
    return BlurHashEncoder.encode(inputStream())
}

fun String.decodeBlurHash(
    width: Int,
    height: Int,
): Bitmap? {
    return BlurHashDecoder.decode(this, width, height, 1.0)
}

fun File.moveChileFileToDir(
    dir: File,
    eachCallback: ((newFile: File, oldFile: File) -> Unit)? = null,
) {
    if (!dir.exists()) {
        dir.mkdirs()
    }
    if (isDirectory && dir.isDirectory) {
        listFiles()?.forEach { child ->
            if (child.length() > 0 && child.isFile) {
                val newFile = File("${dir.absolutePath}${File.separator}${child.name}")
                child.renameTo(newFile)
                eachCallback?.invoke(newFile, child)
            }
        }
    }
}

fun Bitmap.zoomOut(): Bitmap? {
    var scale = 1
    do {
        if (maxOf(width, height) / scale > 64) {
            scale++
        } else {
            break
        }
    } while (true)
    return Bitmap.createScaledBitmap(this, (width / scale), (height / scale), false)
}

private fun File.blurThumbnail(
    width: Int,
    height: Int,
): Bitmap? {
    try {
        return ThumbnailUtils.extractThumbnail(
            BitmapFactory.decodeFile(this.absolutePath),
            width,
            height,
        ).fastBlur(1f, 10)
    } catch (e: Exception) {
    }
    return null
}

fun Bitmap.bitmap2String(
    mimeType: String = "",
    bitmapQuality: Int = 90,
): String? {
    val stream = ByteArrayOutputStream()
    if (mimeType == MimeType.PNG.toString()) {
        this.compress(Bitmap.CompressFormat.PNG, bitmapQuality, stream)
    } else {
        this.compress(Bitmap.CompressFormat.JPEG, bitmapQuality, stream)
    }
    val data = stream.toByteArray()
    stream.closeSilently()
    return Base64.encodeToString(data, Base64.NO_WRAP)
}

fun ByteArray.encodeBitmap(): Bitmap? {
    return if (this.isEmpty()) {
        null
    } else {
        BitmapFactory.decodeByteArray(this, 0, this.size)
    }
}

fun Bitmap.toDrawable(): Drawable = BitmapDrawable(MixinApplication.appContext.resources, this)

private const val MAX_BLUR_HASH_DIMEN = 20

fun String.toDrawable(
    width: Int,
    height: Int,
): Drawable? {
    return try {
        if (!Base83.isValid(this)) {
            this.decodeBase64().encodeBitmap()?.toDrawable()
        } else {
            BlurHashDecoder.decode(this, minOf(width, MAX_BLUR_HASH_DIMEN), minOf(height, MAX_BLUR_HASH_DIMEN), 1.0)?.toDrawable()
        }
    } catch (e: Exception) {
        null
    }
}

fun String.toBitmap(
    width: Int,
    height: Int,
): Bitmap? {
    return try {
        if (!Base83.isValid(this)) {
            this.decodeBase64().encodeBitmap()
        } else {
            BlurHashDecoder.decode(this, minOf(width, MAX_BLUR_HASH_DIMEN), minOf(height, MAX_BLUR_HASH_DIMEN), 1.0)
        }
    } catch (e: Exception) {
        null
    }
}

fun String.getFileNameNoEx(): String {
    val dot = this.lastIndexOf('.')
    if (dot > -1 && dot < this.length) {
        return this.substring(0, dot)
    }
    return this
}

fun String.getExtensionName(): String? {
    if (this.isNotEmpty()) {
        val dot = this.lastIndexOf('.')
        if (dot > 0 && dot < this.length - 1) {
            return this.substring(dot + 1)
        }
    }
    return null
}

fun Bitmap.fastBlur(
    scale: Float,
    radius: Int,
): Bitmap? {
    var sentBitmap = this

    val width = Math.round(sentBitmap.width * scale)
    val height = Math.round(sentBitmap.height * scale)
    sentBitmap = Bitmap.createScaledBitmap(sentBitmap, width, height, false)

    val bitmap = sentBitmap.copy(sentBitmap.config ?: Bitmap.Config.ARGB_8888, true)

    if (radius < 1) {
        return null
    }

    val w = bitmap.width
    val h = bitmap.height

    val pix = IntArray(w * h)
    bitmap.getPixels(pix, 0, w, 0, 0, w, h)

    val wm = w - 1
    val hm = h - 1
    val wh = w * h
    val div = radius + radius + 1

    val r = IntArray(wh)
    val g = IntArray(wh)
    val b = IntArray(wh)
    var rsum: Int
    var gsum: Int
    var bsum: Int
    var x: Int
    var y: Int
    var i: Int
    var p: Int
    var yp: Int
    var yi: Int
    var yw: Int
    val vmin = IntArray(Math.max(w, h))

    var divsum = div + 1 shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum)
    i = 0
    while (i < 256 * divsum) {
        dv[i] = i / divsum
        i++
    }

    yi = 0
    yw = yi

    val stack = Array(div) { IntArray(3) }
    var stackpointer: Int
    var stackstart: Int
    var sir: IntArray
    var rbs: Int
    val r1 = radius + 1
    var routsum: Int
    var goutsum: Int
    var boutsum: Int
    var rinsum: Int
    var ginsum: Int
    var binsum: Int

    y = 0
    while (y < h) {
        bsum = 0
        gsum = bsum
        rsum = gsum
        boutsum = rsum
        goutsum = boutsum
        routsum = goutsum
        binsum = routsum
        ginsum = binsum
        rinsum = ginsum
        i = -radius
        while (i <= radius) {
            p = pix[yi + Math.min(wm, Math.max(i, 0))]
            sir = stack[i + radius]
            sir[0] = p and 0xff0000 shr 16
            sir[1] = p and 0x00ff00 shr 8
            sir[2] = p and 0x0000ff
            rbs = r1 - Math.abs(i)
            rsum += sir[0] * rbs
            gsum += sir[1] * rbs
            bsum += sir[2] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
            i++
        }
        stackpointer = radius

        x = 0
        while (x < w) {
            r[yi] = dv[rsum]
            g[yi] = dv[gsum]
            b[yi] = dv[bsum]

            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum

            stackstart = stackpointer - radius + div
            sir = stack[stackstart % div]

            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]

            if (y == 0) {
                vmin[x] = Math.min(x + radius + 1, wm)
            }
            p = pix[yw + vmin[x]]

            sir[0] = p and 0xff0000 shr 16
            sir[1] = p and 0x00ff00 shr 8
            sir[2] = p and 0x0000ff

            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]

            rsum += rinsum
            gsum += ginsum
            bsum += binsum

            stackpointer = (stackpointer + 1) % div
            sir = stack[stackpointer % div]

            routsum += sir[0]
            goutsum += sir[1]
            boutsum += sir[2]

            rinsum -= sir[0]
            ginsum -= sir[1]
            binsum -= sir[2]

            yi++
            x++
        }
        yw += w
        y++
    }
    x = 0
    while (x < w) {
        bsum = 0
        gsum = bsum
        rsum = gsum
        boutsum = rsum
        goutsum = boutsum
        routsum = goutsum
        binsum = routsum
        ginsum = binsum
        rinsum = ginsum
        yp = -radius * w
        i = -radius
        while (i <= radius) {
            yi = Math.max(0, yp) + x

            sir = stack[i + radius]

            sir[0] = r[yi]
            sir[1] = g[yi]
            sir[2] = b[yi]

            rbs = r1 - Math.abs(i)

            rsum += r[yi] * rbs
            gsum += g[yi] * rbs
            bsum += b[yi] * rbs

            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }

            if (i < hm) {
                yp += w
            }
            i++
        }
        yi = x
        stackpointer = radius
        y = 0
        while (y < h) {
            // Preserve alpha channel: ( 0xff000000 & pix[yi] )
            pix[yi] = -0x1000000 and pix[yi] or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]

            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum

            stackstart = stackpointer - radius + div
            sir = stack[stackstart % div]

            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]

            if (x == 0) {
                vmin[y] = Math.min(y + r1, hm) * w
            }
            p = x + vmin[y]

            sir[0] = r[p]
            sir[1] = g[p]
            sir[2] = b[p]

            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]

            rsum += rinsum
            gsum += ginsum
            bsum += binsum

            stackpointer = (stackpointer + 1) % div
            sir = stack[stackpointer]

            routsum += sir[0]
            goutsum += sir[1]
            boutsum += sir[2]

            rinsum -= sir[0]
            ginsum -= sir[1]
            binsum -= sir[2]

            yi += w
            y++
        }
        x++
    }

    bitmap.setPixels(pix, 0, w, 0, 0, w, h)

    return bitmap
}

fun File.toByteArray(): ByteArray? {
    var byteArray: ByteArray? = null
    try {
        val inputStream = FileInputStream(this)
        val bos = ByteArrayOutputStream()
        val b = ByteArray(1024 * 8)

        while (inputStream.read(b) != -1) {
            bos.write(b, 0, b.size)
        }

        byteArray = bos.toByteArray()
    } catch (e: IOException) {
        e.printStackTrace()
    }

    return byteArray
}

val MediaPath by lazy {
    MixinApplication.appContext.getMediaPath()?.toUri()?.toString()
}

val oldMediaPath by lazy {
    MixinApplication.appContext.getMediaPath(true)?.toUri()?.toString()
}

val ancientMediaPath by lazy {
    MixinApplication.appContext.getAncientMediaPath()?.toUri()?.toString()
}

/**
 * Compresses [bitmap] as PNG into [file], deleting any partial file if compression or I/O fails.
 */
fun savePngBitmapToFile(file: File, bitmap: Bitmap) {
    try {
        FileOutputStream(file).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw IOException("Failed to compress bitmap")
            }
            out.flush()
        }
    } catch (e: Exception) {
        val _ = runCatching { file.deleteOnExists() }
        throw e
    }
}

private const val SHARE_CACHE_RETENTION_MILLIS = 60 * 60 * 1000L

/**
 * Creates a unique PNG file in `cacheDir/share` (falling back to [cacheDir]) after pruning stale files,
 * and compresses [bitmap] into it, deleting any partial file on failure.
 */
fun Context.savePngBitmapToUniqueCacheFile(
    baseName: String,
    bitmap: Bitmap,
): File {
    val shareDir = File(cacheDir, "share")
    val targetDir = if (shareDir.exists() || shareDir.mkdirs()) {
        val cutoff = System.currentTimeMillis() - SHARE_CACHE_RETENTION_MILLIS
        shareDir.listFiles()?.forEach { existing ->
            if (existing.isFile && existing.lastModified() < cutoff) {
                val _ = runCatching { existing.delete() }
            }
        }
        shareDir
    } else {
        cacheDir
    }
    val sanitized = baseName.toValidFileName().ifBlank { "share" }
    val prefix = if (sanitized.length < 3) "img_${sanitized}_" else "${sanitized}_"
    val file = File.createTempFile(prefix, ".png", targetDir)
    savePngBitmapToFile(file, bitmap)
    return file
}

/**
 * Saves [bitmap] as a PNG into public Downloads (via MediaStore on Q+, or public directory with storage permission),
 * falling back to MediaStore Images, and returns the saved directory path.
 */
fun Context.savePngToPublicDownloads(
    bitmap: Bitmap,
    fileName: String,
): String =
    saveToPublicDownloads(
        fileName = fileName,
        mimeType = "image/png",
        imagesCollectionFallback = true,
        imagesRelativePath = "${Environment.DIRECTORY_PICTURES}${File.separator}Mixin",
        imagesDisplayDirPath = getPublicPicturePath().path,
    ) { out ->
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
            throw IOException("Failed to compress bitmap")
        }
        out.flush()
    }

/**
 * Copies [sourceFile] into public Downloads (via MediaStore on Q+, or public directory with storage permission),
 * returning the saved directory path.
 */
fun Context.saveFileToPublicDownloads(
    sourceFile: File,
    fileName: String,
    mimeType: String = "image/png",
): String =
    saveToPublicDownloads(
        fileName = fileName,
        mimeType = mimeType,
        imagesCollectionFallback = mimeType.startsWith("image/"),
        imagesRelativePath = "${Environment.DIRECTORY_PICTURES}${File.separator}Mixin",
        imagesDisplayDirPath = getPublicPicturePath().path,
    ) { out ->
        FileInputStream(sourceFile).use { input ->
            input.copyTo(out)
        }
        out.flush()
    }

/**
 * Detects PNG, JPEG, GIF or WebP from the leading bytes of an image file,
 * returning the MIME type paired with its file extension, or null when unknown.
 */
fun detectImageType(header: ByteArray): Pair<String, String>? {
    fun matches(
        offset: Int,
        vararg bytes: Int,
    ): Boolean = header.size >= offset + bytes.size && bytes.indices.all { header[offset + it] == bytes[it].toByte() }
    return when {
        matches(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png" to "png"
        matches(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg" to "jpg"
        matches(0, 0x47, 0x49, 0x46, 0x38) -> "image/gif" to "gif"
        matches(0, 0x52, 0x49, 0x46, 0x46) && matches(8, 0x57, 0x45, 0x42, 0x50) -> "image/webp" to "webp"
        else -> null
    }
}

private fun Context.saveToPublicDownloads(
    fileName: String,
    mimeType: String,
    imagesCollectionFallback: Boolean,
    imagesRelativePath: String,
    imagesDisplayDirPath: String,
    writer: (FileOutputStreamCompat) -> Unit,
): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        var lastError: Exception
        try {
            return saveStreamToMediaStore(
                collectionUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                relativePath = "${Environment.DIRECTORY_DOWNLOADS}${File.separator}Mixin",
                displayDirPath = getPublicDownloadPath().path,
                fileName = fileName,
                mimeType = mimeType,
                writer = writer,
            )
        } catch (e: Exception) {
            if (isNoSpaceError(e)) throw e
            lastError = e
            Timber.w(e, "Failed to save %s to MediaStore.Downloads", fileName)
        }
        if (imagesCollectionFallback) {
            try {
                return saveStreamToMediaStore(
                    collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    relativePath = imagesRelativePath,
                    displayDirPath = imagesDisplayDirPath,
                    fileName = fileName,
                    mimeType = mimeType,
                    writer = writer,
                )
            } catch (e: Exception) {
                if (isNoSpaceError(e)) throw e
                lastError = e
                Timber.w(e, "Failed to save %s to MediaStore.Images", fileName)
            }
        }
        throw lastError
    }

    if (!hasWritePermission()) {
        throw IOException("Missing external storage write permission")
    }
    val dir = getPublicDownloadPath()
    if (!dir.exists() && !dir.mkdirs()) {
        throw IOException("Failed to create directory: ${dir.path}")
    }
    val file = File(dir, fileName)
    try {
        FileOutputStream(file).use { out ->
            writer(out)
        }
    } catch (e: Exception) {
        val _ = runCatching { file.deleteOnExists() }
        throw e
    }
    MediaScannerConnection.scanFile(this, arrayOf(file.toString()), null, null)
    return dir.path
}

private typealias FileOutputStreamCompat = java.io.OutputStream

@RequiresApi(Build.VERSION_CODES.Q)
private fun Context.saveStreamToMediaStore(
    collectionUri: Uri,
    relativePath: String,
    displayDirPath: String,
    fileName: String,
    mimeType: String,
    writer: (java.io.OutputStream) -> Unit,
): String {
    val values =
        ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    val resolver = contentResolver
    val uri =
        resolver.insert(collectionUri, values)
            ?: throw IOException("Failed to insert MediaStore entry in $relativePath")
    try {
        val outputStream =
            resolver.openOutputStream(uri)
                ?: throw IOException("Failed to open output stream for $uri")
        outputStream.use(writer)
        val doneValues =
            ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
        val updatedRows = resolver.update(uri, doneValues, null, null)
        if (updatedRows != 1) {
            throw IOException("Failed to finalize MediaStore entry for $uri (updatedRows=$updatedRows)")
        }
        return displayDirPath
    } catch (e: Exception) {
        val _ = runCatching { resolver.delete(uri, null, null) }
        throw e
    }
}

private fun isNoSpaceError(throwable: Throwable): Boolean {
    var current: Throwable? = throwable
    while (current != null) {
        if (current is ErrnoException && current.errno == OsConstants.ENOSPC) {
            return true
        }
        val message = current.message
        if (message != null && (message.contains("ENOSPC", ignoreCase = true) || message.contains("No space left on device", ignoreCase = true))) {
            return true
        }
        current = current.cause
    }
    return false
}
