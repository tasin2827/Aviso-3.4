package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.PowerManager
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.R
import com.example.automation.AvisoJsScripts
import com.example.automation.SurfingJsScripts
import com.example.data.CloneStorageRepository
import com.example.model.CloneRunState
import com.example.model.CloneStatus
import com.example.model.ProxyConfig
import com.example.model.UserAgentPresets
import com.example.proxy.LocalProxyBridge
import com.example.proxy.ProxyManager
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject

abstract class BaseCloneWorkerService(val slotId: Int) : Service() {

  inner class LocalBinder : Binder() {
    fun getService(): BaseCloneWorkerService = this@BaseCloneWorkerService
  }

  private val binder = LocalBinder()
  private val mainHandler = Handler(Looper.getMainLooper())
  private val mainExecutor = Executor { mainHandler.post(it) }
  private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

  private lateinit var storage: CloneStorageRepository
  private lateinit var notificationManager: NotificationManager

  private var wakeLock: PowerManager.WakeLock? = null
  private var wifiLock: WifiManager.WifiLock? = null
  private var silentAudioTrack: AudioTrack? = null
  private val proxyBridge = LocalProxyBridge()

  @Volatile private var proxyOverrideApplied = false
  @Volatile private var currentProxyEnabled = false
  @Volatile private var currentProxyValid = true
  @Volatile private var previewEnabled = true
  @Volatile private var isExplicitStop = false
  @Volatile private var isUiAttached = false

  private var mainWebView: WebView? = null
  private var viewerWebView: WebView? = null
  private var surfMainWebView: WebView? = null
  private var surfViewerWebView: WebView? = null

  private var automationJob: Job? = null
  private var timerJob: Job? = null
  private var previewJob: Job? = null
  private var attachedContainer: ViewGroup? = null

  private val _status = MutableStateFlow(CloneStatus(slotId = slotId))
  val status: StateFlow<CloneStatus> = _status.asStateFlow()

  private var currentActiveTab = 0 // 0=YT/Aviso, 1=Surf
  private var endWallClockMs = 0L // 0 = infinite
  private var pendingConfirmRowId = ""
  private var pendingTaskType = "" // "watch" | "like" | "surf"
  private var pendingWaitUntilMs = 0L
  private var activeMode = "yt" // "yt" | "surf"

  override fun onCreate() {
    super.onCreate()
    ensureWebViewDataDirSuffix(slotId)
    storage = CloneStorageRepository(this)
    notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    createNotificationChannel()
    val saved = storage.loadStatus(slotId)
    _status.value = saved.copy(slotId = slotId)
    currentActiveTab = saved.activeTab.coerceIn(0, 1)
    mainHandler.post { ensureMainWebViews() }
  }

