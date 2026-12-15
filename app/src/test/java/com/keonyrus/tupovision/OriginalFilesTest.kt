package com.keonyrus.tupovision

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OriginalFilesTest {
  @get:Rule val temp = TemporaryFolder()
  private val target get() = File(temp.root, "original.heic")

  @Test fun onlyCompleteFilesBecomeVisible() {
    stageOriginal(target) {
      it.writeText("sample")
      assertFalse(target.exists())
    }
    assertEquals("sample", target.readText())
    assertEquals(1, temp.root.listFiles()!!.size)
  }

  @Test fun failedCopiesDoNotEnterLibrary() {
    assertThrows(IllegalStateException::class.java) {
      stageOriginal(target) { it.writeText("short"); error("read failed") }
    }
    assertThrows(IllegalStateException::class.java) { stageOriginal(target) {} }
    assertEquals(0, temp.root.listFiles()!!.size)
  }

  @Test fun neverOverwritePreviousTake() {
    target.writeText("first")
    assertThrows(IllegalStateException::class.java) { stageOriginal(target) { it.writeText("next") } }
    assertEquals("first", target.readText())
  }
}
