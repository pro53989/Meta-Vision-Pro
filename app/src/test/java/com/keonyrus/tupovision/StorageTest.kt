package com.keonyrus.tupovision

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageTest {
  @get:Rule val temp = TemporaryFolder()
  private val storage get() = MediaStorage(temp.root)
  private fun put(path: String) = File(temp.root.canonicalFile,path).apply {
    parentFile!!.mkdirs()
    writeText("original")
  }

  @Test fun restoreAndPermanentDeleteAreSeparate() {
    val file = put("originals/test.mp4")
    val saved = storage.scan().single()
    storage.change(saved,"Move to trash")
    assertFalse(file.exists())
    val trash = storage.scan().single()
    assertEquals("Trash",trash.group)
    storage.change(trash,"Restore")
    assertEquals("original", file.readText())
    storage.change(storage.scan().single(),"Move to trash")
    storage.change(storage.scan().single(),"Delete forever")
    assertTrue(storage.scan().isEmpty())
  }

  @Test fun noOverwriteOrStaleOperations() {
    val file = put("enhanced/test.mp4")
    val entry = storage.scan().single()
    assertThrows(IllegalArgumentException::class.java) { storage.change(entry,"Delete forever") }
    file.appendText("modified")
    assertThrows(IllegalArgumentException::class.java) { storage.change(entry,"Move to trash") }
    storage.change(storage.scan().single(),"Move to trash")
    val deleted = storage.scan().single()
    put("enhanced/test.mp4")
    assertThrows(IllegalStateException::class.java) { storage.change(deleted,"Restore") }
    assertEquals(2,storage.scan().size)
  }

  @Test fun protectsWorkspaceAndUnfinishedMedia() {
    put("agent_jobs/abc/source.mp4")
    put("originals/new.mp4.partial")
    for (item in storage.scan()) {
      assertThrows(IllegalArgumentException::class.java) { storage.change(item,"Move to trash") }
    }
    assertEquals(2,storage.scan().size)
  }
}
