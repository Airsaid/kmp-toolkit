package com.airsaid.toolkit

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import java.util.UUID

internal actual object AppNavigatorFactory {

  private var applicationContext: Context? = null

  /**
   * Must be initialized with an Android [Context] before opening platform destinations.
   */
  internal fun initialize(context: Context) {
    applicationContext = context.applicationContext
  }

  actual fun create(): AppNavigator {
    return AndroidAppNavigator(requireContext())
  }

  private fun requireContext(): Context {
    return applicationContext
      ?: throw IllegalStateException(
        "AppNavigatorFactory must be initialized with Context on Android. " +
            "Call Toolkit.initialize(context) first."
      )
  }
}

private class AndroidAppNavigator(
  private val context: Context,
) : AppNavigator {

  override fun openSystemSettings(): AppNavigationResult {
    return context.startActivitySafely(
      intent = buildSystemSettingsIntent(),
      destination = AppNavigationDestination.SYSTEM_SETTINGS,
    )
  }

  override fun openAppSettings(): AppNavigationResult {
    return context.startActivitySafely(
      intent = buildAppSettingsIntent(context.packageName),
      destination = AppNavigationDestination.APP_SETTINGS,
    )
  }

  override fun openAppPermissionSettings(): AppNavigationResult {
    return context.startFirstActivitySafely(
      attempts = buildAppPermissionSettingsIntents(context),
      fallbackDestination = AppNavigationDestination.APP_PERMISSION_SETTINGS,
    )
  }

  override fun openNotificationSettings(): AppNavigationResult {
    val destination = notificationSettingsDestinationFor(Build.VERSION.SDK_INT)
    val intent = buildNotificationSettingsIntent(context.packageName)
      ?: buildAppSettingsIntent(context.packageName)
    return context.startActivitySafely(intent = intent, destination = destination)
  }

  override fun openSpeechRecognitionSettings(): AppNavigationResult {
    return context.startFirstActivitySafely(
      attempts = buildSpeechRecognitionSettingsIntents(context),
      fallbackDestination = AppNavigationDestination.SPEECH_RECOGNITION_SETTINGS,
    )
  }

  override fun openTextToSpeechSettings(): AppNavigationResult {
    return context.startFirstActivitySafely(
      attempts = buildTextToSpeechSettingsIntents(context),
      fallbackDestination = AppNavigationDestination.TEXT_TO_SPEECH_SETTINGS,
    )
  }

  override fun openUrl(url: String): AppNavigationResult {
    val intent = buildUrlIntent(url) ?: return invalidInputResult()
    return context.startActivitySafely(
      intent = intent,
      destination = AppNavigationDestination.URL,
    )
  }

  override fun openContent(source: ContentSource): AppNavigationResult {
    val resolved = when (val result = AndroidContentOpenResolver(context).resolve(source)) {
      is AndroidContentOpenResolveResult.Success -> result.payload
      is AndroidContentOpenResolveResult.Failed -> return AppNavigationResult.Failed(
        result.reason,
        result.cause,
      )
    }
    val intent = buildContentIntent(context, resolved)
    return context.startActivitySafely(intent, AppNavigationDestination.CONTENT)
  }

  override fun openEmail(request: EmailNavigationRequest): AppNavigationResult {
    val normalizedRequest = request.normalizedOrNull() ?: return invalidInputResult()
    return context.startActivitySafely(
      intent = buildEmailIntent(normalizedRequest),
      destination = AppNavigationDestination.EMAIL,
    )
  }

  override fun openDial(phoneNumber: String): AppNavigationResult {
    val normalizedPhoneNumber = phoneNumber.trimToNull() ?: return invalidInputResult()
    return context.startActivitySafely(
      intent = buildDialIntent(normalizedPhoneNumber),
      destination = AppNavigationDestination.DIAL,
    )
  }

  override fun openSms(request: SmsNavigationRequest): AppNavigationResult {
    val normalizedRequest = request.normalizedOrNull() ?: return invalidInputResult()
    return context.startActivitySafely(
      intent = buildSmsIntent(normalizedRequest),
      destination = AppNavigationDestination.SMS,
    )
  }

  override fun openAppStoreDetails(request: AppStoreDetailsNavigationRequest): AppNavigationResult {
    val packageName = request.normalizedAndroidPackageName() ?: return invalidInputResult()
    val marketResult = context.startActivitySafely(
      intent = buildPlayStoreDetailsIntent(packageName),
      destination = AppNavigationDestination.APP_STORE_DETAILS,
    )
    return if (marketResult.isPresented) {
      marketResult
    } else {
      context.startActivitySafely(
        intent = buildPlayStoreWebIntent(packageName),
        destination = AppNavigationDestination.APP_STORE_DETAILS,
      )
    }
  }
}

