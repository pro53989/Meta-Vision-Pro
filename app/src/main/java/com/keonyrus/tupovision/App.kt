package com.keonyrus.tupovision

import android.app.Application

class App : Application() {
  override fun onCreate() {
    super.onCreate()
    CameraMode.app = this
    CameraMode.recoverClips()
    Engine.attach(this)
  }
}
