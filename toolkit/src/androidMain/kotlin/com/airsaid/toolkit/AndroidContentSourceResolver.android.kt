package com.airsaid.toolkit

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class AndroidContentSourceResolver(
  private val context: Context,
) {

  suspend fun resolve(
    source: ContentSource,
    options: ContentResolveOptions,
  ): ContentResolveResult = withContext(Dispatchers.IO) {
    if (options.maxBytes < 0) {
      return@withContext ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    when (source) {
      is ContentSource.Bytes -> resolveBytes(source, options)
      is ContentSource.Url -> resolveUrl(source, options)
      is ContentSource.FilePath -> resolveFilePath(source, options)
      is ContentSource.Uri -> resolveUri(source, options)
      is ContentSource.PlatformFile -> resolvePlatformFile(source, options)
    }
  }

  private fun resolveBytes(
    source: ContentSource.Bytes,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    if (source.bytes.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    if (source.bytes.size.toLong() > options.maxBytes) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
    }
    return ContentResolveResult.Success(
      ResolvedContent(
        bytes = source.bytes,
        mimeType = source.mimeType,
        fileNameHint = source.fileNameHint,
      )
    )
  }

  private fun resolveUrl(
    source: ContentSource.Url,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    val rawUrl = source.url.trim()
    if (rawUrl.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    val url = try {
      URL(rawUrl)
    } catch (error: MalformedURLException) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE, error)
    }
    if (url.protocol != "http" && url.protocol != "https") {
      return ContentResolveResult.Failed(ContentResolveFailureReason.UNSUPPORTED_SOURCE)
    }
    val connection = try {
      (url.openConnection() as HttpURLConnection).apply {
        connectTimeout = URL_CONNECT_TIMEOUT_MILLIS
        readTimeout = URL_READ_TIMEOUT_MILLIS
        instanceFollowRedirects = true
      }
    } catch (error: IOException) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.NETWORK_FAILED, error)
    }
    return try {
      val status = connection.responseCode
      if (status !in 200..299) {
        return ContentResolveResult.Failed(ContentResolveFailureReason.NETWORK_FAILED)
      }
      val declaredLength = connection.contentLengthLong
      if (declaredLength > options.maxBytes) {
        return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
      }
      val bytes = connection.inputStream.use { input -> input.readBytesLimited(options.maxBytes) }
        ?: return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
      if (bytes.isEmpty()) {
        return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
      }
      ContentResolveResult.Success(
        ResolvedContent(
          bytes = bytes,
          mimeType = source.mimeType ?: connection.contentType?.substringBefore(';'),
          fileNameHint = source.fileNameHint ?: rawUrl.substringBefore('?').substringAfterLast('/'),
        )
      )
    } catch (error: IOException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.NETWORK_FAILED, error)
    } finally {
      connection.disconnect()
    }
  }

  private fun resolveFilePath(
    source: ContentSource.FilePath,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    val rawPath = source.path.trim()
    if (rawPath.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    val file = if (rawPath.startsWith("file://")) {
      File(rawPath.toUri().path.orEmpty())
    } else {
      File(rawPath)
    }
    return resolveFile(
      file = file,
      mimeType = source.mimeType,
      fileNameHint = source.fileNameHint ?: file.name,
      options = options,
    )
  }

  private fun resolveUri(
    source: ContentSource.Uri,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    val rawUri = source.uri.trim()
    if (rawUri.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    val uri = rawUri.toUri()
    return when (uri.scheme) {
      "content" -> resolveContentUri(uri, source.mimeType, source.fileNameHint, options)
      "file" -> resolveFile(
        file = File(uri.path.orEmpty()),
        mimeType = source.mimeType,
        fileNameHint = source.fileNameHint ?: uri.lastPathSegment,
        options = options,
      )
      "http",
      "https",
      -> resolveUrl(
        ContentSource.Url(
          url = rawUri,
          mimeType = source.mimeType,
          fileNameHint = source.fileNameHint,
        ),
        options,
      )
      else -> ContentResolveResult.Failed(ContentResolveFailureReason.UNSUPPORTED_SOURCE)
    }
  }

  private suspend fun resolvePlatformFile(
    source: ContentSource.PlatformFile,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    return try {
      source.file.withScopedAccess { file ->
        val exists = file.exists()
        if (!exists || file.isDirectory()) {
          return@withScopedAccess ContentResolveResult.Failed(ContentResolveFailureReason.FILE_NOT_FOUND)
        }
        val size = file.size()
        if (size != null && size > options.maxBytes) {
          return@withScopedAccess ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
        }
        resolveContentUri(
          uri = file.uri,
          mimeType = source.mimeType ?: file.mimeType(),
          fileNameHint = source.fileNameHint ?: file.name,
          options = options,
        )
      }
    } catch (error: FileAccessException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.ACCESS_DENIED, error)
    }
  }

  private fun resolveFile(
    file: File,
    mimeType: String?,
    fileNameHint: String?,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    if (!file.exists() || file.isDirectory) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.FILE_NOT_FOUND)
    }
    if (!file.canRead()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.ACCESS_DENIED)
    }
    if (file.length() > options.maxBytes) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
    }
    return try {
      val bytes = file.inputStream().use { it.readBytesLimited(options.maxBytes) }
        ?: return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
      if (bytes.isEmpty()) {
        return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
      }
      ContentResolveResult.Success(
        ResolvedContent(
          bytes = bytes,
          mimeType = mimeType ?: file.mimeType(),
          fileNameHint = fileNameHint ?: file.name,
        )
      )
    } catch (error: SecurityException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.ACCESS_DENIED, error)
    } catch (error: FileNotFoundException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.FILE_NOT_FOUND, error)
    } catch (error: IOException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.ACCESS_DENIED, error)
    }
  }

  private fun resolveContentUri(
    uri: Uri,
    mimeType: String?,
    fileNameHint: String?,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    val size = querySize(uri)
    if (size != null && size > options.maxBytes) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
    }
    return try {
      val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        input.readBytesLimited(options.maxBytes)
      } ?: return ContentResolveResult.Failed(ContentResolveFailureReason.FILE_NOT_FOUND)
      if (bytes.isEmpty()) {
        return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
      }
      ContentResolveResult.Success(
        ResolvedContent(
          bytes = bytes,
          mimeType = mimeType ?: context.contentResolver.getType(uri),
          fileNameHint = fileNameHint ?: queryDisplayName(uri) ?: uri.lastPathSegment,
        )
      )
    } catch (error: SecurityException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.ACCESS_DENIED, error)
    } catch (error: FileNotFoundException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.FILE_NOT_FOUND, error)
    } catch (error: IOException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.ACCESS_DENIED, error)
    }
  }

  private fun querySize(uri: Uri): Long? {
    return queryColumn(uri, OpenableColumns.SIZE)?.toLongOrNull()
  }

  private fun queryDisplayName(uri: Uri): String? {
    return queryColumn(uri, OpenableColumns.DISPLAY_NAME)?.takeIf { it.isNotBlank() }
  }

  private fun queryColumn(uri: Uri, column: String): String? {
    val cursor = try {
      context.contentResolver.query(uri, arrayOf(column), null, null, null) ?: return null
    } catch (_: SecurityException) {
      return null
    } catch (_: IllegalArgumentException) {
      return null
    }
    cursor.use {
      if (!it.moveToFirst()) return null
      val index = it.getColumnIndex(column)
      if (index < 0 || it.isNull(index)) return null
      return runCatching { it.getString(index) }.getOrNull()
    }
  }

  private fun File.mimeType(): String? {
    val extension = extension.takeIf { it.isNotBlank() } ?: return null
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())
  }

  private fun InputStream.readBytesLimited(maxBytes: Long): ByteArray? {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
      val read = read(buffer)
      if (read == -1) break
      total += read
      if (total > maxBytes) return null
      output.write(buffer, 0, read)
    }
    return output.toByteArray()
  }

  private companion object {
    const val URL_CONNECT_TIMEOUT_MILLIS = 10_000
    const val URL_READ_TIMEOUT_MILLIS = 15_000
  }
}
