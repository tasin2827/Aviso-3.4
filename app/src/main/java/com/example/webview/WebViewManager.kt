package com.example.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.example.automation.CaptchaAlertManager
import com.example.model.LogLevel
import com.example.model.UserAgentMode
import com.example.proxy.ProxyManager
import java.io.ByteArrayInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Service-scoped singleton owner of both WebViews (Tab 1: Main aviso.bz, Tab 2: Viewer).
 *
 * Uses ApplicationContext wrapped in MutableContextWrapper so Compose UI can attach/detach
 * the WebViews smoothly without destroying them or pausing Chromium timers when the Activity
 * is backgrounded or screen locks.
 */
class WebViewManager(
  private val appContext: Context,
  private val proxyManager: ProxyManager,
  private val captchaAlertManager: CaptchaAlertManager,
  private val onLog: (LogLevel, String) -> Unit,
) {
  private val mainContextWrapper = MutableContextWrapper(appContext)
  private val viewerContextWrapper = MutableContextWrapper(appContext)
  private val surfMainContextWrapper = MutableContextWrapper(appContext)
  private val surfViewerContextWrapper = MutableContextWrapper(appContext)

  private var _mainWebView: WebView? = null
  var mainWebView: WebView
    get() {
      if (_mainWebView == null) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
          initWebViewsOnMain()
        } else {
          val latch = java.util.concurrent.CountDownLatch(1)
          mainHandler.post {
            initWebViewsOnMain()
            latch.countDown()
          }
          runCatching { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
        }
      }
      return checkNotNull(_mainWebView) { "mainWebView unavailable" }
    }
    set(value) { _mainWebView = value }

  private var _viewerWebView: WebView? = null
  var viewerWebView: WebView
    get() {
      if (_viewerWebView == null) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
          initWebViewsOnMain()
        } else {
          val latch = java.util.concurrent.CountDownLatch(1)
          mainHandler.post {
            initWebViewsOnMain()
            latch.countDown()
          }
          runCatching { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
        }
      }
      return checkNotNull(_viewerWebView) { "viewerWebView unavailable" }
    }
    set(value) { _viewerWebView = value }

  private var _surfMainWebView: WebView? = null
  var surfMainWebView: WebView
    get() {
      if (_surfMainWebView == null) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
          initWebViewsOnMain()
        } else {
          val latch = java.util.concurrent.CountDownLatch(1)
          mainHandler.post {
            initWebViewsOnMain()
            latch.countDown()
          }
          runCatching { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
        }
      }
      return checkNotNull(_surfMainWebView) { "surfMainWebView unavailable" }
    }
    set(value) { _surfMainWebView = value }

  private var _surfViewerWebView: WebView? = null
  var surfViewerWebView: WebView
    get() {
      if (_surfViewerWebView == null) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
          initWebViewsOnMain()
        } else {
          val latch = java.util.concurrent.CountDownLatch(1)
          mainHandler.post {
            initWebViewsOnMain()
            latch.countDown()
          }
          runCatching { latch.await(2, java.util.concurrent.TimeUnit.SECONDS) }
        }
      }
      return checkNotNull(_surfViewerWebView) { "surfViewerWebView unavailable" }
    }
    set(value) { _surfViewerWebView = value }

  private val _mainUrl = MutableStateFlow("https://aviso.bz/tasks-youtube")
  val mainUrl: StateFlow<String> = _mainUrl.asStateFlow()

  private val _viewerUrl = MutableStateFlow("about:blank")
  val viewerUrl: StateFlow<String> = _viewerUrl.asStateFlow()

  private val _surfMainUrl = MutableStateFlow("https://aviso.bz/tasks-surf")
  val surfMainUrl: StateFlow<String> = _surfMainUrl.asStateFlow()

  private val _surfViewerUrl = MutableStateFlow("about:blank")
  val surfViewerUrl: StateFlow<String> = _surfViewerUrl.asStateFlow()

  private val _viewerOpenedTimestamp = MutableStateFlow(0L)
  val viewerOpenedTimestamp: StateFlow<Long> = _viewerOpenedTimestamp.asStateFlow()

  private val _surfViewerOpenedTimestamp = MutableStateFlow(0L)
  val surfViewerOpenedTimestamp: StateFlow<Long> = _surfViewerOpenedTimestamp.asStateFlow()

  private val _activeLiveWebTab = MutableStateFlow(0)
  val activeLiveWebTab: StateFlow<Int> = _activeLiveWebTab.asStateFlow()

  private val _webViewGeneration = MutableStateFlow(0)
  val webViewGeneration: StateFlow<Int> = _webViewGeneration.asStateFlow()

  private val _viewerVersion = MutableStateFlow(0)
  val viewerVersion: StateFlow<Int> = _viewerVersion.asStateFlow()

  private val _surfViewerVersion = MutableStateFlow(0)
  val surfViewerVersion: StateFlow<Int> = _surfViewerVersion.asStateFlow()

  private val _mainLoadSeq = MutableStateFlow(0L)
  val mainLoadSeq: StateFlow<Long> = _mainLoadSeq.asStateFlow()

  private val _surfMainLoadSeq = MutableStateFlow(0L)
  val surfMainLoadSeq: StateFlow<Long> = _surfMainLoadSeq.asStateFlow()

  private val _mainCommitSeq = MutableStateFlow(0L)
  val mainCommitSeq: StateFlow<Long> = _mainCommitSeq.asStateFlow()

  private val _surfMainCommitSeq = MutableStateFlow(0L)
  val surfMainCommitSeq: StateFlow<Long> = _surfMainCommitSeq.asStateFlow()

  fun setActiveLiveWebTab(tabIndex: Int) {
    val safeTab = tabIndex.coerceIn(0, 3)
    _activeLiveWebTab.value = safeTab
    if (Looper.myLooper() == Looper.getMainLooper()) {
      applyActiveTabOrderOnMain(safeTab)
    } else {
      mainHandler.post { applyActiveTabOrderOnMain(safeTab) }
    }
  }

  private fun applyActiveTabOrderOnMain(safeActive: Int) {
    val container = _persistentWebContainer ?: return
    val activeWebView = webViewForTab(safeActive)
    val slots = listOf(_mainWebView, _viewerWebView, _surfMainWebView, _surfViewerWebView)
    slots.forEachIndexed { idx, wv ->
      if (wv == null) return@forEachIndexed
      val isActive = idx == safeActive
      wv.visibility = View.VISIBLE
      wv.alpha = if (isActive) 1f else 0f
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
        wv.translationZ = if (isActive) 1f else 0f
      }
      wv.isFocusable = isActive
      wv.isFocusableInTouchMode = isActive
      if (!isActive && wv.hasFocus()) {
        wv.clearFocus()
      }
    }
    if (activeWebView.parent === container) {
      if (container.childCount == 0 || container.getChildAt(container.childCount - 1) !== activeWebView) {
        container.bringChildToFront(activeWebView)
        container.requestLayout()
      }
      activeWebView.requestFocus()
      activeWebView.invalidate()
      container.invalidate()
    }
  }

  @Volatile var lastMainError: String? = null
  @Volatile var lastViewerError: String? = null
  @Volatile var lastSurfMainError: String? = null
  @Volatile var lastSurfViewerError: String? = null
  @Volatile private var currentUaMode: UserAgentMode = UserAgentMode.MOBILE_ANDROID
  @Volatile private var lastMainRecoveryMs: Long = 0L
  @Volatile private var lastViewerRecoveryMs: Long = 0L
  @Volatile private var lastSurfMainRecoveryMs: Long = 0L
  @Volatile private var lastSurfViewerRecoveryMs: Long = 0L
  private val mainHandler = Handler(Looper.getMainLooper())

  private var onViewerOpenedCallback: (() -> Unit)? = null
  private var onViewerClosedCallback: (() -> Unit)? = null
  private var onSurfViewerOpenedCallback: (() -> Unit)? = null
  private var onSurfReturnToMainCallback: (() -> Unit)? = null
  private var pendingCaptureView: WebView? = null
  @Volatile private var keepBackgroundExecutionAlive: Boolean = false
  @Volatile private var appInBackground: Boolean = false
  @Volatile private var isMainTabFakeHidden: Boolean = false
  @Volatile private var isSurfMainTabFakeHidden: Boolean = false
  @Volatile private var lastRoutedSurfUrl: String = ""
  @Volatile private var lastRoutedSurfMs: Long = 0L
  @Volatile var isYouTubeWatchActive: Boolean = false
    private set

  fun setYouTubeWatchActive(active: Boolean) {
    isYouTubeWatchActive = active
  }

  private var _persistentWebContainer: FrameLayout? = null
  val persistentWebContainer: FrameLayout
    get() {
      val existing = _persistentWebContainer
      if (existing != null) return existing
      val created = FrameLayout(appContext).apply { setBackgroundColor(Color.WHITE) }
      _persistentWebContainer = created
      return created
    }

  @Volatile private var activeUiHostFrame: FrameLayout? = null
  @Volatile private var activeOverlayWrapper: FrameLayout? = null

  private inner class BackgroundSafeWebView(
    context: Context,
    private val keepVisibleInBackground: () -> Boolean,
    private val allowForceWindowFocus: () -> Boolean = { true },
  ) : WebView(context) {
    override fun onWindowVisibilityChanged(visibility: Int) {
      val effective = if (keepVisibleInBackground()) View.VISIBLE else visibility
      super.onWindowVisibilityChanged(effective)
    }

    override fun dispatchWindowVisibilityChanged(visibility: Int) {
      val effective = if (keepVisibleInBackground()) View.VISIBLE else visibility
      super.dispatchWindowVisibilityChanged(effective)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
      val effective = if (keepVisibleInBackground()) View.VISIBLE else visibility
      super.onVisibilityChanged(changedView, effective)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
      val effective = if (keepVisibleInBackground() && allowForceWindowFocus()) true else hasWindowFocus
      super.onWindowFocusChanged(effective)
    }

    override fun onAttachedToWindow() {
      super.onAttachedToWindow()
      if (keepVisibleInBackground()) {
        forceVisibleKeepAlive()
      }
    }

    fun forceVisibleKeepAlive() {
      super.dispatchWindowVisibilityChanged(View.VISIBLE)
      super.onWindowVisibilityChanged(View.VISIBLE)
      super.onVisibilityChanged(this, View.VISIBLE)
      if (allowForceWindowFocus()) {
        super.onWindowFocusChanged(true)
      }
    }
  }

  fun setOnViewerOpenedListener(listener: () -> Unit) {
    onViewerOpenedCallback = listener
  }

  fun setOnViewerClosedListener(listener: () -> Unit) {
    onViewerClosedCallback = listener
  }

  fun setOnSurfViewerOpenedListener(listener: () -> Unit) {
    onSurfViewerOpenedCallback = listener
  }

  fun setOnSurfReturnToMainListener(listener: () -> Unit) {
    onSurfReturnToMainCallback = listener
  }

  fun notifySurfReturnToMain() {
    mainHandler.post { onSurfReturnToMainCallback?.invoke() }
  }

  fun returnFromViewerToMain(isSurf: Boolean) {
    if (isSurf) {
      if (_activeLiveWebTab.value == 3) {
        setActiveLiveWebTab(2)
      }
      setSurfMainTabFocused(true)
      notifySurfReturnToMain()
    } else {
      if (_activeLiveWebTab.value == 1) {
        setActiveLiveWebTab(0)
      }
      setMainTabFocused(true)
    }
  }

  fun setBackgroundKeepAlive(enabled: Boolean) {
    keepBackgroundExecutionAlive = enabled
    if (enabled) {
      ensureActiveTimers()
    }
    applyLowRamProfileToAllWebViews()
  }

  fun setAppInBackground(inBackground: Boolean) {
    appInBackground = inBackground
    applyLowRamProfileToAllWebViews()
  }

  private fun isAuthOrCaptchaUrl(url: String): Boolean {
    if (url.isBlank()) return false
    val lower = url.lowercase()
    return lower.contains("/login") ||
      lower.contains("accounts.google.com") ||
      lower.contains("signin") ||
      lower.contains("captcha") ||
      lower.contains("recaptcha") ||
      lower.contains("hcaptcha") ||
      lower.contains("turnstile") ||
      lower.contains("challenge") ||
      lower.contains("cf_chl")
  }

  private fun shouldUseLowRamProfile(): Boolean {
    if (!keepBackgroundExecutionAlive || !appInBackground) return false
    if (captchaAlertManager.state.value.isActive) return false
    if (
      isAuthOrCaptchaUrl(_mainUrl.value) ||
        isAuthOrCaptchaUrl(_viewerUrl.value) ||
        isAuthOrCaptchaUrl(_surfMainUrl.value) ||
        isAuthOrCaptchaUrl(_surfViewerUrl.value)
    ) {
      return false
    }
    return true
  }

  private fun isBlockedHeavyMediaUrl(url: String): Boolean {
    val clean = url.substringBefore('?').substringBefore('#').lowercase()
    if (clean.contains("captcha") || clean.contains("recaptcha") || clean.contains("hcaptcha") ||
      clean.contains("turnstile") || clean.contains("challenge") || clean.contains("verify")
    ) {
      return false
    }
    return clean.endsWith(".mp4") ||
      clean.endsWith(".jpg") ||
      clean.endsWith(".jpeg") ||
      clean.endsWith(".png") ||
      clean.endsWith(".webp") ||
      clean.endsWith(".woff2")
  }

  private fun applyLowRamProfileToView(webView: WebView, isMain: Boolean, lowRam: Boolean) {
    runCatching {
      if (isMain) {
        webView.settings.loadsImagesAutomatically = true
        webView.settings.blockNetworkImage = false
        webView.settings.cacheMode = WebSettings.LOAD_DEFAULT
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
      } else {
        webView.settings.loadsImagesAutomatically = !lowRam
        webView.settings.blockNetworkImage = lowRam
        webView.settings.cacheMode = WebSettings.LOAD_DEFAULT
        webView.setLayerType(if (lowRam) View.LAYER_TYPE_NONE else View.LAYER_TYPE_HARDWARE, null)
      }
    }
  }

  private fun applyLowRamProfileToAllWebViews() {
    val applyBlock: () -> Unit = {
      val lowRam = shouldUseLowRamProfile()
      _mainWebView?.let { applyLowRamProfileToView(it, isMain = true, lowRam = false) }
      _surfMainWebView?.let { applyLowRamProfileToView(it, isMain = true, lowRam = false) }
      _viewerWebView?.let { applyLowRamProfileToView(it, isMain = false, lowRam = lowRam) }
      _surfViewerWebView?.let { applyLowRamProfileToView(it, isMain = false, lowRam = lowRam) }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      applyBlock()
    } else {
      mainHandler.post(applyBlock)
    }
  }

  init {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      initWebViewsOnMain()
    } else {
      mainHandler.post { initWebViewsOnMain() }
    }
  }

  private fun initWebViewsOnMain() {
    runCatching {
      if (_mainWebView == null) {
        val wv = BackgroundSafeWebView(mainContextWrapper, { keepBackgroundExecutionAlive }, { !isMainTabFakeHidden })
        configureWebView(wv, isMain = true, isSurf = false)
        ensureOffscreenLayout(wv)
        if (keepBackgroundExecutionAlive) wv.forceVisibleKeepAlive()
        wv.loadUrl("https://aviso.bz/tasks-youtube")
        _mainWebView = wv
      }
      if (_viewerWebView == null) {
        val wv = BackgroundSafeWebView(viewerContextWrapper, { keepBackgroundExecutionAlive })
        configureWebView(wv, isMain = false, isSurf = false)
        ensureOffscreenLayout(wv)
        if (keepBackgroundExecutionAlive) wv.forceVisibleKeepAlive()
        _viewerWebView = wv
      }
      if (_surfMainWebView == null) {
        val wv = BackgroundSafeWebView(surfMainContextWrapper, { keepBackgroundExecutionAlive }, { !isSurfMainTabFakeHidden })
        configureWebView(wv, isMain = true, isSurf = true)
        ensureOffscreenLayout(wv)
        if (keepBackgroundExecutionAlive) wv.forceVisibleKeepAlive()
        wv.loadUrl("https://aviso.bz/tasks-surf")
        _surfMainWebView = wv
      }
      if (_surfViewerWebView == null) {
        val wv = BackgroundSafeWebView(surfViewerContextWrapper, { keepBackgroundExecutionAlive })
        configureWebView(wv, isMain = false, isSurf = true)
        ensureOffscreenLayout(wv)
        if (keepBackgroundExecutionAlive) wv.forceVisibleKeepAlive()
        _surfViewerWebView = wv
      }
    }.onFailure { e ->
      onLog(LogLevel.WARN, "WebView initialization deferred: ${e.message}")
    }
  }

  @SuppressLint("SetJavaScriptEnabled", "RestrictedApi")
  private fun configureWebView(webView: WebView, isMain: Boolean, isSurf: Boolean) {
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)

    webView.isFocusable = true
    webView.isFocusableInTouchMode = true
    webView.setBackgroundColor(Color.WHITE)
    val lowRam = !isMain && shouldUseLowRamProfile()
    webView.setLayerType(if (lowRam) View.LAYER_TYPE_NONE else View.LAYER_TYPE_HARDWARE, null)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      runCatching {
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
      }
    }

    webView.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      databaseEnabled = true
      mediaPlaybackRequiresUserGesture = false
      javaScriptCanOpenWindowsAutomatically = true
      setSupportMultipleWindows(true)
      loadWithOverviewMode = true
      useWideViewPort = true
      builtInZoomControls = true
      displayZoomControls = false
      setSupportZoom(true)
      mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
      cacheMode = WebSettings.LOAD_DEFAULT
      loadsImagesAutomatically = !lowRam
      blockNetworkImage = lowRam
      userAgentString = currentUaMode.userAgent
    }

    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
      runCatching {
        WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, false)
      }
    } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
      @Suppress("DEPRECATION")
      runCatching {
        WebSettingsCompat.setForceDark(webView.settings, WebSettingsCompat.FORCE_DARK_OFF)
      }
    }

    if (WebViewFeature.isFeatureSupported(WebViewFeature.OFF_SCREEN_PRERASTER)) {
      runCatching {
        WebSettingsCompat.setOffscreenPreRaster(webView.settings, true)
      }
    }

    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
      runCatching {
        WebSettingsCompat.setRequestedWithHeaderOriginAllowList(webView.settings, emptySet())
      }
    }

    webView.webViewClient = createSafeWebViewClient(isMain = isMain, isSurf = isSurf)
    webView.webChromeClient = createPopupRoutingChromeClient(isMain = isMain, isSurf = isSurf)
  }

  private fun createSafeWebViewClient(isMain: Boolean, isSurf: Boolean): WebViewClient {
    return object : WebViewClient() {
      override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
      ): WebResourceResponse? {
        val url = request?.url?.toString().orEmpty()
        if (url.startsWith("http", ignoreCase = true) && proxyManager.isLeakProtectionBlocking()) {
          return WebResourceResponse(
            "text/plain",
            "utf-8",
            503,
            "Proxy Fail-Closed Active",
            emptyMap(),
            ByteArrayInputStream("Proxy blocked to prevent IP leak".toByteArray()),
          )
        }
        // In background automation mode (not login/captcha), block heavy media on viewerWebView to keep RAM low
        // Never block any aviso.bz requests or main/surfMain tabs
        if (!isMain && !isSurf && !isAvisoHost(url) && shouldUseLowRamProfile() && isBlockedHeavyMediaUrl(url)) {
          return WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "Blocked Background Media",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0)),
          )
        }
        return super.shouldInterceptRequest(view, request)
      }

      override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
      ): Boolean {
        val url = request?.url?.toString().orEmpty()
        return handleSafeNavigation(view, url, isMain = isMain, isSurf = isSurf)
      }

      @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
      override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
        return handleSafeNavigation(view, url.orEmpty(), isMain = isMain, isSurf = isSurf)
      }

      override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        val safeUrl = url.orEmpty()
        if (safeUrl.startsWith("http", ignoreCase = true) && view != null) {
          if (!isMain) {
            runCatching { view.evaluateJavascript(VISIBILITY_KEEP_ALIVE_JS, null) }
          }
        }
        val tabIdx = tabIndexFor(isMain = isMain, isSurf = isSurf)
        val tabLbl = tabLabelFor(isMain = isMain, isSurf = isSurf)
        if (safeUrl == "about:blank" || safeUrl.isBlank()) {
          captchaAlertManager.clearTab(tabIdx)
        } else {
          detectChallengeUrl(safeUrl)?.let { challengeType ->
            captchaAlertManager.notifyChallengeDetected(tabIdx, tabLbl, challengeType)
          }
        }
        when {
          !isSurf && isMain -> {
            _mainUrl.value = safeUrl
            lastMainError = null
          }
          !isSurf && !isMain -> {
            _viewerUrl.value = safeUrl
            lastViewerError = null
            if (safeUrl != "about:blank" && safeUrl.isNotBlank()) {
              _viewerOpenedTimestamp.value = System.currentTimeMillis()
            }
          }
          isSurf && isMain -> {
            _surfMainUrl.value = safeUrl
            lastSurfMainError = null
          }
          else -> {
            _surfViewerUrl.value = safeUrl
            lastSurfViewerError = null
            if (safeUrl != "about:blank" && safeUrl.isNotBlank()) {
              _surfViewerOpenedTimestamp.value = System.currentTimeMillis()
            }
          }
        }
      }

      override fun onPageCommitVisible(view: WebView?, url: String?) {
        super.onPageCommitVisible(view, url)
        val safeUrl = url.orEmpty()
        when {
          !isSurf && isMain -> {
            if (safeUrl.isNotBlank()) _mainUrl.value = safeUrl
            _mainCommitSeq.value = _mainCommitSeq.value + 1L
          }
          isSurf && isMain -> {
            if (safeUrl.isNotBlank()) _surfMainUrl.value = safeUrl
            _surfMainCommitSeq.value = _surfMainCommitSeq.value + 1L
          }
        }
      }

      override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        val safeUrl = url.orEmpty()
        when {
          !isSurf && isMain -> {
            _mainUrl.value = safeUrl
            _mainLoadSeq.value = _mainLoadSeq.value + 1L
          }
          !isSurf && !isMain -> _viewerUrl.value = safeUrl
          isSurf && isMain -> {
            _surfMainUrl.value = safeUrl
            _surfMainLoadSeq.value = _surfMainLoadSeq.value + 1L
          }
          else -> _surfViewerUrl.value = safeUrl
        }
        runCatching { CookieManager.getInstance().flush() }
        if (safeUrl.startsWith("http", ignoreCase = true) && view != null) {
          if (keepBackgroundExecutionAlive && !isMain) {
            runCatching { view.evaluateJavascript(VISIBILITY_KEEP_ALIVE_JS, null) }
          }
          val tabIdx = tabIndexFor(isMain = isMain, isSurf = isSurf)
          val label = tabLabelFor(isMain = isMain, isSurf = isSurf)
          runCatching {
            view.evaluateJavascript(CaptchaAlertManager.buildDetectCaptchaJs(label)) { raw ->
              captchaAlertManager.handleDetectionResult(tabIdx, label, decodeJsEvalResult(raw))
              applyLowRamProfileToAllWebViews()
            }
          }
        }
        applyLowRamProfileToAllWebViews()
      }

      override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?,
      ) {
        super.onReceivedHttpError(view, request, errorResponse)
        if (request?.isForMainFrame == true && errorResponse != null) {
          val code = errorResponse.statusCode
          val reqUrl = request.url?.toString().orEmpty()
          val challengeFromUrl = detectChallengeUrl(reqUrl)
          val isCfHeader =
            errorResponse.responseHeaders?.keys?.any {
              it.equals("cf-mitigated", ignoreCase = true) ||
                it.equals("cf-chl-bypass", ignoreCase = true)
            } == true
          if (challengeFromUrl != null || (code in listOf(403, 429) && isCfHeader)) {
            val tabIdx = tabIndexFor(isMain = isMain, isSurf = isSurf)
            val tabLbl = tabLabelFor(isMain = isMain, isSurf = isSurf)
            captchaAlertManager.notifyChallengeDetected(
              tabIdx,
              tabLbl,
              challengeFromUrl ?: "Cloudflare HTTP $code Challenge",
            )
          }
          if (isSurf && !isMain && code >= 400) {
            lastSurfViewerError = "HTTP $code"
            onLog(LogLevel.SURF_WARN, "Surf Viewer HTTP $code on ${reqUrl.take(80)}")
          }
        }
      }

      override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
      ) {
        super.onReceivedError(view, request, error)
        if (request?.isForMainFrame == true) {
          val desc = error?.description?.toString() ?: "Network error"
          when {
            !isSurf && isMain -> lastMainError = desc
            !isSurf && !isMain -> {
              lastViewerError = desc
              onLog(LogLevel.WARN, "Tab 2 load warning: $desc")
            }
            isSurf && isMain -> lastSurfMainError = desc
            else -> {
              lastSurfViewerError = desc
              onLog(LogLevel.SURF_WARN, "Surf Viewer load warning: $desc")
            }
          }
        }
      }

      override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?,
      ) {
        if (!isMain) {
          val code = error?.primaryError ?: -1
          if (isSurf) {
            lastSurfViewerError = "SSL warning ($code)"
            onLog(LogLevel.SURF_WARN, "Surf Viewer SSL warning ($code) -> cancelling unsafe load cleanly")
          } else {
            lastViewerError = "SSL warning ($code)"
            onLog(LogLevel.WARN, "Tab 2 SSL warning ($code) -> cancelling unsafe load cleanly")
          }
          handler?.cancel()
          return
        }
        super.onReceivedSslError(view, handler, error)
      }

      override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?,
      ): Boolean {
        val crashed =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) detail?.didCrash() == true else false
        val tabName =
          when {
            !isSurf && isMain -> "Tab 1"
            !isSurf && !isMain -> "Tab 2"
            isSurf && isMain -> "Surf Main"
            else -> "Surf Viewer"
          }
        onLog(
          if (isSurf) LogLevel.SURF_WARN else LogLevel.WARN,
          "WebView $tabName renderer stopped (didCrash=$crashed) -> recovering seamlessly",
        )
        recoverWebView(isMain = isMain, isSurf = isSurf, oldView = view)
        return true
      }
    }
  }

  private fun recoverWebView(isMain: Boolean, isSurf: Boolean, oldView: WebView?) {
    val now = System.currentTimeMillis()
    val last =
      when {
        !isSurf && isMain -> lastMainRecoveryMs
        !isSurf && !isMain -> lastViewerRecoveryMs
        isSurf && isMain -> lastSurfMainRecoveryMs
        else -> lastSurfViewerRecoveryMs
      }
    val isThrottled = now - last < 3_000L
    if (!isThrottled) {
      when {
        !isSurf && isMain -> lastMainRecoveryMs = now
        !isSurf && !isMain -> lastViewerRecoveryMs = now
        isSurf && isMain -> lastSurfMainRecoveryMs = now
        else -> lastSurfViewerRecoveryMs = now
      }
    }
    val recreateDelayMs = if (isThrottled) 3_000L else 350L

    val target =
      oldView
        ?: when {
          !isSurf && isMain -> mainWebView
          !isSurf && !isMain -> viewerWebView
          isSurf && isMain -> surfMainWebView
          else -> surfViewerWebView
        }
    val parentContainer = (target.parent as? ViewGroup) ?: _persistentWebContainer
    val wrapper =
      when {
        !isSurf && isMain -> mainContextWrapper
        !isSurf && !isMain -> viewerContextWrapper
        isSurf && isMain -> surfMainContextWrapper
        else -> surfViewerContextWrapper
      }
    val resumeUrl =
      when {
        !isSurf && isMain -> "https://aviso.bz/tasks-youtube"
        isSurf && isMain ->
          _surfMainUrl.value.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: "https://aviso.bz/tasks-surf"
        else -> "about:blank"
      }

    runCatching {
      parentContainer?.removeView(target)
      target.stopLoading()
      target.destroy()
    }

    mainHandler.postDelayed(
      {
        runCatching {
          val replacement =
            when {
              !isSurf && isMain -> BackgroundSafeWebView(wrapper, { keepBackgroundExecutionAlive }, { !isMainTabFakeHidden })
              isSurf && isMain -> BackgroundSafeWebView(wrapper, { keepBackgroundExecutionAlive }, { !isSurfMainTabFakeHidden })
              else -> BackgroundSafeWebView(wrapper, { keepBackgroundExecutionAlive })
            }
          configureWebView(replacement, isMain = isMain, isSurf = isSurf)
          when {
            !isSurf && isMain -> mainWebView = replacement
            !isSurf && !isMain -> viewerWebView = replacement
            isSurf && isMain -> surfMainWebView = replacement
            else -> surfViewerWebView = replacement
          }

          if (!isSurf && _activeLiveWebTab.value <= 1) {
            _activeLiveWebTab.value = 0
            setMainTabFocused(true)
          } else if (isSurf && _activeLiveWebTab.value >= 2) {
            _activeLiveWebTab.value = 2
            setSurfMainTabFocused(true)
          }

          val activeTab = _activeLiveWebTab.value
          val targetTabIndex = tabIndexFor(isMain = isMain, isSurf = isSurf)
          if (parentContainer != null) {
            replacement.visibility = View.VISIBLE
            replacement.alpha = if (targetTabIndex == activeTab) 1f else 0f
            parentContainer.addView(
              replacement,
              FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              ),
            )
            val activeView = webViewForTab(activeTab)
            if (activeView.parent === parentContainer) {
              activeView.visibility = View.VISIBLE
              activeView.alpha = 1f
              parentContainer.bringChildToFront(activeView)
            }
          } else {
            ensureOffscreenLayout(replacement)
          }
          if (keepBackgroundExecutionAlive) {
            replacement.forceVisibleKeepAlive()
          }
          replacement.loadUrl(resumeUrl)
          if (!isSurf && !isMain) {
            runCatching {
              mainWebView.loadUrl("https://aviso.bz/tasks-youtube")
            }
          }
          if (!isMain) {
            if (isSurf) {
              _surfViewerVersion.value = _surfViewerVersion.value + 1
            } else {
              _viewerVersion.value = _viewerVersion.value + 1
            }
          }
          _webViewGeneration.value = _webViewGeneration.value + 1
        }
      },
      recreateDelayMs,
    )
  }

  private fun resolveExternalSchemeToWebUrl(url: String): String? {
    val trimmed = url.trim()
    val lower = trimmed.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) return trimmed

    if (lower.startsWith("intent://")) {
      val parsed = runCatching { Intent.parseUri(trimmed, Intent.URI_INTENT_SCHEME) }.getOrNull()
      val fallback = parsed?.getStringExtra("browser_fallback_url")
      if (!fallback.isNullOrBlank() && (fallback.startsWith("http://", true) || fallback.startsWith("https://", true))) {
        return fallback
      }
      val dataStr = parsed?.dataString
      if (!dataStr.isNullOrBlank()) {
        if (dataStr.startsWith("http://", true) || dataStr.startsWith("https://", true)) {
          return dataStr
        }
        resolveExternalSchemeToWebUrl(dataStr)?.let { return it }
      }
      val rawHostPath = trimmed.substringAfter("intent://").substringBefore("#Intent").trimStart('/')
      if (rawHostPath.isNotBlank()) {
        val candidate = "https://$rawHostPath"
        if (isYouTubeOrGoogleAuthUrl(candidate) || trimmed.contains("scheme=https", true)) {
          return candidate
        }
      }
      return null
    }

    if (lower.startsWith("vnd.youtube://") || lower.startsWith("vnd.youtube:") || lower.startsWith("youtube://")) {
      val stripped =
        trimmed
          .replaceFirst(Regex("^(?:vnd\\.youtube://|vnd\\.youtube:|youtube://)", RegexOption.IGNORE_CASE), "")
          .trimStart('/')
      if (stripped.isBlank()) return YOUTUBE_HOME_URL
      val sLower = stripped.lowercase()
      return when {
        sLower.startsWith("www.youtube.com") ||
          sLower.startsWith("m.youtube.com") ||
          sLower.startsWith("youtube.com") ||
          sLower.startsWith("youtu.be") -> "https://$stripped"
        sLower.startsWith("channel/") ||
          sLower.startsWith("c/") ||
          sLower.startsWith("user/") ||
          sLower.startsWith("@") ||
          sLower.startsWith("watch") ||
          sLower.startsWith("shorts/") ||
          sLower.startsWith("playlist") -> "https://m.youtube.com/$stripped"
        else -> "https://m.youtube.com/watch?v=$stripped"
      }
    }

    return null
  }

  private fun isYouTubeOrGoogleAuthUrl(url: String): Boolean {
    val host = runCatching { android.net.Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
    return host == "youtu.be" ||
      host.endsWith(".youtu.be") ||
      host == "youtube.com" ||
      host.endsWith(".youtube.com") ||
      host == "youtube-nocookie.com" ||
      host.endsWith(".youtube-nocookie.com") ||
      host == "accounts.google.com" ||
      host == "consent.google.com"
  }

  private fun isAvisoHost(url: String): Boolean {
    val host = runCatching { android.net.Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
    return host == "aviso.bz" || host.endsWith(".aviso.bz")
  }

  private fun isYouTubeAdRedirectUrl(url: String): Boolean {
    val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase().orEmpty()
    val path = uri.path?.lowercase().orEmpty()
    if (host == "googleadservices.com" ||
      host.endsWith(".googleadservices.com") ||
      host == "doubleclick.net" ||
      host.endsWith(".doubleclick.net") ||
      host == "googlesyndication.com" ||
      host.endsWith(".googlesyndication.com") ||
      host.startsWith("adservice.google.")
    ) {
      return true
    }
    if (isYouTubeOrGoogleAuthUrl(url) &&
      (path.startsWith("/redirect") ||
        path.startsWith("/pagead") ||
        path.startsWith("/aclk") ||
        path.startsWith("/pcs/click"))
    ) {
      return true
    }
    return false
  }

  private fun isAllowedOnSurfMain(url: String): Boolean {
    if (!isAvisoHost(url)) return false
    val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return false
    val path = uri.path?.lowercase().orEmpty()
    val fullLower = url.lowercase()
    // Strictly block surfing click/redirect/viewer endpoints from replacing Surf Main
    if (fullLower.contains("/ajax/earnings/ajax-ser") ||
      fullLower.contains("ajax-ser") ||
      path.contains("work-serf") ||
      path.contains("view-serf") ||
      path.startsWith("/go/") ||
      path == "/go" ||
      fullLower.contains("href.li")
    ) {
      return false
    }
    return path.contains("tasks-surf") ||
      path.contains("login") ||
      path.contains("signin") ||
      path.contains("auth") ||
      path.contains("cdn-cgi") ||
      path == "/" ||
      path.isEmpty() ||
      path == "/404"
  }

  private fun routeUrlToSurfViewer(targetUrl: String) {
    if (targetUrl.isBlank() || targetUrl == "about:blank") return
    val resolvedUrl = resolveExternalSchemeToWebUrl(targetUrl) ?: targetUrl
    if (isYouTubeWatchActive && isYouTubeOrGoogleAuthUrl(resolvedUrl)) {
      onLog(LogLevel.SURF_WARN, "Blocked YouTube URL in Surf Viewer while Watch Video is active: ${resolvedUrl.take(80)}")
      return
    }
    if (proxyManager.isLeakProtectionBlocking()) {
      onLog(LogLevel.PROXY, "Blocked Surf Viewer navigation to prevent IP leak: $resolvedUrl")
      return
    }
    val now = System.currentTimeMillis()
    if (resolvedUrl == lastRoutedSurfUrl && now - lastRoutedSurfMs < 1_200L) {
      return
    }
    lastRoutedSurfUrl = resolvedUrl
    lastRoutedSurfMs = now

    val viewer = surfViewerWebView
    captchaAlertManager.clearTab(3)
    _surfViewerOpenedTimestamp.value = now
    val referer = _surfMainUrl.value
    val headers =
      if (referer.startsWith("http", ignoreCase = true)) {
        mapOf("Referer" to referer)
      } else {
        emptyMap()
      }
    viewer.post {
      viewer.stopLoading()
      if (headers.isNotEmpty()) {
        viewer.loadUrl(resolvedUrl, headers)
      } else {
        viewer.loadUrl(resolvedUrl)
      }
      onSurfViewerOpenedCallback?.invoke()
    }
    onLog(LogLevel.SURF, "Surf Main link routed to Surf Viewer")
  }

  /**
   * Prevents WebView from ever launching external apps (YouTube app, Chrome, intent://, vnd.youtube://)
   * which would kick the user out of the app or lose the logged-in YouTube account session.
   */
  private fun handleSafeNavigation(
    view: WebView?,
    url: String,
    isMain: Boolean = false,
    isSurf: Boolean = false,
  ): Boolean {
    if (url.isBlank()) return true

    val lower = url.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) {
      if (proxyManager.isLeakProtectionBlocking()) {
        onLog(LogLevel.PROXY, "Blocked navigation to prevent IP leak: $url")
        return true
      }
      if (isSurf && isYouTubeWatchActive && isYouTubeOrGoogleAuthUrl(url)) {
        onLog(LogLevel.SURF_WARN, "Blocked YouTube navigation in Surf while Watch Video is active: ${url.take(80)}")
        return true
      }
      if (!isMain && !isSurf && isYouTubeWatchActive) {
        val viewerAlreadyOnYt = isYouTubeOrGoogleAuthUrl(_viewerUrl.value)
        val isAdClickthrough = isYouTubeAdRedirectUrl(url)
        val leavesYouTubeToExternal = viewerAlreadyOnYt && !isYouTubeOrGoogleAuthUrl(url) && !isAvisoHost(url)
        if (isAdClickthrough || leavesYouTubeToExternal) {
          onLog(LogLevel.WARN, "[YT ISOLATION] Blocked advertiser/external link in Viewer: ${url.take(80)}")
          return true
        }
      }
      // Lock surfMainWebView strictly to aviso.bz/tasks-surf (plus login/auth):
      // route any external/advertiser/ajax-ser redirect cleanly to surfViewerWebView!
      if (isSurf && isMain && !isAllowedOnSurfMain(url)) {
        routeUrlToSurfViewer(url)
        return true
      }
      // Keep all HTTP/HTTPS traffic inside this WebView (never hand off to OS/YouTube app)
      return false
    }

    if (
      lower == "about:blank" ||
        lower.startsWith("data:") ||
        lower.startsWith("blob:") ||
        lower.startsWith("javascript:")
    ) {
      return false
    }

    val resolvedWebUrl =
      if (!isSurf) resolveExternalSchemeToWebUrl(url) else null
    if (!resolvedWebUrl.isNullOrBlank()) {
      if (!proxyManager.isLeakProtectionBlocking()) {
        view?.loadUrl(resolvedWebUrl)
      }
      return true
    }

    // Strictly block non-HTTP external schemes (intent://, market://, tg://, whatsapp://, etc.)
    // so WebView never leaves HTTP/HTTPS or turns into a white ERR_UNKNOWN_URL_SCHEME page.
    onLog(if (isSurf) LogLevel.SURF_WARN else LogLevel.WARN, "Blocked external app scheme: ${url.take(80)}")
    return true
  }

  private fun createPopupRoutingChromeClient(isMain: Boolean, isSurf: Boolean): WebChromeClient {
    return object : WebChromeClient() {
      override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
      ): Boolean {
        // Block popups inside Surf Viewer (e.g. third-party advertiser ad loops).
        // Inside Tab 2: Viewer (!isMain && !isSurf), allow only YouTube / Google Auth / aviso.bz redirect links.
        if (!isMain && isSurf) return false

        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false

        if (isSurf) {
          if (proxyManager.isLeakProtectionBlocking()) {
            onLog(LogLevel.PROXY, "Blocked Surf Viewer popup to prevent IP leak")
            return false
          }
          // Hand the WebViewTransport directly to a fresh Surf Viewer WebView so
          // window.opener, Referer, POST bodies, redirects, and one-time tokens stay intact.
          val oldViewer = _surfViewerWebView
          val parentContainer = (oldViewer?.parent as? ViewGroup) ?: _persistentWebContainer
          val newViewer = BackgroundSafeWebView(surfViewerContextWrapper, { keepBackgroundExecutionAlive })
          configureWebView(newViewer, isMain = false, isSurf = true)
          view?.settings?.userAgentString?.let { newViewer.settings.userAgentString = it }
          CookieManager.getInstance().setAcceptThirdPartyCookies(newViewer, true)
          CookieManager.getInstance().flush()

          _surfViewerWebView = newViewer
          lastSurfViewerError = null
          lastRoutedSurfUrl = ""
          _surfViewerUrl.value = "about:blank"
          captchaAlertManager.clearTab(3)
          _surfViewerOpenedTimestamp.value = System.currentTimeMillis()

          if (parentContainer != null) {
            parentContainer.removeView(oldViewer)
            val activeTab = _activeLiveWebTab.value
            newViewer.visibility = View.VISIBLE
            newViewer.alpha = if (activeTab == 3) 1f else 0f
            parentContainer.addView(
              newViewer,
              FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              ),
            )
            applyActiveTabOrderOnMain(activeTab)
          } else {
            ensureOffscreenLayout(newViewer)
          }
          _surfViewerVersion.value = _surfViewerVersion.value + 1
          _webViewGeneration.value = _webViewGeneration.value + 1
          if (keepBackgroundExecutionAlive) {
            newViewer.forceVisibleKeepAlive()
          }

          oldViewer?.let { old ->
            mainHandler.post {
              runCatching {
                old.stopLoading()
                old.destroy()
              }
            }
          }

          onSurfViewerOpenedCallback?.invoke()
          onLog(LogLevel.SURF, "Surf Main link opened in Surf Viewer")
          transport.webView = newViewer
          resultMsg.sendToTarget()
          return true
        }

        if (isMain) {
          if (proxyManager.isLeakProtectionBlocking()) {
            onLog(LogLevel.PROXY, "Blocked Tab 2 popup to prevent IP leak")
            return false
          }
          // Hand the WebViewTransport directly to a fresh Tab 2 Viewer WebView so
          // window.opener, Referer, POST bodies, redirects, and autoplay work even with screen off.
          val oldViewer = _viewerWebView
          val parentContainer = (oldViewer?.parent as? ViewGroup) ?: _persistentWebContainer
          val newViewer = BackgroundSafeWebView(viewerContextWrapper, { keepBackgroundExecutionAlive })
          configureWebView(newViewer, isMain = false, isSurf = false)
          view?.settings?.userAgentString?.let { newViewer.settings.userAgentString = it }
          CookieManager.getInstance().setAcceptThirdPartyCookies(newViewer, true)
          CookieManager.getInstance().flush()

          _viewerWebView = newViewer
          lastViewerError = null
          _viewerUrl.value = "about:blank"
          captchaAlertManager.clearTab(1)
          _viewerOpenedTimestamp.value = System.currentTimeMillis()

          if (parentContainer != null) {
            parentContainer.removeView(oldViewer)
            val activeTab = _activeLiveWebTab.value
            newViewer.visibility = View.VISIBLE
            newViewer.alpha = if (activeTab == 1) 1f else 0f
            parentContainer.addView(
              newViewer,
              FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              ),
            )
            applyActiveTabOrderOnMain(activeTab)
          } else {
            ensureOffscreenLayout(newViewer)
          }
          _viewerVersion.value = _viewerVersion.value + 1
          _webViewGeneration.value = _webViewGeneration.value + 1
          if (keepBackgroundExecutionAlive) {
            newViewer.forceVisibleKeepAlive()
          }

          oldViewer?.let { old ->
            mainHandler.post {
              runCatching {
                old.stopLoading()
                old.destroy()
              }
            }
          }

          onViewerOpenedCallback?.invoke()
          onLog(LogLevel.INFO, "[YT DEBUG] onCreateWindow fired -> fresh WebView attached")
          transport.webView = newViewer
          resultMsg.sendToTarget()
          return true
        }

        if (!isMain && !isSurf) {
          if (_activeLiveWebTab.value != 1 || _viewerUrl.value == "about:blank") {
            return false
          }
          if (isYouTubeWatchActive && isYouTubeOrGoogleAuthUrl(_viewerUrl.value)) {
            onLog(LogLevel.WARN, "[YT ISOLATION] Blocked popup in Viewer while watching YouTube video")
            return false
          }
          if (proxyManager.isLeakProtectionBlocking()) {
            onLog(LogLevel.PROXY, "Blocked Tab 2 popup to prevent IP leak")
            return false
          }
          val oldViewer = _viewerWebView
          val parentContainer = (oldViewer?.parent as? ViewGroup) ?: _persistentWebContainer
          val newViewer = BackgroundSafeWebView(viewerContextWrapper, { keepBackgroundExecutionAlive })
          configureWebView(newViewer, isMain = false, isSurf = false)
          view?.settings?.userAgentString?.let { newViewer.settings.userAgentString = it }

          _viewerWebView = newViewer
          lastViewerError = null
          _viewerUrl.value = "about:blank"
          captchaAlertManager.clearTab(1)
          _viewerOpenedTimestamp.value = System.currentTimeMillis()

          if (parentContainer != null) {
            parentContainer.removeView(oldViewer)
            val activeTab = _activeLiveWebTab.value
            newViewer.visibility = View.VISIBLE
            newViewer.alpha = if (activeTab == 1) 1f else 0f
            parentContainer.addView(
              newViewer,
              FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              ),
            )
            applyActiveTabOrderOnMain(activeTab)
          } else {
            ensureOffscreenLayout(newViewer)
          }
          _viewerVersion.value = _viewerVersion.value + 1
          _webViewGeneration.value = _webViewGeneration.value + 1
          if (keepBackgroundExecutionAlive) {
            newViewer.forceVisibleKeepAlive()
          }

          oldViewer?.let { old ->
            mainHandler.post {
              runCatching {
                old.stopLoading()
                old.destroy()
              }
            }
          }

          onLog(LogLevel.STATE, "Tab 2 link opened inside Viewer")
          transport.webView = newViewer
          resultMsg.sendToTarget()
          return true
        }

        return false
      }

      override fun onCloseWindow(window: WebView?) {
        super.onCloseWindow(window)
        if (!isMain) {
          if (isSurf) {
            runCatching {
              _surfViewerUrl.value = "about:blank"
              lastRoutedSurfUrl = ""
              window?.loadUrl("about:blank")
            }
            returnFromViewerToMain(isSurf = true)
          } else {
            runCatching {
              _viewerUrl.value = "about:blank"
              window?.loadUrl("about:blank")
            }
            returnFromViewerToMain(isSurf = false)
            onViewerClosedCallback?.invoke()
          }
        }
      }
    }
  }

  private fun ensureOffscreenLayout(webView: WebView) {
    if (webView.parent == null && (webView.width == 0 || webView.height == 0)) {
      val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
      val heightSpec = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
      webView.measure(widthSpec, heightSpec)
      webView.layout(0, 0, 1080, 1920)
    }
  }

  private fun webViewForTab(tabIndex: Int): WebView =
    when (tabIndex) {
      0 -> mainWebView
      1 -> viewerWebView
      2 -> surfMainWebView
      else -> surfViewerWebView
    }

  private fun wrapperForTab(tabIndex: Int): MutableContextWrapper =
    when (tabIndex) {
      0 -> mainContextWrapper
      1 -> viewerContextWrapper
      2 -> surfMainContextWrapper
      else -> surfViewerContextWrapper
    }

  fun setUserAgent(mode: UserAgentMode) {
    currentUaMode = mode
    mainHandler.post {
      _mainWebView?.settings?.userAgentString = mode.userAgent
      _viewerWebView?.settings?.userAgentString = mode.userAgent
      _surfMainWebView?.settings?.userAgentString = mode.userAgent
      _surfViewerWebView?.settings?.userAgentString = mode.userAgent
    }
  }

  private fun ensureAllWebViewsMountedIn(
    container: FrameLayout,
    activeTab: Int,
    uiContext: Context,
  ) {
    val safeActive = activeTab.coerceIn(0, 3)
    val expectedViews = setOfNotNull(_mainWebView, _viewerWebView, _surfMainWebView, _surfViewerWebView)
    for (i in container.childCount - 1 downTo 0) {
      val child = container.getChildAt(i)
      if (child is WebView && child !in expectedViews) {
        container.removeViewAt(i)
      }
    }
    for (idx in 0..3) {
      if (idx == 1 && _viewerWebView == null && safeActive != 1) continue
      if (idx == 3 && _surfViewerWebView == null && safeActive != 3) continue
      val webView = webViewForTab(idx)
      val wrapper = wrapperForTab(idx)
      wrapper.baseContext = uiContext
      if (webView.parent !== container) {
        runCatching { (webView.parent as? ViewGroup)?.removeView(webView) }
        container.addView(
          webView,
          FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          ),
        )
      }
    }
    applyActiveTabOrderOnMain(safeActive)
  }

  fun syncPersistentContainer(activeTab: Int, container: FrameLayout, uiContext: Context) {
    activeUiHostFrame = container
    val hostContainer = persistentWebContainer
    ensureAllWebViewsMountedIn(hostContainer, activeTab, uiContext)
    if (hostContainer.parent !== container) {
      if (hostContainer.parent === activeOverlayWrapper) {
        activeOverlayWrapper = null
      }
      runCatching { (hostContainer.parent as? ViewGroup)?.removeView(hostContainer) }
      container.addView(
        hostContainer,
        FrameLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        ),
      )
    }
    ensureActiveTimers()
  }

  fun detachPersistentContainer(container: FrameLayout) {
    if (activeUiHostFrame === container) {
      activeUiHostFrame = null
    }
    val hostContainer = _persistentWebContainer
    if (hostContainer != null && hostContainer.parent === container) {
      runCatching { container.removeView(hostContainer) }
    }
    if (activeOverlayWrapper == null) {
      for (idx in 0..3) {
        val webView = webViewForTab(idx)
        val wrapper = wrapperForTab(idx)
        wrapper.baseContext = appContext
        webView.visibility = View.VISIBLE
        ensureOffscreenLayout(webView)
      }
    }
    // CRITICAL: NEVER call webView.onPause() or webView.pauseTimers()
    resumeTimersOnly()
  }

  fun isUiHostAttached(): Boolean = activeUiHostFrame?.isAttachedToWindow == true

  fun attachContainerToServiceOverlay(
    overlayWrapper: FrameLayout,
    screenWidthPx: Int,
    screenHeightPx: Int,
  ) {
    activeOverlayWrapper = overlayWrapper
    val hostContainer = persistentWebContainer
    ensureAllWebViewsMountedIn(hostContainer, _activeLiveWebTab.value, appContext)
    val safeW = screenWidthPx.coerceAtLeast(1080)
    val safeH = screenHeightPx.coerceAtLeast(1920)
    if (hostContainer.parent !== overlayWrapper) {
      runCatching { (hostContainer.parent as? ViewGroup)?.removeView(hostContainer) }
      overlayWrapper.addView(
        hostContainer,
        FrameLayout.LayoutParams(safeW, safeH),
      )
    } else {
      hostContainer.layoutParams = FrameLayout.LayoutParams(safeW, safeH)
    }
    heartbeatResumeAllWebViews()
  }

  fun detachContainerFromServiceOverlay(overlayWrapper: FrameLayout?) {
    if (activeOverlayWrapper === overlayWrapper || overlayWrapper == null) {
      activeOverlayWrapper = null
    }
    val hostContainer = _persistentWebContainer ?: return
    if (overlayWrapper == null || hostContainer.parent === overlayWrapper) {
      runCatching { (hostContainer.parent as? ViewGroup)?.removeView(hostContainer) }
    }
    val uiHost = activeUiHostFrame
    if (uiHost != null && uiHost.isAttachedToWindow) {
      ensureAllWebViewsMountedIn(hostContainer, _activeLiveWebTab.value, uiHost.context)
      runCatching { (hostContainer.parent as? ViewGroup)?.removeView(hostContainer) }
      uiHost.addView(
        hostContainer,
        FrameLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        ),
      )
    } else {
      hostContainer.layoutParams =
        FrameLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        )
    }
    resumeTimersOnly()
  }

  fun heartbeatResumeAllWebViews() {
    val views = listOf(_mainWebView, _viewerWebView, _surfMainWebView, _surfViewerWebView)
    val runBlock = {
      views.forEach { wv ->
        if (wv != null) {
          runCatching {
            val allowKeepAlive =
              !(wv === _mainWebView && isMainTabFakeHidden) &&
                !(wv === _surfMainWebView && isSurfMainTabFakeHidden)
            if (keepBackgroundExecutionAlive && allowKeepAlive) {
              (wv as? BackgroundSafeWebView)?.forceVisibleKeepAlive()
            }
            wv.onResume()
            wv.resumeTimers()
          }
        }
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      runBlock()
    } else {
      mainHandler.post(runBlock)
    }
  }

  fun attachToContainer(tabIndex: Int, container: FrameLayout, uiContext: Context) {
    syncPersistentContainer(tabIndex, container, uiContext)
  }

  fun detachFromContainer(tabIndex: Int, container: FrameLayout) {
    detachPersistentContainer(container)
  }

  fun ensureActiveTimers() {
    mainHandler.post {
      listOf(_mainWebView, _viewerWebView, _surfMainWebView, _surfViewerWebView).forEach { wv ->
        if (wv != null) {
          runCatching {
            val allowKeepAlive =
              !(wv === _mainWebView && isMainTabFakeHidden) &&
                !(wv === _surfMainWebView && isSurfMainTabFakeHidden)
            if (keepBackgroundExecutionAlive && allowKeepAlive && wv !== _mainWebView && wv !== _surfMainWebView) {
              (wv as? BackgroundSafeWebView)?.forceVisibleKeepAlive()
            }
            wv.onResume()
            wv.resumeTimers()
            if (keepBackgroundExecutionAlive && wv !== _mainWebView && wv !== _surfMainWebView && (wv.url?.startsWith("http", ignoreCase = true) == true)) {
              wv.evaluateJavascript(VISIBILITY_KEEP_ALIVE_JS, null)
            }
          }
        }
      }
    }
  }

  fun resumeTimersOnly() {
    mainHandler.post {
      listOf(_mainWebView, _viewerWebView, _surfMainWebView, _surfViewerWebView).forEach { wv ->
        if (wv != null) {
          runCatching {
            val allowKeepAlive =
              !(wv === _mainWebView && isMainTabFakeHidden) &&
                !(wv === _surfMainWebView && isSurfMainTabFakeHidden)
            if (keepBackgroundExecutionAlive && allowKeepAlive) {
              (wv as? BackgroundSafeWebView)?.forceVisibleKeepAlive()
            }
            wv.resumeTimers()
          }
        }
      }
    }
  }

  suspend fun loadUrl(tabIndex: Int, url: String) {
    if (tabIndex == 3 && url == "about:blank") {
      lastRoutedSurfUrl = ""
    }
    withContext(Dispatchers.Main) {
      val webView = webViewForTab(tabIndex)
      runCatching { webView.loadUrl(url) }
    }
  }

  suspend fun reload(tabIndex: Int) {
    withContext(Dispatchers.Main) {
      val webView = webViewForTab(tabIndex)
      runCatching { webView.reload() }
    }
  }

  suspend fun evaluateJs(tabIndex: Int, script: String, timeoutMs: Long = 7_000L): String {
    return withTimeoutOrNull(timeoutMs) {
      withContext(Dispatchers.Main) {
        val webView = webViewForTab(tabIndex)
        suspendCancellableCoroutine { cont ->
          val launched =
            runCatching {
              webView.evaluateJavascript(script) { raw ->
                if (cont.isActive) {
                  cont.resume(decodeJsEvalResult(raw))
                }
              }
            }
          if (launched.isFailure && cont.isActive) {
            cont.resume("")
          }
        }
      }
    } ?: ""
  }

  suspend fun destroyViewerWebView(isSurf: Boolean) {
    withContext(Dispatchers.Main) {
      if (isSurf) {
        lastRoutedSurfUrl = ""
        val deadSurf = _surfViewerWebView
        _surfViewerWebView = null
        _surfViewerUrl.value = "about:blank"
        captchaAlertManager.clearTab(3)
        if (deadSurf != null) {
          runCatching {
            (deadSurf.parent as? ViewGroup)?.removeView(deadSurf)
            deadSurf.stopLoading()
            deadSurf.clearHistory()
            deadSurf.destroy()
          }
        }
        _surfViewerVersion.value = _surfViewerVersion.value + 1
        _webViewGeneration.value = _webViewGeneration.value + 1
      } else {
        val deadViewer = _viewerWebView
        _viewerWebView = null
        _viewerUrl.value = "about:blank"
        captchaAlertManager.clearTab(1)
        if (deadViewer != null) {
          runCatching {
            (deadViewer.parent as? ViewGroup)?.removeView(deadViewer)
            deadViewer.stopLoading()
            deadViewer.clearHistory()
            deadViewer.destroy()
          }
        }
        _viewerVersion.value = _viewerVersion.value + 1
        _webViewGeneration.value = _webViewGeneration.value + 1
      }
    }
  }

  suspend fun prepareViewerForNextTask(isSurf: Boolean) {
    val prevErr = if (isSurf) lastSurfViewerError else lastViewerError
    if (isSurf) {
      lastSurfViewerError = null
      lastRoutedSurfUrl = ""
    } else {
      lastViewerError = null
    }
    destroyViewerWebView(isSurf = isSurf)
    val cfg = proxyManager.currentConfig.value
    if (cfg.enabled) {
      val errLower = prevErr?.lowercase().orEmpty()
      val hadNetworkHang =
        errLower.contains("timed_out") ||
          errLower.contains("timeout") ||
          errLower.contains("proxy") ||
          errLower.contains("connection_refused") ||
          errLower.contains("connection_reset") ||
          errLower.contains("connection_failed") ||
          errLower.contains("name_not_resolved")
      if (proxyManager.isLeakProtectionBlocking() || !proxyManager.proxyHealthy.value || hadNetworkHang) {
        runCatching {
          proxyManager.applyProxyConfig(cfg)
        }
      }
    }
  }

  suspend fun performNativeTap(
    tabIndex: Int,
    cssX: Float,
    cssY: Float,
    cssViewportWidth: Float,
    cssViewportHeight: Float,
  ): Boolean {
    if (cssX <= 0f || cssY <= 0f) return false
    val downCoords =
      withContext(Dispatchers.Main) {
        val webView = webViewForTab(tabIndex)
        if (!webView.isAttachedToWindow || !webView.isShown) {
          return@withContext null
        }
        val viewW = if (webView.width > 0) webView.width else 1080
        val viewH = if (webView.height > 0) webView.height else 1920
        val density = webView.resources.displayMetrics.density.coerceAtLeast(1f)
        val scaleX = if (cssViewportWidth > 0f) viewW.toFloat() / cssViewportWidth else density
        val scaleY = if (cssViewportHeight > 0f) viewH.toFloat() / cssViewportHeight else scaleX
        val px = (cssX * scaleX).coerceIn(1f, (viewW - 1).toFloat())
        val py = (cssY * scaleY).coerceIn(1f, (viewH - 1).toFloat())
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0)
        down.source = InputDevice.SOURCE_TOUCHSCREEN
        val dispatched = runCatching { webView.dispatchTouchEvent(down) }.getOrDefault(false)
        down.recycle()
        if (dispatched) Triple(px, py, downTime) else null
      } ?: return false

    kotlinx.coroutines.delay(50L)

    return withContext(Dispatchers.Main) {
      val webView = webViewForTab(tabIndex)
      val (px, py, downTime) = downCoords
      val upTime = SystemClock.uptimeMillis().coerceAtLeast(downTime + 45L)
      val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, px, py, 0)
      up.source = InputDevice.SOURCE_TOUCHSCREEN
      val ok = runCatching { webView.dispatchTouchEvent(up) }.getOrDefault(false)
      up.recycle()
      ok
    }
  }

  suspend fun performOffscreenTouchTap(
    tabIndex: Int,
    cssX: Float,
    cssY: Float,
    cssViewportWidth: Float,
    cssViewportHeight: Float,
  ): Boolean {
    if (cssX <= 0f || cssY <= 0f) return false
    val downCoords =
      withContext(Dispatchers.Main) {
        val webView = webViewForTab(tabIndex)
        ensureOffscreenLayout(webView)
        if (keepBackgroundExecutionAlive) {
          (webView as? BackgroundSafeWebView)?.forceVisibleKeepAlive()
        }
        val viewW = if (webView.width > 0) webView.width else 1080
        val viewH = if (webView.height > 0) webView.height else 1920
        val density = webView.resources.displayMetrics.density.coerceAtLeast(1f)
        val scaleX = if (cssViewportWidth > 0f) viewW.toFloat() / cssViewportWidth else density
        val scaleY = if (cssViewportHeight > 0f) viewH.toFloat() / cssViewportHeight else scaleX
        val px = (cssX * scaleX).coerceIn(1f, (viewW - 1).toFloat())
        val py = (cssY * scaleY).coerceIn(1f, (viewH - 1).toFloat())
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0)
        down.source = InputDevice.SOURCE_TOUCHSCREEN
        val dispatched = runCatching { webView.dispatchTouchEvent(down) }.getOrDefault(false)
        down.recycle()
        if (dispatched) Triple(px, py, downTime) else null
      } ?: return false

    kotlinx.coroutines.delay(50L)

    return withContext(Dispatchers.Main) {
      val webView = webViewForTab(tabIndex)
      val (px, py, downTime) = downCoords
      val upTime = SystemClock.uptimeMillis().coerceAtLeast(downTime + 45L)
      val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, px, py, 0)
      up.source = InputDevice.SOURCE_TOUCHSCREEN
      val ok = runCatching { webView.dispatchTouchEvent(up) }.getOrDefault(false)
      up.recycle()
      ok
    }
  }

  suspend fun checkCaptchaOnTab(tabIndex: Int) {
    val label =
      when (tabIndex) {
        0 -> "Tab 1"
        1 -> "Tab 2"
        2 -> "Surf Main"
        else -> "Surf Viewer"
      }
    val currentUrl =
      when (tabIndex) {
        0 -> _mainUrl.value
        1 -> _viewerUrl.value
        2 -> _surfMainUrl.value
        else -> _surfViewerUrl.value
      }
    if (!currentUrl.startsWith("http", ignoreCase = true)) {
      captchaAlertManager.clearTab(tabIndex)
      return
    }
    detectChallengeUrl(currentUrl)?.let { challengeType ->
      captchaAlertManager.notifyChallengeDetected(tabIndex, label, challengeType)
      return
    }
    val raw = evaluateJs(tabIndex, CaptchaAlertManager.buildDetectCaptchaJs(label), timeoutMs = 1_500L)
    if (raw.isNotBlank()) {
      captchaAlertManager.handleDetectionResult(tabIndex, label, raw)
    }
  }

  private fun detectChallengeUrl(url: String): String? {
    val lower = url.lowercase()
    return when {
      lower.contains("/cdn-cgi/challenge") || lower.contains("challenges.cloudflare.com") ->
        "Cloudflare Challenge"
      lower.contains("google.com/recaptcha/api2/bframe") ->
        "reCAPTCHA"
      lower.contains("hcaptcha.com/captcha") ->
        "hCaptcha"
      lower.contains("smartcaptcha.yandexcloud.net") ->
        "SmartCaptcha"
      else -> null
    }
  }

  private fun tabIndexFor(isMain: Boolean, isSurf: Boolean): Int =
    when {
      !isSurf && isMain -> 0
      !isSurf && !isMain -> 1
      isSurf && isMain -> 2
      else -> 3
    }

  private fun tabLabelFor(isMain: Boolean, isSurf: Boolean): String =
    when {
      !isSurf && isMain -> "Tab 1"
      !isSurf && !isMain -> "Tab 2"
      isSurf && isMain -> "Surf Main"
      else -> "Surf Viewer"
    }

  suspend fun clearCookiesAndResetSession() {
    withContext(Dispatchers.Main) {
      val cm = CookieManager.getInstance()
      cm.removeAllCookies {
        cm.flush()
      }
      viewerWebView.loadUrl("about:blank")
      surfViewerWebView.loadUrl("about:blank")
      mainWebView.clearCache(true)
      surfMainWebView.clearCache(true)
      mainWebView.loadUrl("https://aviso.bz/tasks-youtube")
      surfMainWebView.loadUrl("https://aviso.bz/tasks-surf")
      onLog(LogLevel.WARN, "Cookies cleared and session reset")
    }
  }

  fun flushCookies() {
    runCatching { CookieManager.getInstance().flush() }
  }

  fun setMainTabFocused(isFocused: Boolean) {
    isMainTabFakeHidden = !isFocused
    mainHandler.post {
      val wv = _mainWebView ?: return@post
      val js = if (isFocused) {
        """
        (function() {
          try {
            window.__avisoMainTabFocused = true;
            try { Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'webkitHidden', { get: function() { return false; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true }); } catch (_) {}
            try { document.hasFocus = function() { return true; }; } catch (_) {}
            try {
              window.dispatchEvent(new Event('focus'));
              window.dispatchEvent(new Event('pageshow'));
              document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
              document.dispatchEvent(new Event('webkitvisibilitychange', { bubbles: true }));
            } catch (_) {}
          } catch (_) {}
        })();
        """.trimIndent()
      } else {
        """
        (function() {
          try {
            window.__avisoMainTabFocused = false;
            try { Object.defineProperty(document, 'hidden', { get: function() { return true; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'webkitHidden', { get: function() { return true; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'visibilityState', { get: function() { return 'hidden'; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'hidden'; }, configurable: true }); } catch (_) {}
            try { document.hasFocus = function() { return false; }; } catch (_) {}
            try {
              window.dispatchEvent(new Event('blur'));
              document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
              document.dispatchEvent(new Event('webkitvisibilitychange', { bubbles: true }));
            } catch (_) {}
          } catch (_) {}
        })();
        """.trimIndent()
      }
      if (isFocused) {
        (wv as? BackgroundSafeWebView)?.forceVisibleKeepAlive()
        if (_activeLiveWebTab.value == 0) {
          wv.requestFocus()
        }
      } else if (wv.hasFocus()) {
        wv.clearFocus()
      }
      runCatching {
        wv.onResume()
        wv.resumeTimers()
      }
      wv.evaluateJavascript(js, null)
    }
  }

  fun setSurfMainTabFocused(isFocused: Boolean) {
    isSurfMainTabFakeHidden = !isFocused
    mainHandler.post {
      val wv = _surfMainWebView ?: return@post
      val js = if (isFocused) {
        """
        (function() {
          try {
            window.__avisoSurfMainTabFocused = true;
            try { Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'webkitHidden', { get: function() { return false; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true }); } catch (_) {}
            try { document.hasFocus = function() { return true; }; } catch (_) {}
            try {
              window.dispatchEvent(new Event('focus'));
              window.dispatchEvent(new Event('pageshow'));
              document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
              document.dispatchEvent(new Event('webkitvisibilitychange', { bubbles: true }));
            } catch (_) {}
          } catch (_) {}
        })();
        """.trimIndent()
      } else {
        """
        (function() {
          try {
            window.__avisoSurfMainTabFocused = false;
            try { Object.defineProperty(document, 'hidden', { get: function() { return true; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'webkitHidden', { get: function() { return true; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'visibilityState', { get: function() { return 'hidden'; }, configurable: true }); } catch (_) {}
            try { Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'hidden'; }, configurable: true }); } catch (_) {}
            try { document.hasFocus = function() { return false; }; } catch (_) {}
            try {
              window.dispatchEvent(new Event('blur'));
              document.dispatchEvent(new Event('visibilitychange', { bubbles: true }));
              document.dispatchEvent(new Event('webkitvisibilitychange', { bubbles: true }));
            } catch (_) {}
          } catch (_) {}
        })();
        """.trimIndent()
      }
      if (isFocused) {
        (wv as? BackgroundSafeWebView)?.forceVisibleKeepAlive()
        if (_activeLiveWebTab.value == 2) {
          wv.requestFocus()
        }
      } else if (wv.hasFocus()) {
        wv.clearFocus()
      }
      runCatching {
        wv.onResume()
        wv.resumeTimers()
      }
      wv.evaluateJavascript(js, null)
    }
  }

  suspend fun awaitReloadFinished(tabIndex: Int, prevSeq: Long, maxWaitMs: Long = 6_000L): Boolean {
    val seqFlow = if (tabIndex == 2) _surfMainLoadSeq else _mainLoadSeq
    return withTimeoutOrNull(maxWaitMs) {
      seqFlow.first { it > prevSeq }
      true
    } ?: false
  }

  suspend fun awaitReloadCommittedOrFinished(
    tabIndex: Int,
    prevCommitSeq: Long,
    prevFinishSeq: Long,
    maxWaitMs: Long = 2_500L,
  ): Boolean {
    val commitFlow = if (tabIndex == 2) _surfMainCommitSeq else _mainCommitSeq
    val finishFlow = if (tabIndex == 2) _surfMainLoadSeq else _mainLoadSeq
    if (commitFlow.value > prevCommitSeq || finishFlow.value > prevFinishSeq) return true
    return withTimeoutOrNull(maxWaitMs) {
      combine(commitFlow, finishFlow) { c, f ->
        c > prevCommitSeq || f > prevFinishSeq
      }.first { it }
      true
    } ?: false
  }

  fun clearMainWebCache() {
    mainHandler.post {
      runCatching {
        _mainWebView?.clearCache(false)
        _mainWebView?.settings?.cacheMode = WebSettings.LOAD_DEFAULT
      }
    }
  }

  private fun decodeJsEvalResult(raw: String?): String {
    if (raw == null || raw == "null") return ""
    if (raw.length >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
      return org.json.JSONTokener(raw).nextValue()?.toString().orEmpty()
    }
    return raw
  }

  companion object {
    const val YOUTUBE_GMAIL_LOGIN_URL =
      "https://accounts.google.com/AccountChooser?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"
    const val YOUTUBE_HOME_URL = "https://m.youtube.com/"

    private const val VISIBILITY_KEEP_ALIVE_JS =
      """
      (function() {
        try {
          if (window.__avisoVisibilityPatched) return;
          window.__avisoVisibilityPatched = true;
          try { Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true }); } catch (_) {}
          try { Object.defineProperty(document, 'webkitHidden', { get: function() { return false; }, configurable: true }); } catch (_) {}
          try { Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true }); } catch (_) {}
          try { Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true }); } catch (_) {}
          try { document.hasFocus = function() { return true; }; } catch (_) {}
          try {
            document.addEventListener('visibilitychange', function(e) { e.stopImmediatePropagation(); }, true);
            window.addEventListener('visibilitychange', function(e) { e.stopImmediatePropagation(); }, true);
          } catch (_) {}
        } catch (_) {}
      })();
      """
  }
}
