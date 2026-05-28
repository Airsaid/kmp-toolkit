package com.airsaid.toolkit

import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.kCFAllocatorDefault
import platform.Foundation.NSData
import platform.Photos.PHAssetChangeRequest
import platform.Photos.PHAuthorizationStatusDenied
import platform.Photos.PHAuthorizationStatusRestricted
import platform.Photos.PHPhotoLibrary
import platform.UIKit.UIImage

/**
 * iOS implementation of [FileToolkit].
 */
internal class FileToolkitImpl(
  private val picker: IosFilePicker,
) : FileToolkit {

  override suspend fun pickFile(options: FilePickerOptions): PlatformFile? {
    return picker.openFile(options)
  }

  override suspend fun pickFiles(options: FilePickerOptions, maxItems: Int?): List<PlatformFile> {
    return picker.openFiles(options, maxItems)
  }

  override suspend fun pickDirectory(options: DirectoryPickerOptions): PlatformFile? {
    return picker.openDirectory(options)
  }

  override suspend fun createFile(options: FileCreateOptions): PlatformFile? {
    return picker.createFile(options)
  }

  override suspend fun saveImageToGallery(source: ContentSource): SaveFileResult {
    val resolved = when (val result = IosContentSourceResolver().resolve(source, ContentResolveOptions())) {
      is ContentResolveResult.Success -> result.content
      is ContentResolveResult.Failed -> return SaveFileResult.Failed(
        reason = result.reason.toSaveFileFailureReason(),
        cause = result.cause,
      )
    }
    val image = resolved.bytes.toNSData()?.let { data -> UIImage(data = data) }
      ?: return SaveFileResult.Failed(SaveFileFailureReason.INVALID_SOURCE)
    return saveImageToPhotos(image)
  }
}

/**
 * iOS implementation of [FileToolkitFactory].
 */
internal actual object FileToolkitFactory {

  actual fun create(): FileToolkit {
    return FileToolkitImpl(IosFilePicker())
  }
}

private fun ContentResolveFailureReason.toSaveFileFailureReason(): SaveFileFailureReason {
  return when (this) {
    ContentResolveFailureReason.INVALID_SOURCE -> SaveFileFailureReason.INVALID_SOURCE
    ContentResolveFailureReason.UNSUPPORTED_SOURCE -> SaveFileFailureReason.UNSUPPORTED_SOURCE
    ContentResolveFailureReason.FILE_NOT_FOUND -> SaveFileFailureReason.FILE_NOT_FOUND
    ContentResolveFailureReason.ACCESS_DENIED -> SaveFileFailureReason.ACCESS_DENIED
    ContentResolveFailureReason.NETWORK_FAILED -> SaveFileFailureReason.NETWORK_FAILED
    ContentResolveFailureReason.TOO_LARGE -> SaveFileFailureReason.TOO_LARGE
    ContentResolveFailureReason.WRITE_FAILED -> SaveFileFailureReason.WRITE_FAILED
  }
}

private suspend fun saveImageToPhotos(image: UIImage): SaveFileResult {
  val status = PHPhotoLibrary.authorizationStatus()
  if (status == PHAuthorizationStatusDenied || status == PHAuthorizationStatusRestricted) {
    return SaveFileResult.Failed(SaveFileFailureReason.ACCESS_DENIED)
  }
  return suspendCoroutine { continuation ->
    PHPhotoLibrary.sharedPhotoLibrary().performChanges(
      changeBlock = {
        PHAssetChangeRequest.creationRequestForAssetFromImage(image)
      },
      completionHandler = { success, error ->
        if (success) {
          continuation.resume(SaveFileResult.Success())
        } else {
          val reason = if (error == null) {
            SaveFileFailureReason.ACCESS_DENIED
          } else {
            SaveFileFailureReason.WRITE_FAILED
          }
          continuation.resume(
            SaveFileResult.Failed(
              reason = reason,
              cause = error?.localizedDescription?.let(::IllegalStateException),
            )
          )
        }
      },
    )
  }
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
