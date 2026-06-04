package com.airsaid.toolkit

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSURL
import platform.Foundation.pathExtension
import platform.UniformTypeIdentifiers.UTType

/**
 * iOS implementation of [PlatformFile].
 */
actual class PlatformFile internal constructor(
  internal val url: NSURL,
) {

  actual val name: String
    get() = url.lastPathComponent ?: ""

  actual val extension: String
    get() = url.pathExtension ?: ""

  actual val nameWithoutExtension: String
    get() = if (extension.isBlank()) name else name.removeSuffix(".$extension")

  actual val path: String
    get() = url.path ?: url.absoluteString.orEmpty()

  actual val absolutePath: String?
    get() = url.path

  @OptIn(ExperimentalForeignApi::class)
  actual suspend fun size(): Long? {
    val pathValue = url.path ?: return null
    val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(pathValue, null)
    val size = attrs?.get(NSFileSize) as? Number ?: return null
    return size.toLong()
  }

  actual suspend fun mimeType(): String? {
    val fileExtension = extension.takeIf { it.isNotBlank() } ?: return null
    return UTType.typeWithFilenameExtension(fileExtension)?.preferredMIMEType
  }

  @OptIn(ExperimentalForeignApi::class)
  actual suspend fun exists(): Boolean {
    val pathValue = url.path ?: return false
    return NSFileManager.defaultManager.fileExistsAtPath(pathValue)
  }

  actual suspend fun isDirectory(): Boolean {
    return url.hasDirectoryPath
  }

  actual suspend fun <T> withScopedAccess(block: suspend (PlatformFile) -> T): T {
    val ok = url.startAccessingSecurityScopedResource()
    return try {
      block(this)
    } finally {
      if (ok) {
        url.stopAccessingSecurityScopedResource()
      }
    }
  }
}

actual fun PlatformFile(path: String): PlatformFile {
  val url = if (path.startsWith("file://")) {
    NSURL(string = path)
  } else {
    NSURL.fileURLWithPath(path)
  } ?: throw IllegalArgumentException("Invalid file path.")
  return PlatformFile(url)
}

actual fun PlatformFile.source(): RawSource {
  return SystemFileSystem.source(Path(path))
}

actual fun PlatformFile.sink(append: Boolean): RawSink {
  return SystemFileSystem.sink(Path(path), append)
}
