package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.AvisoPulseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Receives AlarmManager.setAndAllowWhileIdle(+2500ms) restart triggers after
 * AutomationForegroundService is destroyed or swiped from Recents while active.
 */
class ServiceRestartReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return
    if (action != ACTION_RESTART_SERVICE) return

    val pendingResult = goAsync()
    val appCtx = context.applicationContext
    val app = appCtx as? AvisoPulseApp
    if (app == null) {
      pendingResult.finish()
      return
    }

    CoroutineScope(Dispatchers.IO).launch {
      try {
        val shouldResumePref = AutomationForegroundService.shouldAutoResume(appCtx)
        val engine = app.container.automationEngine
        val session = engine.getPersistedActiveSession()
        val sessionValid =
          session.running &&
            (session.isNonStop || System.currentTimeMillis() < session.endWallClockMs)

        if (shouldResumePref && (sessionValid || !session.running)) {
          if (!engine.isSessionActive()) {
            AutomationForegroundService.resumeFromWatchdog(appCtx)
          } else {
            AutomationForegroundService.scheduleWatchdog(appCtx, 30_000L)
          }
        } else if (sessionValid) {
          AutomationForegroundService.persistShouldBeRunning(
            context = appCtx,
            shouldRun = true,
            isNonStop = session.isNonStop,
            endWallClockMs = session.endWallClockMs,
          )
          if (!engine.isSessionActive()) {
            AutomationForegroundService.resumeFromWatchdog(appCtx)
          }
        } else {
          AutomationForegroundService.persistShouldBeRunning(appCtx, shouldRun = false)
          AutomationForegroundService.cancelRestartReceiver(appCtx)
          AutomationForegroundService.cancelWatchdog(appCtx)
        }
      } finally {
        pendingResult.finish()
      }
    }
  }

  companion object {
    const val ACTION_RESTART_SERVICE = "com.example.action.RESTART_AUTOMATION_SERVICE"
  }
}
