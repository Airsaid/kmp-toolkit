package com.airsaid.toolkit

import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.IOException as KotlinxIOException
import kotlinx.io.RawSource
import kotlinx.io.write
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.kCFAllocatorDefault
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseCancel
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAssetResourceCreationOptions
import platform.Photos.PHAssetResourceTypePhoto
import platform.Photos.PHPhotoLibrary
import platform.darwin.NSObject

internal actual object ContentIOFactory {
  actual fun create(): ContentIO = IosContentIO()
}

private class IosContentIO : ContentIO {

  override suspend fun resolve(
    source: ContentSource,
    options: ContentResolveOptions,
  ): ContentReadResult = withContext(Dispatchers.Default) {
    try {
      val spec = openSource(source, options.maxBytes)
      spec.use { opened ->
        val bytes = opened.source.readByteArrayLimited(options.maxBytes)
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
    } catch (error: FileAccessException) {
      ContentReadResult.Failed(ContentFailureReason.ACCESS_DENIED, error)
    } catch (error: KotlinxIOException) {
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
  ): ContentWriteResult = withContext(Dispatchers.Default) {
    try {
      val spec = openSource(source, options.maxBytes)
      spec.use { opened ->
        writeCacheFromSource(opened, options)
      }
    } catch (error: ContentIOException) {
      ContentWriteResult.Failed(error.reason, error.cause)
    } catch (error: FileAccessException) {
      ContentWriteResult.Failed(ContentFailureReason.ACCESS_DENIED, error)
    } catch (error: KotlinxIOException) {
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
  ): ImageGallerySaveResult {
    val galleryResult = saveImageToPhotos(source, options)
    if (galleryResult !is ImageGallerySaveResult.Failed || !options.fallbackToCache) {
      return galleryResult
    }
    return when (val cache = writeCache(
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

  @OptIn(ExperimentalForeignApi::class)
  private fun writeCacheFromSource(
    opened: OpenedContentSource,
    options: CacheContentOptions,
  ): ContentWriteResult.Success {
    val cacheRoot = NSFileManager.defaultManager.URLForDirectory(
      directory = NSCachesDirectory,
      inDomain = NSUserDomainMask,
      appropriateForURL = null,
      create = true,
      error = null,
    )?.path ?: throw ContentIOException(ContentFailureReason.WRITE_FAILED)
    val directory = "$cacheRoot/${options.directoryName.sanitizePathSegment("toolkit_content")}"
    val created = NSFileManager.defaultManager.createDirectoryAtPath(
      path = directory,
      withIntermediateDirectories = true,
      attributes = null,
      error = null,
    )
    if (!created) throw ContentIOException(ContentFailureReason.WRITE_FAILED)
    val mimeType = options.mimeType ?: opened.mimeType
    val fileName = (options.fileName ?: opened.fileName).sanitizeFileName(mimeType)
    val targetPath = "$directory/${NSUUID.UUID().UUIDString}_$fileName"
    val targetFile = PlatformFile(targetPath)
    val bytesWritten = try {
      targetFile.sink().use { sink ->
        opened.source.copyTo(sink, options.maxBytes)
      }
    } catch (error: Throwable) {
      NSFileManager.defaultManager.removeItemAtPath(targetPath, null)
      throw error
    }
    return ContentWriteResult.Success(
      file = targetFile,
      source = ContentSource.File(targetFile, mimeType, fileName),
      mimeType = mimeType,
      fileName = fileName,
      bytesWritten = bytesWritten,
    )
  }

  private suspend fun saveImageToPhotos(
    source: ContentSource,
    options: ImageGallerySaveOptions,
  ): ImageGallerySaveResult {
    if (options.displayName.isBlank() || options.mimeType.isBlank()) {
      return ImageGallerySaveResult.Failed(ContentFailureReason.INVALID_SOURCE)
    }
    val bytes = try {
      readBytes(source, ContentResolveOptions(options.maxBytes))
    } catch (error: ContentIOException) {
      return ImageGallerySaveResult.Failed(error.reason, error.cause)
    }
    val data = bytes.toNSData()
      ?: return ImageGallerySaveResult.Failed(ContentFailureReason.INVALID_SOURCE)
    return suspendCoroutine { continuation ->
      var assetIdentifier: String? = null
      PHPhotoLibrary.sharedPhotoLibrary().performChanges(
        changeBlock = {
          val request = PHAssetCreationRequest.creationRequestForAsset()
          val creationOptions = PHAssetResourceCreationOptions()
          request.addResourceWithType(PHAssetResourceTypePhoto, data, creationOptions)
          assetIdentifier = request.placeholderForCreatedAsset?.localIdentifier
        },
        completionHandler = { success: Boolean, error: NSError? ->
          if (success) {
            continuation.resume(
              ImageGallerySaveResult.Saved(
                platformUri = null,
                assetIdentifier = assetIdentifier,
                displayName = options.displayName,
                mimeType = options.mimeType,
              )
            )
          } else {
            continuation.resume(
              ImageGallerySaveResult.Failed(
                reason = if (error == null) ContentFailureReason.ACCESS_DENIED else ContentFailureReason.WRITE_FAILED,
                cause = error?.localizedDescription?.let(::IllegalStateException),
              )
            )
          }
        },
      )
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
        val accessGranted = file.url.startAccessingSecurityScopedResource()
        val rawSource = try {
          file.source()
        } catch (error: Throwable) {
          if (accessGranted) {
            file.url.stopAccessingSecurityScopedResource()
          }
          throw error
        }
        val mimeType = try {
          source.mimeType ?: file.mimeType()
        } catch (error: Throwable) {
          runCatching { rawSource.close() }
          if (accessGranted) {
            file.url.stopAccessingSecurityScopedResource()
          }
          throw error
        }
        OpenedContentSource(
          source = rawSource,
          mimeType = mimeType,
          fileName = source.fileName ?: file.name,
          close = {
            if (accessGranted) {
              file.url.stopAccessingSecurityScopedResource()
            }
          },
        )
      }
      is ContentSource.Url -> openUrlSource(source, maxBytes)
    }
  }

  private suspend fun openUrlSource(
    source: ContentSource.Url,
    maxBytes: Long,
  ): OpenedContentSource {
    val rawUrl = source.url.trim()
    if (rawUrl.isEmpty()) throw ContentIOException(ContentFailureReason.INVALID_SOURCE)
    val url = NSURL(string = rawUrl)
      ?: throw ContentIOException(ContentFailureReason.INVALID_SOURCE)
    val scheme = url.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") {
      throw ContentIOException(ContentFailureReason.UNSUPPORTED_SOURCE)
    }
    val bytes = when (val result = readUrlData(url, maxBytes)) {
      is UrlReadResult.Success -> result.bytes
      is UrlReadResult.Failed -> throw ContentIOException(result.reason, result.cause)
    }
    if (bytes.isEmpty()) throw ContentIOException(ContentFailureReason.INVALID_SOURCE)
    val buffer = Buffer()
    buffer.write(bytes)
    return OpenedContentSource(
      source = buffer,
      mimeType = source.mimeType ?: url.pathExtension?.mimeTypeFromExtension(),
      fileName = source.fileName ?: url.lastPathComponent,
    )
  }

  private suspend fun readUrlData(
    url: NSURL,
    maxBytes: Long,
  ): UrlReadResult {
    return suspendCancellableCoroutine { continuation ->
      val request = NSURLRequest.requestWithURL(url)
      lateinit var session: NSURLSession
      lateinit var task: NSURLSessionDataTask
      val delegate = BoundedUrlSessionDelegate(maxBytes) { result ->
        session.finishTasksAndInvalidate()
        if (continuation.isActive) {
          continuation.resume(result)
        }
      }
      session = NSURLSession.sessionWithConfiguration(
        configuration = NSURLSessionConfiguration.defaultSessionConfiguration(),
        delegate = delegate,
        delegateQueue = null,
      )
      task = session.dataTaskWithRequest(request)
      continuation.invokeOnCancellation {
        task.cancel()
        session.invalidateAndCancel()
      }
      task.resume()
    }
  }
}

private sealed interface UrlReadResult {
  data class Success(
    val bytes: ByteArray,
  ) : UrlReadResult

  data class Failed(
    val reason: ContentFailureReason,
    val cause: Throwable? = null,
  ) : UrlReadResult
}

private class BoundedUrlSessionDelegate(
  private val maxBytes: Long,
  private val complete: (UrlReadResult) -> Unit,
) : NSObject(), NSURLSessionDataDelegateProtocol {

  private val chunks = mutableListOf<ByteArray>()
  private var byteCount = 0L
  private var isComplete = false

  override fun URLSession(
    session: NSURLSession,
    dataTask: NSURLSessionDataTask,
    didReceiveResponse: NSURLResponse,
    completionHandler: (NSURLSessionResponseDisposition) -> Unit,
  ) {
    val statusCode = (didReceiveResponse as? NSHTTPURLResponse)?.statusCode?.toInt()
    if (statusCode != null && statusCode !in 200..299) {
      finish(UrlReadResult.Failed(ContentFailureReason.NETWORK_FAILED))
      completionHandler(NSURLSessionResponseCancel)
      return
    }
    val expectedLength = didReceiveResponse.expectedContentLength
    if (expectedLength > maxBytes) {
      finish(UrlReadResult.Failed(ContentFailureReason.TOO_LARGE))
      completionHandler(NSURLSessionResponseCancel)
      return
    }
    completionHandler(NSURLSessionResponseAllow)
  }

  override fun URLSession(
    session: NSURLSession,
    dataTask: NSURLSessionDataTask,
    didReceiveData: NSData,
  ) {
    val nextByteCount = byteCount + didReceiveData.length.toLong()
    if (nextByteCount > maxBytes || nextByteCount > Int.MAX_VALUE) {
      finish(UrlReadResult.Failed(ContentFailureReason.TOO_LARGE))
      dataTask.cancel()
      return
    }
    chunks += didReceiveData.toByteArray()
    byteCount = nextByteCount
  }

  override fun URLSession(
    session: NSURLSession,
    task: NSURLSessionTask,
    didCompleteWithError: NSError?,
  ) {
    if (didCompleteWithError != null) {
      finish(
        UrlReadResult.Failed(
          reason = ContentFailureReason.NETWORK_FAILED,
          cause = didCompleteWithError.localizedDescription?.let(::IllegalStateException),
        )
      )
    } else {
      val bytes = chunks.toByteArray(byteCount)
      finish(UrlReadResult.Success(bytes))
    }
  }

  private fun finish(result: UrlReadResult) {
    if (isComplete) return
    isComplete = true
    complete(result)
  }
}

private fun List<ByteArray>.toByteArray(byteCount: Long): ByteArray {
  val bytes = ByteArray(byteCount.toInt())
  var offset = 0
  for (chunk in this) {
    chunk.copyInto(bytes, destinationOffset = offset)
    offset += chunk.size
  }
  return bytes
}

private class OpenedContentSource(
  val source: RawSource,
  val mimeType: String?,
  val fileName: String?,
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

private fun String?.sanitizeFileName(mimeType: String?): String {
  val fallbackExtension = mimeType?.substringAfterLast('/', missingDelimiterValue = "")?.takeIf { it.isNotBlank() }
    ?: "bin"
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

private fun String.mimeTypeFromExtension(): String? {
  if (isBlank()) return null
  return platform.UniformTypeIdentifiers.UTType.typeWithFilenameExtension(this)?.preferredMIMEType
}

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toNSData(): NSData? {
  if (isEmpty()) return null
  return usePinned { pinned ->
    val dataRef = CFDataCreate(
      kCFAllocatorDefault,
      pinned.addressOf(0).reinterpret(),
      size.toLong(),
    )
    dataRef?.let { it as NSData }
  }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
  val length = this.length.toInt()
  if (length == 0) return ByteArray(0)
  val bytes = ByteArray(length)
  bytes.usePinned { pinned ->
    platform.posix.memcpy(pinned.addressOf(0), this.bytes, length.toULong())
  }
  return bytes
}

private fun NSData.toByteArray(maxBytes: Long): ByteArray? {
  if (length.toLong() > maxBytes) return null
  return toByteArray()
}
