package com.airsaid.toolkit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.readByteArray
import kotlinx.io.write

/**
 * Cross-platform file handle returned by system pickers.
 */
expect class PlatformFile {

  /**
   * Best-effort display name for this file.
   */
  val name: String

  /**
   * File extension without the dot, or an empty string when no extension is known.
   */
  val extension: String

  /**
   * [name] without the trailing extension.
   */
  val nameWithoutExtension: String

  /**
   * Platform path or URI string that identifies this file.
   */
  val path: String

  /**
   * Absolute filesystem path when this file is path-backed, or null for URI-backed content.
   */
  val absolutePath: String?

  /**
   * Returns the file size in bytes when it can be determined.
   */
  suspend fun size(): Long?

  /**
   * Returns the platform-detected MIME type when it can be determined.
   */
  suspend fun mimeType(): String?

  /**
   * Returns true when the file currently exists and can be found by the platform.
   */
  suspend fun exists(): Boolean

  /**
   * Returns true when this handle points to a directory.
   */
  suspend fun isDirectory(): Boolean

  /**
   * Runs [block] while platform-scoped file access is active when required.
   */
  suspend fun <T> withScopedAccess(block: suspend (PlatformFile) -> T): T
}

/**
 * Creates a platform file from a filesystem path or platform URI string.
 *
 * On Android this requires [Toolkit.initialize] to have been called before construction.
 */
expect fun PlatformFile(path: String): PlatformFile

/**
 * Opens a raw source for reading this file.
 *
 * This is a low-level API. Platform I/O failures may be thrown by the returned source or while opening it.
 */
expect fun PlatformFile.source(): RawSource

/**
 * Opens a raw sink for writing this file.
 *
 * This is a low-level API. Platform I/O failures may be thrown by the returned sink or while opening it.
 */
expect fun PlatformFile.sink(append: Boolean = false): RawSink

/**
 * Reads this file as bytes.
 *
 * @throws ContentIOException when [maxBytes] is exceeded.
 */
suspend fun PlatformFile.readBytes(maxBytes: Long = Long.MAX_VALUE): ByteArray = withContext(Dispatchers.Default) {
  withScopedAccess { file ->
    file.source().use { source ->
      source.readByteArrayLimited(maxBytes)
    }
  }
}

/**
 * Reads this file as a UTF-8 string.
 *
 * @throws ContentIOException when [maxBytes] is exceeded.
 */
suspend fun PlatformFile.readString(maxBytes: Long = Long.MAX_VALUE): String {
  return readBytes(maxBytes).decodeToString()
}

/**
 * Writes [bytes] to this file.
 *
 * Platform I/O failures may be thrown by [sink].
 */
suspend infix fun PlatformFile.write(bytes: ByteArray): Unit = withContext(Dispatchers.Default) {
  withScopedAccess { file ->
    file.sink().use { sink ->
      val buffer = Buffer()
      buffer.write(bytes)
      sink.write(buffer, bytes.size.toLong())
      sink.flush()
    }
  }
}

/**
 * Writes another [PlatformFile] to this file.
 *
 * Platform I/O failures may be thrown while reading or writing.
 */
suspend infix fun PlatformFile.write(source: PlatformFile) {
  source.copyTo(this)
}

/**
 * Copies this file to [destination].
 *
 * @throws FileAccessException when source and destination refer to the same file.
 */
suspend fun PlatformFile.copyTo(destination: PlatformFile): Unit = withContext(Dispatchers.Default) {
  if (path == destination.path || absolutePath != null && absolutePath == destination.absolutePath) {
    throw FileAccessException("Source and destination refer to the same file.")
  }
  withScopedAccess { sourceFile ->
    destination.withScopedAccess { destinationFile ->
      sourceFile.source().use { source ->
        destinationFile.sink().use { sink ->
          source.copyTo(sink)
        }
      }
    }
  }
}

/**
 * Errors thrown when file access cannot be granted.
 */
class FileAccessException(
  message: String,
) : IllegalStateException(message)

internal fun RawSource.readByteArrayLimited(maxBytes: Long): ByteArray {
  require(maxBytes >= 0) { "maxBytes must be non-negative." }
  val buffer = Buffer()
  var total = 0L
  while (true) {
    val read = readAtMostTo(buffer, COPY_BUFFER_SIZE_BYTES)
    if (read == -1L) break
    total += read
    if (total > maxBytes) {
      throw ContentIOException(ContentFailureReason.TOO_LARGE)
    }
  }
  return buffer.readByteArray()
}

internal fun RawSource.copyTo(
  sink: RawSink,
  maxBytes: Long = Long.MAX_VALUE,
): Long {
  require(maxBytes >= 0) { "maxBytes must be non-negative." }
  val buffer = Buffer()
  var total = 0L
  while (true) {
    val read = readAtMostTo(buffer, COPY_BUFFER_SIZE_BYTES)
    if (read == -1L) break
    total += read
    if (total > maxBytes) {
      throw ContentIOException(ContentFailureReason.TOO_LARGE)
    }
    sink.write(buffer, read)
  }
  sink.flush()
  return total
}

private const val COPY_BUFFER_SIZE_BYTES = 8_192L
