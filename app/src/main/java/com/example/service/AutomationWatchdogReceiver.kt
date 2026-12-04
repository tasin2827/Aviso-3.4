package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.AvisoPulseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AutomationWatchdogReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return
    if (
      action != ACTION_WATCHDOG_PING &&
        action != Intent.ACTION_BOOT_COMPLETED &&
        action != Intent.ACTION_MY_PACKAGE_REPLACED
    ) {
      return
    }

    val pendingResult = goAsync()
    val app = context.applicationContext as? AvisoPulseApp
    if (app == null) {
      pendingResult.finish()
      return
    }

    CoroutineScope(Dispatchers.IO).launch {
      try {
        val engine = app.container.automationEngine
        val session = engine.getPersistedActiveSession()
        val stillValid =
          session.running &&
            (session.isNonStop || System.currentTimeMillis() < session.endWallClockMs)
        if (stillValid) {
          if (!engine.isSessionActive()) {
            AutomationForegroundService.resumeFromWatchdog(context.applicationContext)
          } else {
            AutomationForegroundService.scheduleWatchdog(context.applicationContext, 30_000L)
          }
        } else {
          AutomationForegroundService.cancelWatchdog(context.applicationContext)
        }
      } finally {
        pendingResult.finish()
      }
    }
  }

  companion object {
    const val ACTION_WATCHDOG_PING = "com.example.action.WATCHDOG_PING"
  }
}
