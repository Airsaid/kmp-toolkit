package com.airsaid.toolkit

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.write

internal actual object ContentIOFactory {
  private var context: Context? = null

  fun initialize(context: Context) {
    this.context = context
  }

  actual fun create(): ContentIO {
    return AndroidContentIO(
      context ?: throw IllegalStateException("Call Toolkit.initialize(context) first.")
    )
  }
}

private class AndroidContentIO(
  private val context: Context,
) : ContentIO {

  override suspend fun resolve(
    source: ContentSource,
    options: ContentResolveOptions,
  ): ContentReadResult = withContext(Dispatchers.IO) {
    try {
      val spec = openSource(source, options.maxBytes)
      spec.use { opened ->
        val bytes = try {
          opened.source.readByteArrayLimited(options.maxBytes)
        } catch (error: IOException) {
          throw ContentIOException(opened.readFailureReason, error)
        }
        if (bytes.isEmpty()) throw ContentIOException(ContentFailureReason.INVALID_SOURCE)
        ContentReadResult.Success(
          ResolvedContent(
            bytes = bytes,
            mimeType = opened.mimeType,
            fileName = opened.fileName,
          )
        )
      }
    } catch (error: ContentIOException) {
      ContentReadResult.Failed(error.reason, error.cause)
    } catch (error: SecurityException) {
      ContentReadResult.Failed(ContentFailureReason.ACCESS_DENIED, error)
    } catch (error: IOException) {
      ContentReadResult.Failed(ContentFailureReason.ACCESS_DENIED, error)
    } catch (error: IllegalArgumentException) {
      ContentReadResult.Failed(ContentFailureReason.INVALID_SOURCE, error)
    }
  }

  override suspend fun readBytes(
    source: ContentSource,
    options: ContentResolveOptions,
  ): ByteArray {
    return when (val result = resolve(source, options)) {
      is ContentReadResult.Success -> result.content.bytes
      is ContentReadResult.Failed -> throw ContentIOException(result.reason, result.cause)
    }
  }

  override suspend fun readBytesOrNull(
    source: ContentSource,
    options: ContentResolveOptions,
  ): ByteArray? {
    return (resolve(source, options) as? ContentReadResult.Success)?.content?.bytes
  }

  override suspend fun writeCache(
    source: ContentSource,
    options: CacheContentOptions,
  ): ContentWriteResult = withContext(Dispatchers.IO) {
    try {
      val spec = openSource(source, options.maxBytes)
      spec.use { opened ->
        writeCacheFromSource(opened, options)
      }
    } catch (error: ContentIOException) {
      ContentWriteResult.Failed(error.reason, error.cause)
    } catch (error: SecurityException) {
      ContentWriteResult.Failed(ContentFailureReason.ACCESS_DENIED, error)
    } catch (error: IOException) {
      ContentWriteResult.Failed(ContentFailureReason.WRITE_FAILED, error)
    } catch (error: IllegalArgumentException) {
      ContentWriteResult.Failed(ContentFailureReason.INVALID_SOURCE, error)
    }
  }

  override suspend fun writeCache(
    bytes: ByteArray,
    options: CacheContentOptions,
  ): ContentWriteResult {
    return writeCache(ContentSource.Bytes(bytes, options.mimeType, options.fileName), options)
  }

  override suspend fun saveImageToGallery(
    source: ContentSource,
    options: ImageGallerySaveOptions,
  ): ImageGallerySaveResult = withContext(Dispatchers.IO) {
    val galleryResult = saveImageToMediaStore(source, options)
    if (galleryResult !is ImageGallerySaveResult.Failed || !options.fallbackToCache) {
      return@withContext galleryResult
    }
    when (val cache = writeCache(
      source = source,
      options = CacheContentOptions(
        fileName = options.displayName,
        mimeType = options.mimeType,
        maxBytes = options.maxBytes,
      ),
    )) {
      is ContentWriteResult.Success -> ImageGallerySaveResult.Cached(cache, galleryResult.reason)
      is ContentWriteResult.Failed -> galleryResult
    }
  }

  override suspend fun saveImageToGallery(
    bytes: ByteArray,
    options: ImageGallerySaveOptions,
  ): ImageGallerySaveResult {
    return saveImageToGallery(ContentSource.Bytes(bytes, options.mimeType, options.displayName), options)
  }

  private fun writeCacheFromSource(
    opened: OpenedContentSource,
    options: CacheContentOptions,
  ): ContentWriteResult.Success {
    val directory = File(context.cacheDir, options.directoryName.sanitizePathSegment("toolkit_content"))
    if (!directory.exists() && !directory.mkdirs()) {
      throw ContentIOException(ContentFailureReason.WRITE_FAILED)
    }
    val mimeType = options.mimeType ?: opened.mimeType
    val fileName = (options.fileName ?: opened.fileName).sanitizeFileName(mimeType)
    val target = File(directory, "${UUID.randomUUID()}_$fileName")
    val bytesWritten = try {
      target.outputStream().use { output ->
        output.asSink().use { sink ->
          opened.source.copyTo(sink, options.maxBytes)
        }
      }
    } catch (error: Throwable) {
      target.delete()
      throw error
    }
    val uri = FileProvider.getUriForFile(
      context,
      "${context.packageName}.toolkit-clipboard",
      target,
    )
    val platformFile = uri.toPlatformFile(context)
    return ContentWriteResult.Success(
      file = platformFile,
      source = ContentSource.File(platformFile, mimeType, fileName),
      mimeType = mimeType,
      fileName = fileName,
      bytesWritten = bytesWritten,
    )
  }

  private suspend fun saveImageToMediaStore(
    source: ContentSource,
    options: ImageGallerySaveOptions,
  ): ImageGallerySaveResult {
    if (options.displayName.isBlank() || options.mimeType.isBlank()) {
      return ImageGallerySaveResult.Failed(ContentFailureReason.INVALID_SOURCE)
    }
    val resolver = context.contentResolver
    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
      MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }
    val displayName = options.displayName.sanitizeFileName(options.mimeType)
    val values = ContentValues().apply {
      put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
      put(MediaStore.Images.Media.MIME_TYPE, options.mimeType)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        put(MediaStore.Images.Media.RELATIVE_PATH, options.relativePicturesPath())
        put(MediaStore.Images.Media.IS_PENDING, 1)
      }
    }
    var itemUri: Uri? = null
    return try {
      val spec = openSource(source, options.maxBytes)
      spec.use { opened ->
        itemUri = resolver.insert(collection, values)
          ?: throw ContentIOException(ContentFailureReason.WRITE_FAILED)
        val output = resolver.openOutputStream(itemUri!!)
          ?: throw ContentIOException(ContentFailureReason.WRITE_FAILED)
        output.asSink().use { sink ->
          opened.source.copyTo(sink, options.maxBytes)
        }
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(itemUri!!, values, null, null)
      }
      ImageGallerySaveResult.Saved(
        platformUri = itemUri.toString(),
        assetIdentifier = null,
        displayName = displayName,
        mimeType = options.mimeType,
      )
    } catch (error: ContentIOException) {
      itemUri?.let { runCatching { resolver.delete(it, null, null) } }
      ImageGallerySaveResult.Failed(error.reason, error.cause)
    } catch (error: SecurityException) {
      itemUri?.let { runCatching { resolver.delete(it, null, null) } }
      ImageGallerySaveResult.Failed(ContentFailureReason.ACCESS_DENIED, error)
    } catch (error: IOException) {
      itemUri?.let { runCatching { resolver.delete(it, null, null) } }
      ImageGallerySaveResult.Failed(ContentFailureReason.WRITE_FAILED, error)
    } catch (error: IllegalArgumentException) {
      itemUri?.let { runCatching { resolver.delete(it, null, null) } }
      ImageGallerySaveResult.Failed(ContentFailureReason.INVALID_SOURCE, error)
    }
  }

  private suspend fun openSource(
    source: ContentSource,
    maxBytes: Long,
  ): OpenedContentSource {
    if (maxBytes < 0) throw ContentIOException(ContentFailureReason.INVALID_SOURCE)
    return when (source) {
      is ContentSource.Bytes -> {
        if (source.bytes.isEmpty()) throw ContentIOException(ContentFailureReason.INVALID_SOURCE)
        if (source.bytes.size.toLong() > maxBytes) throw ContentIOException(ContentFailureReason.TOO_LARGE)
        val buffer = Buffer()
        buffer.write(source.bytes)
        OpenedContentSource(buffer, source.mimeType, source.fileName)
      }
      is ContentSource.File -> {
        val file = source.file
        if (!file.exists() || file.isDirectory()) throw ContentIOException(ContentFailureReason.NOT_FOUND)
        val size = file.size()
        if (size != null && size > maxBytes) throw ContentIOException(ContentFailureReason.TOO_LARGE)
        OpenedContentSource(
          source = file.source(),
          mimeType = source.mimeType ?: file.mimeType(),
          fileName = source.fileName ?: file.name,
        )
      }
      is ContentSource.Url -> openUrlSource(source, maxBytes)
    }
  }

  private fun openUrlSource(
    source: ContentSource.Url,
    maxBytes: Long,
  ): OpenedContentSource {
    val rawUrl = source.url.trim()
    if (rawUrl.isEmpty()) throw ContentIOException(ContentFailureReason.INVALID_SOURCE)
    val url = try {
      URL(rawUrl)
    } catch (error: MalformedURLException) {
      throw ContentIOException(ContentFailureReason.INVALID_SOURCE, error)
    }
    if (url.protocol != "http" && url.protocol != "https") {
      throw ContentIOException(ContentFailureReason.UNSUPPORTED_SOURCE)
    }
    val connection = try {
      (url.openConnection() as HttpURLConnection).apply {
        connectTimeout = URL_CONNECT_TIMEOUT_MILLIS
        readTimeout = URL_READ_TIMEOUT_MILLIS
        instanceFollowRedirects = true
      }
    } catch (error: IOException) {
      throw ContentIOException(ContentFailureReason.NETWORK_FAILED, error)
    }
    try {
      val status = connection.responseCode
      if (status !in 200..299) throw ContentIOException(ContentFailureReason.NETWORK_FAILED)
      val declaredLength = connection.contentLengthLong
      if (declaredLength > maxBytes) throw ContentIOException(ContentFailureReason.TOO_LARGE)
      val input = connection.inputStream
      return OpenedContentSource(
        source = input.asSource(),
        mimeType = source.mimeType ?: connection.contentType?.substringBefore(';'),
        fileName = source.fileName ?: rawUrl.substringBefore('?').substringAfterLast('/').takeIf { it.isNotBlank() },
        readFailureReason = ContentFailureReason.NETWORK_FAILED,
        close = { connection.disconnect() },
      )
    } catch (error: ContentIOException) {
      connection.disconnect()
      throw error
    } catch (error: IOException) {
      connection.disconnect()
      throw ContentIOException(ContentFailureReason.NETWORK_FAILED, error)
    }
  }
}

