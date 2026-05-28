package com.airsaid.toolkit

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android implementation of [FileToolkit].
 */
internal class FileToolkitImpl(
  private val context: Context,
  private val picker: AndroidFilePicker,
) : FileToolkit {

  override suspend fun pickFile(options: FilePickerOptions): PlatformFile? {
    return picker.openFile(options)
  }

  override suspend fun pickFiles(options: FilePickerOptions, maxItems: Int?): List<PlatformFile> {
    return picker.openFiles(options, maxItems)
  }

  override suspend fun pickDirectory(options: DirectoryPickerOptions): PlatformFile? {
    return picker.openDirectory(options)
  }

  override suspend fun createFile(options: FileCreateOptions): PlatformFile? {
    return picker.createFile(options)
  }

  override suspend fun saveImageToGallery(source: ContentSource): SaveFileResult {
    val resolved = when (val result = AndroidContentSourceResolver(context).resolve(source, ContentResolveOptions())) {
      is ContentResolveResult.Success -> result.content
      is ContentResolveResult.Failed -> return SaveFileResult.Failed(
        reason = result.reason.toSaveFileFailureReason(),
        cause = result.cause,
      )
    }
    val mimeType = resolved.resolveImageMimeType()
      ?: return SaveFileResult.Failed(SaveFileFailureReason.INVALID_SOURCE)
    val fileName = buildGalleryImageFileName(resolved.fileNameHint, mimeType)
    return withContext(Dispatchers.IO) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        saveImageToMediaStore(context, resolved.bytes, mimeType, fileName)
      } else {
        saveLegacyImage(context, resolved.bytes, mimeType, fileName)
      }
    }
  }
}

/**
 * Android implementation of [FileToolkitFactory].
 */
internal actual object FileToolkitFactory {

  private var applicationContext: Context? = null

  internal fun initialize(context: Context) {
    val appContext = context.applicationContext
    ActivityLifecycleRegistry.initialize(appContext)
    applicationContext = appContext
  }

  actual fun create(): FileToolkit {
    val context = applicationContext
      ?: throw IllegalStateException(
        "FileToolkitFactory must be initialized with Context on Android. " +
            "Call Toolkit.initialize(context) first."
      )
    val picker = AndroidFilePicker(
      activityProvider = { ActivityLifecycleRegistry.getCurrentActivity() },
      context = context,
    )
    return FileToolkitImpl(context, picker)
  }
}

private fun ContentResolveFailureReason.toSaveFileFailureReason(): SaveFileFailureReason {
  return when (this) {
    ContentResolveFailureReason.INVALID_SOURCE -> SaveFileFailureReason.INVALID_SOURCE
    ContentResolveFailureReason.UNSUPPORTED_SOURCE -> SaveFileFailureReason.UNSUPPORTED_SOURCE
    ContentResolveFailureReason.FILE_NOT_FOUND -> SaveFileFailureReason.FILE_NOT_FOUND
    ContentResolveFailureReason.ACCESS_DENIED -> SaveFileFailureReason.ACCESS_DENIED
    ContentResolveFailureReason.NETWORK_FAILED -> SaveFileFailureReason.NETWORK_FAILED
    ContentResolveFailureReason.TOO_LARGE -> SaveFileFailureReason.TOO_LARGE
    ContentResolveFailureReason.WRITE_FAILED -> SaveFileFailureReason.WRITE_FAILED
  }
}

private fun ResolvedContent.resolveImageMimeType(): String? {
  val fromMime = mimeType?.substringBefore(';')?.trim()?.lowercase()
  if (fromMime != null) {
    return if (fromMime.startsWith("image/")) fromMime else null
  }
  val extension = fileNameHint?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
  return when (extension) {
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "png", null, "" -> "image/png"
    else -> null
  }
}

internal fun buildGalleryImageFileName(
  fileNameHint: String?,
  mimeType: String,
): String {
  val extension = ShareMimeTypes.extensionFrom(mimeType, "png")
  val base = fileNameHint
    ?.trim()
    ?.substringAfterLast('/')
    ?.substringAfterLast('\\')
    ?.substringBeforeLast('.', missingDelimiterValue = "")
    ?.filter { char -> char.isLetterOrDigit() || char == '_' || char == '-' }
    ?.take(80)
    ?.ifBlank { null }
    ?: "image"
  return "$base-${System.currentTimeMillis()}.$extension"
}

private fun saveImageToMediaStore(
  context: Context,
  bytes: ByteArray,
  mimeType: String,
  fileName: String,
): SaveFileResult {
  val resolver = context.contentResolver
  val values = ContentValues().apply {
    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
    put(MediaStore.Images.Media.IS_PENDING, 1)
  }
  val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    ?: return SaveFileResult.Failed(SaveFileFailureReason.WRITE_FAILED)
  var completed = false
  return try {
    resolver.openOutputStream(uri)?.use { output ->
      output.write(bytes)
    } ?: return SaveFileResult.Failed(SaveFileFailureReason.WRITE_FAILED)
    resolver.update(
      uri,
      ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
      null,
      null,
    )
    completed = true
    SaveFileResult.Success(SavedFileRef.Uri(uri.toString()))
  } catch (error: SecurityException) {
    SaveFileResult.Failed(SaveFileFailureReason.ACCESS_DENIED, error)
  } catch (error: IOException) {
    SaveFileResult.Failed(SaveFileFailureReason.WRITE_FAILED, error)
  } catch (error: RuntimeException) {
    SaveFileResult.Failed(SaveFileFailureReason.WRITE_FAILED, error)
  } finally {
    if (!completed) {
      runCatching { resolver.delete(uri, null, null) }
    }
  }
}

private fun saveLegacyImage(
  context: Context,
  bytes: ByteArray,
  mimeType: String,
  fileName: String,
): SaveFileResult {
  return try {
    val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
    if (!directory.exists()) {
      directory.mkdirs()
    }
    val file = File(directory, fileName)
    file.outputStream().use { output ->
      output.write(bytes)
    }
    MediaScannerConnection.scanFile(
      context,
      arrayOf(file.absolutePath),
      arrayOf(mimeType),
      null,
    )
    SaveFileResult.Success(SavedFileRef.FilePath(file.absolutePath))
  } catch (error: SecurityException) {
    SaveFileResult.Failed(SaveFileFailureReason.ACCESS_DENIED, error)
  } catch (error: IOException) {
    SaveFileResult.Failed(SaveFileFailureReason.WRITE_FAILED, error)
  } catch (error: RuntimeException) {
    SaveFileResult.Failed(SaveFileFailureReason.WRITE_FAILED, error)
  }
}