  override fun onBind(intent: Intent?): IBinder = binder

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        isExplicitStop = true
        stopAutomationLoop("Stopped by user")
        releaseKeepAlive()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_START -> {
        isExplicitStop = false
        val hours = intent.getIntExtra(EXTRA_HOURS, _status.value.selectedHours)
        startForegroundCompat(buildNotification("Starting Clone #$slotId..."))
        acquireKeepAlive()
        startAutomationLoop(hours)
      }
      ACTION_RELOAD -> {
        mainHandler.post { reloadActiveWebView() }
      }
      ACTION_SWITCH_TAB -> {
        val tab = intent.getIntExtra(EXTRA_TAB, 0).coerceIn(0, 1)
        switchTab(tab)
      }
      ACTION_SET_PREVIEW_ENABLED -> {
        previewEnabled = intent.getBooleanExtra(EXTRA_PREVIEW_ENABLED, true)
      }
      ACTION_RELOAD_CONFIG -> {
        scope.launch {
          applyProxyFromStorage()
          withContext(Dispatchers.Main) { applyUserAgentToAllWebViews() }
        }
      }
      null -> {
        // AUTO_RESUME_AFTER_OS_KILL
        val prev = storage.loadStatus(slotId)
        if (prev.runState == CloneRunState.RUNNING || prev.runState == CloneRunState.STARTING) {
          isExplicitStop = false
          startForegroundCompat(buildNotification("Resuming Clone #$slotId..."))
          acquireKeepAlive()
          startAutomationLoop(prev.selectedHours)
        } else {
          stopSelf()
          return START_NOT_STICKY
        }
      }
    }
    return START_STICKY
  }

  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
      previewEnabled = false
      mainHandler.post {
        listOf(mainWebView, viewerWebView, surfMainWebView, surfViewerWebView).forEach { wv ->
          if (wv != null && wv.parent == null) {
            wv.setLayerType(View.LAYER_TYPE_NONE, null)
          }
        }
      }
    }
  }

  override fun onDestroy() {
    automationJob?.cancel()
    timerJob?.cancel()
    previewJob?.cancel()
    releaseKeepAlive()
    runCatching { proxyBridge.destroy() }
    mainHandler.post {
      destroyViewerWebView()
      destroySurfViewerWebView()
      runCatching { mainWebView?.destroy() }
      runCatching { surfMainWebView?.destroy() }
      mainWebView = null
      surfMainWebView = null
    }
    scope.cancel()
    super.onDestroy()
  }

  fun attachActiveWebView(container: ViewGroup, tabIndex: Int) {
    isUiAttached = true
    currentActiveTab = tabIndex.coerceIn(0, 1)
    attachedContainer = container
    mainHandler.post {
      ensureMainWebViews()
      val target =
        when (currentActiveTab) {
          0 -> viewerWebView ?: mainWebView
          else -> surfViewerWebView ?: surfMainWebView
        }
      container.removeAllViews()
      if (target != null) {
        (target.parent as? ViewGroup)?.removeView(target)
        target.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        target.onResume()
        target.resumeTimers()
        container.addView(
          target,
          ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          ),
        )
      }
    }
  }

  fun detachWebViewContainer(container: ViewGroup) {
    if (attachedContainer === container) {
      attachedContainer = null
      isUiAttached = false
    }
    mainHandler.post {
      for (i in 0 until container.childCount) {
        val child = container.getChildAt(i)
        if (child is WebView) {
          child.setLayerType(View.LAYER_TYPE_NONE, null)
        }
      }
      container.removeAllViews()
    }
  }

  fun switchTab(tab: Int) {
    currentActiveTab = tab.coerceIn(0, 1)
    updateStatus { it.copy(activeTab = currentActiveTab) }
    attachedContainer?.let { container -> attachActiveWebView(container, currentActiveTab) }
  }

  fun loadHomeInActiveTab() {
    mainHandler.post {
      ensureMainWebViews()
      if (currentActiveTab == 0) {
        destroyViewerWebView()
        mainWebView?.loadUrl(URL_YOUTUBE_TASKS)
      } else {
        destroySurfViewerWebView()
        surfMainWebView?.loadUrl(SurfingJsScripts.TASKS_SURF_URL)
      }
    }
  }

  fun reloadActiveWebView() {
    ensureMainWebViews()
    val wv =
      if (currentActiveTab == 0) viewerWebView ?: mainWebView
      else surfViewerWebView ?: surfMainWebView
    wv?.reload()
  }

  fun startFromUi(hours: Int) {
    isExplicitStop = false
    startForegroundCompat(buildNotification("Starting Clone #$slotId..."))
    acquireKeepAlive()
    startAutomationLoop(hours)
  }

  fun stopFromUi() {
    isExplicitStop = true
    stopAutomationLoop("Stopped")
    releaseKeepAlive()
    stopForeground(STOP_FOREGROUND_REMOVE)
  }

  fun applyConfigReloadAsync() {
    scope.launch {
      applyProxyFromStorage()
      withContext(Dispatchers.Main) { applyUserAgentToAllWebViews() }
    }
  }

  private fun startAutomationLoop(hours: Int) {
    automationJob?.cancel()
    timerJob?.cancel()
    previewJob?.cancel()

    endWallClockMs =
      if (hours <= 0) 0L else System.currentTimeMillis() + (hours.toLong() * 3600_000L)
    val initialRemSec = if (hours <= 0) 0L else hours.toLong() * 3600L

    updateStatus {
      it.copy(
        runState = CloneRunState.STARTING,
        statusMessage = "Initializing proxy & engine...",
        selectedHours = hours,
        remainingSeconds = initialRemSec,
      )
    }

    timerJob =
      scope.launch {
        while (isActive && !isExplicitStop) {
          if (endWallClockMs > 0L) {
            val rem = ((endWallClockMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            if (rem == 0L) {
              isExplicitStop = true
              stopAutomationLoop("Timer finished")
              releaseKeepAlive()
              stopForeground(STOP_FOREGROUND_REMOVE)
              break
            }
            updateStatus { it.copy(remainingSeconds = rem) }
          }
          delay(1000L)
        }
      }

    previewJob =
      scope.launch {
        while (isActive && !isExplicitStop) {
          if (previewEnabled) {
            withContext(Dispatchers.Main) { capturePreviewSnapshot() }
          }
          delay(3500L)
        }
      }

    automationJob =
      scope.launch {
        val proxyOk = applyProxyFromStorage()
        if (!proxyOk) {
          updateStatus {
            it.copy(
              runState = CloneRunState.PROXY_ERROR,
              statusMessage = "Proxy error · blocked (no leak)",
            )
          }
          updateNotification("Clone #$slotId • Proxy Error (Blocked)")
          return@launch
        }

        withContext(Dispatchers.Main) {
          ensureMainWebViews()
          applyUserAgentToAllWebViews()
          if (mainWebView?.url.isNullOrBlank() || mainWebView?.url == "about:blank") {
            mainWebView?.loadUrl(URL_YOUTUBE_TASKS)
          }
          if (surfMainWebView?.url.isNullOrBlank() || surfMainWebView?.url == "about:blank") {
            surfMainWebView?.loadUrl(SurfingJsScripts.TASKS_SURF_URL)
          }
          mainWebView?.resumeTimers()
        }

        updateStatus {
          it.copy(runState = CloneRunState.RUNNING, statusMessage = "Scanning Aviso tasks...")
        }
        updateNotification("Clone #$slotId • Running")

        while (isActive && !isExplicitStop) {
          try {
            tickAutomationOnce()
          } catch (_: Exception) {
            // Keep resilient loop running
          }
          delay(2000L)
        }
      }
  }

  private fun stopAutomationLoop(reason: String) {
    automationJob?.cancel()
    automationJob = null
    timerJob?.cancel()
    timerJob = null
    previewJob?.cancel()
    previewJob = null
    pendingConfirmRowId = ""
    pendingTaskType = ""
    pendingWaitUntilMs = 0L
    updateStatus {
      it.copy(
        runState = CloneRunState.STOPPED,
        statusMessage = reason,
      )
    }
  }

  private suspend fun applyProxyFromStorage(): Boolean {
    val cfg = storage.loadProxySettings(slotId)
    if (!cfg.useProxy) {
      currentProxyEnabled = false
      currentProxyValid = true
      proxyOverrideApplied = false
      proxyBridge.stop()
      clearWebViewProxyOverride()
      val direct = ProxyManager.fetchDirectAppIp()
      updateStatus {
        it.copy(
          proxyEnabled = false,
          externalIp = if (direct.success == true) direct.externalIp else it.externalIp,
        )
      }
      return true
    }

    val proxyCfg = cfg.proxyConfig.copy(enabled = true)
    currentProxyEnabled = true
    currentProxyValid = proxyCfg.isValid()
    if (!proxyCfg.isValid()) {
      proxyOverrideApplied = false
      proxyBridge.stop()
      clearWebViewProxyOverride()
      return false
    }

    val port = withContext(Dispatchers.IO) { runCatching { proxyBridge.start(proxyCfg) }.getOrDefault(-1) }
    if (port <= 0) {
      proxyOverrideApplied = false
      return false
    }

    val applied = setWebViewProxyOverride("127.0.0.1:$port")
    proxyOverrideApplied = applied
    if (!applied) return false

    val check = ProxyManager.verifyProxyViaBridge(proxyCfg)
    if (check.success == true) {
      storage.saveProxySettings(
        cfg.copy(
          lastVerifiedIp = check.externalIp,
          lastLatencyMs = check.latencyMs,
          lastError = "",
        ),
      )
      updateStatus { it.copy(proxyEnabled = true, externalIp = check.externalIp) }
      return true
    } else {
      storage.saveProxySettings(cfg.copy(lastError = check.message))
      updateStatus { it.copy(proxyEnabled = true, statusMessage = "Proxy failed: ${check.message.take(28)}") }
      return false
    }
  }

  private fun isLeakBlocked(): Boolean =
    currentProxyEnabled && (!currentProxyValid || !proxyOverrideApplied || proxyBridge.localPort <= 0)

  private suspend fun tickAutomationOnce() {
    val now = System.currentTimeMillis()
    if (pendingWaitUntilMs > 0L) {
      if (now < pendingWaitUntilMs) {
        val left = ((pendingWaitUntilMs - now) / 1000L).coerceAtLeast(0L)
        updateStatus { it.copy(statusMessage = "${pendingTaskType.uppercase()} · ${left}s left") }
        // Keep media playing if viewer is open
        withContext(Dispatchers.Main) {
          viewerWebView?.evaluateJavascript(AUTO_PLAY_JS, null)
        }
        return
      }
      // Wait complete: confirm task
      if (pendingTaskType == "surf") {
        val confirmRes = evalJs(surfMainWebView, SurfingJsScripts.clickConfirmInSurfMain(pendingConfirmRowId))
        val clicked = runCatching { JSONObject(confirmRes).optBoolean("clicked", false) }.getOrDefault(false)
        withContext(Dispatchers.Main) { destroySurfViewerWebView() }
        if (clicked) {
          updateStatus {
            it.copy(
              sfCompleted = it.sfCompleted + 1,
              statusMessage = "Surf confirmed!",
            )
          }
          updateNotification("Clone #$slotId • YT ${status.value.ytCompleted} / SF ${status.value.sfCompleted}")
        }
        withContext(Dispatchers.Main) { surfMainWebView?.loadUrl(SurfingJsScripts.TASKS_SURF_URL) }
      } else {
        val js =
          if (pendingTaskType == "like") AvisoJsScripts.clickConfirmLikeJs(pendingConfirmRowId)
          else AvisoJsScripts.clickConfirmViewJs(pendingConfirmRowId)
        evalJs(mainWebView, js)
        withContext(Dispatchers.Main) { destroyViewerWebView() }
        updateStatus {
          it.copy(
            ytCompleted = it.ytCompleted + 1,
            statusMessage = "YT $pendingTaskType confirmed!",
          )
        }
        updateNotification("Clone #$slotId • YT ${status.value.ytCompleted} / SF ${status.value.sfCompleted}")
        withContext(Dispatchers.Main) { mainWebView?.reload() }
      }
      pendingWaitUntilMs = 0L
      pendingConfirmRowId = ""
      pendingTaskType = ""
      return
    }

    if (activeMode == "yt") {
      val raw = evalJs(mainWebView, AvisoJsScripts.scanYouTubeCombinedJs(autoClick = true))
      val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
      val balance = json.optDouble("balanceRub", -1.0)
      if (balance >= 0.0) {
        updateStatus { it.copy(balanceRub = balance) }
      }
      val url = json.optString("url", "")
      if (url.isNotBlank()) {
        updateStatus { it.copy(currentUrl = url) }
      }
      if (json.optBoolean("isLoginPage", false)) {
        updateStatus { it.copy(runState = CloneRunState.PAUSED_LOGIN, statusMessage = "Login required") }
        return
      }
      if (json.optBoolean("orphanConfirmClicked", false)) {
        updateStatus { it.copy(statusMessage = "Confirming pending YT task...") }
        return
      }
      if (json.optBoolean("clicked", false)) {
        val type = json.optString("clickedType", "watch")
        val rowId = json.optString("clickedRowId", "")
        val timerSec = json.optInt("clickedTimerSec", 20).coerceIn(10, 180)
        pendingTaskType = type
        pendingConfirmRowId = rowId
        pendingWaitUntilMs = System.currentTimeMillis() + ((timerSec + 5) * 1000L)
        updateStatus {
          it.copy(
            runState = CloneRunState.RUNNING,
            statusMessage = "YT $type · ${timerSec}s",
          )
        }
        return
      }
      val watchCount = json.optInt("tasksCount", 0)
      val likeCount = json.optInt("likeTasksCount", 0)
      if (watchCount == 0 && likeCount == 0) {
        activeMode = "surf"
        updateStatus { it.copy(statusMessage = "No YT tasks · checking Surf...") }
        withContext(Dispatchers.Main) {
          if (surfMainWebView?.url?.contains("tasks-surf") != true) {
            surfMainWebView?.loadUrl(SurfingJsScripts.TASKS_SURF_URL)
          } else {
            surfMainWebView?.reload()
          }
        }
      } else {
        withContext(Dispatchers.Main) { mainWebView?.reload() }
      }
    } else {
      val raw = evalJs(surfMainWebView, AvisoJsScripts.scanSurfCombinedJs())
      val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
      val balance = json.optDouble("balanceRub", -1.0)
      if (balance >= 0.0) {
        updateStatus { it.copy(balanceRub = balance) }
      }
      if (json.optBoolean("isLoginPage", false)) {
        updateStatus { it.copy(runState = CloneRunState.PAUSED_LOGIN, statusMessage = "Login required") }
        return
      }
      if (json.optBoolean("hasOrphanConfirm", false)) {
        val rowId = json.optString("confirmRowId", "")
        evalJs(surfMainWebView, SurfingJsScripts.clickConfirmInSurfMain(rowId))
        updateStatus { it.copy(statusMessage = "Confirming pending Surf...") }
        return
      }
      if (json.optBoolean("firstTaskFound", false)) {
        val rowId = json.optString("firstTaskRowId", "")
        val timerSec = json.optInt("firstTaskSec", 20).coerceIn(10, 120)
        evalJs(surfMainWebView, "if (window.__avisoPendingSurfTask) window.__avisoPendingSurfTask.click();")
        delay(800L)
        evalJs(surfMainWebView, AvisoJsScripts.clickSurfInlineStartJs(rowId))
        pendingTaskType = "surf"
        pendingConfirmRowId = rowId
        pendingWaitUntilMs = System.currentTimeMillis() + ((timerSec + 5) * 1000L)
        updateStatus {
          it.copy(
            runState = CloneRunState.RUNNING,
            statusMessage = "Surf · ${timerSec}s",
          )
        }
        return
      }
      activeMode = "yt"
      updateStatus { it.copy(statusMessage = "Searching tasks...") }
      withContext(Dispatchers.Main) { mainWebView?.reload() }
    }
  }

  private suspend fun evalJs(webView: WebView?, script: String): String =
    withContext(Dispatchers.Main) {
      if (webView == null) return@withContext ""
      suspendCancellableCoroutine { cont ->
        webView.evaluateJavascript(script) { value ->
          val unquoted =
            if (value != null && value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
              runCatching { JSONObject("{\"v\":$value}").optString("v", "") }.getOrDefault("")
            } else {
              value.orEmpty()
            }
          if (cont.isActive) cont.resume(unquoted)
        }
      }
    }

  private fun resolveCloneUserAgent(): String {
    val profile = storage.loadProfiles().firstOrNull { it.slotId == slotId }
    return UserAgentPresets.resolveUserAgent(
      context = this,
      presetId = profile?.userAgentPresetId ?: UserAgentPresets.ID_DEVICE_DEFAULT,
      customUserAgent = profile?.customUserAgent.orEmpty(),
    )
  }

  private fun applyUserAgentToAllWebViews() {
    val ua = resolveCloneUserAgent()
    listOf(mainWebView, viewerWebView, surfMainWebView, surfViewerWebView).forEach { wv ->
      wv?.settings?.userAgentString = ua
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private fun configureWebView(wv: WebView, isViewer: Boolean, isSurf: Boolean) {
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
    wv.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      databaseEnabled = true
      mediaPlaybackRequiresUserGesture = false
      javaScriptCanOpenWindowsAutomatically = true
      setSupportMultipleWindows(true)
      mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
      userAgentString = resolveCloneUserAgent()
      useWideViewPort = true
      loadWithOverviewMode = true
      builtInZoomControls = true
      displayZoomControls = false
    }
    wv.setLayerType(if (isUiAttached) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE, null)

    wv.webViewClient =
      object : WebViewClient() {
        override fun shouldInterceptRequest(
          view: WebView?,
          request: WebResourceRequest?,
        ): WebResourceResponse? {
          if (isLeakBlocked()) {
            return WebResourceResponse(
              "text/plain",
              "UTF-8",
              403,
              "Proxy Blocked",
              emptyMap(),
              ByteArrayInputStream("Proxy lock active".toByteArray()),
            )
          }
          return super.shouldInterceptRequest(view, request)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
          super.onPageFinished(view, url)
          if (!isViewer && !url.isNullOrBlank()) {
            updateStatus { it.copy(currentUrl = url) }
            // Check simple captcha markers
            view?.evaluateJavascript(
              "(function(){var t=(document.body?document.body.innerText:'').toLowerCase();return (document.querySelector('iframe[src*=\"recaptcha\"],iframe[src*=\"hcaptcha\"],.g-recaptcha,.h-captcha')?'1':'0');})();",
            ) { res ->
              if (res?.contains("1") == true && status.value.runState == CloneRunState.RUNNING) {
                updateStatus {
                  it.copy(
                    runState = CloneRunState.PAUSED_CAPTCHA,
                    statusMessage = "Captcha detected",
                  )
                }
                updateNotification("Clone #$slotId • Captcha Detected!")
              }
            }
          }
        }

        override fun onRenderProcessGone(
          view: WebView?,
          detail: RenderProcessGoneDetail?,
        ): Boolean {
          mainHandler.post {
            when {
              view === viewerWebView -> destroyViewerWebView()
              view === surfViewerWebView -> destroySurfViewerWebView()
              view === mainWebView -> {
                runCatching { mainWebView?.destroy() }
                mainWebView = null
                ensureMainWebViews()
                mainWebView?.loadUrl(URL_YOUTUBE_TASKS)
              }
              view === surfMainWebView -> {
                runCatching { surfMainWebView?.destroy() }
                surfMainWebView = null
                ensureMainWebViews()
                surfMainWebView?.loadUrl(SurfingJsScripts.TASKS_SURF_URL)
              }
            }
          }
          return true
        }
      }

    wv.webChromeClient =
      object : WebChromeClient() {
        override fun onCreateWindow(
          view: WebView?,
          isDialog: Boolean,
          isUserGesture: Boolean,
          resultMsg: Message?,
        ): Boolean {
          val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
          // Always create a brand-new never-navigated WebView to preserve window.opener
          val freshPopup =
            WebView(this@BaseCloneWorkerService).apply {
              configureWebView(this, isViewer = true, isSurf = isSurf)
            }
          if (isSurf) {
            destroySurfViewerWebView()
            surfViewerWebView = freshPopup
          } else {
            destroyViewerWebView()
            viewerWebView = freshPopup
          }
          transport.webView = freshPopup
          resultMsg.sendToTarget()
          attachedContainer?.let { container ->
            if ((isSurf && currentActiveTab == 1) || (!isSurf && currentActiveTab == 0)) {
              attachActiveWebView(container, currentActiveTab)
            }
          }
          return true
        }

        override fun onCloseWindow(window: WebView?) {
          if (window === viewerWebView) destroyViewerWebView()
          if (window === surfViewerWebView) destroySurfViewerWebView()
        }
      }
  }

  private fun ensureMainWebViews() {
    if (mainWebView == null) {
      mainWebView =
        WebView(this).apply {
          configureWebView(this, isViewer = false, isSurf = false)
        }
    }
    if (surfMainWebView == null) {
      surfMainWebView =
        WebView(this).apply {
          configureWebView(this, isViewer = false, isSurf = true)
        }
    }
  }

  private fun destroyViewerWebView() {
    viewerWebView?.let { wv ->
      (wv.parent as? ViewGroup)?.removeView(wv)
      runCatching {
        wv.stopLoading()
        wv.loadUrl("about:blank")
        wv.destroy()
      }
    }
    viewerWebView = null
  }

  private fun destroySurfViewerWebView() {
    surfViewerWebView?.let { wv ->
      (wv.parent as? ViewGroup)?.removeView(wv)
      runCatching {
        wv.stopLoading()
        wv.loadUrl("about:blank")
        wv.destroy()
      }
    }
    surfViewerWebView = null
  }

  private fun capturePreviewSnapshot() {
    val wv =
      if (currentActiveTab == 0) viewerWebView ?: mainWebView
      else surfViewerWebView ?: surfMainWebView
    if (wv == null || wv.width <= 0 || wv.height <= 0) return
    runCatching {
      val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.RGB_565)
      val canvas = Canvas(bmp)
      wv.draw(canvas)
      scope.launch(Dispatchers.IO) {
        storage.savePreviewBitmap(slotId, bmp)
        bmp.recycle()
      }
    }
  }

  private suspend fun setWebViewProxyOverride(proxyRule: String): Boolean =
    withContext(Dispatchers.Main) {
      if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return@withContext false
      suspendCancellableCoroutine { cont ->
        val wkConfig = WebKitProxyConfig.Builder().addProxyRule(proxyRule).build()
        ProxyController.getInstance().setProxyOverride(wkConfig, mainExecutor) {
          if (cont.isActive) cont.resume(true)
        }
      }
    }

  private suspend fun clearWebViewProxyOverride() {
    withContext(Dispatchers.Main) {
      if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return@withContext
      suspendCancellableCoroutine { cont ->
        ProxyController.getInstance().clearProxyOverride(mainExecutor) {
          if (cont.isActive) cont.resume(Unit)
        }
      }
    }
  }

  private fun updateStatus(transform: (CloneStatus) -> CloneStatus) {
    val updated = transform(_status.value).copy(slotId = slotId, updatedAtMs = System.currentTimeMillis())
    _status.value = updated
    scope.launch(Dispatchers.IO) { storage.saveStatus(updated) }
  }

  private fun acquireKeepAlive() {
    runCatching {
      if (wakeLock == null) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock =
          pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AvisoPro:Clone${slotId}Wake").apply {
            setReferenceCounted(false)
          }
      }
      if (wakeLock?.isHeld == false) wakeLock?.acquire(12 * 3600_000L)
    }
    runCatching {
      if (wifiLock == null) {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifiLock =
          @Suppress("DEPRECATION")
          wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AvisoPro:Clone${slotId}Wifi").apply {
            setReferenceCounted(false)
          }
      }
      if (wifiLock?.isHeld == false) wifiLock?.acquire()
    }
    startSilentAudioKeepAlive()
  }

  private fun releaseKeepAlive() {
    stopSilentAudioKeepAlive()
    runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
    runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
  }

  private fun startSilentAudioKeepAlive() {
    if (silentAudioTrack != null) return
    runCatching {
      val sampleRate = 8000
      val bufferSize = AudioTrack.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
      ).coerceAtLeast(1024)
      val silence = ByteArray(bufferSize)
      val track =
        AudioTrack.Builder()
          .setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(AudioAttributes.USAGE_MEDIA)
              .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
              .build(),
          )
          .setAudioFormat(
            AudioFormat.Builder()
              .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
              .setSampleRate(sampleRate)
              .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
              .build(),
          )
          .setBufferSizeInBytes(bufferSize)
          .setTransferMode(AudioTrack.MODE_STATIC)
          .build()
      track.write(silence, 0, silence.size)
      track.setLoopPoints(0, bufferSize / 2, -1)
      track.setVolume(0f)
      track.play()
      silentAudioTrack = track
    }
  }

  private fun stopSilentAudioKeepAlive() {
    runCatching {
      silentAudioTrack?.stop()
      silentAudioTrack?.release()
    }
    silentAudioTrack = null
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val ch =
        NotificationChannel(
          CHANNEL_ID,
          "Clone Automation Workers",
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = "Background automation notifications for isolated clone profiles"
        }
      notificationManager.createNotificationChannel(ch)
    }
  }

  private fun buildNotification(text: String): Notification {
    val openIntent =
      Intent().apply {
        setClassName(packageName, "com.example.ui.CloneWorkspaceActivity$slotId")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      }
    val pi =
      PendingIntent.getActivity(
        this,
        7000 + slotId,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val stopIntent =
      Intent(this, javaClass).apply { action = ACTION_STOP }
    val stopPi =
      PendingIntent.getService(
        this,
        8000 + slotId,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("Aviso Clone #$slotId")
      .setContentText(text)
      .setContentIntent(pi)
      .setOngoing(true)
      .addAction(android.R.drawable.ic_media_pause, "Stop", stopPi)
      .build()
  }

  private fun updateNotification(text: String) {
    runCatching { notificationManager.notify(NOTIF_BASE_ID + slotId, buildNotification(text)) }
  }

  private fun startForegroundCompat(notification: Notification) {
    val id = NOTIF_BASE_ID + slotId
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      runCatching {
        startForeground(
          id,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
      }.onFailure {
        runCatching {
          startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }.onFailure {
          startForeground(id, notification)
        }
      }
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      runCatching {
        startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
      }.onFailure {
        startForeground(id, notification)
      }
    } else {
      startForeground(id, notification)
    }
  }

  companion object {
    const val CHANNEL_ID = "aviso_clone_workers"
    const val NOTIF_BASE_ID = 4100
    const val URL_YOUTUBE_TASKS = "https://aviso.bz/tasks-youtube"

    const val ACTION_START = "com.example.clone.ACTION_START"
    const val ACTION_STOP = "com.example.clone.ACTION_STOP"
    const val ACTION_RELOAD = "com.example.clone.ACTION_RELOAD"
    const val ACTION_SWITCH_TAB = "com.example.clone.ACTION_SWITCH_TAB"
    const val ACTION_SET_PREVIEW_ENABLED = "com.example.clone.ACTION_SET_PREVIEW_ENABLED"
    const val ACTION_RELOAD_CONFIG = "com.example.clone.ACTION_RELOAD_CONFIG"

    const val EXTRA_HOURS = "hours"
    const val EXTRA_TAB = "tab"
    const val EXTRA_PREVIEW_ENABLED = "preview_enabled"

    private const val AUTO_PLAY_JS =
      "(function(){try{var v=document.querySelector('video');if(v){v.muted=true;if(v.paused)v.play().catch(function(){});}}catch(e){}})();"

    @Volatile private var suffixInitialized = false

    fun ensureWebViewDataDirSuffix(slotId: Int) {
      if (suffixInitialized || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
      synchronized(this) {
        if (!suffixInitialized) {
          runCatching {
            WebView.setDataDirectorySuffix("aviso_clone_$slotId")
          }
          suffixInitialized = true
        }
      }
    }

    fun serviceClassFor(slotId: Int): Class<*> =
      Class.forName("com.example.service.CloneWorkerService${slotId.coerceIn(1, 30)}")

    fun startClone(context: Context, slotId: Int, hours: Int = 4) {
      val intent =
        Intent(context, serviceClassFor(slotId)).apply {
          action = ACTION_START
          putExtra(EXTRA_HOURS, hours)
        }
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          context.startForegroundService(intent)
        } else {
          context.startService(intent)
        }
      }
    }

    fun stopClone(context: Context, slotId: Int) {
      val intent =
        Intent(context, serviceClassFor(slotId)).apply { action = ACTION_STOP }
      runCatching { context.startService(intent) }
    }

    fun reloadCloneConfig(context: Context, slotId: Int) {
      val intent =
        Intent(context, serviceClassFor(slotId)).apply { action = ACTION_RELOAD_CONFIG }
      runCatching { context.startService(intent) }
    }

    fun formatRemainingCompact(seconds: Long, selectedHours: Int): String {
      if (selectedHours <= 0) return "∞"
      val h = seconds / 3600L
      val m = (seconds % 3600L) / 60L
      val s = seconds % 60L
      return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }
  }
}
