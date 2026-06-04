package com.airsaid.toolkit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContentSourceTest {

  @Test
  fun contentResolveOptionsDefaultToTenMegabytes() {
    assertEquals(10L * 1024L * 1024L, ContentResolveOptions().maxBytes)
  }

  @Test
  fun contentSourceDefaultsAreNull() {
    val bytes = ContentSource.Bytes(byteArrayOf(1))
    val url = ContentSource.Url("https://example.com/image.png")

    assertNull(bytes.mimeType)
    assertNull(bytes.fileName)
    assertNull(url.mimeType)
    assertNull(url.fileName)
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
    assertEquals(
      ResolvedContent(byteArrayOf(1, 2), "image/png", "image.png"),
      ResolvedContent(byteArrayOf(1, 2), "image/png", "image.png"),
    )
  }

  @Test
  fun contentResultsAndFailureReasonsAreAvailable() {
    val content = ResolvedContent(byteArrayOf(1), "text/plain", "note.txt")
    val readSuccess = ContentReadResult.Success(content)
    val readFailed = ContentReadResult.Failed(ContentFailureReason.TOO_LARGE)
    val writeFailed = ContentWriteResult.Failed(ContentFailureReason.WRITE_FAILED)
    val galleryFailed = ImageGallerySaveResult.Failed(ContentFailureReason.ACCESS_DENIED)

    assertEquals(content, readSuccess.content)
    assertEquals(ContentFailureReason.TOO_LARGE, readFailed.reason)
    assertEquals(ContentFailureReason.WRITE_FAILED, writeFailed.reason)
    assertEquals(ContentFailureReason.ACCESS_DENIED, galleryFailed.reason)
    assertTrue(ContentFailureReason.entries.contains(ContentFailureReason.NETWORK_FAILED))
  }

  @Test
  fun contentOptionsExposeDefaults() {
    assertEquals("toolkit_content", CacheContentOptions().directoryName)
    assertEquals(DEFAULT_MAX_CONTENT_BYTES, CacheContentOptions().maxBytes)
    assertEquals(true, ImageGallerySaveOptions("image.png", "image/png").fallbackToCache)
  }
}
