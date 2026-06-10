package com.airsaid.toolkit

/**
 * Cross-platform source description for binary content.
 */
sealed interface ContentSource {

  /**
   * Optional MIME type supplied by the caller. Platform detection is used when this is null.
   */
  val mimeType: String?

  /**
   * Optional display file name used when the content is cached, shared, or saved.
   */
  val fileName: String?

  /**
   * In-memory bytes.
   *
   * @property bytes content bytes. Empty arrays are treated as invalid input by [ContentIO].
   * @property mimeType optional MIME type for the bytes.
   * @property fileName optional display file name for generated files.
   */
  data class Bytes(
    val bytes: ByteArray,
    override val mimeType: String? = null,
    override val fileName: String? = null,
  ) : ContentSource {

    override fun equals(other: Any?): Boolean {
      if (this === other) return true
      if (other !is Bytes) return false
      if (!bytes.contentEquals(other.bytes)) return false
      if (mimeType != other.mimeType) return false
      return fileName == other.fileName
    }

    override fun hashCode(): Int {
      var result = bytes.contentHashCode()
      result = 31 * result + (mimeType?.hashCode() ?: 0)
      result = 31 * result + (fileName?.hashCode() ?: 0)
      return result
    }
  }

  /**
   * HTTP or HTTPS URL.
   *
   * @property url absolute HTTP or HTTPS URL to read.
   * @property mimeType optional MIME type override.
   * @property fileName optional display file name override.
   */
  data class Url(
    val url: String,
    override val mimeType: String? = null,
    override val fileName: String? = null,
  ) : ContentSource

  /**
   * Platform file or URI-backed content.
   *
   * @property file file handle created by [PlatformFile] or returned by [FileToolkit].
   * @property mimeType optional MIME type override.
   * @property fileName optional display file name override.
   */
  data class File(
    val file: PlatformFile,
    override val mimeType: String? = null,
    override val fileName: String? = null,
  ) : ContentSource
}

/**
 * Options used when resolving [ContentSource] into bytes.
 *
 * @property maxBytes maximum number of bytes that can be read. Negative values are invalid.
 */
data class ContentResolveOptions(
  val maxBytes: Long = DEFAULT_MAX_CONTENT_BYTES,
)

/**
 * Default maximum content size used by content resolving and cache writes.
 */
const val DEFAULT_MAX_CONTENT_BYTES: Long = 10L * 1024L * 1024L

/**
 * Fully resolved binary content.
 *
 * @property bytes resolved content bytes.
 * @property mimeType resolved MIME type when known.
 * @property fileName resolved display file name when known.
 */
data class ResolvedContent(
  val bytes: ByteArray,
  val mimeType: String? = null,
  val fileName: String? = null,
) {

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is ResolvedContent) return false
    if (!bytes.contentEquals(other.bytes)) return false
    if (mimeType != other.mimeType) return false
    return fileName == other.fileName
  }

  override fun hashCode(): Int {
    var result = bytes.contentHashCode()
    result = 31 * result + (mimeType?.hashCode() ?: 0)
    result = 31 * result + (fileName?.hashCode() ?: 0)
    return result
  }
}

/**
 * Result returned by [ContentIO.resolve].
 */
sealed interface ContentReadResult {
  /**
   * Content was resolved successfully.
   */
  data class Success(
    val content: ResolvedContent,
  ) : ContentReadResult

  /**
   * Content could not be resolved. Expected failures are represented here instead of throwing.
   */
  data class Failed(
    val reason: ContentFailureReason,
    val cause: Throwable? = null,
  ) : ContentReadResult
}

/**
 * Stable failure categories used by content read, write, share, and clipboard operations.
 */
enum class ContentFailureReason {
  /**
   * The source or options are malformed, empty, or otherwise unusable.
   */
  INVALID_SOURCE,

  /**
   * The source type or URL scheme is not supported on the current platform.
   */
  UNSUPPORTED_SOURCE,

