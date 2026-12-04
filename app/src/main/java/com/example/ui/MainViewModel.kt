package com.example.ui

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AvisoPulseApp
import com.example.automation.SurfingJsScripts
import com.example.data.SettingsRepository
import com.example.model.AutomationSettings
import com.example.model.AutomationSubMode
import com.example.model.AutomationTaskMode
import com.example.model.AutomationUiState
import com.example.model.DurationPreset
import com.example.model.LogLevel
import com.example.model.MainNavTab
import com.example.model.ProxyConfig
import com.example.service.AutomationForegroundService
import com.example.webview.WebViewManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val container = (application as AvisoPulseApp).container
  private val engine = container.automationEngine
  private val surfingEngine = container.surfingEngine
  private val captchaAlertManager = container.captchaAlertManager
  val webViewManager: WebViewManager = container.webViewManager

  private val _activeWebTabOverride = MutableStateFlow<Int?>(null)

  init {
    webViewManager.setOnSurfViewerOpenedListener {
      if (uiState.value.activeWebTab == 2) {
        setActiveWebTab(3)
      }
    }
    webViewManager.setOnSurfReturnToMainListener {
      if (uiState.value.activeWebTab == 3) {
        setActiveWebTab(2)
      }
    }
  }

  val uiState: StateFlow<AutomationUiState> =
    combine(
      combine(
        engine.uiState,
        surfingEngine.state,
        captchaAlertManager.state,
      ) { base, surf, captcha -> Triple(base, surf, captcha) },
      webViewManager.surfMainUrl,
      webViewManager.surfViewerUrl,
      _activeWebTabOverride,
    ) { (base, surf, captcha), surfMainUrl, surfViewerUrl, tabOverride ->
      val combinedBalance =
        if (surf.surfBalanceRub >= 0.0 && base.balanceRub <= 0.0) {
          surf.surfBalanceRub
        } else if (surf.surfBalanceRub > base.balanceRub) {
          surf.surfBalanceRub
        } else {
          base.balanceRub
        }
      base.copy(
        balanceRub = combinedBalance,
        activeWebTab = tabOverride ?: base.activeWebTab,
        surfMainTabUrl = surfMainUrl,
        surfViewerTabUrl = surfViewerUrl,
        surfEnabled = surf.surfEnabled,
        surfRunning = surf.surfRunning,
        surfStateLabel = surf.surfStateLabel,
        surfElapsedSec = surf.surfElapsedSec,
        surfTargetSec = surf.surfTargetSec,
        surfSessionTasks = surf.surfSessionTasks,
        surfSessionEarningsRub = surf.surfSessionEarningsRub,
        captchaActive = captcha.isActive,
        captchaRinging = captcha.isRinging,
        captchaSilenced = captcha.isSilenced,
        captchaType = captcha.detectedType,
        captchaSourceTab = captcha.sourceTabLabel,
        captchaSourceTabIndex = captcha.sourceTabIndex,
        captchaInfo = captcha.infoText,
        captchaTestPlaying = captcha.isTestPlaying,
      )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, engine.uiState.value)

  private val _selectedTab = MutableStateFlow(MainNavTab.DASHBOARD)
  val selectedTab: StateFlow<MainNavTab> = _selectedTab.asStateFlow()

  private val _hasPromptedBatteryOpt = MutableStateFlow(false)
  private val _hasPromptedExactAlarm = MutableStateFlow(false)

  fun selectTab(tab: MainNavTab) {
    _selectedTab.value = tab
  }

  fun openLiveWebTab1() {
    engine.setAutomationSubMode(AutomationSubMode.LIVE_WEB)
    _activeWebTabOverride.value = null
    engine.setActiveWebTab(0)
    _selectedTab.value = MainNavTab.AUTOMATION
  }

  fun goToCaptchaTab() {
    val targetTab = captchaAlertManager.state.value.sourceTabIndex.coerceIn(0, 3)
    engine.setAutomationSubMode(AutomationSubMode.LIVE_WEB)
    setActiveWebTab(targetTab)
    _selectedTab.value = MainNavTab.AUTOMATION
  }

  fun selectDuration(preset: DurationPreset, customHours: Int, customMinutes: Int) {
    engine.selectDuration(preset, customHours, customMinutes)
  }

  fun setTaskMode(mode: AutomationTaskMode) {
    engine.setTaskMode(mode)
  }

  fun setSurfEnabled(enabled: Boolean) {
    surfingEngine.setSurfEnabled(enabled)
    if (engine.isSessionActive()) {
      AutomationForegroundService.syncSurf(getApplication())
    }
  }

  fun startEngine(
    onNeedBatteryOptPrompt: () -> Unit,
    onNeedExactAlarmPrompt: () -> Unit = {},
  ) {
    engine.refreshBatteryOptimizationStatus()
    if (!uiState.value.batteryOptimizationIgnored && !_hasPromptedBatteryOpt.value) {
      _hasPromptedBatteryOpt.value = true
      onNeedBatteryOptPrompt()
    } else if (!hasExactAlarmPermission() && !_hasPromptedExactAlarm.value) {
      _hasPromptedExactAlarm.value = true
      onNeedExactAlarmPrompt()
    }
    AutomationForegroundService.start(getApplication())
  }

  fun stopEngine() {
    AutomationForegroundService.stop(getApplication())
  }

  fun setActiveWebTab(tab: Int) {
    val clamped = tab.coerceIn(0, 3)
    if (clamped <= 1) {
      _activeWebTabOverride.value = null
      engine.setActiveWebTab(clamped)
    } else {
      _activeWebTabOverride.value = clamped
    }
  }

  fun setAutomationSubMode(mode: AutomationSubMode) {
    engine.setAutomationSubMode(mode)
  }

  fun setFullscreenWeb(fullscreen: Boolean) {
    engine.setFullscreenWeb(fullscreen)
  }

  fun reloadActiveWebTab() {
    val tab = uiState.value.activeWebTab
    viewModelScope.launch { webViewManager.reload(tab) }
  }

  fun loadAvisoHomeInTab1() {
    if (uiState.value.activeWebTab >= 2) {
      setActiveWebTab(2)
      viewModelScope.launch { webViewManager.loadUrl(2, SurfingJsScripts.TASKS_SURF_URL) }
    } else {
      setActiveWebTab(0)
      val targetUrl = uiState.value.settings.taskMode.startUrl
      viewModelScope.launch { webViewManager.loadUrl(0, targetUrl) }
    }
  }

  fun openYouTubeGmailLogin() {
    if (uiState.value.isRunning) {
      Toast.makeText(
        getApplication(),
        "Stop automation first before switching YouTube account",
        Toast.LENGTH_SHORT,
      ).show()
      return
    }
    engine.setAutomationSubMode(AutomationSubMode.LIVE_WEB)
    setActiveWebTab(1)
    _selectedTab.value = MainNavTab.AUTOMATION
    viewModelScope.launch {
      webViewManager.loadUrl(1, WebViewManager.YOUTUBE_GMAIL_LOGIN_URL)
    }
    engine.log(LogLevel.INFO, "Opened Gmail -> YouTube login in Tab 2 (Viewer)")
  }

  fun openYouTubeHomeInViewer() {
    if (uiState.value.isRunning) {
      Toast.makeText(
        getApplication(),
        "Stop automation first before opening YouTube",
        Toast.LENGTH_SHORT,
      ).show()
      return
    }
    engine.setAutomationSubMode(AutomationSubMode.LIVE_WEB)
    setActiveWebTab(1)
    _selectedTab.value = MainNavTab.AUTOMATION
    viewModelScope.launch {
      webViewManager.loadUrl(1, WebViewManager.YOUTUBE_HOME_URL)
    }
  }

  fun clearLogs() {
    engine.clearLogs()
  }

  fun updateProxyConfig(config: ProxyConfig) {
    engine.updateProxyConfig(config)
  }

  fun parseAndApplyQuickProxy(raw: String, currentEnabled: Boolean): ProxyConfig? {
    val parsed = SettingsRepository.parseProxyQuickString(raw, currentEnabled) ?: return null
    engine.updateProxyConfig(parsed)
    return parsed
  }

  fun testProxy(config: ProxyConfig) {
    engine.testProxy(config)
  }

  fun updateAutomationSettings(settings: AutomationSettings) {
    engine.updateAutomationSettings(settings)
    captchaAlertManager.onVolumeChanged(settings.captchaAlertVolume)
  }

  fun toggleTestCaptchaSound(volumePercent: Int) {
    captchaAlertManager.toggleTestSound(volumePercent)
  }

  fun silenceCaptchaAlert() {
    captchaAlertManager.silenceAlert()
  }

  fun resumeFromCaptcha() {
    engine.resumeFromCaptcha()
  }

  fun clearCookiesAndResetSession() {
    engine.clearCookiesAndReset()
  }

  fun refreshBatteryOptimizationStatus() {
    engine.refreshBatteryOptimizationStatus()
  }

  fun buildBatteryOptimizationIntent(): Intent? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
    val pkg = getApplication<Application>().packageName
    return Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
      data = Uri.parse("package:$pkg")
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  fun hasExactAlarmPermission(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    val am = getApplication<Application>().getSystemService(Context.ALARM_SERVICE) as? AlarmManager
      ?: return true
    return am.canScheduleExactAlarms()
  }

  fun buildExactAlarmIntent(): Intent? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val pkg = getApplication<Application>().packageName
    return Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
      data = Uri.parse("package:$pkg")
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }
}
