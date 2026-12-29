package com.example

import android.app.Application
import com.example.automation.AutomationEngine
import com.example.automation.CaptchaAlertManager
import com.example.automation.SurfingEngine
import com.example.data.AuthRepository
import com.example.data.SettingsRepository
import com.example.data.StatsRepository
import com.example.data.SubscriptionGatekeeper
import com.example.data.SubscriptionRepository
import com.example.model.LogLevel
import com.example.proxy.ProxyManager
import com.example.webview.WebViewManager
import com.google.firebase.FirebaseApp

class AppContainer(app: Application) {
  val settingsRepository by lazy { SettingsRepository(app) }
  val statsRepository by lazy { StatsRepository(app) }
  val authRepository by lazy { AuthRepository(app) }
  val subscriptionRepository by lazy { SubscriptionRepository(app) }
  val walletRepository by lazy { com.example.data.WalletRepository(app) }
  val cloneStorageRepository by lazy { com.example.data.CloneStorageRepository(app) }
  val subscriptionGatekeeper by lazy {
    SubscriptionGatekeeper(
      appContext = app,
      authRepository = authRepository,
      subscriptionRepository = subscriptionRepository,
    )
  }

  private var engineRef: AutomationEngine? = null

  private fun dispatchLog(level: LogLevel, message: String) {
    engineRef?.log(level, message)
  }

  val captchaAlertManager: CaptchaAlertManager by lazy {
    CaptchaAlertManager(
      appContext = app,
      volumeProvider = { engineRef?.uiState?.value?.settings?.captchaAlertVolume ?: 80 },
      onLog = ::dispatchLog,
      onStateChanged = { serviceNotificationTrigger?.invoke() },
    )
  }

  val proxyManager by lazy { ProxyManager(onLog = ::dispatchLog) }
  val webViewManager by lazy { WebViewManager(app, proxyManager, captchaAlertManager, onLog = ::dispatchLog) }
  val automationEngine: AutomationEngine by lazy {
    AutomationEngine(
      appContext = app,
      settingsRepository = settingsRepository,
      statsRepository = statsRepository,
      proxyManager = proxyManager,
      webViewManager = webViewManager,
      captchaAlertManager = captchaAlertManager,
    ).also { engineRef = it }
  }

  @Volatile var serviceNotificationTrigger: (() -> Unit)? = null

  val surfingEngine: SurfingEngine by lazy {
    SurfingEngine(
      appContext = app,
      settingsRepository = settingsRepository,
      statsRepository = statsRepository,
      proxyManager = proxyManager,
      webViewManager = webViewManager,
      captchaAlertManager = captchaAlertManager,
      onLog = ::dispatchLog,
    ).apply {
      bindProviders(
        shouldGlobalStop = { !automationEngine.isSessionActive() },
        getBufferSeconds = { automationEngine.uiState.value.settings.bufferSeconds },
        getEmptySleepSeconds = { automationEngine.uiState.value.settings.emptyQueueSleepSeconds },
        getProxyConfig = { automationEngine.uiState.value.proxyConfig },
        getCurrentBalance = {
          val surfBal = state.value.surfBalanceRub
          val mainBal = automationEngine.uiState.value.balanceRub
          if (surfBal >= 0.0) maxOf(surfBal, mainBal) else mainBal
        },
        onBalanceUpdate = { _ -> },
        onNotificationUpdate = { serviceNotificationTrigger?.invoke() },
      )
    }
  }
}

class AvisoPulseApp : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    // Ensure isolated WebView data directory suffix BEFORE any WebView creation in :cloneN processes
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
      val procName = Application.getProcessName()
      val match = Regex(":clone(\\d+)$").find(procName)
      val slotId = match?.groupValues?.getOrNull(1)?.toIntOrNull()
      if (slotId != null && slotId in 1..30) {
        com.example.service.BaseCloneWorkerService.ensureWebViewDataDirSuffix(slotId)
      }
    }
    Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
      android.util.Log.e("AvisoPulseApp", "Unhandled error caught", throwable)
    }

    runCatching {
      val options = com.google.firebase.FirebaseOptions.Builder()
        .setApiKey("AIzaSyClG3yK76p6CfYH254sQ7w3qZZ1bb9-SjI")
        .setApplicationId("1:492602571882:web:9879e9b8e123ad207a5e13")
        .setProjectId("aviso-pro")
        .setStorageBucket("aviso-pro.firebasestorage.app")
        .setGcmSenderId("492602571882")
        .build()
      if (com.google.firebase.FirebaseApp.getApps(this).isEmpty()) {
        com.google.firebase.FirebaseApp.initializeApp(this, options)
      }
    }
    container = AppContainer(this)
  }
}