  /**
   * The requested file, URI, or remote content could not be found.
   */
  NOT_FOUND,

  /**
   * Platform permissions or scoped access prevented reading or writing.
   */
  ACCESS_DENIED,

  /**
   * A network request failed or returned an unsuccessful status.
   */
  NETWORK_FAILED,

  /**
   * The content exceeded the configured byte limit.
   */
  TOO_LARGE,

  /**
   * The destination file, cache, or gallery item could not be written.
   */
  WRITE_FAILED,
}

/**
 * Exception thrown by convenience APIs such as [ContentIO.readBytes] when a content operation fails.
 */
class ContentIOException(
  val reason: ContentFailureReason,
  cause: Throwable? = null,
) : IllegalStateException(reason.name, cause)

/**
 * Options used by [ContentIO.writeCache].
 *
 * @property directoryName cache subdirectory name. Unsafe path characters are sanitized.
 * @property fileName preferred display file name. A safe fallback is generated when null.
 * @property mimeType MIME type to associate with the cached file.
 * @property maxBytes maximum bytes to write from the source.
 */
data class CacheContentOptions(
  val directoryName: String = "toolkit_content",
  val fileName: String? = null,
  val mimeType: String? = null,
  val maxBytes: Long = DEFAULT_MAX_CONTENT_BYTES,
)

/**
 * Result returned by [ContentIO.writeCache].
 */
sealed interface ContentWriteResult {
  /**
   * Content was written to an app cache file.
   */
  data class Success(
    val file: PlatformFile,
    val source: ContentSource.File,
    val mimeType: String?,
    val fileName: String,
    val bytesWritten: Long,
  ) : ContentWriteResult

  /**
   * Content could not be written to cache.
   */
  data class Failed(
    val reason: ContentFailureReason,
    val cause: Throwable? = null,
  ) : ContentWriteResult
}

/**
 * Options used when saving image bytes to the platform gallery.
 *
 * @property displayName file name shown by the gallery.
 * @property mimeType image MIME type to save.
 * @property relativePath optional platform-relative album or folder path.
 * @property fallbackToCache when true, write to app cache if gallery saving fails.
 * @property maxBytes maximum bytes to read before saving.
 */
data class ImageGallerySaveOptions(
  val displayName: String,
  val mimeType: String,
  val relativePath: String? = null,
  val fallbackToCache: Boolean = true,
  val maxBytes: Long = DEFAULT_MAX_CONTENT_BYTES,
)

/**
 * Result returned by [ContentIO.saveImageToGallery].
 */
sealed interface ImageGallerySaveResult {
  /**
   * Image was saved to the platform gallery.
   */
  data class Saved(
    val platformUri: String?,
    val assetIdentifier: String?,
    val displayName: String,
    val mimeType: String,
  ) : ImageGallerySaveResult

  /**
   * Gallery saving failed, but the content was written to app cache because fallback was enabled.
   */
  data class Cached(
    val cache: ContentWriteResult.Success,
    val galleryFailureReason: ContentFailureReason,
  ) : ImageGallerySaveResult

  /**
   * Image could not be saved to gallery or cache.
   */
  data class Failed(
    val reason: ContentFailureReason,
    val cause: Throwable? = null,
  ) : ImageGallerySaveResult
}

/**
 * Reads binary content, writes app cache files, and saves image content to the platform gallery.
 *
 * Methods that return sealed result types convert expected platform failures into [ContentFailureReason].
 * [readBytes] is a convenience method and throws [ContentIOException] when resolution fails.
 */
interface ContentIO {
  /**
   * Resolves [source] into bytes.
   */
  suspend fun resolve(
    source: ContentSource,
    options: ContentResolveOptions = ContentResolveOptions(),
  ): ContentReadResult

  /**
   * Resolves [source] into bytes or throws [ContentIOException] when resolution fails.
   */
  suspend fun readBytes(
    source: ContentSource,
    options: ContentResolveOptions = ContentResolveOptions(),
  ): ByteArray

