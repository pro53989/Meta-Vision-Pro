package com.keonyrus.tupovision

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.PowerManager

class RecordingService : Service() {
  private var lock: PowerManager.WakeLock? = null
  override fun onBind(intent: Intent?) = null

  private fun command(action: String) = PendingIntent.getService(this, 201,
      Intent(this, RecordingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

  private fun notification(): Notification {
    val hands = CameraMode.handsFree
    val recording = CameraMode.recording
    val open = PendingIntent.getActivity(this, 202, Intent(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
    val title = when {
      recording -> "Recording video"
      CameraMode.pausedForMeta -> "Paused for Meta capture"
      CameraMode.streamPaused -> "Paused on glasses"
      CameraMode.micStandbyReady -> "Mic-only standby"
      CameraMode.handsMicOnly && CameraMode.active -> "Starting video"
      CameraMode.handsMicOnly -> "Opening microphone"
      CameraMode.handsReady -> "Hands-free ready"
      hands -> "Waiting for glasses"
      else -> "Connecting glasses"
    }
    val detail = when {
      CameraMode.pausedForMeta -> "Use the glasses capture button, then resume Vanta"
      CameraMode.streamPaused -> "Tap the right temple again to resume this session"
      CameraMode.handsMicOnly && recording -> "Whistle once or twice to save and turn off the camera"
      CameraMode.micStandbyReady -> "Camera off · whistle once to start video"
      CameraMode.handsMicOnly -> CameraMode.status
      CameraMode.handsReady -> CameraMode.bufferLine.ifEmpty { "1 whistle video · 2 camera off" }
      hands -> "Armed · watching the glasses connection"
      CameraMode.micActive -> "Microphone active · Tap to return"
      else -> "Video only · Tap to return"
    }
    val builder = Notification.Builder(this, "video").setSmallIcon(R.drawable.ic_stat)
        .setContentTitle("Vanta Lens · $title").setContentText(detail).setContentIntent(open)
        .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_SERVICE)
    if (hands) {
      if (CameraMode.handsReady || CameraMode.micStandbyReady || recording) {
        builder.addAction(Notification.Action.Builder(null, if (recording) "Stop video" else "Record", command("video")).build())
      }
      val label = if (CameraMode.pausedForMeta) "Resume Vanta" else "Pause for Meta"
      val action = if (CameraMode.pausedForMeta) "resume-vanta" else "pause-meta"
      builder.addAction(Notification.Action.Builder(null, label, command(action)).build())
    }
    return builder.addAction(Notification.Action.Builder(null, if (hands) "End session" else "Stop recording",
        command("finish")).build()).build()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val action = intent?.action
    if (action == "finish" || (!CameraMode.recording && !CameraMode.handsFree)) {
      if (CameraMode.recording || CameraMode.handsFree) CameraMode.stop("Stopped from notification")
      stopSelf()
      return START_NOT_STICKY
    }
    if (action != null) {
      when (action) {
        "pause-meta" -> CameraMode.pauseForMeta()
        "resume-vanta" -> CameraMode.resumeAfterMeta()
        else -> CameraMode.handsAction(action)
      }
      return START_NOT_STICKY
    }
    try {
      val manager = getSystemService(NotificationManager::class.java)
      manager.createNotificationChannel(NotificationChannel("video", "Glasses capture", NotificationManager.IMPORTANCE_LOW))
      check(manager.areNotificationsEnabled() && manager.getNotificationChannel("video").importance > 0)
      startForeground(1035, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
          (if (CameraMode.micActive || CameraMode.handsFree) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0))
      current = this
      if (CameraMode.handsFree && lock == null) {
        lock = getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "VantaLens:Whistle").also {
          if (CameraMode.handsUntilStopped) it.acquire() else it.acquire(121 * 60_000L)
        }
      }
    } catch (_: Exception) {
      current = null
      stopSelf()
      CameraMode.backgroundDenied()
    }
    return START_NOT_STICKY
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    if (CameraMode.recording || CameraMode.handsFree) CameraMode.stop("App closed")
    stopSelf()
  }

  override fun onDestroy() {
    lock?.let { if (it.isHeld) it.release() }
    lock = null
    if (current === this) {
      current = null
      if (CameraMode.handsFree || (CameraMode.recording && CameraMode.hidden)) CameraMode.stop("Service ended")
    }
    super.onDestroy()
  }

  companion object {
    private var current: RecordingService? = null
    val active get() = current != null
    fun refresh() {
      val service = current ?: return
      runCatching { service.getSystemService(NotificationManager::class.java).notify(1035, service.notification()) }
          .onFailure { CameraMode.stop("Notification unavailable") }
    }
    fun begin(context: Context) {
      try {
        context.startForegroundService(Intent(context, RecordingService::class.java))
      } catch (_: Exception) { CameraMode.backgroundDenied() }
    }
    fun end(context: Context) {
      current = null
      context.stopService(Intent(context, RecordingService::class.java))
    }
  }
}
