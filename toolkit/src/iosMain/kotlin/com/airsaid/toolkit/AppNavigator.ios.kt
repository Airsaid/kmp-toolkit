package com.airsaid.toolkit

import platform.Foundation.NSCharacterSet
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSString
import platform.Foundation.NSUUID
import platform.Foundation.NSURL
import platform.Foundation.stringByAddingPercentEncodingWithAllowedCharacters
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.kCFAllocatorDefault

internal actual object AppNavigatorFactory {

  actual fun create(): AppNavigator {
    return IosAppNavigator
  }
}

private object IosAppNavigator : AppNavigator {

  override fun openSystemSettings(): AppNavigationResult {
    return AppNavigationResult.Failed(AppNavigationFailureReason.UNSUPPORTED_DESTINATION)
  }

  override fun openAppSettings(): AppNavigationResult {
    return openAppSettingsInternal()
  }

  override fun openAppPermissionSettings(): AppNavigationResult {
    return openAppSettingsInternal()
  }

  override fun openNotificationSettings(): AppNavigationResult {
    return openAppSettingsInternal()
  }

  override fun openSpeechRecognitionSettings(): AppNavigationResult {
    return openAppSettingsInternal()
  }

  override fun openTextToSpeechSettings(): AppNavigationResult {
    return openAppSettingsInternal()
  }

  override fun openUrl(url: String): AppNavigationResult {
    val normalizedUrl = url.trimToNull() ?: return invalidInputResult()
    return openUrlString(normalizedUrl, AppNavigationDestination.URL)
  }

  override fun openContent(source: ContentSource): AppNavigationResult {
    val url = when (val result = IosContentOpenResolver.resolve(source)) {
      is IosContentOpenResolveResult.Success -> result.url
      is IosContentOpenResolveResult.Failed -> return AppNavigationResult.Failed(
        result.reason,
        result.cause,
      )
    }
    return openUrl(url, AppNavigationDestination.CONTENT)
  }

  override fun openEmail(request: EmailNavigationRequest): AppNavigationResult {
    val normalizedRequest = request.normalizedOrNull() ?: return invalidInputResult()
    return openUrlString(
      url = buildMailToUrlString(normalizedRequest),
      destination = AppNavigationDestination.EMAIL,
    )
  }

  override fun openDial(phoneNumber: String): AppNavigationResult {
    val normalizedPhoneNumber = phoneNumber.trimToNull() ?: return invalidInputResult()
    return openUrlString(
      url = "tel:${encodeUrlPath(normalizedPhoneNumber)}",
      destination = AppNavigationDestination.DIAL,
    )
  }

  override fun openSms(request: SmsNavigationRequest): AppNavigationResult {
    val normalizedRequest = request.normalizedOrNull() ?: return invalidInputResult()
    return openUrlString(
      url = buildSmsUrlString(normalizedRequest),
      destination = AppNavigationDestination.SMS,
    )
  }

  override fun openAppStoreDetails(request: AppStoreDetailsNavigationRequest): AppNavigationResult {
    val appId = request.normalizedIosAppId() ?: return invalidInputResult()
    return openUrlString(
      url = buildAppStoreDetailsUrlString(appId),
      destination = AppNavigationDestination.APP_STORE_DETAILS,
    )
  }
}

private fun openAppSettingsInternal(): AppNavigationResult {
  val url = NSURL(string = UIApplicationOpenSettingsURLString)
    ?: return AppNavigationResult.Failed(AppNavigationFailureReason.PRESENTATION_FAILED)
  return openUrl(url, AppNavigationDestination.APP_SETTINGS)
}

private fun openUrlString(
  url: String,
  destination: AppNavigationDestination,
): AppNavigationResult {
  val targetUrl = NSURL(string = url) ?: return invalidInputResult()
  if (targetUrl.scheme == null) {
    return invalidInputResult()
  }
  return openUrl(targetUrl, destination)
}

private fun openUrl(
  url: NSURL,
  destination: AppNavigationDestination,
): AppNavigationResult {
  val application = UIApplication.sharedApplication
  return if (application.canOpenURL(url)) {
    application.openURL(url, options = emptyMap<Any?, Any?>(), completionHandler = null)
    AppNavigationResult.Presented(destination)
  } else {
    AppNavigationResult.Failed(AppNavigationFailureReason.NO_TARGET)
  }
}

private fun buildMailToUrlString(request: EmailNavigationRequest): String {
  val recipients = request.recipients.joinToString(",") { recipient -> encodeUrlPath(recipient) }
  val queryItems = mutableListOf<String>()
  request.subject?.let { subject -> queryItems.add("subject=${encodeUrlQuery(subject)}") }
  request.body?.let { body -> queryItems.add("body=${encodeUrlQuery(body)}") }
  val query = if (queryItems.isEmpty()) "" else "?${queryItems.joinToString("&")}"
  return "mailto:$recipients$query"
}