  /**
   * Resolves [source] into bytes or returns null when resolution fails.
   */
  suspend fun readBytesOrNull(
    source: ContentSource,
    options: ContentResolveOptions = ContentResolveOptions(),
  ): ByteArray?

  /**
   * Writes resolved [source] bytes into an app cache file.
   */
  suspend fun writeCache(
    source: ContentSource,
    options: CacheContentOptions = CacheContentOptions(),
  ): ContentWriteResult

  /**
   * Writes [bytes] into an app cache file.
   */
  suspend fun writeCache(
    bytes: ByteArray,
    options: CacheContentOptions = CacheContentOptions(),
  ): ContentWriteResult

  /**
   * Saves resolved image [source] bytes to the platform gallery.
   */
  suspend fun saveImageToGallery(
    source: ContentSource,
    options: ImageGallerySaveOptions,
  ): ImageGallerySaveResult

  /**
   * Saves image [bytes] to the platform gallery.
   */
  suspend fun saveImageToGallery(
    bytes: ByteArray,
    options: ImageGallerySaveOptions,
  ): ImageGallerySaveResult
}

internal fun ContentFailureReason.toClipboardFailureReason(): ClipboardFailureReason {
  return when (this) {
    ContentFailureReason.INVALID_SOURCE -> ClipboardFailureReason.INVALID_SOURCE
    ContentFailureReason.UNSUPPORTED_SOURCE -> ClipboardFailureReason.UNSUPPORTED_SOURCE
    ContentFailureReason.NOT_FOUND -> ClipboardFailureReason.FILE_NOT_FOUND
    ContentFailureReason.ACCESS_DENIED -> ClipboardFailureReason.ACCESS_DENIED
    ContentFailureReason.NETWORK_FAILED -> ClipboardFailureReason.NETWORK_FAILED
    ContentFailureReason.TOO_LARGE -> ClipboardFailureReason.TOO_LARGE
    ContentFailureReason.WRITE_FAILED -> ClipboardFailureReason.WRITE_FAILED
  }
}

internal fun ContentFailureReason.toShareFailureReason(): ShareFailureReason {
  return when (this) {
    ContentFailureReason.INVALID_SOURCE -> ShareFailureReason.INVALID_CONTENT
    ContentFailureReason.UNSUPPORTED_SOURCE -> ShareFailureReason.UNSUPPORTED_SOURCE
    ContentFailureReason.NOT_FOUND -> ShareFailureReason.FILE_NOT_FOUND
    ContentFailureReason.ACCESS_DENIED -> ShareFailureReason.FILE_ACCESS_DENIED
    ContentFailureReason.NETWORK_FAILED -> ShareFailureReason.NETWORK_FAILED
    ContentFailureReason.TOO_LARGE -> ShareFailureReason.TOO_LARGE
    ContentFailureReason.WRITE_FAILED -> ShareFailureReason.FILE_WRITE_FAILED
  }
}

internal fun ContentFailureReason.toSaveFileFailureReason(): SaveFileFailureReason {
  return when (this) {
    ContentFailureReason.INVALID_SOURCE -> SaveFileFailureReason.INVALID_SOURCE
    ContentFailureReason.UNSUPPORTED_SOURCE -> SaveFileFailureReason.UNSUPPORTED_SOURCE
    ContentFailureReason.NOT_FOUND -> SaveFileFailureReason.FILE_NOT_FOUND
    ContentFailureReason.ACCESS_DENIED -> SaveFileFailureReason.ACCESS_DENIED
    ContentFailureReason.NETWORK_FAILED -> SaveFileFailureReason.NETWORK_FAILED
    ContentFailureReason.TOO_LARGE -> SaveFileFailureReason.TOO_LARGE
    ContentFailureReason.WRITE_FAILED -> SaveFileFailureReason.WRITE_FAILED
  }
}
