package com.example.automation

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.example.data.SettingsRepository
import com.example.data.StatsRepository
import com.example.model.ActiveRunSession
import com.example.model.AutomationSettings
import com.example.model.AutomationSubMode
import com.example.model.AutomationTaskMode
import com.example.model.AutomationUiState
import com.example.model.DailyStatsRecord
import com.example.model.DurationPreset
import com.example.model.EngineStatus
import com.example.model.LogEntry
import com.example.model.LogLevel
import com.example.model.ProxyConfig
import com.example.model.ProxyTestResult
import com.example.proxy.ProxyManager
import com.example.webview.WebViewManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException as CoroutineCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class AutomationEngine(
  private val appContext: Context,
  private val settingsRepository: SettingsRepository,
  private val statsRepository: StatsRepository,
  private val proxyManager: ProxyManager,
  val webViewManager: WebViewManager,
  val captchaAlertManager: CaptchaAlertManager? = null,
) {
  private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
  private val logIdGen = AtomicLong(1L)
  private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

  private val _uiState = MutableStateFlow(AutomationUiState())
  val uiState: StateFlow<AutomationUiState> = _uiState.asStateFlow()

  private var engineLoopJob: Job? = null
  private var sessionTickerJob: Job? = null
  private var onNotificationUpdate: ((AutomationUiState) -> Unit)? = null
  private var onEngineCompleted: (() -> Unit)? = null
  private var lastAppliedProxyConfig: ProxyConfig? = null
  private var lastAppliedUaMode: com.example.model.UserAgentMode? = null
  private var lastAppliedTaskMode: AutomationTaskMode? = null
  @Volatile private var activeEndWallClockMs: Long = 0L
  @Volatile private var pendingRunTimeSec: Long = 0L
  @Volatile var isPausedForCaptcha: Boolean = false
  @Volatile private var watchdogResetRequested: Boolean = false
  @Volatile private var pendingSkipTap: PendingSkipTap? = null
  private val youtubeVideoMutex = Mutex()

  private data class PendingSkipTap(
    val tabIndex: Int,
    val centerX: Float,
    val centerY: Float,
    val vw: Float,
    val vh: Float,
  )

  private class PauseAwareWatchdogException(val limitSec: Int) : RuntimeException()

  init {
    observePersistentFlows()
    refreshBatteryOptimizationStatus()
    webViewManager.setOnViewerOpenedListener {
      if (webViewManager.activeLiveWebTab.value <= 1) {
        _uiState.update { it.copy(activeWebTab = 1) }
        webViewManager.setActiveLiveWebTab(1)
      }
    }
    webViewManager.setOnViewerClosedListener {
      if (webViewManager.activeLiveWebTab.value <= 1) {
        _uiState.update { it.copy(activeWebTab = 0) }
        webViewManager.setActiveLiveWebTab(0)
        webViewManager.setMainTabFocused(true)
      }
    }
  }

  private fun syncReturnToYouTubeMainTab(resetTaskProgress: Boolean = false) {
    _uiState.update { cur ->
      cur.copy(
        activeWebTab = if (webViewManager.activeLiveWebTab.value <= 1) 0 else cur.activeWebTab,
        currentTaskElapsedSec = if (resetTaskProgress) 0 else cur.currentTaskElapsedSec,
        currentTaskTargetSec = if (resetTaskProgress) 0 else cur.currentTaskTargetSec,
      )
    }
    webViewManager.returnFromViewerToMain(isSurf = false)
  }

  fun attachServiceCallbacks(
    onNotify: (AutomationUiState) -> Unit,
    onCompleted: () -> Unit,
  ) {
    onNotificationUpdate = onNotify
    onEngineCompleted = onCompleted
  }

  fun detachServiceCallbacks() {
    onNotificationUpdate = null
    onEngineCompleted = null
  }

  private fun observePersistentFlows() {
    scope.launch {
      settingsRepository.configFlow.collect { persisted ->
        val wasRunning = _uiState.value.isRunning
        val effectiveSettings = persisted.settings
        _uiState.update { cur ->
          val totalMs = computeDurationMillis(persisted.selectedPreset, persisted.customHours, persisted.customMinutes)
          val isNonStop = persisted.selectedPreset == DurationPreset.NON_STOP
          cur.copy(
            proxyConfig = persisted.proxyConfig,
            settings = effectiveSettings,
            selectedPreset = if (wasRunning) cur.selectedPreset else persisted.selectedPreset,
            customHours = if (wasRunning) cur.customHours else persisted.customHours,
            customMinutes = if (wasRunning) cur.customMinutes else persisted.customMinutes,
            isNonStop = if (wasRunning) cur.isNonStop else isNonStop,
            totalSelectedMillis = if (wasRunning) cur.totalSelectedMillis else totalMs,
            remainingMillis = if (wasRunning) cur.remainingMillis else totalMs,
            balanceRub = if (cur.balanceRub <= 0.0) persisted.lastKnownBalanceRub else cur.balanceRub,
            surfEnabled = persisted.surfEnabled,
          )
        }
        if (effectiveSettings.userAgentMode != lastAppliedUaMode) {
          lastAppliedUaMode = effectiveSettings.userAgentMode
          webViewManager.setUserAgent(effectiveSettings.userAgentMode)
        }
        CaptchaAlarmManager.setVolume(
          (effectiveSettings.captchaAlertVolume.coerceIn(0, 100) / 100f),
          appContext,
        )
        if (persisted.proxyConfig != lastAppliedProxyConfig) {
          lastAppliedProxyConfig = persisted.proxyConfig
          proxyManager.applyProxyConfig(persisted.proxyConfig)
        }
        if (lastAppliedTaskMode == null) {
          lastAppliedTaskMode = effectiveSettings.taskMode
        } else {
          lastAppliedTaskMode = effectiveSettings.taskMode
        }
      }
    }

    scope.launch {
      statsRepository.historyFlow.collect { history ->
        val todayKey = statsRepository.todayDateKey()
        val today = history.firstOrNull { it.dateKey == todayKey }
        _uiState.update { cur ->
          cur.copy(
            dailyHistory = history,
            todayEarningsRub = today?.earningsRub ?: 0.0,
            todayTasks = today?.tasksCompleted ?: 0,
            todayRunTimeSeconds = today?.runTimeSeconds ?: 0L,
          )
        }
      }
    }

    scope.launch {
      proxyManager.statusPill.collect { pill ->
        _uiState.update { it.copy(proxyStatusPill = pill) }
      }
    }
    scope.launch {
      proxyManager.proxyHealthy.collect { healthy ->
        _uiState.update { it.copy(proxyHealthy = healthy) }
      }
    }
    scope.launch {
      proxyManager.leakBlocked.collect { blocked ->
        _uiState.update { it.copy(proxyLeakBlocked = blocked) }
      }
    }
    scope.launch {
      proxyManager.lastLatencyMs.collect { latency ->
        _uiState.update { it.copy(proxyLatencyMs = latency) }
      }
    }
    scope.launch {
      webViewManager.mainUrl.collect { url ->
        _uiState.update { it.copy(mainTabUrl = url) }
      }
    }
    scope.launch {
      webViewManager.viewerUrl.collect { url ->
        _uiState.update { it.copy(viewerTabUrl = url) }
      }
    }
  }

  fun refreshBatteryOptimizationStatus() {
    val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val ignored =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm != null) {
        pm.isIgnoringBatteryOptimizations(appContext.packageName)
      } else {
        true
      }
    _uiState.update { it.copy(batteryOptimizationIgnored = ignored) }
  }

  fun log(level: LogLevel, message: String) {
    val entry =
      LogEntry(
        id = logIdGen.getAndIncrement(),
        timestamp = timeFmt.format(Date()),
        level = level,
        message = message,
      )
    _uiState.update { cur ->
      val updated = (cur.logs + entry).takeLast(300)
      cur.copy(logs = updated)
    }
  }

  fun clearLogs() {
    _uiState.update { it.copy(logs = emptyList()) }
  }

  fun selectDuration(preset: DurationPreset, customHours: Int, customMinutes: Int) {
    if (_uiState.value.isRunning) return
    val totalMs = computeDurationMillis(preset, customHours, customMinutes)
    val isNonStop = preset == DurationPreset.NON_STOP
    _uiState.update {
      it.copy(
        selectedPreset = preset,
        customHours = customHours.coerceIn(0, 99),
        customMinutes = customMinutes.coerceIn(0, 59),
        isNonStop = isNonStop,
        totalSelectedMillis = totalMs,
        remainingMillis = totalMs,
      )
    }
    scope.launch {
      settingsRepository.saveDurationSelection(preset, customHours, customMinutes)
    }
  }

  fun setTaskMode(mode: AutomationTaskMode) {
    if (_uiState.value.isRunning) return
    val updatedSettings = _uiState.value.settings.copy(taskMode = mode)
    _uiState.update { it.copy(settings = updatedSettings) }
    log(LogLevel.INFO, "Task mode set to ${mode.label}")
    scope.launch {
      settingsRepository.saveAutomationSettings(updatedSettings)
      if (mode == AutomationTaskMode.YOUTUBE) {
        val currentMain = webViewManager.mainUrl.value.lowercase()
        if (!currentMain.contains("tasks-youtube") && !currentMain.contains("work-youtube")) {
          if (currentMain.contains("aviso.bz") || currentMain.isBlank() || currentMain == "about:blank") {
            webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
          }
        }
      } else {
        val currentSurfMain = webViewManager.surfMainUrl.value.lowercase()
        if (!currentSurfMain.contains("tasks-surf") && !currentSurfMain.contains("work-serf")) {
          if (currentSurfMain.contains("aviso.bz") || currentSurfMain.isBlank() || currentSurfMain == "about:blank") {
            webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
          }
        }
      }
    }
  }

  fun setActiveWebTab(tab: Int) {
    val clamped = tab.coerceIn(0, 1)
    _uiState.update { it.copy(activeWebTab = clamped) }
    webViewManager.setActiveLiveWebTab(clamped)
  }

  fun setAutomationSubMode(mode: AutomationSubMode) {
    _uiState.update { it.copy(automationSubMode = mode) }
  }

  fun setFullscreenWeb(fullscreen: Boolean) {
    _uiState.update { it.copy(isFullscreenWeb = fullscreen) }
  }

  fun updateProxyConfig(config: ProxyConfig) {
    scope.launch {
      settingsRepository.saveProxyConfig(config)
    }
  }

  fun testProxy(config: ProxyConfig) {
    _uiState.update { it.copy(proxyTestResult = ProxyTestResult(isTesting = true)) }
    scope.launch {
      val result = proxyManager.testProxy(config)
      _uiState.update { it.copy(proxyTestResult = result) }
    }
  }

  fun updateAutomationSettings(settings: AutomationSettings) {
    scope.launch {
      settingsRepository.saveAutomationSettings(settings)
    }
  }

  fun clearCookiesAndReset() {
    scope.launch {
      webViewManager.clearCookiesAndResetSession()
    }
  }

  fun isSessionActive(): Boolean = _uiState.value.isRunning

  suspend fun getPersistedActiveSession(): ActiveRunSession = settingsRepository.getActiveSession()

  fun startAutomation() {
    if (engineLoopJob?.isActive == true && sessionTickerJob?.isActive == true) return

    val current = _uiState.value
    val startTotalMs =
      if (current.isNonStop) {
        0L
      } else {
        computeDurationMillis(current.selectedPreset, current.customHours, current.customMinutes)
          .coerceAtLeast(60_000L)
      }
    val endWallClockMs =
      if (current.isNonStop) 0L else System.currentTimeMillis() + startTotalMs

    val session =
      ActiveRunSession(
        running = true,
        isNonStop = current.isNonStop,
        totalSelectedMillis = startTotalMs,
        endWallClockMs = endWallClockMs,
        selectedPreset = current.selectedPreset,
        customHours = current.customHours,
        customMinutes = current.customMinutes,
      )
    scope.launch { settingsRepository.saveActiveSession(session) }

    log(
      LogLevel.STATE,
      if (current.isNonStop) "Engine started in NON-STOP mode"
      else "Engine started for ${formatDurationMs(startTotalMs)}",
    )
    launchEngineRun(
      isNonStop = current.isNonStop,
      totalSelectedMillis = startTotalMs,
      remainingMillis = startTotalMs,
      endWallClockMs = endWallClockMs,
      preset = current.selectedPreset,
      customHours = current.customHours,
      customMinutes = current.customMinutes,
      resetSessionCounters = true,
    )
  }

  fun resumeFromPersistedSession(session: ActiveRunSession) {
    if (engineLoopJob?.isActive == true && sessionTickerJob?.isActive == true) return
    val remaining =
      if (session.isNonStop) {
        0L
      } else {
        (session.endWallClockMs - System.currentTimeMillis()).coerceAtLeast(1_000L)
      }
    log(
      LogLevel.STATE,
      if (session.isNonStop) "Resumed NON-STOP session after OS restart"
      else "Resumed session (${formatDurationMs(remaining)} left) after OS restart",
    )
    launchEngineRun(
      isNonStop = session.isNonStop,
      totalSelectedMillis = session.totalSelectedMillis,
      remainingMillis = remaining,
      endWallClockMs = session.endWallClockMs,
      preset = session.selectedPreset,
      customHours = session.customHours,
      customMinutes = session.customMinutes,
      resetSessionCounters = false,
    )
  }

  private fun launchEngineRun(
    isNonStop: Boolean,
    totalSelectedMillis: Long,
    remainingMillis: Long,
    endWallClockMs: Long,
    preset: DurationPreset,
    customHours: Int,
    customMinutes: Int,
    resetSessionCounters: Boolean,
  ) {
    activeEndWallClockMs = endWallClockMs
    pendingRunTimeSec = 0L
    webViewManager.setBackgroundKeepAlive(true)

    _uiState.update {
      it.copy(
        status = EngineStatus.RUNNING,
        currentStateLabel = "[STATE 1] Initializing engine...",
        selectedPreset = preset,
        customHours = customHours,
        customMinutes = customMinutes,
        isNonStop = isNonStop,
        totalSelectedMillis = totalSelectedMillis,
        remainingMillis = remainingMillis,
        sessionTasks = if (resetSessionCounters) 0 else it.sessionTasks,
        sessionEarningsRub = if (resetSessionCounters) 0.0 else it.sessionEarningsRub,
        sessionErrors = if (resetSessionCounters) 0 else it.sessionErrors,
        currentTaskElapsedSec = 0,
        currentTaskTargetSec = 0,
      )
    }

    sessionTickerJob?.cancel()
    sessionTickerJob =
      scope.launch {
        var tickCount = 0L
        while (isActive && _uiState.value.isRunning) {
          delay(1000L)
          tickCount += 1L
          try {
            val captchaActiveNow = captchaAlertManager?.isPausedForCaptcha() == true
            if (captchaActiveNow && !isPausedForCaptcha) {
              isPausedForCaptcha = true
              val info =
                captchaAlertManager?.state?.value?.infoText?.ifBlank { "Captcha / Human Verification" }
                  ?: "Captcha / Human Verification"
              _uiState.update {
                it.copy(
                  status = EngineStatus.PAUSED_CAPTCHA,
                  currentStateLabel = "Paused: $info — Solve in Live Web",
                )
              }
              onNotificationUpdate?.invoke(_uiState.value)
            }

            if (tickCount % 2L == 0L) {
              scope.launch {
                runCatching {
                  val stateSnap = _uiState.value
                  if (stateSnap.settings.taskMode == AutomationTaskMode.YOUTUBE) {
                    webViewManager.checkCaptchaOnTab(0)
                    webViewManager.checkCaptchaOnTab(1)
                  }
                  if (stateSnap.surfEnabled || stateSnap.settings.taskMode == AutomationTaskMode.SURFING) {
                    webViewManager.checkCaptchaOnTab(2)
                    webViewManager.checkCaptchaOnTab(3)
                  }
                }
              }
            }
            if (tickCount % 5L == 0L) {
              webViewManager.resumeTimersOnly()
            }
            if (tickCount % 30L == 0L) {
              webViewManager.flushCookies()
            }

            if (isPausedForCaptcha || captchaAlertManager?.isPausedForCaptcha() == true) {
              // Freeze run duration & stats runtime clock while paused for Captcha
              if (!_uiState.value.isNonStop && activeEndWallClockMs > 0L) {
                activeEndWallClockMs += 1000L
                if (tickCount % 15L == 0L) {
                  persistUpdatedEndClock()
                }
              }
              onNotificationUpdate?.invoke(_uiState.value)
              continue
            }

            pendingRunTimeSec += 1L
            if (pendingRunTimeSec >= 10L) {
              val toFlush = pendingRunTimeSec
              pendingRunTimeSec = 0L
              statsRepository.addRunTimeSeconds(toFlush)
            }

            // Self-heal loop job if it ever exited unexpectedly before timer expiry
            if (engineLoopJob?.isActive != true && !shouldStopDueToTimer()) {
              log(LogLevel.WARN, "Engine loop restarted automatically by watchdog")
              startEngineLoopJob()
            }

            val stateNow = _uiState.value
            if (!stateNow.isNonStop) {
              val nextRemaining = (activeEndWallClockMs - System.currentTimeMillis()).coerceAtLeast(0L)
              _uiState.update { it.copy(remainingMillis = nextRemaining) }
              if (nextRemaining <= 0L) {
                log(LogLevel.SUCCESS, "Selected duration completed (00:00:00). Stopping cleanly.")
                stopAutomationInternal(completedNaturally = true)
                break
              }
            }
            onNotificationUpdate?.invoke(_uiState.value)
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            // Never allow transient IO or WebView error to kill the countdown ticker
          }
        }
      }

    startEngineLoopJob()
  }

  private fun startEngineLoopJob() {
    engineLoopJob?.cancel()
    engineLoopJob =
      scope.launch {
        try {
          runAutomationStateMachine()
        } catch (_: CancellationException) {
          // Stopped by user or duration expiry
        } finally {
          runCatching { webViewManager.loadUrl(1, "about:blank") }
        }
      }
  }

  fun stopAutomation() {
    stopAutomationInternal(completedNaturally = false)
  }

  private fun stopAutomationInternal(completedNaturally: Boolean) {
    activeEndWallClockMs = 0L
    isPausedForCaptcha = false
    watchdogResetRequested = false
    webViewManager.setBackgroundKeepAlive(false)
    captchaAlertManager?.resetAll()
    CaptchaAlarmManager.stopAlarm()
    val leftoverSec = pendingRunTimeSec
    pendingRunTimeSec = 0L

    engineLoopJob?.cancel()
    engineLoopJob = null
    sessionTickerJob?.cancel()
    sessionTickerJob = null

    scope.launch(NonCancellable) {
      if (leftoverSec > 0L) {
        runCatching { statsRepository.addRunTimeSeconds(leftoverSec) }
      }
      runCatching { settingsRepository.clearActiveSession() }
      runCatching { webViewManager.loadUrl(1, "about:blank") }
    }

    val cur = _uiState.value
    val resetRemaining = if (cur.isNonStop) 0L else cur.totalSelectedMillis
    syncReturnToYouTubeMainTab(resetTaskProgress = true)
    _uiState.update {
      it.copy(
        status = EngineStatus.IDLE,
        activeWebTab = 0,
        currentStateLabel =
          if (completedNaturally) "Completed · Duration reached" else "Engine stopped by user",
        currentTaskElapsedSec = 0,
        currentTaskTargetSec = 0,
        remainingMillis = resetRemaining,
      )
    }
    log(
      LogLevel.STATE,
      if (completedNaturally) "Automation finished scheduled run" else "Automation stopped manually",
    )
    onEngineCompleted?.invoke()
  }

  private fun shouldStopDueToTimer(): Boolean {
    val st = _uiState.value
    if (!st.isRunning) return true
    if (!isPausedForCaptcha && !st.isNonStop && activeEndWallClockMs > 0L && System.currentTimeMillis() >= activeEndWallClockMs) {
      return true
    }
    return false
  }

  private fun persistUpdatedEndClock() {
    val st = _uiState.value
    if (!st.isRunning) return
    val session =
      ActiveRunSession(
        running = true,
        isNonStop = st.isNonStop,
        totalSelectedMillis = st.totalSelectedMillis,
        endWallClockMs = activeEndWallClockMs,
        selectedPreset = st.selectedPreset,
        customHours = st.customHours,
        customMinutes = st.customMinutes,
      )
    scope.launch { settingsRepository.saveActiveSession(session) }
  }

  fun resumeFromCaptcha() {
    captchaAlertManager?.resumeFromCaptcha()
    isPausedForCaptcha = false
    watchdogResetRequested = true
    if (_uiState.value.isRunning) {
      persistUpdatedEndClock()
      _uiState.update {
        it.copy(
          status = if (it.status == EngineStatus.PAUSED_CAPTCHA) EngineStatus.RUNNING else it.status,
          currentStateLabel = "Captcha solved · Resuming automation...",
        )
      }
      onNotificationUpdate?.invoke(_uiState.value)
    }
  }

  suspend fun checkAndPauseIfCaptcha() {
    val alertMgr = captchaAlertManager ?: return
    if (!alertMgr.isPausedForCaptcha()) {
      isPausedForCaptcha = false
      return
    }

    isPausedForCaptcha = true
    val info = alertMgr.state.value.infoText.ifBlank { "Captcha / Human Verification" }
    log(LogLevel.WARN, "⚠️ Captcha detected ($info) -> Automation paused! Watchdog timer frozen.")

    _uiState.update {
      it.copy(
        status = EngineStatus.PAUSED_CAPTCHA,
        currentStateLabel = "Paused: $info — Solve in Live Web",
      )
    }
    onNotificationUpdate?.invoke(_uiState.value)

    while (!shouldStopDueToTimer() && alertMgr.isPausedForCaptcha()) {
      delay(500L)
    }

    isPausedForCaptcha = false
    watchdogResetRequested = true
    if (!shouldStopDueToTimer()) {
      log(LogLevel.SUCCESS, "Captcha cleared! Resuming automation...")
      _uiState.update {
        it.copy(
          status = if (it.status == EngineStatus.PAUSED_CAPTCHA) EngineStatus.RUNNING else it.status,
          currentStateLabel = "Captcha cleared · Resuming automation...",
        )
      }
      onNotificationUpdate?.invoke(_uiState.value)
    }
  }

  private suspend fun runWithPauseAwareWatchdog(
    limitMs: Long,
    block: suspend () -> Unit,
  ) = coroutineScope {
    var activeNonPausedMs = 0L
    watchdogResetRequested = false

    val taskJob = launch { block() }
    val watchdogJob =
      launch {
        while (taskJob.isActive) {
          delay(500L)
          if (watchdogResetRequested) {
            watchdogResetRequested = false
            activeNonPausedMs = 0L
          }
          // Freeze Watchdog completely while paused for Captcha
          if (!isPausedForCaptcha && captchaAlertManager?.isPausedForCaptcha() != true) {
            activeNonPausedMs += 500L
            if (activeNonPausedMs >= limitMs) {
              taskJob.cancel(CoroutineCancellationException("PauseAwareWatchdogTimeout"))
              throw PauseAwareWatchdogException((limitMs / 1000L).toInt())
            }
          }
        }
      }

    try {
      taskJob.join()
    } finally {
      watchdogJob.cancel()
    }
  }

  private suspend fun runAutomationStateMachine() {
    var needsInitialNav = true
    var consecutiveLikeTasks = 0
    var watchRecoveryAttempts = 0
    var consecutiveInspectFailures = 0
    var consecutiveZeroTaskScans = 0
    var cachedPostReloadInfo: JSONObject? = null
    while (!shouldStopDueToTimer()) {
      try {
        // 0. Captcha Gate
        checkAndPauseIfCaptcha()
        if (shouldStopDueToTimer()) break

        // 0. Network & Proxy No-Leak Gate
        waitForConnectivityAndProxy()
        if (shouldStopDueToTimer()) break

        checkAndPauseIfCaptcha()
        if (shouldStopDueToTimer()) break

      val mode = _uiState.value.settings.taskMode
      if (mode == AutomationTaskMode.SURFING) {
        // Strict Tab Separation: Surfing runs ONLY in Surf Main (Tab 2) & Surf Viewer (Tab 3)
        needsInitialNav = true
        consecutiveInspectFailures = 0
        consecutiveZeroTaskScans = 0
        cachedPostReloadInfo = null
        setStateLabel(EngineStatus.RUNNING, "Surfing active on Surf Main & Surf Viewer")
        delay(2000L)
        continue
      }

      // STATE 1: Navigation, Login Pause, & 404 Recovery (YouTube strictly on Tab 0 & Tab 1)
      val preloaded = cachedPostReloadInfo
      cachedPostReloadInfo = null
      var pageInfo: JSONObject? = null
      if (preloaded != null &&
        preloaded.optBoolean("isYoutubeTasksPage", false) &&
        !preloaded.optBoolean("isLoginPage", false) &&
        !preloaded.optBoolean("is404", false) &&
        !preloaded.optBoolean("isWrongYoutubeTab", false) &&
        (preloaded.optInt("tasksCount", 0) > 0 ||
          preloaded.optInt("likeTasksCount", 0) > 0 ||
          preloaded.optBoolean("hasOrphanConfirm", false) ||
          preloaded.optBoolean("hasActiveTask", false))
      ) {
        pageInfo = preloaded
      } else {
        setStateLabel(EngineStatus.RUNNING, "[STATE 1] Inspecting aviso.bz (YouTube) Tab 1...")
        if (needsInitialNav) {
          val initialCheck = inspectMainPageJson(mode)
          if (initialCheck == null || !initialCheck.optBoolean("isYoutubeTasksPage", false)) {
            val initCommit = webViewManager.mainCommitSeq.value
            val initFinish = webViewManager.mainLoadSeq.value
            webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
            webViewManager.awaitReloadCommittedOrFinished(0, initCommit, initFinish, 2_000L)
          }
          needsInitialNav = false
        }

        pageInfo = inspectMainPageWithWait(mode, maxWaitMs = 7_000L)
        if (pageInfo == null) {
          consecutiveInspectFailures++
          if (consecutiveInspectFailures >= 4) {
            consecutiveInspectFailures = 0
            log(LogLevel.WARN, "[STATE 1] DOM inspection failed 4 times -> reloading YouTube tasks")
            val emptyCommit = webViewManager.mainCommitSeq.value
            val emptyFinish = webViewManager.mainLoadSeq.value
            webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
            webViewManager.awaitReloadCommittedOrFinished(0, emptyCommit, emptyFinish, 2_500L)
          } else {
            log(LogLevel.INFO, "[STATE 1] Page loading/throttled ($consecutiveInspectFailures/4) -> retrying DOM inspection in 1.5s")
            delay(1_500L)
          }
          continue
        }
      }
      consecutiveInspectFailures = 0

      if (pageInfo.optBoolean("isLoginPage", false)) {
        log(LogLevel.WARN, "Please login to aviso.bz in Live Web -> Tab 1")
        setStateLabel(
          EngineStatus.PAUSED_LOGIN,
          "Paused: Please login to aviso.bz in Live Web -> Tab 1",
        )
        while (!shouldStopDueToTimer()) {
          delay(3000L)
          val recheck = inspectMainPageJson(mode)
          if (recheck != null && !recheck.optBoolean("isLoginPage", false)) {
            log(LogLevel.SUCCESS, "Login detected! Auto-resuming automation...")
            setStateLabel(EngineStatus.RUNNING, "[STATE 1] Logged in, loading YouTube tasks...")
            break
          }
        }
        continue
      }

      val scrapedBal = pageInfo.optDouble("balanceRub", -1.0)
      if (scrapedBal >= 0.0) {
        _uiState.update { it.copy(balanceRub = scrapedBal) }
        settingsRepository.saveLastBalance(scrapedBal)
      }

      val is404 = pageInfo.optBoolean("is404", false)
      val currentPageUrl = pageInfo.optString("url", webViewManager.mainUrl.value).lowercase()
      val isExactYoutubeUrl =
        currentPageUrl.contains("aviso.bz/tasks-youtube") || currentPageUrl.contains("aviso.bz/work-youtube")
      val isTargetPage = pageInfo.optBoolean("isYoutubeTasksPage", false) && isExactYoutubeUrl
      if (is404 || !isTargetPage) {
        consecutiveZeroTaskScans = 0
        log(
          LogLevel.STATE,
          if (is404) "[STATE 1] 404 detected -> navigating sidebar Заработать -> YouTube"
          else "[STATE 1] Not on aviso.bz/tasks-youtube ($currentPageUrl) -> navigating sidebar",
        )
        val navCommit = webViewManager.mainCommitSeq.value
        val navFinish = webViewManager.mainLoadSeq.value
        var navRes = webViewManager.evaluateJs(0, AvisoJsScripts.NAVIGATE_SIDEBAR_TO_YOUTUBE)
        if (navRes == "expanded_earn") {
          delay(250L)
          navRes = webViewManager.evaluateJs(0, AvisoJsScripts.NAVIGATE_SIDEBAR_TO_YOUTUBE)
        }
        if (!navRes.startsWith("clicked")) {
          webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
        }
        webViewManager.awaitReloadCommittedOrFinished(0, navCommit, navFinish, 2_000L)
        continue
      }

      if (pageInfo.optBoolean("isWrongYoutubeTab", false) ||
        (currentPageUrl.contains("tab=") && !currentPageUrl.contains("tab=all"))
      ) {
        consecutiveZeroTaskScans = 0
        log(LogLevel.STATE, "[STATE 1] Switching YouTube sub-tab to Все / All...")
        val tabCommit = webViewManager.mainCommitSeq.value
        val tabFinish = webViewManager.mainLoadSeq.value
        if (currentPageUrl.contains("tab=")) {
          webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
        } else {
          webViewManager.evaluateJs(0, AvisoJsScripts.ENSURE_YOUTUBE_ALL_TAB)
        }
        webViewManager.awaitReloadCommittedOrFinished(0, tabCommit, tabFinish, 1_800L)
        continue
      }

      val tasksCount = pageInfo.optInt("tasksCount", 0)
      val likeTasksCount =
        if (mode == AutomationTaskMode.YOUTUBE) pageInfo.optInt("likeTasksCount", 0) else 0
      val watchHeaderCount =
        if (mode == AutomationTaskMode.YOUTUBE) pageInfo.optInt("watchHeaderCount", 0) else 0
      val watchSubCount =
        if (mode == AutomationTaskMode.YOUTUBE) pageInfo.optInt("watchSubCount", 0) else 0
      if (mode == AutomationTaskMode.YOUTUBE) {
        val extra =
          if (tasksCount == 0 && (watchHeaderCount > 0 || watchSubCount > 0)) {
            " (header=$watchHeaderCount, sub=$watchSubCount, diag=${pageInfo.optString("watchDiag")})"
          } else {
            ""
          }
        log(LogLevel.INFO, "[YT DOM] WatchVideo=$tasksCount, Like=$likeTasksCount$extra")
      }

      // STATE 2: Single-pass Active Task / Orphan Confirm Gate (uses already-scanned pageInfo — zero duplicate JS round-trip)
      val hasActiveTask =
        pageInfo.optBoolean("hasOrphanConfirm", false) ||
          pageInfo.optBoolean("hasActiveTask", false)
      if (hasActiveTask) {
        consecutiveZeroTaskScans = 0
        val activeRowHint =
          pageInfo.optString("confirmRowId", "").ifBlank {
            pageInfo.optString("activeRowId", "")
          }
        val activeTextHint =
          pageInfo.optString("confirmText", "").ifBlank {
            pageInfo.optString("activeText", "")
          }
        log(LogLevel.STATE, "[YT DEBUG] Active/orphan task detected on Tab 1 ('$activeTextHint') -> completing & confirming before next task")
        val (_, postInfo) = waitForActiveYouTubeTaskToFinishAndConfirm(activeRowHint, mode, preCheckedInfo = pageInfo)
        cachedPostReloadInfo = postInfo
        continue
      }

      val sleepSec = _uiState.value.settings.emptyQueueSleepSeconds.coerceIn(45, 120)
      if (tasksCount <= 0 && likeTasksCount <= 0) {
        consecutiveLikeTasks = 0
        watchRecoveryAttempts = 0
        val debugUrl = pageInfo.optString("url", webViewManager.mainUrl.value)
        val debugReady = pageInfo.optString("readyState", "unknown")
        val debugSample = pageInfo.optString("bodySample", "")
        log(LogLevel.INFO, "[AVISO DEBUG] url=$debugUrl | ready=$debugReady | sample=\"$debugSample\"")
        consecutiveZeroTaskScans++
        if (consecutiveZeroTaskScans < 2) {
          log(LogLevel.INFO, "[STATE 1] Confirming 0 ${mode.label} tasks (${consecutiveZeroTaskScans}/2) -> waiting 15s before re-scan")
          var calmSec = 15
          while (calmSec >= 1 && !shouldStopDueToTimer()) {
            checkAndPauseIfCaptcha()
            if (shouldStopDueToTimer()) break
            setStateLabel(EngineStatus.RUNNING, "Confirming empty queue · Re-scan in ${calmSec}s")
            delay(1000L)
            calmSec--
          }
          continue
        }
        consecutiveZeroTaskScans = 0
        log(LogLevel.WARN, "No ${mode.label} tasks right now (2 confirmed scans), refreshing in ${sleepSec}s...")
        var sec = sleepSec
        while (sec >= 1 && !shouldStopDueToTimer()) {
          checkAndPauseIfCaptcha()
          if (shouldStopDueToTimer()) break
          setStateLabel(EngineStatus.RUNNING, "No ${mode.label} tasks · Refresh in ${sec}s")
          delay(1000L)
          sec--
        }
        if (!shouldStopDueToTimer()) {
          checkAndPauseIfCaptcha()
          val qCommit = webViewManager.mainCommitSeq.value
          val qFinish = webViewManager.mainLoadSeq.value
          webViewManager.loadUrl(0, startUrlForMode(mode))
          webViewManager.awaitReloadCommittedOrFinished(0, qCommit, qFinish, 2_000L)
        }
        continue
      }
      consecutiveZeroTaskScans = 0

      if (mode == AutomationTaskMode.YOUTUBE && tasksCount <= 0 && likeTasksCount > 0) {
        val curMainLower = webViewManager.mainUrl.value.lowercase()
        val onFilteredTabUrl = curMainLower.contains("tab=") && !curMainLower.contains("tab=all")
        if (onFilteredTabUrl || ((watchSubCount > 0 || watchHeaderCount > 0) && watchRecoveryAttempts < 2)) {
          watchRecoveryAttempts++
          log(
            LogLevel.WARN,
            "[YT WARN] Blocking Like fallback — Watch tasks detected/filtered (header=$watchHeaderCount, sub=$watchSubCount, url=$curMainLower) -> reloading Все tab",
          )
          val recCommit = webViewManager.mainCommitSeq.value
          val recFinish = webViewManager.mainLoadSeq.value
          if (onFilteredTabUrl) {
            webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
          } else {
            webViewManager.evaluateJs(0, AvisoJsScripts.ENSURE_YOUTUBE_ALL_TAB)
          }
          webViewManager.awaitReloadCommittedOrFinished(0, recCommit, recFinish, 2_000L)
          continue
        }

        log(LogLevel.STATE, "[STATE 2] Watch queue empty ($likeTasksCount Like tasks available) -> running Like task")
        checkAndPauseIfCaptcha()
        if (shouldStopDueToTimer()) break

        try {
          runWithPauseAwareWatchdog(110_000L) {
            cachedPostReloadInfo = executeYouTubeLikeCycle(mode)
          }
          consecutiveLikeTasks++
        } catch (_: PauseAwareWatchdogException) {
          log(LogLevel.WARN, "Like task watchdog triggered (110s exceeded) -> resetting WebViews")
          recordErrorSafe()
          cachedPostReloadInfo = null
          webViewManager.loadUrl(1, "about:blank")
          webViewManager.loadUrl(0, startUrlForMode(mode))
          delay(2500L)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          log(LogLevel.WARN, "Like task error: ${e.message ?: e.javaClass.simpleName} -> recovering")
          recordErrorSafe()
          cachedPostReloadInfo = null
          webViewManager.loadUrl(1, "about:blank")
          webViewManager.loadUrl(0, startUrlForMode(mode))
          delay(2000L)
        }

        if (!shouldStopDueToTimer() && consecutiveLikeTasks >= 5) {
          consecutiveLikeTasks = 0
          watchRecoveryAttempts = 0
          cachedPostReloadInfo = null
          log(LogLevel.STATE, "Completed 5 Like tasks -> reloading page to check for Watch Video tasks")
          val c5Commit = webViewManager.mainCommitSeq.value
          val c5Finish = webViewManager.mainLoadSeq.value
          webViewManager.loadUrl(0, startUrlForMode(mode))
          webViewManager.awaitReloadCommittedOrFinished(0, c5Commit, c5Finish, 2_000L)
        } else if (!shouldStopDueToTimer() && cachedPostReloadInfo == null) {
          delay(80L)
        }
        continue
      }

      consecutiveLikeTasks = 0
      watchRecoveryAttempts = 0

      // Parse timer from task row (seconds or minutes) + configured buffer (Rule 3: >= tariffSeconds + 3)
      val parsedRawSec = pageInfo.optInt("firstTaskTimerSec", -1)
      val extractedSec = if (parsedRawSec > 0) parsedRawSec else 15
      val bufferSec = _uiState.value.settings.bufferSeconds.coerceIn(3, 10)
      val targetWatchSec = extractedSec + bufferSec
      log(
        LogLevel.TIMER,
        "Parsed ${extractedSec}s" +
          (if (parsedRawSec <= 0) " (fallback)" else "") +
          " + ${bufferSec}s buffer = ${targetWatchSec}s",
      )

      // Global Pause-Aware Watchdog wraps States 2..7 for this single task cycle
      checkAndPauseIfCaptcha()
      if (shouldStopDueToTimer()) break

      val watchdogLimitMs = maxOf(targetWatchSec + 90, 360) * 1000L
      try {
        runWithPauseAwareWatchdog(watchdogLimitMs) {
          cachedPostReloadInfo = executeSingleTaskCycle(targetWatchSec, mode)
        }
      } catch (_: PauseAwareWatchdogException) {
        log(
          LogLevel.WARN,
          "Watchdog triggered (${watchdogLimitMs / 1000L}s exceeded) -> resetting WebViews",
        )
        recordErrorSafe()
        cachedPostReloadInfo = null
        syncReturnToYouTubeMainTab(resetTaskProgress = true)
        webViewManager.loadUrl(1, "about:blank")
        val wdCommit = webViewManager.mainCommitSeq.value
        val wdFinish = webViewManager.mainLoadSeq.value
        webViewManager.loadUrl(0, startUrlForMode(mode))
        webViewManager.awaitReloadCommittedOrFinished(0, wdCommit, wdFinish, 2_500L)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        log(LogLevel.WARN, "Task cycle error: ${e.message ?: e.javaClass.simpleName} -> recovering")
        recordErrorSafe()
        cachedPostReloadInfo = null
        syncReturnToYouTubeMainTab(resetTaskProgress = true)
        webViewManager.loadUrl(1, "about:blank")
        val errCommit = webViewManager.mainCommitSeq.value
        val errFinish = webViewManager.mainLoadSeq.value
        webViewManager.loadUrl(0, startUrlForMode(mode))
        webViewManager.awaitReloadCommittedOrFinished(0, errCommit, errFinish, 2_500L)
      }

      // STATE 8: Minimal transition delay when page is not already freshly reloaded
      if (!shouldStopDueToTimer() && cachedPostReloadInfo == null) {
        val jitterMs = Random.nextLong(60L, 121L)
        setStateLabel(EngineStatus.RUNNING, "[STATE 8] Next task in ${jitterMs}ms...")
        delay(jitterMs)
      }
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        log(LogLevel.WARN, "Engine loop recovered (${t.message ?: t.javaClass.simpleName})")
        delay(3000L)
      }
    }
  }

  private suspend fun waitForActiveYouTubeTaskToFinishAndConfirm(
    activeRowHint: String,
    mode: AutomationTaskMode,
    preCheckedInfo: JSONObject? = null,
  ): Pair<Boolean, JSONObject?> {
    setStateLabel(EngineStatus.RUNNING, "[YT DEBUG] Finishing active task before next...")
    log(LogLevel.STATE, "[YT DEBUG] Active task in progress -> waiting for countdown & confirm before next task")
    val prevBalance = _uiState.value.balanceRub
    val locateConfirmScript = AvisoJsScripts.locateConfirmViewJs(activeRowHint)

    val preHasContinue = preCheckedInfo?.optBoolean("activeHasContinue", false) == true
    val preHasConfirm = preCheckedInfo?.optBoolean("hasOrphanConfirm", false) == true
    val preLeftSec = preCheckedInfo?.optInt("activeLeftSec", -1) ?: -1

    if (preHasContinue) {
      log(LogLevel.STATE, "[YT DEBUG] Active row shows 'продолжить просмотр' -> clicking continue")
      webViewManager.evaluateJs(0, AvisoJsScripts.clickContinueTaskJs(activeRowHint))
      delay(400L)
    }

    if (!preHasConfirm) {
      // Set Tab 1 to simulated background so Aviso's countdown timer can actually run
      webViewManager.setMainTabFocused(false)
      log(LogLevel.INFO, "[YT DEBUG] Tab1 hidden=true -> allowing Aviso countdown timer to finish")
    }

    var maxPolls = ((if (preLeftSec > 0) preLeftSec else 35) + 25).coerceIn(30, 120) * 5
    var nonBusyStreak = 0
    var poll = 0
    while (poll < maxPolls) {
      if (shouldStopDueToTimer()) {
        syncReturnToYouTubeMainTab(resetTaskProgress = true)
        return false to null
      }
      checkAndPauseIfCaptcha()
      if (shouldStopDueToTimer()) {
        syncReturnToYouTubeMainTab(resetTaskProgress = true)
        return false to null
      }

      if (poll > 0 && poll % 20 == 0) {
        val debugTxt = webViewManager.evaluateJs(0, AvisoJsScripts.getActiveRowDebugTextJs(activeRowHint))
        if (debugTxt.isNotBlank() && debugTxt != "null") {
          log(LogLevel.INFO, "[YT DEBUG] Main active row text=\"$debugTxt\"")
        }
      }

      if (poll % 15 == 0) {
        webViewManager.resumeTimersOnly()
        webViewManager.evaluateJs(1, AvisoJsScripts.ENSURE_VIDEO_PLAYING, timeoutMs = 1_200L)
      }

      val locRaw = webViewManager.evaluateJs(0, locateConfirmScript)
      val locJson = runCatching { JSONObject(locRaw) }.getOrNull()
      if (locJson?.optBoolean("found", false) == true && locJson.optBoolean("enabled", false)) {
        nonBusyStreak = 0
        webViewManager.setMainTabFocused(true)
        delay(40L)
        val isContinue = locJson.optBoolean("isContinue", false)
        val cx = locJson.optDouble("centerX", 0.0).toFloat()
        val cy = locJson.optDouble("centerY", 0.0).toFloat()
        val vw = locJson.optDouble("vw", 0.0).toFloat()
        val vh = locJson.optDouble("vh", 0.0).toFloat()
        val domClickRes = webViewManager.evaluateJs(0, AvisoJsScripts.CLICK_LOCKED_YT_CONFIRM_ONCE)
        if (!domClickRes.startsWith("clicked") && cx > 0f && cy > 0f) {
          webViewManager.performNativeTap(0, cx, cy, vw, vh)
        }

        if (isContinue) {
          log(LogLevel.STATE, "[YT DEBUG] Clicked 'продолжить просмотр' -> switching Tab 1 hidden=true for 3.5s")
          webViewManager.setMainTabFocused(false)
          delay(3_500L)
          webViewManager.setMainTabFocused(true)
          poll++
          continue
        }

        log(LogLevel.STATE, "[YT DEBUG] Clicked '${locJson.optString("text", "Подтвердить просмотр")}' -> verifying confirm & balance")
        val confirmSettled = awaitConfirmAjaxSettled(0, locateConfirmScript, cx, cy, vw, vh)
        setStateLabel(EngineStatus.RUNNING, "[YT DEBUG] Refreshing Tab 1 after confirm...")
        val prevCommitSeq = webViewManager.mainCommitSeq.value
        val prevReloadSeq = webViewManager.mainLoadSeq.value
        webViewManager.reload(0)

        val afterInfo = awaitMainPostReload(mode, prevCommitSeq, prevReloadSeq)
        webViewManager.destroyViewerWebView(isSurf = false)
        if (confirmSettled) {
          val newBalance = afterInfo?.optDouble("balanceRub", -1.0) ?: -1.0
          val delta =
            if (newBalance >= 0.0 && prevBalance > 0.0 && newBalance >= prevBalance) {
              (newBalance - prevBalance).coerceAtMost(5.0)
            } else {
              0.0
            }

          _uiState.update { cur ->
            cur.copy(
              balanceRub = if (newBalance >= 0.0) newBalance else cur.balanceRub,
              sessionTasks = cur.sessionTasks + 1,
              sessionEarningsRub = cur.sessionEarningsRub + delta,
            )
          }
          scope.launch {
            if (newBalance >= 0.0) {
              runCatching { settingsRepository.saveLastBalance(newBalance) }
            }
            runCatching { statsRepository.recordTaskCompletion(delta) }
          }
          val balStr =
            if (newBalance >= 0.0) String.format(Locale.US, "%.2f", newBalance)
            else String.format(Locale.US, "%.2f", prevBalance)
          val deltaStr = String.format(Locale.US, "%.3f", delta)
          log(LogLevel.SUCCESS, "Task confirmed! Balance: $balStr ₽ (+$deltaStr ₽)")
        } else {
          log(LogLevel.WARN, "[YT WARN] Confirm button did not clear after click -> refreshed Tab 1 cleanly")
        }
        syncReturnToYouTubeMainTab(resetTaskProgress = true)
        return confirmSettled to afterInfo
      }

      if (poll % 3 == 0) {
        val checkRaw = webViewManager.evaluateJs(0, AvisoJsScripts.CHECK_YOUTUBE_ACTIVE_TASK_IN_PROGRESS)
        val checkJson = runCatching { JSONObject(checkRaw) }.getOrNull()
        val leftSec = checkJson?.optInt("leftSec", -1) ?: -1
        val hasConfirm = checkJson?.optBoolean("hasConfirm", false) == true
        if (leftSec > 0) {
          val neededPolls = (poll + ((leftSec + 20) * 5)).coerceAtMost(600)
          if (neededPolls > maxPolls) maxPolls = neededPolls
        }
        if (hasConfirm || leftSec == 0) {
          webViewManager.setMainTabFocused(true)
        }
        val stillBusy =
          checkJson?.optBoolean("inProgress", false) == true ||
            checkJson?.optBoolean("hasConfirm", false) == true ||
            checkJson?.optBoolean("isCountdown", false) == true
        if (!stillBusy) {
          nonBusyStreak++
          if (nonBusyStreak >= 2) {
            log(LogLevel.INFO, "[YT DEBUG] Active task row no longer in progress")
            syncReturnToYouTubeMainTab(resetTaskProgress = true)
            return false to null
          }
        } else {
          nonBusyStreak = 0
        }
      }
      poll++
      delay(180L)
    }

    // If after dynamic wait the stuck active task did not finish, click Отказаться so it clears cleanly
    syncReturnToYouTubeMainTab(resetTaskProgress = true)
    log(LogLevel.WARN, "[YT WARN] Active task remained stuck -> clicking Отказаться (Refuse to perform)")
    webViewManager.evaluateJs(0, AvisoJsScripts.clickRefuseTaskJs(activeRowHint))
    delay(450L)
    webViewManager.loadUrl(1, "about:blank")
    val refuseCommitSeq = webViewManager.mainCommitSeq.value
    val refuseReloadSeq = webViewManager.mainLoadSeq.value
    webViewManager.reload(0)
    val refuseInfo = awaitMainPostReload(mode, refuseCommitSeq, refuseReloadSeq)
    return false to refuseInfo
  }

  private suspend fun isTab2BlankOrEmpty(): Boolean {
    val vUrl = webViewManager.viewerUrl.value
    if (vUrl.isBlank() || vUrl.equals("about:blank", ignoreCase = true)) return true
    val raw =
      webViewManager.evaluateJs(
        1,
        """(function(){try{var u=location.href||'';if(!u||u==='about:blank')return 'blank';if(u.indexOf('http')===0&&document.readyState!=='complete')return 'loading';var t=(document.body&&document.body.innerText||'').trim();var m=!!document.querySelector('video,iframe');return (t.length===0&&!m)?'blank':'ok';}catch(e){return 'blank';}})()""",
        timeoutMs = 1_000L,
      )
    return raw == "blank"
  }

  private suspend fun recoverBlankTab2OnTab1(activeRowId: String) {
    syncReturnToYouTubeMainTab(resetTaskProgress = true)
    val checkRaw =
      webViewManager.evaluateJs(0, AvisoJsScripts.CHECK_YOUTUBE_ACTIVE_TASK_IN_PROGRESS, timeoutMs = 1_200L)
    val checkJson = runCatching { JSONObject(checkRaw) }.getOrNull()
    if (checkJson?.optBoolean("hasContinue", false) == true) {
      log(LogLevel.STATE, "[YT DEBUG] Recovering Tab 1 via 'продолжить просмотр'")
      webViewManager.evaluateJs(0, AvisoJsScripts.clickContinueTaskJs(activeRowId))
      delay(700L)
    } else {
      log(LogLevel.WARN, "[YT WARN] Blank Tab 2 > 6s -> clicking Отказаться (Refuse) cleanly")
      webViewManager.evaluateJs(0, AvisoJsScripts.clickRefuseTaskJs(activeRowId))
      delay(700L)
    }
    webViewManager.loadUrl(1, "about:blank")
    val prevCommit = webViewManager.mainCommitSeq.value
    val prevSeq = webViewManager.mainLoadSeq.value
    webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
    webViewManager.awaitReloadCommittedOrFinished(0, prevCommit, prevSeq, 2_000L)
  }

  private suspend fun executeSingleTaskCycle(targetWatchSec: Int, mode: AutomationTaskMode): JSONObject? =
    youtubeVideoMutex.withLock {
      checkAndPauseIfCaptcha()
      if (shouldStopDueToTimer()) return@withLock null

      // Rule 4: Single-Video Isolation — ensure viewerWebView is blank before opening next task
      if (webViewManager.viewerUrl.value != "about:blank") {
        webViewManager.loadUrl(1, "about:blank")
        delay(80L)
      }
      webViewManager.setYouTubeWatchActive(true)
      // Prepare viewer & recover proxy bridge before opening next YouTube video tab
      webViewManager.prepareViewerForNextTask(isSurf = false)

      // STATE 2 (Click): Click first uncompleted YouTube Watch Video link
      setStateLabel(EngineStatus.RUNNING, "[STATE 2] Clicking first YouTube task...")
      val prevViewerTs = webViewManager.viewerOpenedTimestamp.value
      val prevMainUrl = webViewManager.mainUrl.value

      val clickRaw = webViewManager.evaluateJs(0, AvisoJsScripts.CLICK_FIRST_VIDEO_TASK)
      val clickJson = runCatching { JSONObject(clickRaw) }.getOrNull()
      if (clickJson == null || !clickJson.optBoolean("clicked", false)) {
        webViewManager.setYouTubeWatchActive(false)
        if (clickJson?.optBoolean("cooldown", false) == true) {
          delay(450L)
          return@withLock null
        }
        log(LogLevel.WARN, "[STATE 2] Failed to click YouTube link (${clickRaw.take(120)}) -> reloading page")
        val failCommit = webViewManager.mainCommitSeq.value
        val failFinish = webViewManager.mainLoadSeq.value
        webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
        webViewManager.awaitReloadCommittedOrFinished(0, failCommit, failFinish, 2_000L)
        return@withLock null
      }

      val taskClickedAtMs = SystemClock.elapsedRealtime()
      val activeRowId = clickJson.optString("rowId", "")
      val bufferSec = _uiState.value.settings.bufferSeconds.coerceIn(3, 10)
      var effectiveTargetSec = targetWatchSec
      val clickedTimerSec = clickJson.optInt("timerSec", -1)
      if (clickedTimerSec > 0) {
        effectiveTargetSec = clickedTimerSec + bufferSec
        if (effectiveTargetSec != targetWatchSec) {
          log(LogLevel.TIMER, "Task timer: ${clickedTimerSec}s + ${bufferSec}s buffer = ${effectiveTargetSec}s")
        }
      }
      log(LogLevel.STATE, "[STATE 2] Clicked YouTube link (${clickJson.optString("text", "task")})")

    fun isMainListUrl(url: String): Boolean =
      url.contains("work-youtube", ignoreCase = true) || url.contains("tasks-youtube", ignoreCase = true)

    fun hasViewerWindowOpened(): Boolean =
      webViewManager.viewerOpenedTimestamp.value > prevViewerTs

    fun hasViewerLoadedTarget(): Boolean =
      hasViewerWindowOpened() &&
        webViewManager.viewerUrl.value.startsWith("http", ignoreCase = true)

    try {
      var activeTab = 1
      var loadedInViewer = false
      var clickedInline = false
      val inlineStartScript = AvisoJsScripts.clickInlineStartTaskJs(activeRowId)
      for (i in 0 until 24) {
        if (shouldStopDueToTimer()) return@withLock null
        if (hasViewerLoadedTarget()) {
          loadedInViewer = true
          activeTab = 1
          break
        }
        val curMain = webViewManager.mainUrl.value
        if (curMain != prevMainUrl && !isMainListUrl(curMain)) {
          activeTab = 0
          break
        }
        if (!clickedInline && (i == 0 || i == 1 || i == 2 || i == 4 || i == 7)) {
          val inlineRes = webViewManager.evaluateJs(0, inlineStartScript)
          if (inlineRes.startsWith("clicked:") || inlineRes == "already_clicked") {
            clickedInline = true
            if (inlineRes.startsWith("clicked:")) {
              log(LogLevel.STATE, "[STATE 2] Clicked inline button ($inlineRes)")
            }
          }
        }
        delay(180L)
      }

      // Guard against duplicate clicks: if window already opened (slow network) or task is active in Tab 1, NEVER click another task
      if (!loadedInViewer && activeTab == 1) {
        if (hasViewerWindowOpened()) {
          log(LogLevel.INFO, "[YT DEBUG] Tab 2 popup opened -> waiting for target URL to load")
          for (w in 0 until 24) {
            if (shouldStopDueToTimer()) return@withLock null
            if (hasViewerLoadedTarget()) {
              loadedInViewer = true
              activeTab = 1
              break
            }
            val curMain = webViewManager.mainUrl.value
            if (curMain != prevMainUrl && !isMainListUrl(curMain)) {
              activeTab = 0
              break
            }
            delay(180L)
          }
        } else {
          val preRetryActiveRaw = webViewManager.evaluateJs(0, AvisoJsScripts.CHECK_YOUTUBE_ACTIVE_TASK_IN_PROGRESS)
          val preRetryActive = runCatching { JSONObject(preRetryActiveRaw) }.getOrNull()
          if (preRetryActive?.optBoolean("inProgress", false) == true ||
            preRetryActive?.optBoolean("hasConfirm", false) == true ||
            preRetryActive?.optBoolean("isCountdown", false) == true
          ) {
            val activeHint = preRetryActive.optString("activeRowId", "").ifBlank { activeRowId }
            log(LogLevel.STATE, "[YT DEBUG] Task already active on Tab 1 ('${preRetryActive.optString("activeText", "")}') -> finishing active task before next")
            val (_, postInfo) = waitForActiveYouTubeTaskToFinishAndConfirm(activeHint, mode)
            return@withLock postInfo
          }

          log(LogLevel.WARN, "[YT WARN] onCreateWindow did NOT fire -> recovering proxy & retrying same row inline start")
          webViewManager.prepareViewerForNextTask(isSurf = false)
          val retryInline = webViewManager.evaluateJs(0, inlineStartScript)
          if (retryInline.startsWith("clicked:") || retryInline == "already_clicked") {
            clickedInline = true
          }
          for (i in 0 until 16) {
            if (shouldStopDueToTimer()) return@withLock null
            if (hasViewerLoadedTarget()) {
              loadedInViewer = true
              activeTab = 1
              break
            }
            val curMain = webViewManager.mainUrl.value
            if (curMain != prevMainUrl && !isMainListUrl(curMain)) {
              activeTab = 0
              break
            }
            delay(180L)
          }
          if (!loadedInViewer && activeTab == 1 && !hasViewerWindowOpened()) {
            val postRetryRaw = webViewManager.evaluateJs(0, AvisoJsScripts.CHECK_YOUTUBE_ACTIVE_TASK_IN_PROGRESS)
            val postRetry = runCatching { JSONObject(postRetryRaw) }.getOrNull()
            if (postRetry?.optBoolean("inProgress", false) == true ||
              postRetry?.optBoolean("hasConfirm", false) == true ||
              postRetry?.optBoolean("isCountdown", false) == true
            ) {
              val activeHint = postRetry.optString("activeRowId", "").ifBlank { activeRowId }
              val (_, postInfo) = waitForActiveYouTubeTaskToFinishAndConfirm(activeHint, mode)
              return@withLock postInfo
            }
          }
        }
      }

      if (loadedInViewer) {
        log(LogLevel.STATE, "Tab 2 (Viewer) active -> combined transition watcher")
      } else if (activeTab == 0) {
        log(LogLevel.STATE, "Task opened inside Tab 1 -> handling in-place")
      } else {
        log(LogLevel.WARN, "[STATE 2] Tab 2 stayed at about:blank > 6s -> recovering cleanly on Tab 1")
        recoverBlankTab2OnTab1(activeRowId)
        return@withLock null
      }

      var tab2HasSeenContent = false
      var tab2SawHttpUrl = webViewManager.viewerUrl.value.startsWith("http", ignoreCase = true)
      var blankWatchStartMs: Long? = null
      suspend fun checkBlankTab2Exceeded6s(): Boolean {
        if (activeTab != 1 || tab2HasSeenContent) return false
        if (isPausedForCaptcha || captchaAlertManager?.isPausedForCaptcha() == true) {
          blankWatchStartMs = null
          return false
        }
        val curViewerUrl = webViewManager.viewerUrl.value
        if (!tab2SawHttpUrl && curViewerUrl.startsWith("http", ignoreCase = true)) {
          tab2SawHttpUrl = true
          blankWatchStartMs = SystemClock.elapsedRealtime()
        }
        if (isTab2BlankOrEmpty()) {
          val nowMs = SystemClock.elapsedRealtime()
          val startMs = blankWatchStartMs ?: nowMs.also { blankWatchStartMs = it }
          if (nowMs - startMs > 9_000L) {
            log(LogLevel.WARN, "[YT WARN] Tab 2 stayed about:blank / empty > 9s -> returning to Tab 1")
            recoverBlankTab2OnTab1(activeRowId)
            return true
          }
        } else {
          tab2HasSeenContent = true
        }
        return false
      }

      fun isOnYouTubeUrl(tab: Int): Boolean {
        val u = if (tab == 1) webViewManager.viewerUrl.value else webViewManager.mainUrl.value
        return u.contains("youtube.com", ignoreCase = true) || u.contains("youtu.be", ignoreCase = true)
      }

      // Combined Post-Click Transition Watcher (200ms early-exit, max 6s):
      // Checks Начать просмотр / Start viewing, Start Watching, interstitial timer, AND YouTube/<video> readiness in one call.
      var clickedStartWatching = false
      setStateLabel(EngineStatus.RUNNING, "[STATE 3] Watching transition (Start Viewing / Video)...")
      val transitionDeadlineMs = SystemClock.elapsedRealtime() + 6_000L
      while (SystemClock.elapsedRealtime() <= transitionDeadlineMs && !shouldStopDueToTimer()) {
        checkAndPauseIfCaptcha()
        if (shouldStopDueToTimer()) return@withLock null

        val stepRaw =
          webViewManager.evaluateJs(activeTab, AvisoJsScripts.WATCH_YOUTUBE_TRANSITION_STEP, timeoutMs = 1_200L)
        val stepJson = runCatching { JSONObject(stepRaw) }.getOrNull()
        val interstitialSec = stepJson?.optInt("interstitialSec", -1) ?: -1
        if (interstitialSec > 0 && interstitialSec + bufferSec > effectiveTargetSec) {
          effectiveTargetSec = interstitialSec + bufferSec
          log(LogLevel.TIMER, "Interstitial required timer: ${interstitialSec}s + ${bufferSec}s buffer = ${effectiveTargetSec}s")
        }

        val stepClicked = stepJson?.optBoolean("clicked", false) == true
        val stepClickedText = stepJson?.optString("clickedText", "").orEmpty()
        if (stepClicked) {
          blankWatchStartMs = SystemClock.elapsedRealtime()
          log(LogLevel.STATE, "[STATE 3] Clicked '$stepClickedText'")
          if (stepClickedText.contains("watching", ignoreCase = true) ||
            stepClickedText.contains("смотреть", ignoreCase = true)
          ) {
            clickedStartWatching = true
          }
        }

        val isStepBlank = stepJson?.optBoolean("isBlank", false) == true
        if (stepJson != null && !isStepBlank) {
          tab2HasSeenContent = true
        } else if (activeTab == 1 && !tab2HasSeenContent && stepJson != null) {
          val startMs = blankWatchStartMs ?: SystemClock.elapsedRealtime().also { blankWatchStartMs = it }
          if (SystemClock.elapsedRealtime() - startMs > 9_000L &&
            !isPausedForCaptcha &&
            captchaAlertManager?.isPausedForCaptcha() != true
          ) {
            log(LogLevel.WARN, "[YT WARN] Tab 2 stayed about:blank / empty > 9s -> returning to Tab 1")
            recoverBlankTab2OnTab1(activeRowId)
            return@withLock null
          }
        }

        val stepIsYouTube = stepJson?.optBoolean("isYouTube", false) == true || isOnYouTubeUrl(activeTab)
        val stepHasMedia =
          stepJson?.optBoolean("hasVideo", false) == true ||
            stepJson?.optBoolean("hasMedia", false) == true
        if (stepIsYouTube && stepHasMedia && !stepClicked) {
          break
        }
        delay(200L)
      }

      // Put Tab 1 into simulated background so Aviso's timer runs while watching on Tab 2
      webViewManager.setMainTabFocused(false)
      if (activeTab == 1) {
        webViewManager.setActiveLiveWebTab(1)
        _uiState.update { it.copy(activeWebTab = 1) }
      }

      // STATE 5: Rules 1, 2, 3 Verified Non-Ad Video Playback Loop (500ms polling) + Ad Auto-Skipper
      pendingSkipTap = null
      _uiState.update {
        it.copy(currentTaskElapsedSec = 0, currentTaskTargetSec = effectiveTargetSec)
      }
      var hasTappedIframePlay = false
      var actualVideoPlayedSeconds = 0.0
      var videoHasStartedPlaying = false
      var lastNonAdVideoTime = -1.0
      var lastPlayTapMs = 0L
      var lastTimerResumeMs = 0L
      var lastAvisoSyncMs = 0L
      var lastTransitionCheckMs = 0L
      var crossOriginWaitMs = 0L
      var stalledOrUnstartedPolls = 0

      while (!shouldStopDueToTimer()) {
        val tickStart = SystemClock.elapsedRealtime()
        checkAndPauseIfCaptcha()
        if (shouldStopDueToTimer()) return@withLock null
        if (!videoHasStartedPlaying && stalledOrUnstartedPolls <= 24 && checkBlankTab2Exceeded6s()) {
          return@withLock null
        }

        if (tickStart - lastTimerResumeMs >= 5_000L) {
          lastTimerResumeMs = tickStart
          webViewManager.resumeTimersOnly()
        }

        if (!clickedStartWatching && (tickStart - lastTransitionCheckMs >= 1_500L)) {
          lastTransitionCheckMs = tickStart
          val stepRaw =
            webViewManager.evaluateJs(activeTab, AvisoJsScripts.WATCH_YOUTUBE_TRANSITION_STEP, timeoutMs = 1_200L)
          val stepJson = runCatching { JSONObject(stepRaw) }.getOrNull()
          val interstitialSec = stepJson?.optInt("interstitialSec", -1) ?: -1
          if (interstitialSec > 0 && interstitialSec + bufferSec > effectiveTargetSec) {
            effectiveTargetSec = interstitialSec + bufferSec
            log(LogLevel.TIMER, "Interstitial required timer: ${interstitialSec}s + ${bufferSec}s buffer = ${effectiveTargetSec}s")
          }
          if (stepJson?.optBoolean("clicked", false) == true) {
            clickedStartWatching = true
            log(LogLevel.STATE, "[STATE 5] Clicked delayed '${stepJson.optString("clickedText", "Start Watching")}'")
          }
        }

        val inspectRaw =
          webViewManager.evaluateJs(activeTab, AvisoJsScripts.INSPECT_YT_VIDEO_AND_AD_STATE, timeoutMs = 1_500L)
        val inspectJson = runCatching { JSONObject(inspectRaw) }.getOrNull()

        if (inspectJson?.optBoolean("isDead", false) == true) {
          log(LogLevel.WARN, "[YT WARN] Video unavailable or blocked -> clicking Отказаться (Refuse to perform)")
          syncReturnToYouTubeMainTab(resetTaskProgress = true)
          webViewManager.evaluateJs(0, AvisoJsScripts.clickRefuseTaskJs(activeRowId))
          delay(500L)
          if (activeTab == 1) {
            webViewManager.loadUrl(1, "about:blank")
          }
          val deadCommitSeq = webViewManager.mainCommitSeq.value
          val deadReloadSeq = webViewManager.mainLoadSeq.value
          webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
          webViewManager.awaitReloadCommittedOrFinished(0, deadCommitSeq, deadReloadSeq, 2_000L)
          return@withLock null
        }

        val isAdPlaying = inspectJson?.optBoolean("isAdPlaying", false) == true
        val videoExists = inspectJson?.optBoolean("exists", false) == true
        val videoPaused = inspectJson?.optBoolean("paused", true) ?: true
        val videoEnded = inspectJson?.optBoolean("ended", false) == true
        val readyState = inspectJson?.optInt("readyState", 0) ?: 0
        val currentTime = inspectJson?.optDouble("currentTime", 0.0) ?: 0.0
        val duration = inspectJson?.optDouble("duration", 0.0) ?: 0.0
        val crossOriginIframe = inspectJson?.optBoolean("crossOriginIframe", false) == true
        val vw = inspectJson?.optDouble("vw", 0.0)?.toFloat() ?: 0f
        val vh = inspectJson?.optDouble("vh", 0.0)?.toFloat() ?: 0f

        if (isAdPlaying) {
          // Rule 2: Freeze tariff timer completely while ad is playing & run 500ms Ad Auto-Skipper
          lastNonAdVideoTime = -1.0
          stalledOrUnstartedPolls = 0
          val adRes = trySkipYouTubeAdOnTab(activeTab)
          val playedWhole = kotlin.math.floor(actualVideoPlayedSeconds).toInt().coerceIn(0, effectiveTargetSec)
          val adStatus =
            if (adRes.clicked) "AD: Skipping ad..." else "WATCH: Ad playing (timer frozen)"
          _uiState.update {
            it.copy(
              currentTaskElapsedSec = playedWhole,
              currentTaskTargetSec = effectiveTargetSec,
              currentStateLabel = adStatus,
            )
          }
          onNotificationUpdate?.invoke(_uiState.value)
        } else if (videoExists) {
          // Rule 3: Short video completed cleanly (non-ad)
          if (videoEnded &&
            videoHasStartedPlaying &&
            actualVideoPlayedSeconds >= 0.5 &&
            duration > 0.0 &&
            currentTime >= (duration - 0.8).coerceAtLeast(0.1)
          ) {
            log(
              LogLevel.TIMER,
              "[YT WATCH] Short video ended cleanly (${String.format(Locale.US, "%.1f", actualVideoPlayedSeconds)}s / ${String.format(Locale.US, "%.1f", duration)}s)",
            )
            break
          }

          val isActivelyPlaying = !videoPaused && currentTime > 0.0 && readyState >= 2
          if (isActivelyPlaying) {
            stalledOrUnstartedPolls = 0
            if (!videoHasStartedPlaying) {
              videoHasStartedPlaying = true
              lastNonAdVideoTime = currentTime
              log(
                LogLevel.STATE,
                "[YT WATCH] Rule 1 verified: video playing (t=${String.format(Locale.US, "%.2f", currentTime)}s) -> counting tariff",
              )
            } else {
              val delta = currentTime - lastNonAdVideoTime
              if (delta > 0.0 && delta <= 3.0) {
                actualVideoPlayedSeconds += delta
              }
              lastNonAdVideoTime = currentTime
            }
          } else {
            // Rule 1 & Rule 3: Player paused/loading -> DO NOT accumulate tariff time; force play + tap fallback
            lastNonAdVideoTime = if (currentTime > 0.0) currentTime else -1.0
            stalledOrUnstartedPolls++
            val playBtnX = inspectJson?.optDouble("playBtnCenterX", 0.0)?.toFloat() ?: 0f
            val playBtnY = inspectJson?.optDouble("playBtnCenterY", 0.0)?.toFloat() ?: 0f
            val playerX = inspectJson?.optDouble("playerCenterX", 0.0)?.toFloat() ?: 0f
            val playerY = inspectJson?.optDouble("playerCenterY", 0.0)?.toFloat() ?: 0f
            val tapX = if (playBtnX > 0f) playBtnX else if (videoPaused) playerX else 0f
            val tapY = if (playBtnY > 0f) playBtnY else if (videoPaused) playerY else 0f
            val nowTapMs = SystemClock.elapsedRealtime()
            if ((videoPaused || playBtnX > 0f) && tapX > 0f && tapY > 0f && (nowTapMs - lastPlayTapMs >= 1_500L)) {
              lastPlayTapMs = nowTapMs
              val tapped =
                webViewManager.performNativeTap(activeTab, tapX, tapY, vw, vh) ||
                  webViewManager.performOffscreenTouchTap(activeTab, tapX, tapY, vw, vh)
              if (tapped) {
                log(LogLevel.INFO, "[YT WATCH] Video paused/unstarted -> dispatched MotionEvent play tap")
              }
            }
            if (stalledOrUnstartedPolls >= 70 && !videoHasStartedPlaying) {
              log(LogLevel.WARN, "[YT WARN] Video failed to start playback after 35s -> refusing task cleanly")
              syncReturnToYouTubeMainTab(resetTaskProgress = true)
              webViewManager.evaluateJs(0, AvisoJsScripts.clickRefuseTaskJs(activeRowId))
              delay(500L)
              if (activeTab == 1) webViewManager.loadUrl(1, "about:blank")
              val failStartCommit = webViewManager.mainCommitSeq.value
              val failStartReload = webViewManager.mainLoadSeq.value
              webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
              webViewManager.awaitReloadCommittedOrFinished(0, failStartCommit, failStartReload, 2_000L)
              return@withLock null
            }
          }

          val playedWhole = kotlin.math.floor(actualVideoPlayedSeconds).toInt().coerceIn(0, effectiveTargetSec)
          _uiState.update {
            it.copy(
              currentTaskElapsedSec = playedWhole,
              currentTaskTargetSec = effectiveTargetSec,
              currentStateLabel =
                if (!videoHasStartedPlaying) "WATCH: Starting video player..."
                else "WATCH: ${playedWhole}s / ${effectiveTargetSec}s",
            )
          }
          onNotificationUpdate?.invoke(_uiState.value)
        } else if (crossOriginIframe) {
          stalledOrUnstartedPolls = 0
          val ix = inspectJson?.optDouble("iframeCenterX", 0.0)?.toFloat() ?: 0f
          val iy = inspectJson?.optDouble("iframeCenterY", 0.0)?.toFloat() ?: 0f
          if (!hasTappedIframePlay && ix > 0f && iy > 0f && !isOnYouTubeUrl(activeTab)) {
            hasTappedIframePlay = true
            webViewManager.performNativeTap(activeTab, ix, iy, vw, vh) ||
              webViewManager.performOffscreenTouchTap(activeTab, ix, iy, vw, vh)
          }
          crossOriginWaitMs += 500L
          actualVideoPlayedSeconds = crossOriginWaitMs / 1000.0
          val playedWhole = kotlin.math.floor(actualVideoPlayedSeconds).toInt().coerceIn(0, effectiveTargetSec)
          _uiState.update {
            it.copy(
              currentTaskElapsedSec = playedWhole,
              currentTaskTargetSec = effectiveTargetSec,
              currentStateLabel = "WATCH: ${playedWhole}s / ${effectiveTargetSec}s",
            )
          }
          onNotificationUpdate?.invoke(_uiState.value)
        } else {
          // <video> element not mounted yet -> do NOT count tariff timer while loading
          stalledOrUnstartedPolls++
          _uiState.update {
            it.copy(
              currentTaskElapsedSec = kotlin.math.floor(actualVideoPlayedSeconds).toInt().coerceIn(0, effectiveTargetSec),
              currentTaskTargetSec = effectiveTargetSec,
              currentStateLabel = "WATCH: Loading YouTube player...",
            )
          }
          onNotificationUpdate?.invoke(_uiState.value)
          if (stalledOrUnstartedPolls >= 50 && !videoHasStartedPlaying) {
            log(LogLevel.WARN, "[YT WARN] YouTube <video> missing after 25s -> refusing task cleanly")
            syncReturnToYouTubeMainTab(resetTaskProgress = true)
            webViewManager.evaluateJs(0, AvisoJsScripts.clickRefuseTaskJs(activeRowId))
            delay(500L)
            if (activeTab == 1) webViewManager.loadUrl(1, "about:blank")
            val noVidCommit = webViewManager.mainCommitSeq.value
            val noVidReload = webViewManager.mainLoadSeq.value
            webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
            webViewManager.awaitReloadCommittedOrFinished(0, noVidCommit, noVidReload, 2_000L)
            return@withLock null
          }
        }

        // Sync with live Aviso server timer every ~4s while watching
        val nowSyncMs = SystemClock.elapsedRealtime()
        if (videoHasStartedPlaying && nowSyncMs - lastAvisoSyncMs >= 4_000L) {
          lastAvisoSyncMs = nowSyncMs
          val activeRaw = webViewManager.evaluateJs(0, AvisoJsScripts.CHECK_YOUTUBE_ACTIVE_TASK_IN_PROGRESS, timeoutMs = 1_000L)
          val activeJson = runCatching { JSONObject(activeRaw) }.getOrNull()
          val leftSec = activeJson?.optInt("leftSec", -1) ?: -1
          val playedNow = kotlin.math.floor(actualVideoPlayedSeconds).toInt()
          if (leftSec > 0 && playedNow + leftSec + 2 > effectiveTargetSec) {
            effectiveTargetSec = playedNow + leftSec + 2
            log(LogLevel.TIMER, "Synced live Aviso timer: ${leftSec}s left -> watching until ${effectiveTargetSec}s")
          }
        }

        if (actualVideoPlayedSeconds >= effectiveTargetSec.toDouble()) {
          val activeRaw = webViewManager.evaluateJs(0, AvisoJsScripts.CHECK_YOUTUBE_ACTIVE_TASK_IN_PROGRESS, timeoutMs = 1_000L)
          val activeJson = runCatching { JSONObject(activeRaw) }.getOrNull()
          val leftSec = activeJson?.optInt("leftSec", -1) ?: -1
          val playedNow = kotlin.math.floor(actualVideoPlayedSeconds).toInt()
          if (leftSec > 0 && playedNow + leftSec + 2 > effectiveTargetSec) {
            effectiveTargetSec = playedNow + leftSec + 2
            log(LogLevel.TIMER, "Synced remaining Aviso timer: ${leftSec}s left -> watching until ${effectiveTargetSec}s")
          } else {
            log(
              LogLevel.TIMER,
              "[YT WATCH] Real non-ad playback completed (${String.format(Locale.US, "%.1f", actualVideoPlayedSeconds)}s >= ${effectiveTargetSec}s)",
            )
            break
          }
        }

        val tickCost = (SystemClock.elapsedRealtime() - tickStart).coerceAtLeast(0L)
        delay((500L - tickCost).coerceAtLeast(100L))
      }

      // STATE 6 & 7: Silently check mainWebView for Подтвердить просмотр / Confirm viewing BEFORE bringing mainWebView forward,
      // then switch mainWebView to visible + focus, click Confirm ONCE, wait 2.5s for credit, reload, and destroy viewerWebView cleanly.
      checkAndPauseIfCaptcha()
      if (shouldStopDueToTimer()) {
        return@withLock null
      }
      setStateLabel(EngineStatus.RUNNING, "[STATE 6] Checking Confirm viewing silently on Tab 1...")
      if (activeTab == 0) {
        webViewManager.loadUrl(0, YOUTUBE_TASKS_URL)
        delay(700L)
        syncReturnToYouTubeMainTab(resetTaskProgress = true)
      } else {
        // Keep mainWebView in simulated background while checking silently for Confirm viewing
        webViewManager.setMainTabFocused(false)
      }

      var confirmedOnMain = false
      val locateConfirmScript = AvisoJsScripts.locateConfirmViewJs(activeRowId)
      for (i in 0 until 130) {
        checkAndPauseIfCaptcha()
        if (shouldStopDueToTimer()) {
          return@withLock null
        }

        val locRaw = webViewManager.evaluateJs(0, locateConfirmScript)
        val locJson = runCatching { JSONObject(locRaw) }.getOrNull()
        if (locJson?.optBoolean("found", false) == true && locJson.optBoolean("enabled", false)) {
          val isContinue = locJson.optBoolean("isContinue", false)
          if (isContinue) {
            syncReturnToYouTubeMainTab(resetTaskProgress = true)
            delay(60L)
            val reLocJson = runCatching { JSONObject(webViewManager.evaluateJs(0, locateConfirmScript)) }.getOrNull() ?: locJson
            val cx = reLocJson.optDouble("centerX", 0.0).toFloat()
            val cy = reLocJson.optDouble("centerY", 0.0).toFloat()
            val vw = reLocJson.optDouble("vw", 0.0).toFloat()
            val vh = reLocJson.optDouble("vh", 0.0).toFloat()
            val domClickRes = webViewManager.evaluateJs(0, AvisoJsScripts.CLICK_LOCKED_YT_CONFIRM_ONCE)
            if (!domClickRes.startsWith("clicked") && cx > 0f && cy > 0f) {
              webViewManager.performNativeTap(0, cx, cy, vw, vh)
            }
            log(LogLevel.STATE, "[YT DEBUG] Clicked 'продолжить просмотр' -> switching Tab 1 hidden=true for 3.5s")
            webViewManager.setMainTabFocused(false)
            delay(3_500L)
            continue
          }

          // Confirm viewing is ready! Now switch mainWebView to visible + focus before clicking ONCE
          syncReturnToYouTubeMainTab(resetTaskProgress = true)
          setStateLabel(EngineStatus.RUNNING, "[STATE 7] Confirming viewing on Tab 1...")
          delay(60L)
          val visibleLocJson =
            runCatching { JSONObject(webViewManager.evaluateJs(0, locateConfirmScript)) }.getOrNull()
              ?.takeIf { it.optBoolean("found", false) && it.optBoolean("enabled", false) }
              ?: locJson
          val cx = visibleLocJson.optDouble("centerX", 0.0).toFloat()
          val cy = visibleLocJson.optDouble("centerY", 0.0).toFloat()
          val vw = visibleLocJson.optDouble("vw", 0.0).toFloat()
          val vh = visibleLocJson.optDouble("vh", 0.0).toFloat()
          val domClickRes = webViewManager.evaluateJs(0, AvisoJsScripts.CLICK_LOCKED_YT_CONFIRM_ONCE)
          if (!domClickRes.startsWith("clicked") && cx > 0f && cy > 0f) {
            webViewManager.performNativeTap(0, cx, cy, vw, vh)
          }
          log(LogLevel.STATE, "[STATE 7] Clicked '${visibleLocJson.optString("text", "Подтвердить просмотр")}' once -> waiting 2.5s for reward credit")
          confirmedOnMain = awaitConfirmAjaxSettled(0, locateConfirmScript, cx, cy, vw, vh)
          break
        }

        if (i > 0 && i % 16 == 0) {
          val debugTxt = webViewManager.evaluateJs(0, AvisoJsScripts.getActiveRowDebugTextJs(activeRowId))
          if (debugTxt.isNotBlank() && debugTxt != "null") {
            log(LogLevel.INFO, "[YT DEBUG] Silent Tab1 poll -> ActiveRowText=\"$debugTxt\"")
          }
        }

        if (i % 5 == 0) {
          webViewManager.resumeTimersOnly()
          val checkRaw = webViewManager.evaluateJs(0, AvisoJsScripts.CHECK_YOUTUBE_ACTIVE_TASK_IN_PROGRESS)
          val checkJson = runCatching { JSONObject(checkRaw) }.getOrNull()
          val leftSec = checkJson?.optInt("leftSec", -1) ?: -1
          if (leftSec > 0) {
            val hideWaitMs = (leftSec.coerceIn(1, 5) * 1000L)
            log(LogLevel.INFO, "[YT DEBUG] Active row still has ${leftSec}s remaining -> keeping Tab 1 hidden for ${hideWaitMs}ms")
            webViewManager.setMainTabFocused(false)
            delay(hideWaitMs)
          }
        }

        delay(200L)
      }

      if (!confirmedOnMain) {
        syncReturnToYouTubeMainTab(resetTaskProgress = true)
      }

      var postReloadInfo: JSONObject? = null
      if (confirmedOnMain) {
        setStateLabel(EngineStatus.RUNNING, "[STATE 7] Refreshing Tab 1 after confirm...")
        log(LogLevel.STATE, "[STATE 7] Refreshing Tab 1 after confirm...")
        val prevCommitSeq = webViewManager.mainCommitSeq.value
        val prevReloadSeq = webViewManager.mainLoadSeq.value
        webViewManager.reload(0)

        val prevBalance = _uiState.value.balanceRub
        val afterInfo = awaitMainPostReload(mode, prevCommitSeq, prevReloadSeq)
        postReloadInfo = afterInfo
        // Destroy viewerWebView cleanly AFTER confirm + 2.5s credit wait + reload to free RAM
        if (activeTab == 1) {
          webViewManager.destroyViewerWebView(isSurf = false)
        }
        val newBalance = afterInfo?.optDouble("balanceRub", -1.0) ?: -1.0
        val delta =
          if (newBalance >= 0.0 && prevBalance > 0.0 && newBalance >= prevBalance) {
            (newBalance - prevBalance).coerceAtMost(5.0)
          } else {
            0.0
          }

        _uiState.update { cur ->
          cur.copy(
            balanceRub = if (newBalance >= 0.0) newBalance else cur.balanceRub,
            sessionTasks = cur.sessionTasks + 1,
            sessionEarningsRub = cur.sessionEarningsRub + delta,
          )
        }
        scope.launch {
          if (newBalance >= 0.0) {
            runCatching { settingsRepository.saveLastBalance(newBalance) }
          }
          runCatching { statsRepository.recordTaskCompletion(delta) }
        }

        val balStr =
          if (newBalance >= 0.0) String.format(Locale.US, "%.2f", newBalance)
          else String.format(Locale.US, "%.2f", prevBalance)
        val deltaStr = String.format(Locale.US, "%.3f", delta)
        log(LogLevel.SUCCESS, "Task confirmed! Balance: $balStr ₽ (+$deltaStr ₽)")
      } else {
        log(LogLevel.WARN, "[STATE 7] Подтвердить просмотр unavailable/expired -> clicking Отказаться to clear cleanly")
        webViewManager.evaluateJs(0, AvisoJsScripts.clickRefuseTaskJs(activeRowId))
        delay(500L)
        if (activeTab == 1) {
          webViewManager.destroyViewerWebView(isSurf = false)
        }
        val refuseCommitSeq = webViewManager.mainCommitSeq.value
        val refuseReloadSeq = webViewManager.mainLoadSeq.value
        webViewManager.reload(0)
        postReloadInfo = awaitMainPostReload(mode, refuseCommitSeq, refuseReloadSeq)
      }
      return@withLock postReloadInfo
    } finally {
      kotlinx.coroutines.withContext(NonCancellable) {
        if (webViewManager.activeLiveWebTab.value <= 1) {
          runCatching { webViewManager.destroyViewerWebView(isSurf = false) }
        }
        webViewManager.setYouTubeWatchActive(false)
        syncReturnToYouTubeMainTab(resetTaskProgress = true)
      }
    }
  }

  private data class AdSkipCheckResult(val clicked: Boolean, val adShowing: Boolean)

  private suspend fun trySkipYouTubeAdOnTab(tabIndex: Int): AdSkipCheckResult {
    val tabUrl = if (tabIndex == 1) webViewManager.viewerUrl.value else webViewManager.mainUrl.value
    if (!tabUrl.contains("youtube", ignoreCase = true) && !tabUrl.contains("youtu.be", ignoreCase = true)) {
      pendingSkipTap = null
      return AdSkipCheckResult(clicked = false, adShowing = false)
    }
    val prevPending = pendingSkipTap?.takeIf { it.tabIndex == tabIndex }
    val raw = webViewManager.evaluateJs(tabIndex, AvisoJsScripts.SKIP_YOUTUBE_AD, timeoutMs = 1_500L)
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return AdSkipCheckResult(false, false)
    val clicked = json.optBoolean("clicked", false)
    val adShowing = json.optBoolean("adShowing", false)
    val cx = json.optDouble("centerX", 0.0).toFloat()
    val cy = json.optDouble("centerY", 0.0).toFloat()
    val vw = json.optDouble("vw", 0.0).toFloat()
    val vh = json.optDouble("vh", 0.0).toFloat()

    if (!adShowing && !clicked) {
      pendingSkipTap = null
      return AdSkipCheckResult(clicked = false, adShowing = false)
    }

    if (prevPending != null) {
      val tapX = if (cx > 0f) cx else prevPending.centerX
      val tapY = if (cy > 0f) cy else prevPending.centerY
      val tapVw = if (vw > 0f) vw else prevPending.vw
      val tapVh = if (vh > 0f) vh else prevPending.vh
      if (tapX > 0f && tapY > 0f) {
        val tapped =
          webViewManager.performNativeTap(tabIndex, tapX, tapY, tapVw, tapVh) ||
            webViewManager.performOffscreenTouchTap(tabIndex, tapX, tapY, tapVw, tapVh)
        if (tapped) log(LogLevel.STATE, "[YT AD] Clicked Skip (native tap)")
      }
      pendingSkipTap = null
    } else if (clicked) {
      log(LogLevel.STATE, "[YT AD] Clicked Skip")
      if (cx > 0f && cy > 0f) {
        delay(120L)
        val stillRaw = webViewManager.evaluateJs(tabIndex, AvisoJsScripts.CHECK_YOUTUBE_AD_SKIP_VISIBLE, timeoutMs = 900L)
        val stillJson = runCatching { JSONObject(stillRaw) }.getOrNull()
        if (stillJson?.optBoolean("visible", false) == true) {
          val sx = stillJson.optDouble("centerX", cx.toDouble()).toFloat()
          val sy = stillJson.optDouble("centerY", cy.toDouble()).toFloat()
          val svw = stillJson.optDouble("vw", vw.toDouble()).toFloat()
          val svh = stillJson.optDouble("vh", vh.toDouble()).toFloat()
          if (sx > 0f && sy > 0f) {
            val tappedFallback =
              webViewManager.performNativeTap(tabIndex, sx, sy, svw, svh) ||
                webViewManager.performOffscreenTouchTap(tabIndex, sx, sy, svw, svh)
            if (tappedFallback) log(LogLevel.STATE, "[YT AD] Clicked Skip (native tap fallback)")
          }
        }
      }
      pendingSkipTap = null
    }
    return AdSkipCheckResult(clicked = clicked, adShowing = adShowing)
  }

  private suspend fun executeYouTubeLikeCycle(mode: AutomationTaskMode): JSONObject? {
    pendingSkipTap = null
    checkAndPauseIfCaptcha()
    if (shouldStopDueToTimer()) return null
    webViewManager.prepareViewerForNextTask(isSurf = false)

    // Step 1: Click first available Поставить лайк row on Tab 1
    setStateLabel(EngineStatus.RUNNING, "[LIKE 1/4] Clicking Поставить лайк task...")
    val prevViewerTs = webViewManager.viewerOpenedTimestamp.value
    val prevMainUrl = webViewManager.mainUrl.value

    val clickRaw = webViewManager.evaluateJs(0, AvisoJsScripts.CLICK_FIRST_LIKE_TASK)
    val clickJson = runCatching { JSONObject(clickRaw) }.getOrNull()
    if (clickJson == null || !clickJson.optBoolean("clicked", false)) {
      log(LogLevel.WARN, "[LIKE 1/4] Failed to click Like task -> reloading page")
      val failCommit = webViewManager.mainCommitSeq.value
      val failFinish = webViewManager.mainLoadSeq.value
      webViewManager.loadUrl(0, startUrlForMode(mode))
      webViewManager.awaitReloadCommittedOrFinished(0, failCommit, failFinish, 2_000L)
      return null
    }
    val activeRowId = clickJson.optString("rowId", "")
    log(LogLevel.STATE, "[LIKE 1/4] Clicked Like task (${clickJson.optString("text", "like")})")

    // Step 2: Poll mainWebView fast (180ms early-exit) for "Начать выполнение" / navigation / popup
    var activeTab = 1
    var loadedInViewer = false
    var clickedStartExec = false
    for (i in 0 until 14) {
      checkAndPauseIfCaptcha()
      if (shouldStopDueToTimer()) return null
      if (webViewManager.viewerOpenedTimestamp.value > prevViewerTs) {
        loadedInViewer = true
        activeTab = 1
        break
      }
      val curMain = webViewManager.mainUrl.value
      if (curMain != prevMainUrl && !curMain.contains("work-youtube", ignoreCase = true) && !curMain.contains("tasks-youtube", ignoreCase = true)) {
        activeTab = 0
        break
      }
      if (!clickedStartExec) {
        val startExecRes = webViewManager.evaluateJs(0, AvisoJsScripts.CLICK_START_EXECUTION)
        if (startExecRes.startsWith("clicked")) {
          clickedStartExec = true
          log(LogLevel.STATE, "[LIKE 1/4] Clicked '$startExecRes' -> waiting navigation")
          for (w in 0 until 12) {
            delay(180L)
            if (webViewManager.viewerOpenedTimestamp.value > prevViewerTs) {
              loadedInViewer = true
              activeTab = 1
              break
            }
            val postMain = webViewManager.mainUrl.value
            if (postMain != prevMainUrl && !postMain.contains("work-youtube", ignoreCase = true) && !postMain.contains("tasks-youtube", ignoreCase = true)) {
              activeTab = 0
              break
            }
          }
          break
        }
      }
      delay(180L)
    }

    if (!loadedInViewer && activeTab == 1) {
      val vUrl = webViewManager.viewerUrl.value
      if (vUrl.isBlank() || vUrl == "about:blank") {
        val fallbackLikeMain = webViewManager.evaluateJs(0, AvisoJsScripts.CLICK_YOUTUBE_START_LIKE_BTN)
        if (fallbackLikeMain.startsWith("clicked")) {
          activeTab = 0
          log(LogLevel.STATE, "[LIKE 1/4] Clicked start-like in Tab 1 ($fallbackLikeMain)")
        } else {
          log(LogLevel.WARN, "[LIKE 1/4] Like start page did not open -> refreshing list")
          val rCommit = webViewManager.mainCommitSeq.value
          val rFinish = webViewManager.mainLoadSeq.value
          webViewManager.loadUrl(0, startUrlForMode(mode))
          webViewManager.awaitReloadCommittedOrFinished(0, rCommit, rFinish, 1_800L)
          return null
        }
      }
    }
    delay(180L)

    // Step 3: Poll fast (180ms early-exit) up to ~4s on activeTab for "Поставить лайк" / "Put like" / "like" button
    setStateLabel(EngineStatus.RUNNING, "[LIKE 2/4] Opening YouTube video page...")
    var clickedStartLike = false
    for (i in 0 until 20) {
      checkAndPauseIfCaptcha()
      if (shouldStopDueToTimer()) return null
      val tabUrl = if (activeTab == 1) webViewManager.viewerUrl.value else webViewManager.mainUrl.value
      if (tabUrl.contains("youtube.com", ignoreCase = true) || tabUrl.contains("youtu.be", ignoreCase = true)) {
        break
      }
      val startLikeRes = webViewManager.evaluateJs(activeTab, AvisoJsScripts.CLICK_YOUTUBE_START_LIKE_BTN)
      if (startLikeRes.startsWith("clicked")) {
        clickedStartLike = true
        log(LogLevel.STATE, "[LIKE 2/4] Clicked start-like button ($startLikeRes)")
        break
      }
      delay(180L)
    }

    if (clickedStartLike) {
      for (w in 0 until 18) {
        if (shouldStopDueToTimer()) return null
        if (webViewManager.viewerOpenedTimestamp.value > prevViewerTs) {
          activeTab = 1
        }
        val checkUrl = if (activeTab == 1) webViewManager.viewerUrl.value else webViewManager.mainUrl.value
        if (checkUrl.contains("youtube.com", ignoreCase = true) || checkUrl.contains("youtu.be", ignoreCase = true)) {
          break
        }
        delay(180L)
      }
    }

    val ytTab = if (webViewManager.viewerUrl.value.contains("youtube", ignoreCase = true) ||
      webViewManager.viewerUrl.value.contains("youtu.be", ignoreCase = true) ||
      loadedInViewer
    ) 1 else activeTab

    // Step 4: Wait briefly for YouTube DOM ready, auto-skip ads every 500ms (max 20s), then click Like ONLY if aria-pressed != 'true'
    setStateLabel(EngineStatus.RUNNING, "[LIKE 3/4] Waiting for YouTube & skipping any ads...")
    delay(550L)
    webViewManager.evaluateJs(ytTab, AvisoJsScripts.ENSURE_VIDEO_PLAYING, timeoutMs = 1_500L)

    var adWaitedMs = 0
    while (adWaitedMs < 20_000 && !shouldStopDueToTimer()) {
      checkAndPauseIfCaptcha()
      if (shouldStopDueToTimer()) return null
      val adRes = trySkipYouTubeAdOnTab(ytTab)
      if (!adRes.adShowing && !adRes.clicked) {
        break
      }
      delay(500L)
      adWaitedMs += 500
    }

    delay(250L)
    checkAndPauseIfCaptcha()
    if (shouldStopDueToTimer()) return null

    // Double-check ad right before clicking Like in case mid-roll popped up
    trySkipYouTubeAdOnTab(ytTab)

    val likeRaw = webViewManager.evaluateJs(ytTab, AvisoJsScripts.CLICK_YOUTUBE_LIKE_BUTTON, timeoutMs = 3_000L)
    val likeJson = runCatching { JSONObject(likeRaw) }.getOrNull()
    val likeStatus = likeJson?.optString("status", "unknown") ?: "unknown"
    val likeCenterX = likeJson?.optDouble("centerX", 0.0)?.toFloat() ?: 0f
    val likeCenterY = likeJson?.optDouble("centerY", 0.0)?.toFloat() ?: 0f
    val likeVw = likeJson?.optDouble("vw", 0.0)?.toFloat() ?: 0f
    val likeVh = likeJson?.optDouble("vh", 0.0)?.toFloat() ?: 0f
    var likeConfirmed = false

    when (likeStatus) {
      "already_liked" -> {
        likeConfirmed = true
        log(LogLevel.STATE, "[LIKE 3/4] YouTube Like already active (aria-pressed=true)")
      }
      "clicked" -> {
        log(LogLevel.STATE, "[LIKE 3/4] Clicked YouTube Like button -> verifying...")
        delay(650L)
        val verifyRaw = webViewManager.evaluateJs(ytTab, AvisoJsScripts.CHECK_YOUTUBE_LIKE_STATUS, timeoutMs = 2_000L)
        val verifyJson = runCatching { JSONObject(verifyRaw) }.getOrNull()
        if (verifyJson?.optBoolean("pressed", false) == true) {
          likeConfirmed = true
          log(LogLevel.STATE, "[LIKE 3/4] Like verified (aria-pressed=true)")
        } else {
          val cx = verifyJson?.optDouble("centerX", 0.0)?.toFloat()?.takeIf { it > 0f } ?: likeCenterX
          val cy = verifyJson?.optDouble("centerY", 0.0)?.toFloat()?.takeIf { it > 0f } ?: likeCenterY
          val vw = verifyJson?.optDouble("vw", 0.0)?.toFloat()?.takeIf { it > 0f } ?: likeVw
          val vh = verifyJson?.optDouble("vh", 0.0)?.toFloat()?.takeIf { it > 0f } ?: likeVh
          if (cx > 0f && cy > 0f) {
            log(LogLevel.WARN, "[LIKE 3/4] aria-pressed still false -> dispatching native MotionEvent tap")
            webViewManager.performNativeTap(ytTab, cx, cy, vw, vh)
            delay(800L)
            val postTapRaw = webViewManager.evaluateJs(ytTab, AvisoJsScripts.CHECK_YOUTUBE_LIKE_STATUS, timeoutMs = 2_000L)
            val postTapJson = runCatching { JSONObject(postTapRaw) }.getOrNull()
            likeConfirmed = postTapJson?.optBoolean("pressed", false) == true
            if (likeConfirmed) {
              log(LogLevel.STATE, "[LIKE 3/4] Like verified via native tap (aria-pressed=true)")
            } else {
              webViewManager.evaluateJs(ytTab, AvisoJsScripts.CLICK_YOUTUBE_LIKE_BUTTON, timeoutMs = 3_000L)
              delay(700L)
            }
          } else {
            log(LogLevel.WARN, "[LIKE 3/4] Like state unconfirmed -> retrying JS click")
            webViewManager.evaluateJs(ytTab, AvisoJsScripts.CLICK_YOUTUBE_LIKE_BUTTON, timeoutMs = 3_000L)
            delay(700L)
          }
        }
      }
      else -> {
        log(LogLevel.WARN, "[LIKE 3/4] Like button status=$likeStatus -> waiting 1s & retrying")
        delay(1000L)
        val retryRaw = webViewManager.evaluateJs(ytTab, AvisoJsScripts.CLICK_YOUTUBE_LIKE_BUTTON, timeoutMs = 3_000L)
        val retryJson = runCatching { JSONObject(retryRaw) }.getOrNull()
        delay(700L)
        val verifyRaw = webViewManager.evaluateJs(ytTab, AvisoJsScripts.CHECK_YOUTUBE_LIKE_STATUS, timeoutMs = 2_000L)
        val verifyJson = runCatching { JSONObject(verifyRaw) }.getOrNull()
        if (verifyJson?.optBoolean("pressed", false) == true) {
          likeConfirmed = true
          log(LogLevel.STATE, "[LIKE 3/4] Like verified on retry (aria-pressed=true)")
        } else {
          val cx = verifyJson?.optDouble("centerX", 0.0)?.toFloat()?.takeIf { it > 0f }
            ?: retryJson?.optDouble("centerX", 0.0)?.toFloat() ?: 0f
          val cy = verifyJson?.optDouble("centerY", 0.0)?.toFloat()?.takeIf { it > 0f }
            ?: retryJson?.optDouble("centerY", 0.0)?.toFloat() ?: 0f
          val vw = verifyJson?.optDouble("vw", 0.0)?.toFloat()?.takeIf { it > 0f }
            ?: retryJson?.optDouble("vw", 0.0)?.toFloat() ?: 0f
          val vh = verifyJson?.optDouble("vh", 0.0)?.toFloat()?.takeIf { it > 0f }
            ?: retryJson?.optDouble("vh", 0.0)?.toFloat() ?: 0f
          if (cx > 0f && cy > 0f) {
            webViewManager.performNativeTap(ytTab, cx, cy, vw, vh)
            delay(700L)
          }
        }
      }
    }
    delay(800L)

    try {
      // Step 5: Return to Tab 1 (keep Tab 2 open until confirm succeeds!), confirm Like, reload Tab 1, update stats, THEN clear Tab 2
      checkAndPauseIfCaptcha()
      if (shouldStopDueToTimer()) return null
      setStateLabel(EngineStatus.RUNNING, "[LIKE 4/4] Confirming Like on Tab 1...")
      val curMain = webViewManager.mainUrl.value
      if (!curMain.contains("work-youtube", ignoreCase = true) && !curMain.contains("tasks-youtube", ignoreCase = true)) {
        val backCommit = webViewManager.mainCommitSeq.value
        val backFinish = webViewManager.mainLoadSeq.value
        webViewManager.loadUrl(0, startUrlForMode(mode))
        webViewManager.awaitReloadCommittedOrFinished(0, backCommit, backFinish, 1_800L)
      }
      syncReturnToYouTubeMainTab(resetTaskProgress = false)

      var confirmedLike = false
      val confirmJs = AvisoJsScripts.clickConfirmLikeJs(activeRowId)
      for (i in 0 until 55) {
        checkAndPauseIfCaptcha()
        if (shouldStopDueToTimer()) return null
        val confirmRaw = webViewManager.evaluateJs(0, confirmJs, timeoutMs = 2_000L)
        val confirmJson = runCatching { JSONObject(confirmRaw) }.getOrNull()
        if (confirmJson?.optBoolean("clicked", false) == true) {
          confirmedLike = true
          log(LogLevel.STATE, "[LIKE 4/4] Clicked '${confirmJson.optString("text", "Подтвердить лайк")}' once -> waiting 2.5s for balance update")
          delay(2_500L)
          break
        }
        delay(180L)
      }

      var postReloadInfo: JSONObject? = null
      if (confirmedLike) {
        setStateLabel(EngineStatus.RUNNING, "[LIKE 4/4] Refreshing Tab 1 after Like confirm...")
        val prevCommitSeq = webViewManager.mainCommitSeq.value
        val prevSeq = webViewManager.mainLoadSeq.value
        webViewManager.reload(0)

        val prevBalance = _uiState.value.balanceRub
        val afterInfo = awaitMainPostReload(mode, prevCommitSeq, prevSeq)
        webViewManager.destroyViewerWebView(isSurf = false)
        postReloadInfo = afterInfo
        val newBalance = afterInfo?.optDouble("balanceRub", -1.0) ?: -1.0
        val delta =
          if (newBalance >= 0.0 && prevBalance > 0.0 && newBalance >= prevBalance) {
            (newBalance - prevBalance).coerceAtMost(5.0)
          } else {
            0.0
          }

        _uiState.update { cur ->
          cur.copy(
            balanceRub = if (newBalance >= 0.0) newBalance else cur.balanceRub,
            sessionTasks = cur.sessionTasks + 1,
            sessionEarningsRub = cur.sessionEarningsRub + delta,
          )
        }
        scope.launch {
          if (newBalance >= 0.0) {
            runCatching { settingsRepository.saveLastBalance(newBalance) }
          }
          runCatching { statsRepository.recordTaskCompletion(delta) }
        }

        val balStr =
          if (newBalance >= 0.0) String.format(Locale.US, "%.2f", newBalance)
          else String.format(Locale.US, "%.2f", prevBalance)
        val deltaStr = String.format(Locale.US, "%.3f", delta)
        log(LogLevel.SUCCESS, "Like task confirmed! Balance: $balStr ₽ (+$deltaStr ₽)")
      } else {
        log(LogLevel.WARN, "[LIKE 4/4] Подтвердить лайк unavailable/expired -> clicking Отказаться to clear cleanly")
        webViewManager.evaluateJs(0, AvisoJsScripts.clickRefuseTaskJs(activeRowId))
        delay(550L)
        webViewManager.loadUrl(1, "about:blank")
        val refuseCommitSeq = webViewManager.mainCommitSeq.value
        val refuseSeq = webViewManager.mainLoadSeq.value
        webViewManager.reload(0)
        postReloadInfo = awaitMainPostReload(mode, refuseCommitSeq, refuseSeq)
      }
      return postReloadInfo
    } finally {
      kotlinx.coroutines.withContext(NonCancellable) {
        if (webViewManager.activeLiveWebTab.value <= 1) {
          runCatching { webViewManager.destroyViewerWebView(isSurf = false) }
        }
        syncReturnToYouTubeMainTab(resetTaskProgress = false)
      }
    }
  }

  private suspend fun waitForConnectivityAndProxy() {
    while (!shouldStopDueToTimer()) {
      val hasNet = isNetworkAvailable()
      if (!hasNet) {
        log(LogLevel.WARN, "Internet connection lost -> pausing cleanly, polling every 10s")
        setStateLabel(EngineStatus.PAUSED_NETWORK, "No internet · Retrying in 10s...")
        delay(10_000L)
        continue
      }

      val proxyCfg = _uiState.value.proxyConfig
      if (proxyCfg.enabled && proxyManager.isLeakProtectionBlocking()) {
        log(LogLevel.PROXY, "Proxy tunnel down/locked -> blocking traffic & retrying in 10s")
        setStateLabel(
          EngineStatus.PAUSED_PROXY_LOCK,
          "Proxy locked (No IP Leak) · Retrying...",
        )
        val testRes = proxyManager.testProxy(proxyCfg)
        if (testRes.success == true) {
          proxyManager.applyProxyConfig(proxyCfg)
          log(LogLevel.PROXY, "Proxy reconnected (${testRes.externalIp}) -> resuming")
          setStateLabel(EngineStatus.RUNNING, "Proxy recovered · Resuming...")
          break
        }
        delay(10_000L)
        continue
      }

      break
    }
  }

  private fun startUrlForMode(@Suppress("UNUSED_PARAMETER") mode: AutomationTaskMode): String =
    YOUTUBE_TASKS_URL

  private suspend fun awaitConfirmAjaxSettled(
    tabIndex: Int,
    locateConfirmScript: String,
    fallbackTapCx: Float = 0f,
    fallbackTapCy: Float = 0f,
    fallbackVw: Float = 0f,
    fallbackVh: Float = 0f,
  ): Boolean {
    val startedAt = SystemClock.elapsedRealtime()
    var confirmCleared = false
    var nativeFallbackAttempted = false
    while (!shouldStopDueToTimer()) {
      val elapsedMs = SystemClock.elapsedRealtime() - startedAt
      if (!confirmCleared) {
        val stillRaw = webViewManager.evaluateJs(tabIndex, locateConfirmScript, timeoutMs = 800L)
        val stillJson = runCatching { JSONObject(stillRaw) }.getOrNull()
        val stillActive =
          stillJson?.optBoolean("found", false) == true &&
            stillJson.optBoolean("enabled", false) &&
            !stillJson.optBoolean("isContinue", false)
        if (!stillActive) {
          confirmCleared = true
        } else if (!nativeFallbackAttempted && elapsedMs >= 650L) {
          nativeFallbackAttempted = true
          val tapX = stillJson?.optDouble("centerX", 0.0)?.toFloat()?.takeIf { it > 0f } ?: fallbackTapCx
          val tapY = stillJson?.optDouble("centerY", 0.0)?.toFloat()?.takeIf { it > 0f } ?: fallbackTapCy
          val tapVw = stillJson?.optDouble("vw", 0.0)?.toFloat()?.takeIf { it > 0f } ?: fallbackVw
          val tapVh = stillJson?.optDouble("vh", 0.0)?.toFloat()?.takeIf { it > 0f } ?: fallbackVh
          if (tapX > 0f && tapY > 0f) {
            webViewManager.performNativeTap(tabIndex, tapX, tapY, tapVw, tapVh)
          }
        }
      }
      if (confirmCleared && elapsedMs >= 2_500L) {
        return true
      }
      if (elapsedMs >= 4_500L) {
        return confirmCleared
      }
      delay(180L)
    }
    return confirmCleared
  }

  private suspend fun inspectMainPageWithWait(
    mode: AutomationTaskMode,
    maxWaitMs: Long = 7_000L,
  ): JSONObject? {
    val deadline = System.currentTimeMillis() + maxWaitMs
    var latest: JSONObject? = null
    while (System.currentTimeMillis() <= deadline && !shouldStopDueToTimer()) {
      val info = inspectMainPageJson(mode)
      if (info != null) {
        latest = info
        val readyState = info.optString("readyState", "")
        val isComplete = readyState == "complete"
        val isLogin = info.optBoolean("isLoginPage", false)
        val is404 = info.optBoolean("is404", false)
        val isTarget = info.optBoolean("isYoutubeTasksPage", false)
        val wrongTab = info.optBoolean("isWrongYoutubeTab", false)
        val hasOrphan = info.optBoolean("hasOrphanConfirm", false)
        val hasActive = info.optBoolean("hasActiveTask", false)
        val count = info.optInt("tasksCount", 0)
        val likeCount = info.optInt("likeTasksCount", 0)
        if (isTarget && !isLogin && !is404 && !wrongTab && (hasOrphan || hasActive || count > 0 || likeCount > 0)) {
          return info
        }
        if (isComplete && (isLogin || is404 || !isTarget || wrongTab || hasOrphan || hasActive || count > 0 || likeCount > 0)) {
          return info
        }
        if (isComplete && isTarget) {
          return info
        }
      }
      if (System.currentTimeMillis() + 250L > deadline) break
      delay(250L)
    }
    return latest
  }

  private suspend fun awaitMainPostReload(
    mode: AutomationTaskMode,
    prevCommitSeq: Long = -1L,
    prevLoadSeq: Long = -1L,
  ): JSONObject? {
    if (prevCommitSeq >= 0L || prevLoadSeq >= 0L) {
      webViewManager.awaitReloadCommittedOrFinished(
        tabIndex = 0,
        prevCommitSeq = prevCommitSeq.coerceAtLeast(0L),
        prevFinishSeq = prevLoadSeq.coerceAtLeast(0L),
        maxWaitMs = 2_000L,
      )
    } else {
      delay(250L)
    }
    var latest: JSONObject? = null
    for (i in 0 until 16) {
      if (shouldStopDueToTimer()) break
      val info = inspectMainPageJson(mode)
      if (info != null) {
        latest = info
        val ready = info.optString("readyState", "complete") != "loading"
        val isYoutube = info.optBoolean("isYoutubeTasksPage", false)
        val isLogin = info.optBoolean("isLoginPage", false)
        val is404 = info.optBoolean("is404", false)
        val wrongTab = info.optBoolean("isWrongYoutubeTab", false)
        val hasTasksInDom =
          isYoutube &&
            !isLogin &&
            !is404 &&
            !wrongTab &&
            (info.optInt("tasksCount", 0) > 0 ||
              info.optInt("likeTasksCount", 0) > 0 ||
              info.optBoolean("hasOrphanConfirm", false) ||
              info.optBoolean("hasActiveTask", false))
        if (hasTasksInDom) {
          return info
        }
        val isTarget = isYoutube || isLogin || is404
        if (ready && (isTarget || i >= 2 || (prevLoadSeq >= 0L && webViewManager.mainLoadSeq.value > prevLoadSeq))) {
          return info
        }
      }
      delay(160L)
    }
    return latest
  }

  private suspend fun inspectMainPageJson(@Suppress("UNUSED_PARAMETER") mode: AutomationTaskMode): JSONObject? {
    val raw = webViewManager.evaluateJs(0, AvisoJsScripts.INSPECT_MAIN_PAGE, timeoutMs = 7_000L)
    if (raw.isBlank() || raw == "null") return null
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    if (json.has("error") && !json.has("isYoutubeTasksPage")) return null
    return json
  }

  private suspend fun recordErrorSafe() {
    _uiState.update { it.copy(sessionErrors = it.sessionErrors + 1) }
    statsRepository.recordError()
  }

  private fun setStateLabel(status: EngineStatus, label: String) {
    val cur = _uiState.value
    if (cur.status == status && cur.currentStateLabel == label) return
    _uiState.update { it.copy(status = status, currentStateLabel = label) }
    onNotificationUpdate?.invoke(_uiState.value)
  }

  private fun isNetworkAvailable(): Boolean {
    val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }

  companion object {
    const val YOUTUBE_TASKS_URL = "https://aviso.bz/tasks-youtube"

    fun computeDurationMillis(preset: DurationPreset, customHours: Int, customMinutes: Int): Long {
      return when (preset) {
        DurationPreset.NON_STOP -> 0L
        DurationPreset.CUSTOM -> {
          val totalMin = (customHours.coerceIn(0, 99) * 60L) + customMinutes.coerceIn(0, 59)
          totalMin.coerceAtLeast(1L) * 60_000L
        }
        else -> preset.hours.toLong() * 3600L * 1000L
      }
    }

    fun formatDurationMs(ms: Long): String {
      val totalSec = (ms / 1000L).coerceAtLeast(0L)
      val h = totalSec / 3600L
      val m = (totalSec % 3600L) / 60L
      val s = totalSec % 60L
      return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }
  }
}
