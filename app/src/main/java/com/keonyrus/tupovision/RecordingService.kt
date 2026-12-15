package com.keonyrus.tupovision

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo

class RecordingService : Service() {
  override fun onBind(intent: Intent?) = null
  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == "finish" || !CameraMode.recording) {
      if (CameraMode.recording) CameraMode.stop("Stopped from notification")
      stopSelf()
      return START_NOT_STICKY
    }
    try {
      val manager = getSystemService(NotificationManager::class.java)
      manager.createNotificationChannel(NotificationChannel("video", "Glasses recording", NotificationManager.IMPORTANCE_LOW))
      check(manager.areNotificationsEnabled() && manager.getNotificationChannel("video").importance > 0)
      val stop = PendingIntent.getService(this, 201, Intent(this, RecordingService::class.java)
          .setAction("finish"), PendingIntent.FLAG_IMMUTABLE)
      val open = PendingIntent.getActivity(this, 202, Intent(this, MainActivity::class.java)
          .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
      val mic = CameraMode.micActive
      val notification = Notification.Builder(this, "video").setSmallIcon(R.drawable.ic_stat)
          .setContentTitle("Vanta Lens · Glasses recording")
          .setContentText(if (mic) "Microphone active · Tap to return" else "Video only · Tap to return")
          .setContentIntent(open).setOngoing(true)
          .addAction(Notification.Action.Builder(null, "Stop recording", stop).build()).build()
      startForeground(1035, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
          (if (mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0))
      active = true
    } catch (_: Exception) {
      active = false
      stopSelf()
      CameraMode.backgroundDenied()
    }
    return START_NOT_STICKY
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    if (CameraMode.recording) CameraMode.stop("App closed")
    stopSelf()
  }

  override fun onDestroy() {
    if (active && CameraMode.recording && CameraMode.hidden) CameraMode.stop("Recording service ended")
    active = false
    super.onDestroy()
  }

  companion object {
    var active = false
      private set
    fun begin(context: Context) {
      try {
        context.startForegroundService(Intent(context, RecordingService::class.java))
      } catch (_: Exception) { CameraMode.backgroundDenied() }
    }
    fun end(context: Context) {
      active = false
      context.stopService(Intent(context, RecordingService::class.java))
    }
  }
}
