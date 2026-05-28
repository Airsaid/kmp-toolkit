package com.airsaid.toolkit

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.pathExtension
import platform.UniformTypeIdentifiers.UTType
import platform.posix.memcpy

internal class IosContentSourceResolver {

  suspend fun resolve(
    source: ContentSource,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    if (options.maxBytes < 0) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    return when (source) {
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

  private suspend fun resolveUrl(
    source: ContentSource.Url,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    val rawUrl = source.url.trim()
    if (rawUrl.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    val url = NSURL(string = rawUrl)
      ?: return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    val scheme = url.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") {
      return ContentResolveResult.Failed(ContentResolveFailureReason.UNSUPPORTED_SOURCE)
    }
    val data = readUrlData(url)
      ?: return ContentResolveResult.Failed(ContentResolveFailureReason.NETWORK_FAILED)
    if (data.length.toLong() > options.maxBytes) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
    }
    val bytes = data.toByteArray(options.maxBytes)
      ?: return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
    if (bytes.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    return ContentResolveResult.Success(
      ResolvedContent(
        bytes = bytes,
        mimeType = source.mimeType ?: url.pathExtension?.mimeTypeFromExtension(),
        fileNameHint = source.fileNameHint ?: url.lastPathComponent,
      )
    )
  }

  private fun resolveFilePath(
    source: ContentSource.FilePath,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    val rawPath = source.path.trim()
    if (rawPath.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    val url = if (rawPath.startsWith("file://")) {
      NSURL(string = rawPath)
    } else {
      NSURL.fileURLWithPath(rawPath)
    } ?: return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    return resolveFileUrl(url, source.mimeType, source.fileNameHint, options)
  }

  private suspend fun resolveUri(
    source: ContentSource.Uri,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    val rawUri = source.uri.trim()
    if (rawUri.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    val url = NSURL(string = rawUri)
      ?: return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    return when (url.scheme?.lowercase()) {
      "file" -> resolveFileUrl(url, source.mimeType, source.fileNameHint, options)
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
        if (!file.exists() || file.isDirectory()) {
          return@withScopedAccess ContentResolveResult.Failed(ContentResolveFailureReason.FILE_NOT_FOUND)
        }
        val size = file.size()
        if (size != null && size > options.maxBytes) {
          return@withScopedAccess ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
        }
        resolveFileUrl(
          url = file.url,
          mimeType = source.mimeType ?: file.mimeType(),
          fileNameHint = source.fileNameHint ?: file.name,
          options = options,
        )
      }
    } catch (error: FileAccessException) {
      ContentResolveResult.Failed(ContentResolveFailureReason.ACCESS_DENIED, error)
    }
  }

  @OptIn(ExperimentalForeignApi::class)
  private fun resolveFileUrl(
    url: NSURL,
    mimeType: String?,
    fileNameHint: String?,
    options: ContentResolveOptions,
  ): ContentResolveResult {
    val path = url.path ?: return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    val fileManager = NSFileManager.defaultManager
    if (!fileManager.fileExistsAtPath(path)) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.FILE_NOT_FOUND)
    }
    val attrs = fileManager.attributesOfItemAtPath(path, null)
    val size = (attrs?.get(NSFileSize) as? Number)?.toLong()
    if (size != null && size > options.maxBytes) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
    }
    val data = NSFileManager.defaultManager.contentsAtPath(path)
      ?: return ContentResolveResult.Failed(ContentResolveFailureReason.ACCESS_DENIED)
    val bytes = data.toByteArray(options.maxBytes)
      ?: return ContentResolveResult.Failed(ContentResolveFailureReason.TOO_LARGE)
    if (bytes.isEmpty()) {
      return ContentResolveResult.Failed(ContentResolveFailureReason.INVALID_SOURCE)
    }
    return ContentResolveResult.Success(
      ResolvedContent(
        bytes = bytes,
        mimeType = mimeType ?: url.pathExtension?.mimeTypeFromExtension(),
        fileNameHint = fileNameHint ?: url.lastPathComponent,
      )
    )
  }

  private suspend fun readUrlData(url: NSURL): NSData? {
    return suspendCoroutine { continuation ->
      val request = NSURLRequest.requestWithURL(url)
      val task = NSURLSession.sharedSession.dataTaskWithRequest(
        request,
        { data: NSData?, response: NSURLResponse?, error: NSError? ->
          val statusCode = (response as? NSHTTPURLResponse)?.statusCode?.toInt()
          if (error != null || statusCode != null && statusCode !in 200..299) {
            continuation.resume(null)
          } else {
            continuation.resume(data)
          }
        },
      )
      task.resume()
    }
  }
}

private fun String.mimeTypeFromExtension(): String? {
  if (isBlank()) return null
  return UTType.typeWithFilenameExtension(this)?.preferredMIMEType
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
  val length = this.length.toInt()
  if (length == 0) return ByteArray(0)
  val bytes = ByteArray(length)
  bytes.usePinned { pinned ->
    memcpy(pinned.addressOf(0), this.bytes, length.toULong())
  }
  return bytes
}

private fun NSData.toByteArray(maxBytes: Long): ByteArray? {
  if (length.toLong() > maxBytes) return null
  return toByteArray()
}
