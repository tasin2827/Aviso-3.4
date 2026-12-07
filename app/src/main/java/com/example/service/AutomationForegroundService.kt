package com.example.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View.MeasureSpec
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.AvisoPulseApp
import com.example.MainActivity
import com.example.R
import com.example.automation.AutomationEngine
import com.example.automation.CaptchaAlertManager
import com.example.automation.SurfingEngine
import com.example.data.SubscriptionGatekeeper
import com.example.model.AutomationTaskMode
import com.example.model.AutomationUiState
import com.example.model.EngineStatus
import com.example.model.LogLevel
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AutomationForegroundService : Service() {

  private var wakeLock: PowerManager.WakeLock? = null
  private var wifiLock: WifiManager.WifiLock? = null
  private lateinit var notificationManager: NotificationManager
  private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

  @Volatile private var isExplicitStop = false
  @Volatile private var lastNotificationMs: Long = 0L
  @Volatile private var lastNotifiedStatus: EngineStatus? = null
  @Volatile private var lastNotifiedCaptchaActive: Boolean = false
  @Volatile private var lastNotifiedCaptchaRinging: Boolean = false
  private var surfSupervisorJob: Job? = null
  @Volatile private var isScreenReceiverRegistered = false
  private val mainHandler = Handler(Looper.getMainLooper())
  @Volatile private var isHeartbeatRunning = false
  private var overlayWindowManager: WindowManager? = null
  private var overlayWrapper: OverlayHostFrameLayout? = null

  private val webViewHeartbeatRunnable =
    object : Runnable {
      override fun run() {
        if (isExplicitStop || !engine.isSessionActive()) {
          isHeartbeatRunning = false
          return
        }
        webViewManager.heartbeatResumeAllWebViews()
        mainHandler.postDelayed(this, HEARTBEAT_INTERVAL_MS)
      }
    }

  private val screenStateReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_SCREEN_OFF || action == Intent.ACTION_SCREEN_ON) {
          if (!isExplicitStop && engine.isSessionActive()) {
            acquireLocks()
            webViewManager.setBackgroundKeepAlive(true)
            attachServiceOverlay()
            startWebViewHeartbeat()
            webViewManager.heartbeatResumeAllWebViews()
            scheduleWatchdog(this@AutomationForegroundService, 30_000L)
          }
        }
      }
    }

  private val engine: AutomationEngine by lazy {
    (application as AvisoPulseApp).container.automationEngine
  }

  private val surfingEngine: SurfingEngine by lazy {
    (application as AvisoPulseApp).container.surfingEngine
  }

  private val captchaAlertManager: CaptchaAlertManager by lazy {
    (application as AvisoPulseApp).container.captchaAlertManager
  }

  private val gatekeeper: SubscriptionGatekeeper by lazy {
    (application as AvisoPulseApp).container.subscriptionGatekeeper
  }

  private val proxyManager by lazy {
    (application as AvisoPulseApp).container.proxyManager
  }

  private val webViewManager by lazy {
    (application as AvisoPulseApp).container.webViewManager
  }

  override fun onCreate() {
    super.onCreate()
    notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    overlayWindowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    createNotificationChannel()
    registerScreenStateReceiver()
  }

  private fun registerScreenStateReceiver() {
    if (isScreenReceiverRegistered) return
    runCatching {
      val filter =
        IntentFilter().apply {
          addAction(Intent.ACTION_SCREEN_OFF)
          addAction(Intent.ACTION_SCREEN_ON)
        }
      registerReceiver(screenStateReceiver, filter)
      isScreenReceiverRegistered = true
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        isExplicitStop = true
        isServiceRunning = false
        val reason =
          intent.getStringExtra(EXTRA_STOP_REASON)?.takeIf { it.isNotBlank() }
            ?: "Manual Stop command received"
        engine.log(LogLevel.WARN, "[ENGINE STOP REASON] $reason")
        stopWebViewHeartbeat()
        detachServiceOverlay()
        surfSupervisorJob?.cancel()
        surfSupervisorJob = null
        gatekeeper.stopServiceMonitoring()
        cancelWatchdog(this)
        captchaAlertManager.silenceAlert()
        webViewManager.setBackgroundKeepAlive(false)
        surfingEngine.stopSurfing()
        engine.stopAutomation()
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_MUTE_CAPTCHA -> {
        captchaAlertManager.silenceAlert()
        postNotificationThrottled(engine.uiState.value, forceImmediate = true)
      }
      ACTION_APP_BACKGROUNDED -> {
        if (!isExplicitStop && engine.isSessionActive()) {
          isServiceRunning = true
          acquireLocks()
          webViewManager.setBackgroundKeepAlive(true)
          val bgNotification = buildNotification(engine.uiState.value)
          lastNotificationMs = System.currentTimeMillis()
          startForegroundCompat(bgNotification)
          attachServiceOverlay()
          startWebViewHeartbeat()
          scheduleWatchdog(this, 30_000L)
        } else {
          val fallbackNotification = buildNotification(engine.uiState.value)
          startForegroundCompat(fallbackNotification)
          stopForeground(STOP_FOREGROUND_REMOVE)
          stopSelf()
          return START_NOT_STICKY
        }
      }
      ACTION_APP_FOREGROUNDED -> {
        detachServiceOverlay()
        if (!isExplicitStop && engine.isSessionActive()) {
          startWebViewHeartbeat()
        }
      }
      ACTION_START -> {
        isExplicitStop = false
        isServiceRunning = true
        acquireLocks()
        registerScreenStateReceiver()
        webViewManager.setBackgroundKeepAlive(true)
        val initialNotification = buildNotification(engine.uiState.value)
        lastNotificationMs = System.currentTimeMillis()
        startForegroundCompat(initialNotification)
        attachCallbacks()
        gatekeeper.startServiceMonitoring()
        engine.startAutomation()
        val surfMode = engine.uiState.value.settings.taskMode == AutomationTaskMode.SURFING
        if (surfMode) {
          surfingEngine.applyPersistedFlags(surfingEngine.isSurfEnabled(), isSurfTaskMode = true)
        }
        if (surfingEngine.isSurfActive() || surfMode) {
          surfingEngine.startSurfing(resetCounters = true)
        }
        ensureServiceProxyActive()
        startWebViewHeartbeat()
        startSurfSupervisor()
        scheduleWatchdog(this, 30_000L)
      }
      ACTION_SYNC_SURF -> {
        if (engine.isSessionActive()) {
          val surfMode = engine.uiState.value.settings.taskMode == AutomationTaskMode.SURFING
          if (surfingEngine.isSurfActive() || surfMode) {
            surfingEngine.startSurfing(resetCounters = false)
          } else {
            surfingEngine.stopSurfing()
          }
          startSurfSupervisor()
          postNotificationThrottled(engine.uiState.value)
        }
      }
      ACTION_WATCHDOG_RESUME, null -> {
        isExplicitStop = false
        isServiceRunning = true
        acquireLocks()
        registerScreenStateReceiver()
        webViewManager.setBackgroundKeepAlive(true)
        val resumeNotification = buildNotification(engine.uiState.value)
        lastNotificationMs = System.currentTimeMillis()
        startForegroundCompat(resumeNotification)
        attachCallbacks()
        if (engine.isSessionActive()) {
          gatekeeper.startServiceMonitoring()
          val surfMode = engine.uiState.value.settings.taskMode == AutomationTaskMode.SURFING
          if (surfMode) {
            surfingEngine.applyPersistedFlags(surfingEngine.isSurfEnabled(), isSurfTaskMode = true)
          }
          if ((surfingEngine.isSurfActive() || surfMode) && !surfingEngine.isSurfRunning()) {
            surfingEngine.startSurfing(resetCounters = false)
          }
          ensureServiceProxyActive()
          startWebViewHeartbeat()
          startSurfSupervisor()
          scheduleWatchdog(this, 30_000L)
        } else {
          serviceScope.launch {
            val container = (application as AvisoPulseApp).container
            val session = engine.getPersistedActiveSession()
            val stillValid =
              session.running &&
                (session.isNonStop || System.currentTimeMillis() < session.endWallClockMs)
            if (stillValid) {
              val cfg = container.settingsRepository.getCurrentConfig()
              val isSurfMode = cfg.settings.taskMode == AutomationTaskMode.SURFING
              gatekeeper.startServiceMonitoring()
              engine.resumeFromPersistedSession(session)
              surfingEngine.applyPersistedFlags(cfg.surfEnabled, isSurfMode)
              if (cfg.surfEnabled || isSurfMode) {
                surfingEngine.startSurfing(resetCounters = false)
              }
              ensureServiceProxyActive()
              startWebViewHeartbeat()
              startSurfSupervisor()
              scheduleWatchdog(this@AutomationForegroundService, 30_000L)
            } else {
              isServiceRunning = false
              engine.log(
                LogLevel.WARN,
                "[ENGINE STOP REASON] Service watchdog resume found no valid persisted session remaining",
              )
              stopWebViewHeartbeat()
              detachServiceOverlay()
              cancelWatchdog(this@AutomationForegroundService)
              releaseLocks()
              stopForeground(STOP_FOREGROUND_REMOVE)
              stopSelf()
            }
          }
        }
      }
    }
    return START_STICKY
  }

  private fun ensureServiceProxyActive() {
    serviceScope.launch {
      val cfg = proxyManager.currentConfig.value
      if (cfg.enabled && (proxyManager.isLeakProtectionBlocking() || !proxyManager.proxyHealthy.value)) {
        runCatching { proxyManager.applyProxyConfig(cfg) }
      }
    }
  }

  private fun startForegroundCompat(notification: Notification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val okCombined =
        runCatching {
          startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
              ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
          )
        }
      if (okCombined.isSuccess) return

      val okSpecial =
        runCatching {
          startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
          )
        }
      if (okSpecial.isSuccess) return

      val okData =
        runCatching {
          startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
          )
        }
      if (okData.isSuccess) return
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val okData =
        runCatching {
          startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
          )
        }
      if (okData.isSuccess) return
    }
    runCatching { startForeground(NOTIFICATION_ID, notification) }
  }

  private fun postNotificationThrottled(
    state: AutomationUiState,
    forceImmediate: Boolean = false,
  ) {
    val now = System.currentTimeMillis()
    val captchaState = captchaAlertManager.state.value
    if (!forceImmediate && now - lastNotificationMs < MIN_NOTIFY_INTERVAL_MS) {
      return
    }
    lastNotifiedStatus = state.status
    lastNotifiedCaptchaActive = captchaState.isActive
    lastNotifiedCaptchaRinging = captchaState.isRinging
    lastNotificationMs = now
    runCatching {
      if (wakeLock?.isHeld != true) {
        wakeLock?.acquire(24L * 3600L * 1000L)
      }
      notificationManager.notify(NOTIFICATION_ID, buildNotification(state))
    }
  }

  private fun attachCallbacks() {
    (application as AvisoPulseApp).container.serviceNotificationTrigger = {
      postNotificationThrottled(engine.uiState.value)
    }
    engine.attachServiceCallbacks(
      onNotify = { state ->
        postNotificationThrottled(state)
      },
      onCompleted = {
        isExplicitStop = true
        isServiceRunning = false
        engine.log(LogLevel.WARN, "[ENGINE STOP REASON] Selected automation duration timer completed")
        stopWebViewHeartbeat()
        detachServiceOverlay()
        surfSupervisorJob?.cancel()
        surfSupervisorJob = null
        gatekeeper.stopServiceMonitoring()
        cancelWatchdog(this)
        webViewManager.setBackgroundKeepAlive(false)
        surfingEngine.stopSurfing()
        releaseLocks()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
      },
    )
    gatekeeper.onLogDiagnostic = { diagnostic ->
      engine.log(LogLevel.INFO, diagnostic)
    }
    gatekeeper.onStopEngineDueToPlanExpired = {
      stopDueToGateEvent(
        title = "Plan Expired",
        body = "Your subscription or trial has expired. Automation stopped.",
      )
    }
    gatekeeper.onStopEngineDueToDeviceKick = { reason ->
      stopDueToGateEvent(
        title = "Session Signed Out",
        body = reason,
      )
    }
  }

  private fun startWebViewHeartbeat() {
    mainHandler.post {
      if (isExplicitStop || !engine.isSessionActive()) return@post
      webViewManager.heartbeatResumeAllWebViews()
      if (!isHeartbeatRunning) {
        isHeartbeatRunning = true
        mainHandler.removeCallbacks(webViewHeartbeatRunnable)
        mainHandler.postDelayed(webViewHeartbeatRunnable, HEARTBEAT_INTERVAL_MS)
      }
    }
  }

  private fun stopWebViewHeartbeat() {
    isHeartbeatRunning = false
    mainHandler.removeCallbacks(webViewHeartbeatRunnable)
  }

  private fun attachServiceOverlay() {
    mainHandler.post {
      if (isExplicitStop || !engine.isSessionActive()) return@post
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
        return@post
      }
      val wm = overlayWindowManager ?: (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
      if (wm == null) return@post
      overlayWindowManager = wm
      val (screenW, screenH) = resolveFullScreenViewportPx(wm)

      val existingWrapper = overlayWrapper
      if (existingWrapper != null && existingWrapper.isAttachedToWindow) {
        webViewManager.attachContainerToServiceOverlay(existingWrapper, screenW, screenH)
        return@post
      }

      val wrapper = OverlayHostFrameLayout(applicationContext, screenW, screenH)
      val windowType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
          @Suppress("DEPRECATION")
          WindowManager.LayoutParams.TYPE_PHONE
        }
      val lp =
        WindowManager.LayoutParams(
          1,
          1,
          windowType,
          WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
          PixelFormat.TRANSLUCENT,
        ).apply {
          gravity = Gravity.TOP or Gravity.START
          x = 0
          y = 0
        }

      val added =
        runCatching {
          wm.addView(wrapper, lp)
          true
        }.getOrDefault(false)

      if (added) {
        overlayWrapper = wrapper
        webViewManager.attachContainerToServiceOverlay(wrapper, screenW, screenH)
        engine.log(LogLevel.STATE, "Service full-viewport 1px overlay active (${screenW}x${screenH})")
      }
    }
  }

  private fun detachServiceOverlay() {
    val detachBlock = {
      val wrapper = overlayWrapper
      overlayWrapper = null
      webViewManager.detachContainerFromServiceOverlay(wrapper)
      if (wrapper != null) {
        runCatching {
          val wm = overlayWindowManager ?: (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
          if (wrapper.isAttachedToWindow) {
            wm?.removeViewImmediate(wrapper)
          }
        }
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      detachBlock()
    } else {
      mainHandler.post(detachBlock)
    }
  }

  private fun resolveFullScreenViewportPx(wm: WindowManager): Pair<Int, Int> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val bounds = wm.currentWindowMetrics.bounds
      return bounds.width().coerceAtLeast(1080) to bounds.height().coerceAtLeast(1920)
    }
    val dm = DisplayMetrics()
    @Suppress("DEPRECATION")
    wm.defaultDisplay?.getRealMetrics(dm)
    val w = dm.widthPixels.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels.coerceAtLeast(1080)
    val h = dm.heightPixels.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels.coerceAtLeast(1920)
    return w to h
  }

  private fun startSurfSupervisor() {
    if (surfSupervisorJob?.isActive == true) return
    surfSupervisorJob =
      serviceScope.launch {
        while (isActive && !isExplicitStop) {
          delay(2_000L)
          if (isExplicitStop) break
          if (engine.isSessionActive()) {
            if (wakeLock?.isHeld != true) {
              acquireLocks()
            }
            webViewManager.ensureActiveTimers()
            webViewManager.resumeTimersOnly()
            val surfMode = engine.uiState.value.settings.taskMode == AutomationTaskMode.SURFING
            if ((surfingEngine.isSurfActive() || surfMode) && !surfingEngine.isSurfRunning()) {
              surfingEngine.startSurfing(resetCounters = false)
            }
          }
        }
      }
  }

  private fun stopDueToGateEvent(title: String, body: String) {
    isExplicitStop = true
    isServiceRunning = false
    engine.log(LogLevel.WARN, "[ENGINE STOP REASON] Gatekeeper ($title): $body")
    stopWebViewHeartbeat()
    detachServiceOverlay()
    surfSupervisorJob?.cancel()
    surfSupervisorJob = null
    gatekeeper.stopServiceMonitoring()
    cancelWatchdog(this)
    captchaAlertManager.silenceAlert()
    webViewManager.setBackgroundKeepAlive(false)
    surfingEngine.stopSurfing()
    engine.stopAutomation()
    releaseLocks()
    runCatching {
      val openIntent =
        Intent(this, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
      val openPending =
        PendingIntent.getActivity(
          this,
          103,
          openIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      val alertNotification =
        NotificationCompat.Builder(this, CHANNEL_ID)
          .setSmallIcon(android.R.drawable.ic_dialog_info)
          .setContentTitle("Aviso Pro • $title")
          .setContentText(body)
          .setAutoCancel(true)
          .setPriority(NotificationCompat.PRIORITY_HIGH)
          .setContentIntent(openPending)
          .build()
      notificationManager.notify(NOTIFICATION_ID + 1, alertNotification)
    }
    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    stopSelf()
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    if (!isExplicitStop && engine.isSessionActive()) {
      acquireLocks()
      webViewManager.setBackgroundKeepAlive(true)
      attachServiceOverlay()
      startWebViewHeartbeat()
      scheduleWatchdog(this, 1_500L)
    }
    super.onTaskRemoved(rootIntent)
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    if (!isExplicitStop && engine.isSessionActive()) {
      engine.log(LogLevel.WARN, "Service OS timeout (fgsType=$fgsType) -> rescheduling watchdog")
      scheduleWatchdog(this, 1_500L)
    }
    stopSelf(startId)
  }

  override fun onDestroy() {
    isServiceRunning = false
    stopWebViewHeartbeat()
    detachServiceOverlay()
    if (!isExplicitStop && engine.isSessionActive()) {
      engine.log(LogLevel.WARN, "Service destroyed while active -> rescheduling watchdog")
      scheduleWatchdog(this, 1_500L)
    }
    if (isScreenReceiverRegistered) {
      runCatching { unregisterReceiver(screenStateReceiver) }
      isScreenReceiverRegistered = false
    }
    surfSupervisorJob?.cancel()
    surfSupervisorJob = null
    (application as AvisoPulseApp).container.serviceNotificationTrigger = null
    gatekeeper.onLogDiagnostic = null
    gatekeeper.onStopEngineDueToPlanExpired = null
    gatekeeper.onStopEngineDueToDeviceKick = null
    gatekeeper.stopServiceMonitoring()
    serviceScope.cancel()
    engine.detachServiceCallbacks()
    releaseLocks()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private class OverlayHostFrameLayout(
    context: Context,
    private val viewportWidthPx: Int,
    private val viewportHeightPx: Int,
  ) : FrameLayout(context) {
    init {
      clipChildren = true
      clipToPadding = true
      setWillNotDraw(true)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
      val childWidthSpec = MeasureSpec.makeMeasureSpec(viewportWidthPx, MeasureSpec.EXACTLY)
      val childHeightSpec = MeasureSpec.makeMeasureSpec(viewportHeightPx, MeasureSpec.EXACTLY)
      for (i in 0 until childCount) {
        val child = getChildAt(i)
        if (child.visibility != GONE) {
          child.measure(childWidthSpec, childHeightSpec)
        }
      }
      setMeasuredDimension(1, 1)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
      for (i in 0 until childCount) {
        val child = getChildAt(i)
        if (child.visibility != GONE) {
          child.layout(0, 0, viewportWidthPx, viewportHeightPx)
        }
      }
    }
  }

  private fun acquireLocks() {
    runCatching {
      if (wakeLock == null) {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock =
          pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AvisoPulse::AutomationWakeLock")?.apply {
            setReferenceCounted(false)
            acquire(24L * 3600L * 1000L)
          }
      } else if (wakeLock?.isHeld != true) {
        wakeLock?.acquire(24L * 3600L * 1000L)
      }
    }
    runCatching {
      if (wifiLock == null) {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val lockMode = WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock =
          wm?.createWifiLock(lockMode, "AvisoPulse::AutomationWifiLock")?.apply {
            setReferenceCounted(false)
            acquire()
          }
      } else if (wifiLock?.isHeld != true) {
        wifiLock?.acquire()
      }
    }
  }

  private fun releaseLocks() {
    runCatching {
      if (wakeLock?.isHeld == true) wakeLock?.release()
    }
    wakeLock = null
    runCatching {
      if (wifiLock?.isHeld == true) wifiLock?.release()
    }
    wifiLock = null
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          getString(R.string.notification_channel_name),
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = getString(R.string.notification_channel_desc)
          setShowBadge(false)
        }
      notificationManager.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(state: AutomationUiState): Notification {
    val openIntent =
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    val openPending =
      PendingIntent.getActivity(
        this,
        100,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val stopIntent =
      Intent(this, AutomationForegroundService::class.java).apply { action = ACTION_STOP }
    val stopPending =
      PendingIntent.getService(
        this,
        101,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val timerText =
      if (state.isNonStop) "NON-STOP"
      else AutomationEngine.formatDurationMs(state.remainingMillis)

    val surf = surfingEngine.state.value
    val isSurfPrimary = state.settings.taskMode == AutomationTaskMode.SURFING
    val stateSnippet =
      when {
        state.currentTaskTargetSec > 0 ->
          "Watching ${state.currentTaskElapsedSec}s/${state.currentTaskTargetSec}s"
        isSurfPrimary && surf.surfRunning ->
          surf.surfStateLabel.take(40)
        else ->
          state.currentStateLabel.take(40)
      }

    val surfPart =
      when {
        surf.surfRunning && surf.surfTargetSec > 0 ->
          " • SURF ${surf.surfElapsedSec}s/${surf.surfTargetSec}s (SF #${surf.surfSessionTasks})"
        surf.surfRunning || surf.surfSessionTasks > 0 ->
          " • SF #${surf.surfSessionTasks}"
        else -> ""
      }

    val captcha = captchaAlertManager.state.value
    val earningsStr = String.format(Locale.US, "+%.3f ₽", state.sessionEarningsRub + surf.surfSessionEarningsRub)
    val typeStr = captcha.detectedType.ifBlank { "Captcha" }
    val tabStr = captcha.sourceTabLabel.ifBlank { "Live Web" }
    val title =
      when {
        captcha.isActive -> "⚠️ Captcha Detected ($typeStr) on $tabStr!"
        state.status == EngineStatus.PAUSED_CAPTCHA -> "Aviso Pro • CAPTCHA PAUSED"
        state.status == EngineStatus.PAUSED_LOGIN -> "Aviso Pro • LOGIN REQUIRED"
        state.status == EngineStatus.PAUSED_NETWORK -> "Aviso Pro • NET RECOVERY"
        state.status == EngineStatus.PAUSED_PROXY_LOCK -> "Aviso Pro • PROXY LOCKED"
        else -> "Aviso Pro • $timerText"
      }

    val contentLine =
      if (captcha.isActive) "⚠️ Captcha Detected ($typeStr) on $tabStr! Tap to solve"
      else "$stateSnippet$surfPart"
    val subLine = "Tasks: ${state.todayTasks} • $earningsStr • Proxy: ${state.proxyStatusPill}"

    val builder =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_media_play)
        .setContentTitle(title)
        .setContentText(contentLine)
        .setSubText(subLine)
        .setStyle(NotificationCompat.BigTextStyle().bigText("$contentLine\n$subLine"))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setContentIntent(openPending)
        .addAction(
          android.R.drawable.ic_media_pause,
          getString(R.string.action_stop_engine),
          stopPending,
        )

    if (captcha.isRinging) {
      val muteIntent =
        Intent(this, AutomationForegroundService::class.java).apply { action = ACTION_MUTE_CAPTCHA }
      val mutePending =
        PendingIntent.getService(
          this,
          102,
          muteIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      builder.addAction(
        android.R.drawable.ic_lock_silent_mode,
        "Mute Sound",
        mutePending,
      )
    }

    return builder.build()
  }

  companion object {
    const val CHANNEL_ID = "aviso_pulse_engine_channel"
    const val NOTIFICATION_ID = 4041
    const val WATCHDOG_REQ_CODE = 4042
    private const val MIN_NOTIFY_INTERVAL_MS = 2_000L
    private const val HEARTBEAT_INTERVAL_MS = 2_000L
    const val ACTION_START = "com.example.action.START_ENGINE"
    const val ACTION_STOP = "com.example.action.STOP_ENGINE"
    const val ACTION_WATCHDOG_RESUME = "com.example.action.WATCHDOG_RESUME"
    const val ACTION_SYNC_SURF = "com.example.action.SYNC_SURF"
    const val ACTION_MUTE_CAPTCHA = "com.example.action.MUTE_CAPTCHA"
    const val ACTION_APP_BACKGROUNDED = "com.example.action.APP_BACKGROUNDED"
    const val ACTION_APP_FOREGROUNDED = "com.example.action.APP_FOREGROUNDED"
    const val EXTRA_STOP_REASON = "extra_stop_reason"

    @Volatile var isServiceRunning: Boolean = false
      private set

    fun start(context: Context) {
      val intent = Intent(context, AutomationForegroundService::class.java).apply {
        action = ACTION_START
      }
      ContextCompat.startForegroundService(context, intent)
    }

    fun syncSurf(context: Context) {
      val intent = Intent(context, AutomationForegroundService::class.java).apply {
        action = ACTION_SYNC_SURF
      }
      runCatching { context.startService(intent) }
    }

    fun onAppBackgrounded(context: Context) {
      if (!isServiceRunning) return
      val intent = Intent(context, AutomationForegroundService::class.java).apply {
        action = ACTION_APP_BACKGROUNDED
      }
      runCatching { ContextCompat.startForegroundService(context, intent) }
    }

    fun onAppForegrounded(context: Context) {
      if (!isServiceRunning) return
      val intent = Intent(context, AutomationForegroundService::class.java).apply {
        action = ACTION_APP_FOREGROUNDED
      }
      runCatching { context.startService(intent) }
    }

    fun resumeFromWatchdog(context: Context) {
      val intent = Intent(context, AutomationForegroundService::class.java).apply {
        action = ACTION_WATCHDOG_RESUME
      }
      ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context, reason: String = "User pressed Stop") {
      val intent = Intent(context, AutomationForegroundService::class.java).apply {
        action = ACTION_STOP
        putExtra(EXTRA_STOP_REASON, reason)
      }
      runCatching { context.startService(intent) }
    }

    fun scheduleWatchdog(context: Context, delayMs: Long) {
      runCatching {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent =
          Intent(context, AutomationWatchdogReceiver::class.java).apply {
            action = AutomationWatchdogReceiver.ACTION_WATCHDOG_PING
          }
        val pi =
          PendingIntent.getBroadcast(
            context,
            WATCHDOG_REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          )
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        val canExact =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.canScheduleExactAlarms() else true
        if (canExact) {
          runCatching {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
          }.onFailure {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
          }
        } else {
          am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        }
      }
    }

    fun cancelWatchdog(context: Context) {
      runCatching {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent =
          Intent(context, AutomationWatchdogReceiver::class.java).apply {
            action = AutomationWatchdogReceiver.ACTION_WATCHDOG_PING
          }
        val pi =
          PendingIntent.getBroadcast(
            context,
            WATCHDOG_REQ_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
          )
        if (pi != null) {
          am.cancel(pi)
          pi.cancel()
        }
      }
    }
  }
}
