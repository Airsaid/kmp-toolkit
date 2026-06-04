package com.airsaid.toolkit

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * Android implementation of [PlatformFile].
 */
actual class PlatformFile internal constructor(
  private val context: Context,
  internal val androidFile: AndroidPlatformFile,
) {

  internal constructor(
    context: Context,
    uri: Uri,
  ) : this(context, resolveAndroidPlatformFile(uri))

  private val documentFile: DocumentFile? by lazy {
    when (val file = androidFile) {
      is AndroidPlatformFile.FileWrapper -> null
      is AndroidPlatformFile.UriWrapper -> when (resolveDocumentFileUriType(file.uri)) {
        DocumentFileUriType.TREE -> DocumentFile.fromTreeUri(context, file.uri)
        DocumentFileUriType.SINGLE -> DocumentFile.fromSingleUri(context, file.uri)
      }
    }
  }

  actual val name: String
    get() = when (val file = androidFile) {
      is AndroidPlatformFile.FileWrapper -> file.file.name
      is AndroidPlatformFile.UriWrapper -> documentFile?.name ?: queryDisplayName().orEmpty()
    }

  actual val extension: String
    get() = name.substringAfterLast('.', missingDelimiterValue = "")

  actual val nameWithoutExtension: String
    get() = if (extension.isBlank()) name else name.removeSuffix(".$extension")

  actual val path: String
    get() = when (val file = androidFile) {
      is AndroidPlatformFile.FileWrapper -> file.file.path
      is AndroidPlatformFile.UriWrapper -> file.uri.toString()
    }

  actual val absolutePath: String?
    get() = when (val file = androidFile) {
      is AndroidPlatformFile.FileWrapper -> file.file.absolutePath
      is AndroidPlatformFile.UriWrapper -> null
    }

  actual suspend fun size(): Long? = withContext(Dispatchers.IO) {
    when (val file = androidFile) {
      is AndroidPlatformFile.FileWrapper -> file.file.length().takeIf { it > 0L || file.file.exists() }
      is AndroidPlatformFile.UriWrapper -> {
        val queriedSize = querySize()
        if (queriedSize != null) return@withContext queriedSize
        val documentSize = documentFile?.length()
        documentSize?.takeIf { it > 0L }
      }
    }
  }

  actual suspend fun mimeType(): String? = withContext(Dispatchers.IO) {
    when (val file = androidFile) {
      is AndroidPlatformFile.FileWrapper -> file.file.extension.mimeTypeFromExtension()
      is AndroidPlatformFile.UriWrapper -> documentFile?.type ?: runCatching {
        context.contentResolver.getType(file.uri)
      }.getOrNull() ?: extension.mimeTypeFromExtension()
    }
  }

  actual suspend fun exists(): Boolean = withContext(Dispatchers.IO) {
    when (val file = androidFile) {
      is AndroidPlatformFile.FileWrapper -> file.file.exists()
      is AndroidPlatformFile.UriWrapper -> documentFile?.exists() ?: (queryDisplayName() != null)
    }
  }

  actual suspend fun isDirectory(): Boolean = withContext(Dispatchers.IO) {
    when (val file = androidFile) {
      is AndroidPlatformFile.FileWrapper -> file.file.isDirectory
      is AndroidPlatformFile.UriWrapper -> {
        val document = documentFile
        if (document != null) return@withContext document.isDirectory
        val type = runCatching { context.contentResolver.getType(file.uri) }.getOrNull()
        type == DocumentsContract.Document.MIME_TYPE_DIR
      }
    }
  }

  actual suspend fun <T> withScopedAccess(block: suspend (PlatformFile) -> T): T {
    return block(this)
  }

  private fun queryDisplayName(): String? {
    return queryColumn(OpenableColumns.DISPLAY_NAME)?.takeIf { it.isNotBlank() }
  }

  private fun querySize(): Long? {
    return queryColumn(OpenableColumns.SIZE)?.toLongOrNull()
  }

  private fun queryColumn(column: String): String? {
    val uri = (androidFile as? AndroidPlatformFile.UriWrapper)?.uri ?: return null
    val resolver: ContentResolver = context.contentResolver
    val cursor = try {
      resolver.query(uri, arrayOf(column), null, null, null) ?: return null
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
}

internal sealed interface AndroidPlatformFile {
  data class FileWrapper(
    val file: File,
  ) : AndroidPlatformFile

  data class UriWrapper(
    val uri: Uri,
  ) : AndroidPlatformFile
}

actual fun PlatformFile(path: String): PlatformFile {
  val context = AndroidToolkitContext.require()
  val rawPath = path.trim()
  val file = if (rawPath.startsWith("content://", ignoreCase = true) ||
    rawPath.startsWith("file://", ignoreCase = true)
  ) {
    resolveAndroidPlatformFile(rawPath.toUri())
  } else {
    AndroidPlatformFile.FileWrapper(File(rawPath))
  }
  return PlatformFile(context, file)
}

actual fun PlatformFile.source(): RawSource {
  return when (val file = androidFile) {
    is AndroidPlatformFile.FileWrapper -> SystemFileSystem.source(Path(file.file.path))
    is AndroidPlatformFile.UriWrapper -> AndroidToolkitContext.require().contentResolver
      .openInputStream(file.uri)
      ?.asSource()
      ?: throw FileAccessException("Could not open input stream for URI.")
  }
}

actual fun PlatformFile.sink(append: Boolean): RawSink {
  return when (val file = androidFile) {
    is AndroidPlatformFile.FileWrapper -> SystemFileSystem.sink(Path(file.file.path), append)
    is AndroidPlatformFile.UriWrapper -> {
      val mode = if (append) "wa" else "wt"
      AndroidToolkitContext.require().contentResolver
        .openOutputStream(file.uri, mode)
        ?.asSink()
        ?: throw FileAccessException("Could not open output stream for URI.")
    }
  }
}

internal enum class DocumentFileUriType {
  SINGLE,
  TREE,
}

internal fun resolveDocumentFileUriType(uri: Uri): DocumentFileUriType {
  return if (DocumentsContract.isTreeUri(uri) || resolveDocumentFileUriType(uri.pathSegments) == DocumentFileUriType.TREE) {
    DocumentFileUriType.TREE
  } else {
    DocumentFileUriType.SINGLE
  }
}

internal fun resolveDocumentFileUriType(pathSegments: List<String>): DocumentFileUriType {
  return if (pathSegments.firstOrNull() == "tree") {
    DocumentFileUriType.TREE
  } else {
    DocumentFileUriType.SINGLE
  }
}

internal fun File.toPlatformFile(context: Context): PlatformFile {
  return PlatformFile(context, AndroidPlatformFile.FileWrapper(this))
}

internal fun Uri.toPlatformFile(context: Context): PlatformFile {
  return PlatformFile(context, this)
}

private fun resolveAndroidPlatformFile(uri: Uri): AndroidPlatformFile {
  return if (uri.scheme.equals("file", ignoreCase = true)) {
    AndroidPlatformFile.FileWrapper(File(uri.path.orEmpty()))
  } else {
    AndroidPlatformFile.UriWrapper(uri)
  }
}

private fun String.mimeTypeFromExtension(): String? {
  val safeExtension = trim().lowercase().takeIf { it.isNotEmpty() } ?: return null
  return MimeTypeMap.getSingleton().getMimeTypeFromExtension(safeExtension)
}
