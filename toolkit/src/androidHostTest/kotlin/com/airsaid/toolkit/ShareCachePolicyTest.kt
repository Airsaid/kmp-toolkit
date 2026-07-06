package com.airsaid.toolkit

import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ShareCachePolicyTest {

  @Test
  fun detectsFilesInsideCacheDirectory() {
    val root = Files.createTempDirectory("share-cache-root").toFile()
    val cache = File(root, "toolkit_share").apply { mkdirs() }
    val inside = File(cache, "share.txt").apply { writeText("hello") }
    val nestedInside = File(cache, "123/share.txt").apply {
      parentFile?.mkdirs()
      writeText("hello")
    }
    val outside = File(root, "toolkit_share_other/share.txt").apply {
      parentFile?.mkdirs()
      writeText("hello")
    }

    try {
      assertTrue(ShareCachePolicy.isWithinDirectory(inside, cache))
      assertTrue(ShareCachePolicy.isWithinDirectory(nestedInside, cache))
      assertFalse(ShareCachePolicy.isWithinDirectory(outside, cache))
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun createsTargetFileInsideUniqueDirectory() {
    val root = Files.createTempDirectory("share-cache-target").toFile()
    val cache = File(root, "toolkit_share").apply { mkdirs() }

    try {
      val first = ShareCachePolicy.createTargetFile(cache, "report.pdf")
      val second = ShareCachePolicy.createTargetFile(cache, "report.pdf")
      first.writeText("first")
      second.writeText("second")

      assertEquals("report.pdf", first.name)
      assertEquals("report.pdf", second.name)
      assertEquals(cache.canonicalFile, first.parentFile?.parentFile?.canonicalFile)
      assertEquals(cache.canonicalFile, second.parentFile?.parentFile?.canonicalFile)
      UUID.fromString(first.parentFile?.name)
      UUID.fromString(second.parentFile?.name)
      assertNotEquals(first.parentFile?.canonicalPath, second.parentFile?.canonicalPath)
      assertEquals("first", first.readText())
      assertEquals("second", second.readText())
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun deletesOnlyExpiredChildren() {
    val root = Files.createTempDirectory("share-cache-age").toFile()
    val fresh = File(root, "fresh.txt").apply {
      writeText("fresh")
      setLastModified(2_000L)
    }
    val expired = File(root, "expired.txt").apply {
      writeText("expired")
      setLastModified(500L)
    }

    try {
      assertFalse(ShareCachePolicy.shouldDelete(fresh, nowMillis = 2_500L, maxAgeMillis = 1_000L))
      assertTrue(ShareCachePolicy.shouldDelete(expired, nowMillis = 2_500L, maxAgeMillis = 1_000L))
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun deletesExpiredDirectoriesRecursively() {
    val root = Files.createTempDirectory("share-cache-cleanup").toFile()
    val cache = File(root, "toolkit_share").apply { mkdirs() }
    val expiredDirectory = File(cache, "expired").apply { mkdirs() }
    val expiredNestedFile = File(expiredDirectory, "nested/report.pdf").apply {
      parentFile?.mkdirs()
      writeText("expired")
    }
    val freshDirectory = File(cache, "fresh").apply { mkdirs() }
    val freshNestedFile = File(freshDirectory, "nested/report.pdf").apply {
      parentFile?.mkdirs()
      writeText("fresh")
    }
    val expiredLegacyFile = File(cache, "expired.txt").apply {
      writeText("expired")
    }
    val freshLegacyFile = File(cache, "fresh.txt").apply {
      writeText("fresh")
    }

    try {
      expiredNestedFile.setLastModified(500L)
      expiredNestedFile.parentFile?.setLastModified(500L)
      expiredDirectory.setLastModified(500L)
      expiredLegacyFile.setLastModified(500L)
      freshNestedFile.setLastModified(2_000L)
      freshNestedFile.parentFile?.setLastModified(2_000L)
      freshDirectory.setLastModified(2_000L)
      freshLegacyFile.setLastModified(2_000L)

      ShareCachePolicy.deleteExpiredChildren(
        directory = cache,
        nowMillis = 2_500L,
        maxAgeMillis = 1_000L,
      )

      assertFalse(expiredDirectory.exists())
      assertFalse(expiredLegacyFile.exists())
      assertTrue(freshDirectory.exists())
      assertTrue(freshNestedFile.exists())
      assertTrue(freshLegacyFile.exists())
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun expiredNestedCacheFileIsDetectedBeforeCleanupCanDeleteIt() {
    val root = Files.createTempDirectory("share-cache-direct").toFile()
    val cache = File(root, "toolkit_share").apply { mkdirs() }
    val expiredDirectory = File(cache, UUID.randomUUID().toString()).apply { mkdirs() }
    val expiredNestedFile = File(expiredDirectory, "report.pdf").apply {
      writeText("expired")
    }

    try {
      expiredNestedFile.setLastModified(500L)
      expiredDirectory.setLastModified(500L)

      assertTrue(ShareCachePolicy.isWithinDirectory(expiredNestedFile, cache))
      assertTrue(
        ShareCachePolicy.shouldDelete(
          file = expiredDirectory,
          nowMillis = 2_500L,
          maxAgeMillis = 1_000L,
        ),
      )

      ShareCachePolicy.deleteExpiredChildren(
        directory = cache,
        nowMillis = 2_500L,
        maxAgeMillis = 1_000L,
      )

      assertFalse(expiredNestedFile.exists())
    } finally {
      root.deleteRecursively()
    }
  }
}