private class OpenedContentSource(
  val source: RawSource,
  val mimeType: String?,
  val fileName: String?,
  val readFailureReason: ContentFailureReason = ContentFailureReason.ACCESS_DENIED,
  private val close: () -> Unit = {},
) {
  fun <T> use(block: (OpenedContentSource) -> T): T {
    return try {
      block(this)
    } finally {
      runCatching { source.close() }
      close()
    }
  }
}

private fun ImageGallerySaveOptions.relativePicturesPath(): String {
  val child = relativePath
    ?.split('/', '\\')
    ?.mapNotNull { it.sanitizePathSegment("").takeIf(String::isNotBlank) }
    ?.joinToString("/")
    ?.takeIf(String::isNotBlank)
  return if (child == null) {
    Environment.DIRECTORY_PICTURES
  } else {
    "${Environment.DIRECTORY_PICTURES}/$child"
  }
}

private fun String?.sanitizeFileName(mimeType: String?): String {
  val fallbackExtension = mimeType.extensionFromMimeType() ?: "bin"
  val fallback = "content.$fallbackExtension"
  val value = this?.trim()
    ?.substringAfterLast('/')
    ?.substringAfterLast('\\')
    ?.filter { char -> char.isLetterOrDigit() || char == '.' || char == '_' || char == '-' }
    ?.take(120)
    ?.ifBlank { fallback }
    ?: fallback
  return if (value.substringAfterLast('.', missingDelimiterValue = "").isBlank()) {
    "$value.$fallbackExtension"
  } else {
    value
  }
}

private fun String?.sanitizePathSegment(fallback: String): String {
  return this?.trim()
    ?.filter { char -> char.isLetterOrDigit() || char == '_' || char == '-' }
    ?.take(80)
    ?.ifBlank { fallback }
    ?: fallback
}

private fun String?.extensionFromMimeType(): String? {
  val type = this?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
  return MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
}

private const val URL_CONNECT_TIMEOUT_MILLIS = 10_000
private const val URL_READ_TIMEOUT_MILLIS = 20_000
