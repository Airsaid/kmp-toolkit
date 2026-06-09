package com.airsaid.toolkit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FileOptionsTest {

  @Test
  fun buildsFileNameWithExtension() {
    assertEquals("document.txt", buildPlatformFileName("document", "txt"))
    assertEquals("document.txt", buildPlatformFileName("document", ".txt"))
    assertEquals("document.txt", buildPlatformFileName("document", " txt "))
    assertEquals("document.txt", buildPlatformFileName("document.txt", "txt"))
    assertEquals("document", buildPlatformFileName("document", null))
    assertEquals("document", buildPlatformFileName("document", ""))
  }

  @Test
  fun limitsFileSelectionWhenMaxItemsIsPositive() {
    val items = listOf("a", "b", "c")

    assertEquals(listOf("a", "b"), limitFileSelection(items, maxItems = 2))
    assertEquals(items, limitFileSelection(items, maxItems = null))
    assertEquals(items, limitFileSelection(items, maxItems = 0))
    assertEquals(items, limitFileSelection(items, maxItems = -1))
  }

  @Test
  fun fileSizeCanBeUnknown() {
    val unknownSize: Long? = null
    val emptyFileSize: Long? = 0L

    assertNull(unknownSize)
    assertEquals(0L, emptyFileSize)
  }

  @Test
  fun saveFileSuccessCanOmitStableReference() {
    val result = SaveFileResult.Success()

    assertNull(result.ref)
  }

  @Test
  fun savedFileReferencesExposeOnlyUriOrPath() {
    assertEquals("content://image/1", SavedFileRef.Uri("content://image/1").uri)
    assertEquals("/tmp/image.png", SavedFileRef.FilePath("/tmp/image.png").path)
  }

  @Test
  fun saveFileFailureReasonsAreAvailable() {
    assertEquals(SaveFileFailureReason.INVALID_SOURCE, SaveFileFailureReason.valueOf("INVALID_SOURCE"))
    assertEquals(SaveFileFailureReason.UNSUPPORTED_SOURCE, SaveFileFailureReason.valueOf("UNSUPPORTED_SOURCE"))
    assertEquals(SaveFileFailureReason.FILE_NOT_FOUND, SaveFileFailureReason.valueOf("FILE_NOT_FOUND"))
    assertEquals(SaveFileFailureReason.ACCESS_DENIED, SaveFileFailureReason.valueOf("ACCESS_DENIED"))
    assertEquals(SaveFileFailureReason.NETWORK_FAILED, SaveFileFailureReason.valueOf("NETWORK_FAILED"))
    assertEquals(SaveFileFailureReason.TOO_LARGE, SaveFileFailureReason.valueOf("TOO_LARGE"))
    assertEquals(SaveFileFailureReason.WRITE_FAILED, SaveFileFailureReason.valueOf("WRITE_FAILED"))
  }
}
