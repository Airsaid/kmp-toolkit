package com.airsaid.toolkit

/**
 * Cross-platform source description for binary content.
 */
sealed interface ContentSource {

  val mimeType: String?
  val fileNameHint: String?

  /**
   * In-memory bytes.
   */
  data class Bytes(
    val bytes: ByteArray,
    override val mimeType: String? = null,
    override val fileNameHint: String? = null,
  ) : ContentSource {

    override fun equals(other: Any?): Boolean {
      if (this === other) return true
      if (other !is Bytes) return false
      if (!bytes.contentEquals(other.bytes)) return false
      if (mimeType != other.mimeType) return false
      return fileNameHint == other.fileNameHint
    }

    override fun hashCode(): Int {
      var result = bytes.contentHashCode()
      result = 31 * result + (mimeType?.hashCode() ?: 0)
      result = 31 * result + (fileNameHint?.hashCode() ?: 0)
      return result
    }
  }

  /**
   * HTTP or HTTPS URL.
   */
  data class Url(
    val url: String,
    override val mimeType: String? = null,
    override val fileNameHint: String? = null,
  ) : ContentSource

  /**
   * Local file system path.
   */
  data class FilePath(
    val path: String,
    override val mimeType: String? = null,
    override val fileNameHint: String? = null,
  ) : ContentSource

  /**
   * Platform URI string, such as Android content:// or file://.
   */
  data class Uri(
    val uri: String,
    override val mimeType: String? = null,
    override val fileNameHint: String? = null,
  ) : ContentSource

  /**
   * Platform file returned by [FileToolkit].
   */
  data class PlatformFile(
    val file: com.airsaid.toolkit.PlatformFile,
    override val mimeType: String? = null,
    override val fileNameHint: String? = null,
  ) : ContentSource
}

/**
 * Options used when resolving [ContentSource] into bytes.
 */
data class ContentResolveOptions(
  val maxBytes: Long = DEFAULT_MAX_CONTENT_BYTES,
)

const val DEFAULT_MAX_CONTENT_BYTES: Long = 10L * 1024L * 1024L

internal data class ResolvedContent(
  val bytes: ByteArray,
  val mimeType: String? = null,
  val fileNameHint: String? = null,
)

internal sealed interface ContentResolveResult {
  data class Success(
    val content: ResolvedContent,
  ) : ContentResolveResult

  data class Failed(
    val reason: ContentResolveFailureReason,
    val cause: Throwable? = null,
  ) : ContentResolveResult
}

internal enum class ContentResolveFailureReason {
  INVALID_SOURCE,
  UNSUPPORTED_SOURCE,
  FILE_NOT_FOUND,
  ACCESS_DENIED,
  NETWORK_FAILED,
  TOO_LARGE,
  WRITE_FAILED,
}

internal fun ContentResolveFailureReason.toClipboardFailureReason(): ClipboardFailureReason {
  return when (this) {
    ContentResolveFailureReason.INVALID_SOURCE -> ClipboardFailureReason.INVALID_SOURCE
    ContentResolveFailureReason.UNSUPPORTED_SOURCE -> ClipboardFailureReason.UNSUPPORTED_SOURCE
    ContentResolveFailureReason.FILE_NOT_FOUND -> ClipboardFailureReason.FILE_NOT_FOUND
    ContentResolveFailureReason.ACCESS_DENIED -> ClipboardFailureReason.ACCESS_DENIED
    ContentResolveFailureReason.NETWORK_FAILED -> ClipboardFailureReason.NETWORK_FAILED
    ContentResolveFailureReason.TOO_LARGE -> ClipboardFailureReason.TOO_LARGE
    ContentResolveFailureReason.WRITE_FAILED -> ClipboardFailureReason.WRITE_FAILED
  }
}

internal fun ContentResolveFailureReason.toShareFailureReason(): ShareFailureReason {
  return when (this) {
    ContentResolveFailureReason.INVALID_SOURCE -> ShareFailureReason.INVALID_CONTENT
    ContentResolveFailureReason.UNSUPPORTED_SOURCE -> ShareFailureReason.UNSUPPORTED_SOURCE
    ContentResolveFailureReason.FILE_NOT_FOUND -> ShareFailureReason.FILE_NOT_FOUND
    ContentResolveFailureReason.ACCESS_DENIED -> ShareFailureReason.FILE_ACCESS_DENIED
    ContentResolveFailureReason.NETWORK_FAILED -> ShareFailureReason.NETWORK_FAILED
    ContentResolveFailureReason.TOO_LARGE -> ShareFailureReason.TOO_LARGE
    ContentResolveFailureReason.WRITE_FAILED -> ShareFailureReason.FILE_WRITE_FAILED
  }
}
