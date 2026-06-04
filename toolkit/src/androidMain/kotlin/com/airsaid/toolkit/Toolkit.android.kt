package com.airsaid.toolkit

import android.content.Context

actual typealias ToolkitContext = Context

internal object AndroidToolkitContext {
  private var context: Context? = null

  fun initialize(context: Context) {
    this.context = context
  }

  fun require(): Context {
    return context ?: throw IllegalStateException(
      "Toolkit has not been initialized on Android. Call Toolkit.initialize(context) first."
    )
  }
}

actual object Toolkit {

  private var isInitialized: Boolean = false
  private var clipboardToolkit: ClipboardToolkit? = null
  private var hapticFeedback: HapticFeedback? = null
  private var networkMonitor: NetworkMonitor? = null
  private var keyboardMonitor: KeyboardMonitor? = null
  private var shareToolkit: ShareToolkit? = null
  private var contentIO: ContentIO? = null
  private var appLifecycleMonitor: AppLifecycleMonitor? = null
  private var appNavigator: AppNavigator? = null
  private var fileToolkit: FileToolkit? = null
  private var sensorToolkit: SensorToolkit? = null
  private var appDirectoryProvider: AppDirectoryProvider? = null
  private var appConfigReader: AppConfigReader? = null

  actual fun initialize(context: ToolkitContext) {
    if (isInitialized) {
      return
    }
    val applicationContext = context.applicationContext ?: context
    AndroidToolkitContext.initialize(applicationContext)
    AppDirectoryProviderFactory.initialize(applicationContext)
    AppInfoProvider.initialize(applicationContext)
    ActivityLifecycleRegistry.initialize(applicationContext)
    AppLifecycleMonitorFactory.initialize(applicationContext)
    ClipboardToolkitFactory.initialize(applicationContext)
    DeviceInfoProvider.initialize(applicationContext)
    HapticFeedbackFactory.initialize(applicationContext)
    NetworkMonitorFactory.initialize(applicationContext)
    AppNavigatorFactory.initialize(applicationContext)
    KeyboardMonitorFactory.initialize(applicationContext)
    ShareToolkitFactory.initialize(applicationContext)
    ContentIOFactory.initialize(applicationContext)
    FileToolkitFactory.initialize(applicationContext)
    SensorToolkitFactory.initialize(applicationContext)
    AppConfigReaderFactory.initialize(applicationContext)
    isInitialized = true
  }

  actual fun clipboard(): ClipboardToolkit {
    ensureInitialized()
    return cached(clipboardToolkit, ClipboardToolkitFactory::create) { clipboardToolkit = it }
  }

  actual fun haptics(): HapticFeedback {
    ensureInitialized()
    return cached(hapticFeedback, HapticFeedbackFactory::create) { hapticFeedback = it }
  }

  actual fun network(): NetworkMonitor {
    ensureInitialized()
    return cached(networkMonitor, NetworkMonitorFactory::create) { networkMonitor = it }
  }

  actual fun keyboard(): KeyboardMonitor {
    ensureInitialized()
    return cached(keyboardMonitor, KeyboardMonitorFactory::create) { keyboardMonitor = it }
  }

  actual fun share(): ShareToolkit {
    ensureInitialized()
    return cached(shareToolkit, ShareToolkitFactory::create) { shareToolkit = it }
  }

  actual fun contentIO(): ContentIO {
    ensureInitialized()
    return cached(contentIO, ContentIOFactory::create) { contentIO = it }
  }

  actual fun lifecycle(): AppLifecycleMonitor {
    ensureInitialized()
    return cached(appLifecycleMonitor, AppLifecycleMonitorFactory::create) {
      appLifecycleMonitor = it
    }
  }

  actual fun appInfo(): AppInfo {
    ensureInitialized()
    return AppInfoProvider.getAppInfo()
  }

  actual fun appDirectories(): AppDirectoryProvider {
    ensureInitialized()
    return cached(appDirectoryProvider, AppDirectoryProviderFactory::create) {
      appDirectoryProvider = it
    }
  }

  actual fun appConfig(): AppConfigReader {
    ensureInitialized()
    return cached(appConfigReader, AppConfigReaderFactory::create) {
      appConfigReader = it
    }
  }

  actual fun deviceInfo(): DeviceInfo {
    ensureInitialized()
    return DeviceInfoProvider.getDeviceInfo()
  }

  actual fun navigator(): AppNavigator {
    ensureInitialized()
    return cached(appNavigator, AppNavigatorFactory::create) { appNavigator = it }
  }

  actual fun files(): FileToolkit {
    ensureInitialized()
    return cached(fileToolkit, FileToolkitFactory::create) { fileToolkit = it }
  }

  actual fun sensors(): SensorToolkit {
    ensureInitialized()
    return cached(sensorToolkit, SensorToolkitFactory::create) { sensorToolkit = it }
  }

  actual val platform: PlatformType = PlatformType.Android

  private fun ensureInitialized() {
    if (!isInitialized) {
      throw IllegalStateException(
        "Toolkit has not been initialized on Android. " +
            "Call Toolkit.initialize(context) first."
      )
    }
  }

  private inline fun <T> cached(
    current: T?,
    create: () -> T,
    assign: (T) -> Unit,
  ): T {
    return current ?: create().also(assign)
  }
}
