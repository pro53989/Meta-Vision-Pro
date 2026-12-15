package com.keonyrus.tupovision

import java.io.File

internal fun stageOriginal(target: File, write: (File) -> Unit) {
  val temp = File(target.parentFile, target.name + ".partial")
  check(!target.exists() && temp.createNewFile()) { "Original already exists" }
  try {
    write(temp)
    check(temp.length() > 0 && !target.exists() && temp.renameTo(target)) { "Cannot finalize original" }
  } finally {
    temp.delete()
  }
}