private fun buildSmsUrlString(request: SmsNavigationRequest): String {
  val phoneNumber = encodeUrlPath(request.phoneNumber)
  return request.body?.let { body ->
    "sms:$phoneNumber?body=${encodeUrlQuery(body)}"
  } ?: "sms:$phoneNumber"
}

private fun buildAppStoreDetailsUrlString(appId: String): String {
  return "itms-apps://apps.apple.com/app/id${encodeUrlPath(appId)}"
}

private fun encodeUrlPath(value: String): String {
  val allowed = NSCharacterSet.characterSetWithCharactersInString(
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~@+,"
  )
  return (value as NSString).stringByAddingPercentEncodingWithAllowedCharacters(allowed) ?: value
}

private fun encodeUrlQuery(value: String): String {
  val allowed = NSCharacterSet.characterSetWithCharactersInString(
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
  )
  return (value as NSString).stringByAddingPercentEncodingWithAllowedCharacters(allowed) ?: value
}

private sealed interface IosContentOpenResolveResult {
  data class Success(
    val url: NSURL,
  ) : IosContentOpenResolveResult

  data class Failed(
    val reason: AppNavigationFailureReason,
    val cause: Throwable? = null,
  ) : IosContentOpenResolveResult
}

private object IosContentOpenResolver {

  fun resolve(source: ContentSource): IosContentOpenResolveResult {
    return when (source) {
      is ContentSource.Bytes -> resolveBytes(source)
      is ContentSource.Url -> resolveUrl(source)
      is ContentSource.FilePath -> resolveFilePath(source)
      is ContentSource.Uri -> resolveUri(source)
      is ContentSource.PlatformFile -> resolveFileUrl(source.file.url)
    }
  }

  private fun resolveBytes(source: ContentSource.Bytes): IosContentOpenResolveResult {
    if (source.bytes.isEmpty()) {
      return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    }
    val data = source.bytes.toNSData()
      ?: return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.PRESENTATION_FAILED)
    val extension = ShareMimeTypes.extensionFrom(
      source.mimeType,
      source.fileNameHint?.substringAfterLast('.', missingDelimiterValue = "")?.ifBlank { "bin" } ?: "bin",
    )
    val fileName = source.fileNameHint.sanitizeContentFileName(extension)
    val path = "${NSTemporaryDirectory()}/${NSUUID.UUID().UUIDString}_$fileName"
    val created = NSFileManager.defaultManager.createFileAtPath(path, data, null)
    if (!created) {
      return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.PRESENTATION_FAILED)
    }
    return IosContentOpenResolveResult.Success(NSURL.fileURLWithPath(path))
  }

  private fun resolveUrl(source: ContentSource.Url): IosContentOpenResolveResult {
    val rawUrl = source.url.trim()
    if (rawUrl.isEmpty()) {
      return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    }
    val url = NSURL(string = rawUrl)
      ?: return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    return when (url.scheme?.lowercase()) {
      "http",
      "https",
      -> IosContentOpenResolveResult.Success(url)
      else -> IosContentOpenResolveResult.Failed(AppNavigationFailureReason.UNSUPPORTED_SOURCE)
    }
  }

  private fun resolveFilePath(source: ContentSource.FilePath): IosContentOpenResolveResult {
    val rawPath = source.path.trim()
    if (rawPath.isEmpty()) {
      return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    }
    val url = if (rawPath.startsWith("file://")) {
      NSURL(string = rawPath)
    } else {
      NSURL.fileURLWithPath(rawPath)
    } ?: return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    return resolveFileUrl(url)
  }

  private fun resolveUri(source: ContentSource.Uri): IosContentOpenResolveResult {
    val rawUri = source.uri.trim()
    if (rawUri.isEmpty()) {
      return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    }
    val url = NSURL(string = rawUri)
      ?: return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    return when (url.scheme?.lowercase()) {
      "file" -> resolveFileUrl(url)
      "http",
      "https",
      -> IosContentOpenResolveResult.Success(url)
      else -> IosContentOpenResolveResult.Failed(AppNavigationFailureReason.UNSUPPORTED_SOURCE)
    }
  }

  private fun resolveFileUrl(url: NSURL): IosContentOpenResolveResult {
    val path = url.path ?: return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    if (!NSFileManager.defaultManager.fileExistsAtPath(path)) {
      return IosContentOpenResolveResult.Failed(AppNavigationFailureReason.FILE_NOT_FOUND)
    }
    return IosContentOpenResolveResult.Success(url)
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

private fun String?.sanitizeContentFileName(fallbackExtension: String): String {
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
