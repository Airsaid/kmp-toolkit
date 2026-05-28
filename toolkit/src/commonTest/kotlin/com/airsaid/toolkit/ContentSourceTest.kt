package com.airsaid.toolkit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ContentSourceTest {

  @Test
  fun contentResolveOptionsDefaultToTenMegabytes() {
    assertEquals(10L * 1024L * 1024L, ContentResolveOptions().maxBytes)
  }

  @Test
  fun contentSourceDefaultsAreNull() {
    val bytes = ContentSource.Bytes(byteArrayOf(1))
    val url = ContentSource.Url("https://example.com/image.png")
    val filePath = ContentSource.FilePath("/tmp/image.png")
    val uri = ContentSource.Uri("file:///tmp/image.png")

    assertNull(bytes.mimeType)
    assertNull(bytes.fileNameHint)
    assertNull(url.mimeType)
    assertNull(url.fileNameHint)
    assertNull(filePath.mimeType)
    assertNull(filePath.fileNameHint)
    assertNull(uri.mimeType)
    assertNull(uri.fileNameHint)
  }

  @Test
  fun clipboardResultAndFailureReasonsAreAvailable() {
    val cause = IllegalStateException("denied")
    val failed = ClipboardResult.Failed(ClipboardFailureReason.ACCESS_DENIED, cause)

    assertIs<ClipboardResult.Success>(ClipboardResult.Success)
    assertEquals(ClipboardFailureReason.ACCESS_DENIED, failed.reason)
    assertEquals(cause, failed.cause)
    assertEquals(ClipboardFailureReason.TOO_LARGE, ClipboardFailureReason.valueOf("TOO_LARGE"))
  }

  @Test
  fun clipboardImageDataCarriesMetadata() {
    val data = ClipboardImageData(
      bytes = byteArrayOf(1, 2),
      mimeType = "image/png",
      fileNameHint = "image.png",
    )

    assertEquals("image/png", data.mimeType)
    assertEquals("image.png", data.fileNameHint)
    assertEquals(2, data.bytes.size)
  }

  @Test
  fun byteBackedModelsUseContentEquality() {
    assertEquals(
      ContentSource.Bytes(byteArrayOf(1, 2), "image/png", "image.png"),
      ContentSource.Bytes(byteArrayOf(1, 2), "image/png", "image.png"),
    )
    assertEquals(
      ClipboardImageData(byteArrayOf(1, 2), "image/png", "image.png"),
      ClipboardImageData(byteArrayOf(1, 2), "image/png", "image.png"),
    )
  }
}