internal fun buildAppPermissionSettingsIntents(context: Context): List<Intent> {
  return buildList {
    if (isXiaomiFamilyDevice(Build.MANUFACTURER, Build.BRAND)) {
      add(buildMiuiAppPermissionEditorIntent(context.packageName))
    }
    add(buildAppSettingsIntent(context.packageName))
  }
}

internal fun buildMiuiAppPermissionEditorIntent(packageName: String): Intent {
  return Intent(MIUI_APP_PERMISSION_EDITOR_ACTION)
    .setClassName(
      MIUI_SECURITY_CENTER_PACKAGE,
      MIUI_PERMISSION_EDITOR_ACTIVITY,
    )
    .putExtra(MIUI_EXTRA_PACKAGE_NAME, packageName)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun isXiaomiFamilyDevice(
  manufacturer: String?,
  brand: String?,
): Boolean {
  return manufacturer.equals("Xiaomi", ignoreCase = true) ||
    brand.equals("Xiaomi", ignoreCase = true) ||
    brand.equals("Redmi", ignoreCase = true) ||
    brand.equals("POCO", ignoreCase = true)
}

internal fun buildSpeechRecognitionSettingsIntents(context: Context): List<Intent> {
  return buildSpeechRecognitionSettingsIntents(
    appPackageName = context.packageName,
    defaultRecognitionPackage = resolveDefaultSpeechRecognitionPackage(context),
  )
}

internal fun buildSpeechRecognitionSettingsIntents(
  appPackageName: String,
  defaultRecognitionPackage: String?,
): List<Intent> {
  return speechRecognitionSettingsFallbackTargets(defaultRecognitionPackage).map { target ->
    when (target) {
      AndroidSettingsFallbackTarget.DEFAULT_SPEECH_RECOGNITION_APP ->
        buildAppSettingsIntent(defaultRecognitionPackage.orEmpty())
      AndroidSettingsFallbackTarget.VOICE_INPUT_SETTINGS ->
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      AndroidSettingsFallbackTarget.APP_SETTINGS ->
        buildAppSettingsIntent(appPackageName)
      AndroidSettingsFallbackTarget.TEXT_TO_SPEECH_SETTINGS,
      AndroidSettingsFallbackTarget.INSTALL_TTS_DATA,
      -> error("Unsupported speech recognition fallback target: $target")
    }
  }
}

internal fun resolveDefaultSpeechRecognitionPackage(context: Context): String? {
  return Settings.Secure
    .getString(context.contentResolver, VOICE_RECOGNITION_SERVICE_SETTING)
    ?.substringBefore('/')
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
}

internal fun buildTextToSpeechSettingsIntents(context: Context): List<Intent> {
  return buildTextToSpeechSettingsIntents(context.packageName)
}

internal fun buildTextToSpeechSettingsIntents(packageName: String): List<Intent> {
  return textToSpeechSettingsFallbackTargets().map { target ->
    when (target) {
      AndroidSettingsFallbackTarget.TEXT_TO_SPEECH_SETTINGS ->
        Intent(TEXT_TO_SPEECH_SETTINGS_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      AndroidSettingsFallbackTarget.INSTALL_TTS_DATA ->
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      AndroidSettingsFallbackTarget.APP_SETTINGS ->
        buildAppSettingsIntent(packageName)
      AndroidSettingsFallbackTarget.DEFAULT_SPEECH_RECOGNITION_APP,
      AndroidSettingsFallbackTarget.VOICE_INPUT_SETTINGS,
      -> error("Unsupported text-to-speech fallback target: $target")
    }
  }
}

internal enum class AndroidSettingsFallbackTarget {
  DEFAULT_SPEECH_RECOGNITION_APP,
  VOICE_INPUT_SETTINGS,
  TEXT_TO_SPEECH_SETTINGS,
  INSTALL_TTS_DATA,
  APP_SETTINGS,
}

internal fun speechRecognitionSettingsFallbackTargets(
  defaultRecognitionPackage: String?,
): List<AndroidSettingsFallbackTarget> {
  return buildList {
    if (!defaultRecognitionPackage.isNullOrBlank()) {
      add(AndroidSettingsFallbackTarget.DEFAULT_SPEECH_RECOGNITION_APP)
    }
    add(AndroidSettingsFallbackTarget.VOICE_INPUT_SETTINGS)
    add(AndroidSettingsFallbackTarget.APP_SETTINGS)
  }
}

internal fun textToSpeechSettingsFallbackTargets(): List<AndroidSettingsFallbackTarget> {
  return listOf(
    AndroidSettingsFallbackTarget.TEXT_TO_SPEECH_SETTINGS,
    AndroidSettingsFallbackTarget.INSTALL_TTS_DATA,
    AndroidSettingsFallbackTarget.APP_SETTINGS,
  )
}

internal fun buildSystemSettingsIntent(): Intent {
  return Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun buildAppSettingsIntent(packageName: String): Intent {
  return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    .setData(Uri.parse(buildPackageUriString(packageName)))
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun buildPackageUriString(packageName: String): String {
  return "package:${encodeUriComponent(packageName, allowed = URI_OPAQUE_ALLOWED)}"
}

internal fun buildUrlIntent(url: String): Intent? {
  val uri = url.trimToNull()?.let(Uri::parse) ?: return null
  if (uri.scheme.isNullOrBlank()) {
    return null
  }
  return Intent(Intent.ACTION_VIEW, uri)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun buildNotificationSettingsIntent(
  packageName: String,
  sdkInt: Int = Build.VERSION.SDK_INT,
): Intent? {
  return if (sdkInt >= Build.VERSION_CODES.O) {
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
      .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  } else {
    null
  }
}

internal fun notificationSettingsDestinationFor(sdkInt: Int): AppNavigationDestination {
  return if (sdkInt >= Build.VERSION_CODES.O) {
    AppNavigationDestination.NOTIFICATION_SETTINGS
  } else {
    AppNavigationDestination.APP_SETTINGS
  }
}

internal fun buildEmailIntent(request: EmailNavigationRequest): Intent {
  return Intent(Intent.ACTION_SENDTO).apply {
    data = Uri.parse(buildMailToUriString(request.recipients))
    putExtra(Intent.EXTRA_EMAIL, request.recipients.toTypedArray())
    request.subject?.let { subject -> putExtra(Intent.EXTRA_SUBJECT, subject) }
    request.body?.let { body -> putExtra(Intent.EXTRA_TEXT, body) }
  }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun buildDialIntent(phoneNumber: String): Intent {
  return Intent(Intent.ACTION_DIAL, Uri.parse(buildTelUriString(phoneNumber)))
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun buildSmsIntent(request: SmsNavigationRequest): Intent {
  return Intent(Intent.ACTION_SENDTO).apply {
    data = Uri.parse(buildSmsUriString(request.phoneNumber))
    request.body?.let { body -> putExtra("sms_body", body) }
  }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun buildPlayStoreDetailsIntent(packageName: String): Intent {
  return Intent(Intent.ACTION_VIEW, Uri.parse(buildPlayStoreDetailsUriString(packageName)))
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun buildPlayStoreWebIntent(packageName: String): Intent {
  return Intent(Intent.ACTION_VIEW, Uri.parse(buildPlayStoreWebUriString(packageName)))
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun buildContentIntent(
  context: Context,
  payload: AndroidContentOpenPayload,
): Intent {
  return Intent(Intent.ACTION_VIEW).apply {
    if (payload.mimeType.isNullOrBlank() || payload.uri.scheme in setOf("http", "https")) {
      data = payload.uri
    } else {
      setDataAndType(payload.uri, payload.mimeType)
    }
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (payload.uri.scheme == "content") {
      clipData = ClipData.newUri(context.contentResolver, CONTENT_CLIP_LABEL, payload.uri)
    }
  }
}

internal fun buildMailToUriString(recipients: List<String>): String {
  val encodedRecipients = recipients.joinToString(",") { recipient ->
    encodeUriComponent(recipient, allowed = MAILTO_RECIPIENT_ALLOWED)
  }
  return "mailto:$encodedRecipients"
}

internal fun buildTelUriString(phoneNumber: String): String {
  return "tel:${encodeUriComponent(phoneNumber, allowed = PHONE_ALLOWED)}"
}

internal fun buildSmsUriString(phoneNumber: String): String {
  return "smsto:${encodeUriComponent(phoneNumber, allowed = PHONE_ALLOWED)}"
}

internal fun buildPlayStoreDetailsUriString(packageName: String): String {
  return "market://details?id=${encodeUriComponent(packageName)}"
}

internal fun buildPlayStoreWebUriString(packageName: String): String {
  return "https://play.google.com/store/apps/details?id=${encodeUriComponent(packageName)}"
}

private const val URI_UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
private const val URI_OPAQUE_ALLOWED = "$URI_UNRESERVED."
private const val MAILTO_RECIPIENT_ALLOWED = "$URI_UNRESERVED@+,"
private const val PHONE_ALLOWED = "$URI_UNRESERVED+()-."

private fun encodeUriComponent(
  value: String,
  allowed: String = URI_UNRESERVED,
): String {
  val builder = StringBuilder()
  value.forEach { char ->
    if (char.code < 128 && allowed.contains(char)) {
      builder.append(char)
    } else {
      char.toString().encodeToByteArray().forEach { byte ->
        val valueByte = byte.toInt() and 0xFF
        builder.append('%')
        builder.append(valueByte.toString(16).uppercase().padStart(2, '0'))
      }
    }
  }
  return builder.toString()
}

private fun Context.startActivitySafely(
  intent: Intent,
  destination: AppNavigationDestination,
): AppNavigationResult {
  return try {
    startActivity(intent)
    AppNavigationResult.Presented(destination)
  } catch (error: ActivityNotFoundException) {
    AppNavigationResult.Failed(AppNavigationFailureReason.NO_TARGET, error)
  } catch (error: SecurityException) {
    AppNavigationResult.Failed(AppNavigationFailureReason.SECURITY_DENIED, error)
  } catch (error: RuntimeException) {
    AppNavigationResult.Failed(AppNavigationFailureReason.PRESENTATION_FAILED, error)
  }
}

private fun Context.startFirstActivitySafely(
  attempts: List<Intent>,
  fallbackDestination: AppNavigationDestination,
): AppNavigationResult {
  var lastFailure: AppNavigationResult.Failed? = null
  attempts.forEachIndexed { index, intent ->
    val destination = if (index == attempts.lastIndex && intent.isCurrentAppSettings(packageName)) {
      AppNavigationDestination.APP_SETTINGS
    } else {
      fallbackDestination
    }
    when (val result = startActivitySafely(intent, destination)) {
      is AppNavigationResult.Presented -> return result
      is AppNavigationResult.Failed -> lastFailure = result
    }
  }
  return lastFailure ?: AppNavigationResult.Failed(AppNavigationFailureReason.NO_TARGET)
}

private fun Intent.isCurrentAppSettings(packageName: String): Boolean {
  return action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS &&
    data?.scheme == "package" &&
    data?.schemeSpecificPart == packageName
}

internal data class AndroidContentOpenPayload(
  val uri: Uri,
  val mimeType: String?,
)

private sealed interface AndroidContentOpenResolveResult {
  data class Success(
    val payload: AndroidContentOpenPayload,
  ) : AndroidContentOpenResolveResult

  data class Failed(
    val reason: AppNavigationFailureReason,
    val cause: Throwable? = null,
  ) : AndroidContentOpenResolveResult
}

private class AndroidContentOpenResolver(
  private val context: Context,
) {

  fun resolve(source: ContentSource): AndroidContentOpenResolveResult {
    return when (source) {
      is ContentSource.Bytes -> resolveBytes(source)
      is ContentSource.Url -> resolveUrl(source)
      is ContentSource.FilePath -> resolveFilePath(source)
      is ContentSource.Uri -> resolveUri(source)
      is ContentSource.PlatformFile -> resolvePlatformFile(source)
    }
  }

  private fun resolveBytes(source: ContentSource.Bytes): AndroidContentOpenResolveResult {
    if (source.bytes.isEmpty()) {
      return AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    }
    val uri = ContentOpenFileStore.writeBytes(
      context = context,
      bytes = source.bytes,
      mimeType = source.mimeType,
      fileNameHint = source.fileNameHint,
    ) ?: return AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.PRESENTATION_FAILED)
    return AndroidContentOpenResolveResult.Success(AndroidContentOpenPayload(uri, source.mimeType))
  }

  private fun resolveUrl(source: ContentSource.Url): AndroidContentOpenResolveResult {
    val rawUrl = source.url.trim()
    if (rawUrl.isEmpty()) {
      return AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    }
    val uri = rawUrl.toUri()
    return when (uri.scheme) {
      "http",
      "https",
      -> AndroidContentOpenResolveResult.Success(
        AndroidContentOpenPayload(uri, source.mimeType),
      )
      else -> AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.UNSUPPORTED_SOURCE)
    }
  }

  private fun resolveFilePath(source: ContentSource.FilePath): AndroidContentOpenResolveResult {
    val rawPath = source.path.trim()
    if (rawPath.isEmpty()) {
      return AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    }
    val file = if (rawPath.startsWith("file://")) {
      File(rawPath.toUri().path.orEmpty())
    } else {
      File(rawPath)
    }
    return resolveFile(file, source.mimeType, source.fileNameHint)
  }

  private fun resolveUri(source: ContentSource.Uri): AndroidContentOpenResolveResult {
    val rawUri = source.uri.trim()
    if (rawUri.isEmpty()) {
      return AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.INVALID_INPUT)
    }
    val uri = rawUri.toUri()
    return when (uri.scheme) {
      "content" -> AndroidContentOpenResolveResult.Success(
        AndroidContentOpenPayload(uri, source.mimeType ?: context.contentResolver.getType(uri)),
      )
      "file" -> resolveFile(
        file = File(uri.path.orEmpty()),
        mimeType = source.mimeType,
        fileNameHint = source.fileNameHint ?: uri.lastPathSegment,
      )
      "http",
      "https",
      -> AndroidContentOpenResolveResult.Success(AndroidContentOpenPayload(uri, source.mimeType))
      else -> AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.UNSUPPORTED_SOURCE)
    }
  }

  private fun resolvePlatformFile(source: ContentSource.PlatformFile): AndroidContentOpenResolveResult {
    val uri = source.file.uri
    return AndroidContentOpenResolveResult.Success(
      AndroidContentOpenPayload(
        uri = uri,
        mimeType = source.mimeType ?: context.contentResolver.getType(uri),
      )
    )
  }

  private fun resolveFile(
    file: File,
    mimeType: String?,
    fileNameHint: String?,
  ): AndroidContentOpenResolveResult {
    if (!file.exists() || file.isDirectory) {
      return AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.FILE_NOT_FOUND)
    }
    if (!file.canRead()) {
      return AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.ACCESS_DENIED)
    }
    val uri = ContentOpenFileStore.copyFile(context, file, mimeType, fileNameHint)
      ?: return AndroidContentOpenResolveResult.Failed(AppNavigationFailureReason.PRESENTATION_FAILED)
    return AndroidContentOpenResolveResult.Success(
      AndroidContentOpenPayload(
        uri = uri,
        mimeType = mimeType ?: file.name.guessMimeType(),
      )
    )
  }
}

private object ContentOpenFileStore {
  private const val CACHE_DIR = "toolkit_content"

  fun writeBytes(
    context: Context,
    bytes: ByteArray,
    mimeType: String?,
    fileNameHint: String?,
  ): Uri? {
    return try {
      val extension = ShareMimeTypes.extensionFrom(
        mimeType,
        fileNameHint?.substringAfterLast('.', missingDelimiterValue = "")?.ifBlank { "bin" } ?: "bin",
      )
      val target = createTargetFile(context, extension, fileNameHint)
      target.outputStream().use { output -> output.write(bytes) }
      buildFileUri(context, target)
    } catch (_: IOException) {
      null
    } catch (_: IllegalArgumentException) {
      null
    } catch (_: SecurityException) {
      null
    }
  }

  fun copyFile(
    context: Context,
    file: File,
    mimeType: String?,
    fileNameHint: String?,
  ): Uri? {
    return try {
      val extension = ShareMimeTypes.extensionFrom(
        mimeType,
        file.extension.ifBlank { "bin" },
      )
      val target = createTargetFile(context, extension, fileNameHint ?: file.name)
      file.inputStream().use { input ->
        target.outputStream().use { output ->
          input.copyTo(output)
        }
      }
      buildFileUri(context, target)
    } catch (_: IOException) {
      null
    } catch (_: IllegalArgumentException) {
      null
    } catch (_: SecurityException) {
      null
    }
  }

  private fun createTargetFile(
    context: Context,
    extension: String,
    fileNameHint: String?,
  ): File {
    val dir = File(context.cacheDir, CACHE_DIR)
    if (!dir.exists()) {
      dir.mkdirs()
    }
    val fileName = fileNameHint.sanitizeContentFileName(extension)
    return File(dir, "${UUID.randomUUID()}_$fileName")
  }

  private fun buildFileUri(context: Context, file: File): Uri {
    return FileProvider.getUriForFile(
      context,
      "${context.packageName}.toolkit-clipboard",
      file,
    )
  }
}

private fun String.guessMimeType(): String? {
  return android.webkit.MimeTypeMap.getSingleton()
    .getMimeTypeFromExtension(substringAfterLast('.', missingDelimiterValue = "").lowercase())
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

private const val MIUI_APP_PERMISSION_EDITOR_ACTION = "miui.intent.action.APP_PERM_EDITOR"
private const val MIUI_SECURITY_CENTER_PACKAGE = "com.miui.securitycenter"
private const val MIUI_PERMISSION_EDITOR_ACTIVITY =
  "com.miui.permcenter.permissions.PermissionsEditorActivity"
private const val MIUI_EXTRA_PACKAGE_NAME = "extra_pkgname"
private const val VOICE_RECOGNITION_SERVICE_SETTING = "voice_recognition_service"
private const val TEXT_TO_SPEECH_SETTINGS_ACTION = "android.speech.tts.engine.TTS_SETTINGS"
private const val CONTENT_CLIP_LABEL = "content"
