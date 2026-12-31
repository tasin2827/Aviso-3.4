package com.example.automation

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.example.data.SettingsRepository
import com.example.data.StatsRepository
import com.example.model.AutomationTaskMode
import com.example.model.LogLevel
import com.example.model.ProxyConfig
import com.example.proxy.ProxyManager
import com.example.webview.WebViewManager
import java.util.Locale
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
import kotlinx.coroutines.launch
import org.json.JSONObject

data class SurfingRuntimeState(
  val surfEnabled: Boolean = false,
  val surfRunning: Boolean = false,
  val surfStateLabel: String = "Surf idle",
  val surfElapsedSec: Int = 0,
  val surfTargetSec: Int = 0,
  val surfSessionTasks: Int = 0,
  val surfSessionEarningsRub: Double = 0.0,
  val surfBalanceRub: Double = -1.0,
)

class SurfingEngine(
  private val appContext: Context,
  private val settingsRepository: SettingsRepository,
  private val statsRepository: StatsRepository,
  private val proxyManager: ProxyManager,
  private val webViewManager: WebViewManager,
  private val captchaAlertManager: CaptchaAlertManager? = null,
  private val onLog: (LogLevel, String) -> Unit,
) {
  private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

  private val _state = MutableStateFlow(SurfingRuntimeState())
  val state: StateFlow<SurfingRuntimeState> = _state.asStateFlow()

  private var surfLoopJob: Job? = null

  @Volatile private var shouldGlobalStopProvider: () -> Boolean = { true }
  @Volatile private var bufferSecondsProvider: () -> Int = { 4 }
  @Volatile private var emptySleepSecondsProvider: () -> Int = { 2 }
  @Volatile private var proxyConfigProvider: () -> ProxyConfig = { ProxyConfig() }
  @Volatile private var balanceProvider: () -> Double = { 0.0 }
  @Volatile private var onBalanceScraped: ((Double) -> Unit)? = null
  @Volatile private var onNotifyUpdate: (() -> Unit)? = null

  @Volatile private var localOverrideEnabled: Boolean? = null
  @Volatile private var taskModeSurf: Boolean = false

  init {
    scope.launch {
      settingsRepository.configFlow.collect { persisted ->
        val modeSurf = persisted.settings.taskMode == AutomationTaskMode.SURFING
        taskModeSurf = modeSurf
        val enabled = persisted.surfEnabled
        val override = localOverrideEnabled
        if (override != null) {
          if (enabled == override) {
            localOverrideEnabled = null
          } else {
            return@collect
          }
        }
        _state.update { cur ->
          cur.copy(
            surfEnabled = enabled,
            surfStateLabel =
              if (cur.surfRunning) cur.surfStateLabel
              else if (enabled || modeSurf) "Surf standby"
              else "Surf idle",
          )
        }
      }
    }
  }

  fun bindProviders(
    shouldGlobalStop: () -> Boolean,
    getBufferSeconds: () -> Int,
    getEmptySleepSeconds: () -> Int = { 2 },
    getProxyConfig: () -> ProxyConfig,
    getCurrentBalance: () -> Double,
    onBalanceUpdate: (Double) -> Unit,
    onNotificationUpdate: () -> Unit,
  ) {
    shouldGlobalStopProvider = shouldGlobalStop
    bufferSecondsProvider = getBufferSeconds
    emptySleepSecondsProvider = getEmptySleepSeconds
    proxyConfigProvider = getProxyConfig
    balanceProvider = getCurrentBalance
    onBalanceScraped = onBalanceUpdate
    onNotifyUpdate = onNotificationUpdate
  }

  fun isSurfEnabled(): Boolean = _state.value.surfEnabled

  fun isSurfActive(): Boolean = _state.value.surfEnabled || taskModeSurf

  fun isSurfRunning(): Boolean = surfLoopJob?.isActive == true

  fun setSurfEnabled(enabled: Boolean) {
    localOverrideEnabled = enabled
    _state.update { cur ->
      cur.copy(
        surfEnabled = enabled,
        surfStateLabel =
          if (cur.surfRunning && (enabled || taskModeSurf)) cur.surfStateLabel
          else if (enabled || taskModeSurf) "Surf standby"
          else "Surf idle",
      )
    }
    scope.launch { settingsRepository.saveSurfEnabled(enabled) }
    onLog(LogLevel.SURF, if (enabled) "Parallel Surfing enabled (Surf: ON)" else "Parallel Surfing disabled (Surf: OFF)")
    onNotifyUpdate?.invoke()
  }

  fun applyPersistedFlags(surfEnabled: Boolean, isSurfTaskMode: Boolean) {
    taskModeSurf = isSurfTaskMode
    localOverrideEnabled = surfEnabled
    _state.update { cur ->
      cur.copy(
        surfEnabled = surfEnabled,
        surfStateLabel =
          if (cur.surfRunning) cur.surfStateLabel
          else if (surfEnabled || isSurfTaskMode) "Surf standby"
          else "Surf idle",
      )
    }
  }

  fun startSurfing(resetCounters: Boolean = true) {
    if (surfLoopJob?.isActive == true) return
    if (!isSurfActive()) return

    _state.update {
      it.copy(
        surfRunning = true,
        surfStateLabel = "SURF: Starting tasks-surf...",
        surfElapsedSec = 0,
        surfTargetSec = 0,
        surfSessionTasks = if (resetCounters) 0 else it.surfSessionTasks,
        surfSessionEarningsRub = if (resetCounters) 0.0 else it.surfSessionEarningsRub,
      )
    }
    webViewManager.setBackgroundKeepAlive(true)
    webViewManager.ensureActiveTimers()
    onLog(LogLevel.SURF, "Surfing engine started on Surf Main & Surf Viewer (aviso.bz/tasks-surf)")
    onNotifyUpdate?.invoke()

    surfLoopJob =
      scope.launch {
        try {
          runSurfingLoop()
        } catch (_: CancellationException) {
          // Stopped by user, Surf toggle OFF, or global Hour Timer
        } finally {
          scope.launch(NonCancellable) {
            runCatching { webViewManager.destroyViewerWebView(isSurf = true) }
            webViewManager.returnFromViewerToMain(isSurf = true)
          }
          _state.update {
            it.copy(
              surfRunning = false,
              surfStateLabel = if (isSurfActive()) "Surf standby" else "Surf idle",
              surfElapsedSec = 0,
              surfTargetSec = 0,
            )
          }
          onNotifyUpdate?.invoke()
        }
      }
  }

  fun stopSurfing() {
    surfLoopJob?.cancel()
    surfLoopJob = null
    scope.launch(NonCancellable) {
      runCatching { webViewManager.destroyViewerWebView(isSurf = true) }
      webViewManager.returnFromViewerToMain(isSurf = true)
    }
    _state.update {
      it.copy(
        surfRunning = false,
        surfStateLabel = if (isSurfActive()) "Surf standby" else "Surf idle",
        surfElapsedSec = 0,
        surfTargetSec = 0,
      )
    }
    onLog(LogLevel.SURF, "Surfing engine stopped")
    onNotifyUpdate?.invoke()
  }

  private fun shouldStopSurf(): Boolean {
    return !isSurfActive() || shouldGlobalStopProvider()
  }

  private class SurfWatchdogTimeoutException : RuntimeException()

  private suspend fun checkAndPauseIfCaptcha() {
    val alertMgr = captchaAlertManager ?: return
    if (!alertMgr.isPausedForCaptcha()) return
    updateSurfLabel("SURF: Paused (Captcha detected)")
    while (!shouldStopSurf() && alertMgr.isPausedForCaptcha()) {
      delay(500L)
    }
  }

  private suspend fun runSurfWithPauseAwareWatchdog(
    limitMs: Long,
    block: suspend () -> Unit,
  ) = coroutineScope {
    var activeMs = 0L
    val taskJob = launch { block() }
    val wdJob =
      launch {
        while (taskJob.isActive) {
          delay(500L)
          if (captchaAlertManager?.isPausedForCaptcha() != true) {
            activeMs += 500L
            if (activeMs >= limitMs) {
              taskJob.cancel(CoroutineCancellationException("SurfWatchdogTimeout"))
              throw SurfWatchdogTimeoutException()
            }
          }
        }
      }
    try {
      taskJob.join()
    } finally {
      wdJob.cancel()
    }
  }

  private suspend fun runSurfingLoop() {
    var needsInitialNav = true
    var lastFailedKey = ""
    var lastFailStreak = 0
    val skippedKeysThisPage = mutableSetOf<String>()
    var viewingWaitRetries = 0
    var consecutiveInspectFailures = 0
    var consecutiveZeroTaskScans = 0

    fun registerTaskFailure(taskKey: String) {
      if (taskKey.isBlank()) return
      if (taskKey == lastFailedKey) {
        lastFailStreak++
      } else {
        lastFailedKey = taskKey
        lastFailStreak = 1
      }
      if (lastFailStreak >= 2) {
        skippedKeysThisPage.add(taskKey)
        lastFailStreak = 0
        onLog(LogLevel.SURF_WARN, "Row '$taskKey' failed twice -> skipping to next Surfing row")
      }
    }

    fun resetFailureTracking() {
      lastFailedKey = ""
      lastFailStreak = 0
      skippedKeysThisPage.clear()
    }

    var cachedPostReloadInfo: JSONObject? = null
    while (!shouldStopSurf()) {
      try {
        checkAndPauseIfCaptcha()
        waitForSurfConnectivityAndProxy()
        if (shouldStopSurf()) break
        webViewManager.resumeTimersOnly()

        // Step 1: Load Surfing Page (surfMainWebView = tab 2)
        val preloaded = cachedPostReloadInfo
        cachedPostReloadInfo = null
        val pageInfo: JSONObject? =
          if (preloaded != null &&
            preloaded.optBoolean("isTasksSurfPage", false) &&
            !preloaded.optBoolean("isLoginPage", false) &&
            !preloaded.optBoolean("is404", false) &&
            preloaded.optBoolean("hasViewingSitesSection", false) &&
            (preloaded.optInt("tasksCount", 0) > 0 ||
              preloaded.optBoolean("hasOrphanConfirm", false) ||
              preloaded.optBoolean("hasActiveTask", false))
          ) {
            preloaded
          } else {
            updateSurfLabel("SURF [1]: Inspecting aviso.bz/tasks-surf...")
            if (needsInitialNav) {
              val initial = inspectTasksSurfJson(skippedKeysThisPage.toList())
              if (initial == null || !initial.optBoolean("isTasksSurfPage", false)) {
                val prevCommit = webViewManager.surfMainCommitSeq.value
                val prevLoad = webViewManager.surfMainLoadSeq.value
                webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
                webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevLoad, maxWaitMs = 2_200L)
              }
              needsInitialNav = false
            }

            inspectTasksSurfReady(maxWaitMs = 7_000L, skipKeys = skippedKeysThisPage.toList())
          }

        if (pageInfo == null) {
          consecutiveInspectFailures++
          if (consecutiveInspectFailures >= 4) {
            consecutiveInspectFailures = 0
            onLog(LogLevel.SURF_WARN, "DOM inspection failed 4x -> reloading tasks-surf")
            val prevCommit = webViewManager.surfMainCommitSeq.value
            val prevLoad = webViewManager.surfMainLoadSeq.value
            webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
            webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevLoad, maxWaitMs = 2_500L)
          } else {
            updateSurfLabel("SURF [1]: Page loading (retry $consecutiveInspectFailures/4)...")
            onLog(LogLevel.SURF_WARN, "DOM inspection null/loading ($consecutiveInspectFailures/4) -> retrying in 1.5s")
            delay(1_500L)
          }
          continue
        }
        consecutiveInspectFailures = 0

        if (pageInfo.optBoolean("isLoginPage", false)) {
          consecutiveZeroTaskScans = 0
          updateSurfLabel("SURF: Login required on aviso.bz")
          onLog(LogLevel.SURF_WARN, "Login required -> waiting for session on aviso.bz")
          while (!shouldStopSurf()) {
            delay(3000L)
            val recheck = inspectTasksSurfJson(skippedKeysThisPage.toList())
            if (recheck != null && !recheck.optBoolean("isLoginPage", false)) {
              onLog(LogLevel.SURF, "Login detected -> resuming tasks-surf")
              break
            }
          }
          continue
        }

        val scrapedBal = pageInfo.optDouble("balanceRub", -1.0)
        if (scrapedBal >= 0.0) {
          _state.update { it.copy(surfBalanceRub = scrapedBal) }
          onBalanceScraped?.invoke(scrapedBal)
        }

        val is404 = pageInfo.optBoolean("is404", false)
        val isTasksSurf = pageInfo.optBoolean("isTasksSurfPage", false)
        if (is404 || !isTasksSurf) {
          consecutiveZeroTaskScans = 0
          onLog(
            LogLevel.SURF,
            if (is404) "404 detected -> navigating Серфинг -> tasks-surf"
            else "Not on tasks-surf -> navigating sidebar Серфинг",
          )
          val prevCommit = webViewManager.surfMainCommitSeq.value
          val prevLoad = webViewManager.surfMainLoadSeq.value
          var navRes = webViewManager.evaluateJs(2, SurfingJsScripts.NAVIGATE_SIDEBAR_TO_TASKS_SURF)
          if (navRes == "expanded_earn") {
            delay(250L)
            navRes = webViewManager.evaluateJs(2, SurfingJsScripts.NAVIGATE_SIDEBAR_TO_TASKS_SURF)
          }
          if (!navRes.startsWith("clicked")) {
            webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
          }
          webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevLoad, maxWaitMs = 2_200L)
          viewingWaitRetries = 0
          continue
        }

        // Step 2: Single-pass Active Task / Orphan Confirm Gate (uses already-scanned pageInfo — zero duplicate JS round-trip)
        val hasActiveInProgress =
          pageInfo.optBoolean("hasOrphanConfirm", false) ||
            pageInfo.optBoolean("hasActiveTask", false)
        if (hasActiveInProgress) {
          consecutiveZeroTaskScans = 0
          val activeRowHint =
            pageInfo.optString("confirmRowId", "").ifBlank {
              pageInfo.optString("activeRowId", "")
            }
          val (finished, postInfo) = waitForActiveSurfTaskToFinishAndConfirm(activeRowHint, preCheckedInfo = pageInfo)
          cachedPostReloadInfo = postInfo
          if (finished) {
            resetFailureTracking()
          }
          continue
        }

        // Ensure Просмотр сайтов / Browsing websites section is rendered
        val hasViewingSection = pageInfo.optBoolean("hasViewingSitesSection", false)
        if (!hasViewingSection) {
          viewingWaitRetries++
          if (viewingWaitRetries <= 3) {
            updateSurfLabel("SURF [1]: Waiting for Просмотр сайтов...")
            delay(1_000L)
          } else {
            viewingWaitRetries = 0
            consecutiveZeroTaskScans = 0
            onLog(LogLevel.SURF_WARN, "Просмотр сайтов section not rendered -> reloading tasks-surf")
            val prevCommit = webViewManager.surfMainCommitSeq.value
            val prevLoad = webViewManager.surfMainLoadSeq.value
            webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
            webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevLoad, maxWaitMs = 2_200L)
          }
          continue
        }
        viewingWaitRetries = 0

        // Select first unskipped row under Просмотр сайтов / Browsing websites
        val rowsArray = pageInfo.optJSONArray("rows")
        var selectedRowId = ""
        var selectedTitle = ""
        var selectedTimerSec = -1
        if (rowsArray != null) {
          for (idx in 0 until rowsArray.length()) {
            val rowObj = rowsArray.optJSONObject(idx) ?: continue
            val rId = rowObj.optString("rowId", "")
            val rTitle = rowObj.optString("title", "")
            val rKey = rId.ifBlank { rTitle }
            if (rKey.isNotBlank() && skippedKeysThisPage.contains(rKey)) continue
            selectedRowId = rId
            selectedTitle = rTitle
            selectedTimerSec = rowObj.optInt("timerSec", -1)
            break
          }
        }

        val tasksCount = pageInfo.optInt("tasksCount", 0)
        if (tasksCount > 0 && selectedRowId.isBlank() && selectedTitle.isBlank()) {
          // All visible rows were skipped due to repeated failures; reload fresh list once
          consecutiveZeroTaskScans = 0
          skippedKeysThisPage.clear()
          lastFailedKey = ""
          lastFailStreak = 0
          onLog(LogLevel.SURF_WARN, "All visible rows failed repeatedly -> refreshing tasks-surf")
          val prevCommit = webViewManager.surfMainCommitSeq.value
          val prevLoad = webViewManager.surfMainLoadSeq.value
          webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
          webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevLoad, maxWaitMs = 2_200L)
          continue
        }

        // Empty Queue Check -> require complete readyState + debug log + 2 consecutive confirmed 0-task scans separated by 15s calm wait
        if (tasksCount <= 0) {
          val readyState = pageInfo.optString("readyState", "")
          if (readyState != "complete") {
            updateSurfLabel("SURF [1]: Waiting for tasks-surf DOM...")
            delay(500L)
            continue
          }
          val debugUrl = pageInfo.optString("url", "")
          val debugSample = pageInfo.optString("bodySample", "").replace("\n", " ").take(160)
          onLog(LogLevel.SURF_WARN, "[AVISO DEBUG] url=$debugUrl | ready=$readyState | sample=\"$debugSample\"")

          consecutiveZeroTaskScans++
          if (consecutiveZeroTaskScans < 2) {
            onLog(LogLevel.SURF, "0 surfing tasks (#1/2) -> calm wait 15s before recheck")
            for (sec in 15 downTo 1) {
              if (shouldStopSurf()) break
              updateSurfLabel("SURF: Rechecking queue in ${sec}s...")
              delay(1000L)
            }
            continue
          }

          consecutiveZeroTaskScans = 0
          val surfSleepSec = emptySleepSecondsProvider().coerceIn(15, 120)
          resetFailureTracking()
          onLog(LogLevel.SURF_WARN, "0 surfing tasks confirmed (#2/2) -> refreshing in ${surfSleepSec}s")
          for (sec in surfSleepSec downTo 1) {
            if (shouldStopSurf()) break
            updateSurfLabel("SURF: Empty queue · Refresh in ${sec}s")
            delay(1000L)
          }
          if (!shouldStopSurf()) {
            val prevCommit = webViewManager.surfMainCommitSeq.value
            val prevLoad = webViewManager.surfMainLoadSeq.value
            webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
            webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevLoad, maxWaitMs = 2_200L)
          }
          continue
        }
        consecutiveZeroTaskScans = 0

        // Step 3: Parse exact timer from /(\d+)\s*(?:сек|sec)/i (fallback 20s) + safety buffer (>=5s)
        val parsedRawSec =
          if (selectedTimerSec > 0) selectedTimerSec else pageInfo.optInt("firstTaskTimerSec", -1)
        val extractedSec = if (parsedRawSec > 0) parsedRawSec else 20
        val bufferSec = bufferSecondsProvider().coerceAtLeast(5)
        val targetSurfSec = extractedSec + bufferSec
        onLog(
          LogLevel.SURF,
          "Parsed ${extractedSec}s" +
            (if (parsedRawSec <= 0) " (fallback)" else "") +
            " + ${bufferSec}s buffer = ${targetSurfSec}s",
        )

        val selectedKey = selectedRowId.ifBlank { selectedTitle }

        // Watchdog wraps single cycle (targetSurfSec + 65s), freezing on Captcha
        val watchdogMs = (targetSurfSec + 65) * 1000L
        var cycleSuccess = false
        try {
          runSurfWithPauseAwareWatchdog(watchdogMs) {
            val res =
              executeSurfCycle(
                targetSurfSec = targetSurfSec,
                targetRowId = selectedRowId,
                skippedKeys = skippedKeysThisPage.toList(),
              )
            cycleSuccess = res.first
            cachedPostReloadInfo = res.second
          }
          if (cycleSuccess) {
            resetFailureTracking()
          } else {
            registerTaskFailure(selectedKey)
          }
        } catch (_: SurfWatchdogTimeoutException) {
          onLog(LogLevel.SURF_WARN, "Watchdog exceeded ${targetSurfSec + 65}s -> checking active task & resetting Surf tabs")
          statsRepository.recordError()
          registerTaskFailure(selectedKey)
          cachedPostReloadInfo = null
          webViewManager.destroyViewerWebView(isSurf = true)
          webViewManager.returnFromViewerToMain(isSurf = true)
          val wdCommit = webViewManager.surfMainCommitSeq.value
          val wdSeq = webViewManager.surfMainLoadSeq.value
          webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
          webViewManager.awaitReloadCommittedOrFinished(2, wdCommit, wdSeq, 2_500L)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          onLog(
            LogLevel.SURF_WARN,
            "Cycle error: ${e.message ?: e.javaClass.simpleName} -> reloading tasks-surf",
          )
          statsRepository.recordError()
          registerTaskFailure(selectedKey)
          cachedPostReloadInfo = null
          webViewManager.destroyViewerWebView(isSurf = true)
          webViewManager.returnFromViewerToMain(isSurf = true)
          val errCommit = webViewManager.surfMainCommitSeq.value
          val errSeq = webViewManager.surfMainLoadSeq.value
          webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
          webViewManager.awaitReloadCommittedOrFinished(2, errCommit, errSeq, 2_500L)
        }

        // Minimal transition delay when page is not already freshly reloaded
        if (!shouldStopSurf() && cachedPostReloadInfo == null) {
          val jitterMs = Random.nextLong(60L, 121L)
          updateSurfLabel("SURF: Next task in ${jitterMs}ms...")
          delay(jitterMs)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        onLog(LogLevel.SURF_WARN, "Loop recovered: ${t.message ?: t.javaClass.simpleName}")
        cachedPostReloadInfo = null
        delay(1200L)
      }
    }
  }

  private suspend fun executeSurfCycle(
    targetSurfSec: Int,
    targetRowId: String,
    skippedKeys: List<String>,
  ): Pair<Boolean, JSONObject?> {
    // Prepare Surf Viewer & recover proxy bridge before opening next Surfing link
    webViewManager.prepareViewerForNextTask(isSurf = true)

    // Step 3: Locate & click blue task title link under Просмотр сайтов / Browsing websites ONCE
    updateSurfLabel("SURF: Clicking task link...")
    val prevViewerTs = webViewManager.surfViewerOpenedTimestamp.value
    val locateScript = AvisoJsScripts.locateSurfTaskJs(targetRowId = targetRowId, skipKeys = skippedKeys)
    val locRaw = webViewManager.evaluateJs(2, locateScript)
    val locJson = runCatching { JSONObject(locRaw) }.getOrNull()
    if (locJson == null || !locJson.optBoolean("found", false)) {
      onLog(LogLevel.SURF_WARN, "Failed to locate task row -> reloading tasks-surf")
      val prevCommit = webViewManager.surfMainCommitSeq.value
      val prevLoad = webViewManager.surfMainLoadSeq.value
      webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
      webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevLoad, maxWaitMs = 2_200L)
      return false to null
    }

    val activeRowId = locJson.optString("rowId", targetRowId)
    val titleText = locJson.optString("text", "surf task")
    delay(35L)
    val taskCx = locJson.optDouble("centerX", 0.0).toFloat()
    val taskCy = locJson.optDouble("centerY", 0.0).toFloat()
    val taskVw = locJson.optDouble("vw", 0.0).toFloat()
    val taskVh = locJson.optDouble("vh", 0.0).toFloat()
    val taskTapped = webViewManager.performNativeTap(2, taskCx, taskCy, taskVw, taskVh)
    if (!taskTapped) {
      val fallbackClick = webViewManager.evaluateJs(2, AvisoJsScripts.CLICK_LOCKED_SURF_TASK_ONCE)
      if (!fallbackClick.startsWith("clicked")) {
        onLog(LogLevel.SURF_WARN, "Task click failed for '$titleText' -> reloading tasks-surf")
        val prevCommit = webViewManager.surfMainCommitSeq.value
        val prevLoad = webViewManager.surfMainLoadSeq.value
        webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
        webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevLoad, maxWaitMs = 2_200L)
        return false to null
      }
    }
    onLog(LogLevel.SURF, "Clicked task '$titleText' (row=$activeRowId)")

    fun hasSurfWindowOpened(): Boolean =
      webViewManager.surfViewerOpenedTimestamp.value > prevViewerTs

    fun hasSurfViewerLoadedTarget(): Boolean =
      hasSurfWindowOpened() &&
        webViewManager.surfViewerUrl.value.startsWith("http", ignoreCase = true)

    try {
      // Wait up to ~3.8 seconds (160ms early-exit) for surfViewerWebView to actually receive the opened target URL BEFORE starting countdown
      val inlineScript = AvisoJsScripts.clickSurfInlineStartJs(activeRowId)
      var clickedInline = false
      for (w in 0 until 24) {
        if (shouldStopSurf()) return false to null
        if (hasSurfViewerLoadedTarget()) break
        if (w == 0 || w == 1 || w == 2 || w == 4 || w == 7) {
          val inlineRes = webViewManager.evaluateJs(2, inlineScript)
          if (inlineRes.startsWith("clicked:") || inlineRes == "already_clicked") {
            clickedInline = true
            if (inlineRes.startsWith("clicked:")) {
              onLog(LogLevel.SURF, "Clicked inline start ($inlineRes)")
            }
          }
        }
        delay(160L)
      }

      // Guard against duplicate clicks: if Surf Viewer window already opened or task is active in Surf Main, NEVER click another row
      var startedInPlace = false
      if (!hasSurfViewerLoadedTarget()) {
        if (hasSurfWindowOpened()) {
          onLog(LogLevel.SURF, "Surf Viewer popup opened -> waiting for target URL to load")
          for (w in 0 until 24) {
            if (shouldStopSurf()) return false to null
            if (hasSurfViewerLoadedTarget()) break
            delay(160L)
          }
        }
      }
      if (!hasSurfViewerLoadedTarget()) {
        val preRetryActiveRaw = webViewManager.evaluateJs(2, AvisoJsScripts.CHECK_SURF_ACTIVE_TASK_IN_PROGRESS)
        val preRetryActive = runCatching { JSONObject(preRetryActiveRaw) }.getOrNull()
        if (preRetryActive?.optBoolean("inProgress", false) == true ||
          preRetryActive?.optBoolean("hasConfirm", false) == true
        ) {
          if (preRetryActive.optBoolean("isInlineStart", false)) {
            val inlineRes = webViewManager.evaluateJs(2, inlineScript)
            if (inlineRes.startsWith("clicked:")) {
              onLog(LogLevel.SURF, "Started active inline Surf task ($inlineRes)")
            }
            for (w in 0 until 16) {
              if (shouldStopSurf()) return false to null
              if (hasSurfViewerLoadedTarget()) break
              delay(160L)
            }
          }
          if (!hasSurfViewerLoadedTarget()) {
            startedInPlace = true
            onLog(LogLevel.SURF, "Task '$titleText' already in progress on tasks-surf -> waiting completion")
          }
        } else if (!hasSurfWindowOpened()) {
          onLog(LogLevel.SURF_WARN, "Surf Viewer did not open within 4s -> recovering proxy & retrying same row")
          webViewManager.prepareViewerForNextTask(isSurf = true)
          val inlineRes = webViewManager.evaluateJs(2, inlineScript)
          if (inlineRes.startsWith("clicked:") || inlineRes == "already_clicked") {
            clickedInline = true
            if (inlineRes.startsWith("clicked:")) {
              onLog(LogLevel.SURF, "Clicked inline start on retry ($inlineRes)")
            }
          } else {
            val retryRaw =
              webViewManager.evaluateJs(
                2,
                AvisoJsScripts.locateSurfTaskJs(
                  targetRowId = activeRowId,
                  skipKeys = skippedKeys,
                  strictTargetOnly = true,
                ),
              )
            val retryJson = runCatching { JSONObject(retryRaw) }.getOrNull()
            if (retryJson?.optBoolean("found", false) == true) {
              delay(40L)
              val retryClicked =
                if (taskTapped) {
                  webViewManager.evaluateJs(2, AvisoJsScripts.CLICK_LOCKED_SURF_TASK_ONCE).startsWith("clicked")
                } else {
                  val rx = retryJson.optDouble("centerX", 0.0).toFloat()
                  val ry = retryJson.optDouble("centerY", 0.0).toFloat()
                  val rvw = retryJson.optDouble("vw", 0.0).toFloat()
                  val rvh = retryJson.optDouble("vh", 0.0).toFloat()
                  webViewManager.performNativeTap(2, rx, ry, rvw, rvh) ||
                    webViewManager.evaluateJs(2, AvisoJsScripts.CLICK_LOCKED_SURF_TASK_ONCE).startsWith("clicked")
                }
              if (retryClicked) {
                delay(200L)
                val postRetryInline = webViewManager.evaluateJs(2, inlineScript)
                if (postRetryInline.startsWith("clicked:")) {
                  onLog(LogLevel.SURF, "Clicked inline start after retry ($postRetryInline)")
                }
              }
            }
          }
          for (w in 0 until 18) {
            if (shouldStopSurf()) return false to null
            if (hasSurfViewerLoadedTarget()) break
            delay(160L)
          }
        }
      }

      if (!hasSurfViewerLoadedTarget() && !startedInPlace) {
        val postRetryActiveRaw = webViewManager.evaluateJs(2, AvisoJsScripts.CHECK_SURF_ACTIVE_TASK_IN_PROGRESS)
        val postRetryActive = runCatching { JSONObject(postRetryActiveRaw) }.getOrNull()
        if (postRetryActive?.optBoolean("inProgress", false) == true ||
          postRetryActive?.optBoolean("hasConfirm", false) == true
        ) {
          startedInPlace = true
        } else {
          onLog(LogLevel.SURF_WARN, "Surf Viewer failed to receive URL for '$titleText' -> skipping cleanly")
          return false to null
        }
      }

      // Step 5: Keep surfViewerWebView open & untouched while surfMainWebView counts down cleanly
      webViewManager.setSurfMainTabFocused(false)
      _state.update {
        it.copy(
          surfElapsedSec = 0,
          surfTargetSec = targetSurfSec,
          surfStateLabel = "SURF: 0s / ${targetSurfSec}s",
        )
      }
      var elapsed = 1
      while (elapsed <= targetSurfSec && !shouldStopSurf()) {
        val tickStart = SystemClock.elapsedRealtime()
        checkAndPauseIfCaptcha()
        if (shouldStopSurf()) return false to null
        if (elapsed == 1 || elapsed % 5 == 0) {
          webViewManager.resumeTimersOnly()
        }
        _state.update {
          it.copy(
            surfElapsedSec = elapsed,
            surfTargetSec = targetSurfSec,
            surfStateLabel = "SURF: ${elapsed}s / ${targetSurfSec}s",
          )
        }
        onNotifyUpdate?.invoke()
        val tickCost = (SystemClock.elapsedRealtime() - tickStart).coerceAtLeast(0L)
        delay((1000L - tickCost).coerceAtLeast(250L))
        if (captchaAlertManager?.isPausedForCaptcha() != true) {
          elapsed++
        }
      }

      // Step 6: Keep Surf Main in simulated background and poll silently UNTIL Confirm button is ready,
      // THEN bring Surf Main forward, click Confirm ONCE, wait 2.5s for reward credit, reload, and destroy viewer
      updateSurfLabel("SURF: Waiting for Подтвердить просмотр...")
      val prevBalance = balanceProvider()
      var confirmed = false
      val locateConfirmScript = AvisoJsScripts.locateSurfConfirmJs(activeRowId)
      for (i in 0 until 125) {
        if (shouldStopSurf()) break
        checkAndPauseIfCaptcha()
        if (shouldStopSurf()) break
        if (i % 12 == 0) {
          webViewManager.resumeTimersOnly()
        }
        val locConfirmRaw = webViewManager.evaluateJs(2, locateConfirmScript)
        val locConfirmJson = runCatching { JSONObject(locConfirmRaw) }.getOrNull()
        if (locConfirmJson?.optBoolean("found", false) == true && locConfirmJson.optBoolean("enabled", false)) {
          webViewManager.returnFromViewerToMain(isSurf = true)
          delay(60L)
          val inFrame = locConfirmJson.optBoolean("inFrame", false)
          val cx = locConfirmJson.optDouble("centerX", 0.0).toFloat()
          val cy = locConfirmJson.optDouble("centerY", 0.0).toFloat()
          val vw = locConfirmJson.optDouble("vw", 0.0).toFloat()
          val vh = locConfirmJson.optDouble("vh", 0.0).toFloat()
          val tapped = if (!inFrame) webViewManager.performNativeTap(2, cx, cy, vw, vh) else false
          var clickedOk = tapped
          var clickedText = locConfirmJson.optString("text", "Подтвердить просмотр")
          if (tapped) {
            webViewManager.evaluateJs(2, AvisoJsScripts.MARK_LOCKED_SURF_CONFIRM_CLICKED, timeoutMs = 600L)
          } else {
            val jsClickRaw = webViewManager.evaluateJs(2, AvisoJsScripts.CLICK_LOCKED_SURF_CONFIRM_ONCE)
            val jsClickJson = runCatching { JSONObject(jsClickRaw) }.getOrNull()
            clickedOk = jsClickJson?.optBoolean("clicked", false) == true
            val jt = jsClickJson?.optString("text", "").orEmpty()
            if (jt.isNotBlank()) clickedText = jt
          }
          if (clickedOk) {
            confirmed = true
            onLog(LogLevel.SURF, "Clicked '$clickedText' once -> settling 2.5s & refreshing Surf Main")
            awaitSurfConfirmAjaxSettled(locateConfirmScript)
            break
          }
        }
        delay(160L)
      }

      var postReloadInfo: JSONObject? = null
      if (confirmed) {
        val preReloadBanner = checkSurfTaskCompletedFast()
        updateSurfLabel("SURF: Refreshing Surf Main after confirm...")
        onLog(LogLevel.SURF, "Refreshing Surf Main after confirm...")
        val prevCommitSeq = webViewManager.surfMainCommitSeq.value
        val prevReloadSeq = webViewManager.surfMainLoadSeq.value
        webViewManager.reload(2)
        val afterInfo = awaitSurfPostReload(prevCommitSeq, prevReloadSeq)
        postReloadInfo = afterInfo
        recordSurfCompletion(previousBalance = prevBalance, bannerSeenAlready = preReloadBanner, preInspected = afterInfo)
        webViewManager.destroyViewerWebView(isSurf = true)
      } else {
        webViewManager.returnFromViewerToMain(isSurf = true)
        val checkStillActiveRaw = webViewManager.evaluateJs(2, AvisoJsScripts.CHECK_SURF_ACTIVE_TASK_IN_PROGRESS)
        val checkStillActive = runCatching { JSONObject(checkStillActiveRaw) }.getOrNull()
        val rowHint = checkStillActive?.optString("activeRowId", "").orEmpty().ifBlank { activeRowId }
        if (checkStillActive?.optBoolean("inProgress", false) == true ||
          checkStillActive?.optBoolean("hasConfirm", false) == true
        ) {
          onLog(LogLevel.SURF, "Surf task '$titleText' still active at 20s -> finishing before next")
          val (activeOk, activeInfo) = waitForActiveSurfTaskToFinishAndConfirm(rowHint)
          if (activeOk) {
            _state.update { it.copy(surfElapsedSec = 0, surfTargetSec = 0) }
            webViewManager.destroyViewerWebView(isSurf = true)
            webViewManager.returnFromViewerToMain(isSurf = true)
            onNotifyUpdate?.invoke()
            return true to activeInfo
          }
        }
        onLog(LogLevel.SURF_WARN, "Подтвердить просмотр not ready within 20s -> refusing & reloading cleanly")
        webViewManager.evaluateJs(2, AvisoJsScripts.clickRefuseTaskJs(rowHint))
        delay(450L)
        webViewManager.destroyViewerWebView(isSurf = true)
        val prevCommit = webViewManager.surfMainCommitSeq.value
        val prevSeq = webViewManager.surfMainLoadSeq.value
        webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL)
        webViewManager.awaitReloadCommittedOrFinished(2, prevCommit, prevSeq, 2_500L)
        return false to null
      }

      _state.update { it.copy(surfElapsedSec = 0, surfTargetSec = 0) }
      onNotifyUpdate?.invoke()
      return true to postReloadInfo
    } finally {
      kotlinx.coroutines.withContext(NonCancellable) {
        _state.update { it.copy(surfElapsedSec = 0, surfTargetSec = 0) }
        runCatching { webViewManager.destroyViewerWebView(isSurf = true) }
        webViewManager.returnFromViewerToMain(isSurf = true)
        onNotifyUpdate?.invoke()
      }
    }
  }

  private suspend fun waitForActiveSurfTaskToFinishAndConfirm(
    activeRowHint: String,
    preCheckedInfo: JSONObject? = null,
  ): Pair<Boolean, JSONObject?> {
    updateSurfLabel("SURF: Finishing active task before next...")
    onLog(LogLevel.SURF, "Active Surfing task in progress -> waiting to finish & confirm before next task")
    val prevBalance = balanceProvider()
    val locateConfirmScript = AvisoJsScripts.locateSurfConfirmJs(activeRowHint)

    val preInline = preCheckedInfo?.optBoolean("activeIsInlineStart", false) == true
    val preConfirm = preCheckedInfo?.optBoolean("hasOrphanConfirm", false) == true
    if (preInline) {
      val inlineRes = webViewManager.evaluateJs(2, AvisoJsScripts.clickSurfInlineStartJs(activeRowHint))
      if (inlineRes.startsWith("clicked:")) {
        onLog(LogLevel.SURF, "Started pending inline Surf task ($inlineRes)")
        delay(300L)
      }
    }
    if (!preConfirm) {
      webViewManager.setSurfMainTabFocused(false)
    }

    var nonBusyStreak = 0
    for (poll in 0 until 450) {
      if (shouldStopSurf()) {
        webViewManager.returnFromViewerToMain(isSurf = true)
        return false to null
      }
      checkAndPauseIfCaptcha()
      if (shouldStopSurf()) {
        webViewManager.returnFromViewerToMain(isSurf = true)
        return false to null
      }
      if (poll % 25 == 0) {
        webViewManager.resumeTimersOnly()
      }

      val locRaw = webViewManager.evaluateJs(2, locateConfirmScript)
      val locJson = runCatching { JSONObject(locRaw) }.getOrNull()
      if (locJson?.optBoolean("found", false) == true && locJson.optBoolean("enabled", false)) {
        nonBusyStreak = 0
        webViewManager.returnFromViewerToMain(isSurf = true)
        delay(35L)
        val inFrame = locJson.optBoolean("inFrame", false)
        val cx = locJson.optDouble("centerX", 0.0).toFloat()
        val cy = locJson.optDouble("centerY", 0.0).toFloat()
        val vw = locJson.optDouble("vw", 0.0).toFloat()
        val vh = locJson.optDouble("vh", 0.0).toFloat()
        val tapped = if (!inFrame) webViewManager.performNativeTap(2, cx, cy, vw, vh) else false
        var clickedOk = tapped
        if (tapped) {
          webViewManager.evaluateJs(2, AvisoJsScripts.MARK_LOCKED_SURF_CONFIRM_CLICKED, timeoutMs = 600L)
        } else {
          val jsClickRaw = webViewManager.evaluateJs(2, AvisoJsScripts.CLICK_LOCKED_SURF_CONFIRM_ONCE)
          val jsClickJson = runCatching { JSONObject(jsClickRaw) }.getOrNull()
          clickedOk = jsClickJson?.optBoolean("clicked", false) == true
        }
        if (clickedOk) {
          onLog(LogLevel.SURF, "Active/orphan task confirmed -> settling 2.5s & refreshing Surf Main")
          awaitSurfConfirmAjaxSettled(locateConfirmScript)
          val bannerSeen = checkSurfTaskCompletedFast()
          updateSurfLabel("SURF: Refreshing Surf Main after confirm...")
          val prevCommitSeq = webViewManager.surfMainCommitSeq.value
          val prevReloadSeq = webViewManager.surfMainLoadSeq.value
          webViewManager.reload(2)
          val afterInfo = awaitSurfPostReload(prevCommitSeq, prevReloadSeq)
          recordSurfCompletion(previousBalance = prevBalance, bannerSeenAlready = bannerSeen, preInspected = afterInfo)
          webViewManager.destroyViewerWebView(isSurf = true)
          webViewManager.returnFromViewerToMain(isSurf = true)
          return true to afterInfo
        }
      }

      if (poll % 3 == 0) {
        val checkRaw = webViewManager.evaluateJs(2, AvisoJsScripts.CHECK_SURF_ACTIVE_TASK_IN_PROGRESS)
        val checkJson = runCatching { JSONObject(checkRaw) }.getOrNull()
        val stillBusy =
          checkJson?.optBoolean("inProgress", false) == true ||
            checkJson?.optBoolean("hasConfirm", false) == true
        if (!stillBusy) {
          nonBusyStreak++
          if (nonBusyStreak >= 2) {
            webViewManager.destroyViewerWebView(isSurf = true)
            webViewManager.returnFromViewerToMain(isSurf = true)
            return false to null
          }
        } else {
          nonBusyStreak = 0
        }
      }
      delay(180L)
    }

    webViewManager.returnFromViewerToMain(isSurf = true)
    onLog(LogLevel.SURF_WARN, "Active Surfing task timed out -> clicking Отказаться cleanly")
    webViewManager.evaluateJs(2, AvisoJsScripts.clickRefuseTaskJs(activeRowHint))
    delay(450L)
    webViewManager.destroyViewerWebView(isSurf = true)
    val refuseCommit = webViewManager.surfMainCommitSeq.value
    val refuseSeq = webViewManager.surfMainLoadSeq.value
    webViewManager.reload(2)
    val refuseInfo = awaitSurfPostReload(refuseCommit, refuseSeq)
    return false to refuseInfo
  }

  private suspend fun awaitSurfConfirmAjaxSettled(locateConfirmScript: String) {
    val startedAt = SystemClock.elapsedRealtime()
    var confirmCleared = false
    while (!shouldStopSurf()) {
      val elapsedMs = SystemClock.elapsedRealtime() - startedAt
      if (!confirmCleared) {
        val stillRaw = webViewManager.evaluateJs(2, locateConfirmScript, timeoutMs = 800L)
        val stillJson = runCatching { JSONObject(stillRaw) }.getOrNull()
        val stillActive =
          stillJson?.optBoolean("found", false) == true &&
            stillJson.optBoolean("enabled", false)
        if (!stillActive) {
          confirmCleared = true
        }
      }
      if (confirmCleared && elapsedMs >= 2_500L) {
        return
      }
      if (elapsedMs >= 4_000L) {
        return
      }
      delay(180L)
    }
  }

  private suspend fun checkSurfTaskCompletedFast(): Boolean {
    val res =
      webViewManager.evaluateJs(
        2,
        "(function(){try{var t=(document.body&&document.body.textContent||'').toLowerCase();return (t.indexOf('задача выполнена')>=0||t.indexOf('task completed')>=0)?'1':'0';}catch(e){return '0';}})()",
        timeoutMs = 600L,
      )
    return res == "1"
  }

  private suspend fun awaitSurfPostReload(
    prevCommitSeq: Long = -1L,
    prevLoadSeq: Long = -1L,
  ): JSONObject? {
    if (prevLoadSeq >= 0L || prevCommitSeq >= 0L) {
      webViewManager.awaitReloadCommittedOrFinished(
        tabIndex = 2,
        prevCommitSeq = prevCommitSeq,
        prevFinishSeq = prevLoadSeq,
        maxWaitMs = 2_000L,
      )
    } else {
      delay(200L)
    }
    var latest: JSONObject? = null
    for (i in 0 until 16) {
      if (shouldStopSurf()) break
      val info = inspectTasksSurfJson()
      if (info != null) {
        latest = info
        val ready = info.optString("readyState", "complete") != "loading"
        val isTasksSurf = info.optBoolean("isTasksSurfPage", false)
        val isLogin = info.optBoolean("isLoginPage", false)
        val is404 = info.optBoolean("is404", false)
        val hasSurfRowsInDom =
          isTasksSurf &&
            !isLogin &&
            !is404 &&
            info.optBoolean("hasViewingSitesSection", false) &&
            (info.optInt("tasksCount", 0) > 0 ||
              info.optBoolean("hasOrphanConfirm", false) ||
              info.optBoolean("hasActiveTask", false))
        if (hasSurfRowsInDom) {
          return info
        }
        if (ready) {
          val settled =
            isTasksSurf ||
              isLogin ||
              is404 ||
              i >= 2 ||
              (prevLoadSeq >= 0L && webViewManager.surfMainLoadSeq.value > prevLoadSeq)
          if (settled) {
            return info
          }
        }
      }
      delay(160L)
    }
    return latest
  }

  private suspend fun recordSurfCompletion(
    previousBalance: Double,
    bannerSeenAlready: Boolean = false,
    preInspected: JSONObject? = null,
  ) {
    var afterInfo = preInspected ?: inspectTasksSurfJson()
    if (afterInfo != null && afterInfo.optString("readyState", "complete") == "loading") {
      delay(150L)
      afterInfo = inspectTasksSurfJson() ?: afterInfo
    }
    val newBalance = afterInfo?.optDouble("balanceRub", -1.0) ?: -1.0
    val completedBanner =
      bannerSeenAlready || (afterInfo?.optBoolean("hasTaskCompleted", false) == true)
    val delta =
      if (newBalance >= 0.0 && previousBalance > 0.0 && newBalance >= previousBalance) {
        (newBalance - previousBalance).coerceAtMost(5.0)
      } else {
        0.0
      }

    if (newBalance >= 0.0) {
      onBalanceScraped?.invoke(newBalance)
    }
    scope.launch {
      if (newBalance >= 0.0) {
        runCatching { settingsRepository.saveLastBalance(newBalance) }
      }
      runCatching { statsRepository.recordTaskCompletion(delta) }
    }

    var newCount = 0
    _state.update { cur ->
      newCount = cur.surfSessionTasks + 1
      cur.copy(
        surfSessionTasks = newCount,
        surfSessionEarningsRub = cur.surfSessionEarningsRub + delta,
        surfBalanceRub = if (newBalance >= 0.0) newBalance else cur.surfBalanceRub,
      )
    }
    val balStr =
      if (newBalance >= 0.0) String.format(Locale.US, "%.2f", newBalance)
      else String.format(Locale.US, "%.2f", previousBalance)
    val deltaStr = String.format(Locale.US, "%.3f", delta)
    val badge = if (completedBanner) "Задача выполнена · " else ""
    onLog(LogLevel.SURF, "Task confirmed! ${badge}SF #$newCount · Balance: $balStr ₽ (+$deltaStr ₽)")
    onNotifyUpdate?.invoke()
  }

  private suspend fun waitForSurfConnectivityAndProxy() {
    while (!shouldStopSurf()) {
      val hasNet = isNetworkAvailable()
      val proxyCfg = proxyConfigProvider()
      val proxyBlocked = proxyCfg.enabled && proxyManager.isLeakProtectionBlocking()
      if (!hasNet || proxyBlocked) {
        updateSurfLabel(if (!hasNet) "SURF: Waiting network..." else "SURF: Proxy locked...")
        delay(10_000L)
        continue
      }
      break
    }
  }

  private suspend fun inspectTasksSurfReady(
    maxWaitMs: Long = 7_000L,
    skipKeys: List<String> = emptyList(),
  ): JSONObject? {
    val deadline = System.currentTimeMillis() + maxWaitMs
    var latest: JSONObject? = null
    while (System.currentTimeMillis() <= deadline && !shouldStopSurf()) {
      val info = inspectTasksSurfJson(skipKeys)
      if (info != null) {
        latest = info
        val readyState = info.optString("readyState", "")
        val isComplete = readyState == "complete"
        val isLogin = info.optBoolean("isLoginPage", false)
        val is404 = info.optBoolean("is404", false)
        val isTasksSurf = info.optBoolean("isTasksSurfPage", false)
        val hasViewing = info.optBoolean("hasViewingSitesSection", false)
        val hasOrphan = info.optBoolean("hasOrphanConfirm", false)
        val hasActive = info.optBoolean("hasActiveTask", false)
        val count = info.optInt("tasksCount", 0)
        if (isTasksSurf && !isLogin && !is404 && hasViewing && (hasOrphan || hasActive || count > 0)) {
          return info
        }
        if (isComplete && (isLogin || is404 || !isTasksSurf || hasOrphan || hasActive || count > 0)) {
          return info
        }
        if (isComplete && isTasksSurf) {
          return info
        }
      }
      if (System.currentTimeMillis() + 250L > deadline) break
      delay(250L)
    }
    return latest
  }

  private suspend fun inspectTasksSurfJson(skipKeys: List<String> = emptyList()): JSONObject? {
    val raw = webViewManager.evaluateJs(2, AvisoJsScripts.scanSurfCombinedJs(skipKeys), timeoutMs = 7_000L)
    if (raw.isBlank() || raw == "null") return null
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    if (json.has("error") && !json.has("isTasksSurfPage")) return null
    return json
  }

  private fun updateSurfLabel(label: String) {
    if (_state.value.surfStateLabel == label) return
    _state.update { it.copy(surfStateLabel = label) }
    onNotifyUpdate?.invoke()
  }

  private fun isNetworkAvailable(): Boolean {
    val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }
}
