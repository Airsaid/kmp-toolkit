package com.airsaid.toolkit

/**
 * Provides cross-platform access to system file pickers.
 */
interface FileToolkit {

  suspend fun pickFile(
    options: FilePickerOptions = FilePickerOptions(),
  ): PlatformFile?

  /**
   * Opens a multiple-file picker.
   *
   * @param maxItems Maximum returned items. `null` or non-positive values do not limit selection.
   */
  suspend fun pickFiles(
    options: FilePickerOptions = FilePickerOptions(),
    maxItems: Int? = null,
  ): List<PlatformFile>

  suspend fun pickDirectory(
    options: DirectoryPickerOptions = DirectoryPickerOptions(),
  ): PlatformFile?

  /**
   * Creates or selects a writable file target without writing content to it.
   */
  suspend fun createFile(
    options: FileCreateOptions,
  ): PlatformFile?

  /**
   * Saves an image source to the platform gallery or photos library.
   */
  suspend fun saveImageToGallery(
    source: ContentSource,
  ): SaveFileResult
}

/**
 * Result of saving content to platform storage.
 */
sealed interface SaveFileResult {

  /**
   * The save request completed. [ref] is present only when the platform can expose a stable URI or path.
   */
  data class Success(
    val ref: SavedFileRef? = null,
  ) : SaveFileResult

  /**
   * The save request failed before completion.
   */
  data class Failed(
    val reason: SaveFileFailureReason,
    val cause: Throwable? = null,
  ) : SaveFileResult
}

/**
 * Stable reference to a saved file when available.
 */
sealed interface SavedFileRef {
  data class Uri(
    val uri: String,
  ) : SavedFileRef

  data class FilePath(
    val path: String,
  ) : SavedFileRef
}

/**
 * Reasons a file save request can fail before completion.
 */
enum class SaveFileFailureReason {
  INVALID_SOURCE,
  UNSUPPORTED_SOURCE,
  FILE_NOT_FOUND,
  ACCESS_DENIED,
  NETWORK_FAILED,
  TOO_LARGE,
  WRITE_FAILED,
}

/**
 * Factory object for creating [FileToolkit] instances.
 */
internal expect object FileToolkitFactory {

  /**
   * Creates a platform-specific [FileToolkit] instance.
   */
  fun create(): FileToolkit
}
