package com.example.model

enum class ProxyProtocol(val label: String) {
  SOCKS5("SOCKS5"),
  HTTP("HTTP"),
  HTTPS("HTTPS"),
}

data class ProxyConfig(
  val enabled: Boolean = false,
  val protocol: ProxyProtocol = ProxyProtocol.SOCKS5,
  val host: String = "",
  val port: Int = 1080,
  val username: String = "",
  val password: String = "",
) {
  fun isValid(): Boolean = host.isNotBlank() && port in 1..65535

  fun maskedHost(): String {
    val trimmed = host.trim()
    val parts = trimmed.split(".")
    return if (parts.size == 4) {
      "${parts[0]}.${parts[1]}.x.x"
    } else if (trimmed.length > 8) {
      trimmed.take(4) + "..." + trimmed.takeLast(3)
    } else {
      trimmed
    }
  }
}

data class ProxyTestResult(
  val isTesting: Boolean = false,
  val success: Boolean? = null,
  val externalIp: String = "",
  val latencyMs: Long = 0L,
  val message: String = "",
)

enum class UserAgentMode(val label: String, val userAgent: String) {
  MOBILE_ANDROID(
    label = "Mobile Android",
    userAgent =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
  ),
  DESKTOP_CHROME(
    label = "Desktop Chrome",
    userAgent =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
  ),
}

enum class AutomationTaskMode(val label: String, val startUrl: String) {
  YOUTUBE("YouTube", "https://aviso.bz/work-youtube"),
  SURFING("Surfing", "https://aviso.bz/work-serf"),
}

data class AutomationSettings(
  val bufferSeconds: Int = 4,
  val emptyQueueSleepSeconds: Int = 2,
  val userAgentMode: UserAgentMode = UserAgentMode.MOBILE_ANDROID,
  val taskMode: AutomationTaskMode = AutomationTaskMode.YOUTUBE,
  val captchaAlertVolume: Int = 80,
)

enum class DurationPreset(val label: String, val hours: Int) {
  H1("1H", 1),
  H2("2H", 2),
  H4("4H", 4),
  H8("8H", 8),
  H12("12H", 12),
  H24("24H", 24),
  NON_STOP("Non-Stop", -1),
  CUSTOM("Custom", 0),
}

enum class EngineStatus(val displayLabel: String) {
  IDLE("IDLE"),
  RUNNING("RUNNING · LOCKED"),
  PAUSED_LOGIN("LOGIN REQUIRED"),
  PAUSED_NETWORK("NET RECOVERY"),
  PAUSED_PROXY_LOCK("PROXY LOCKED"),
  PAUSED_CAPTCHA("CAPTCHA PAUSE"),
  STOPPING("STOPPING"),
}

enum class LogLevel(val tag: String) {
  STATE("[STATE]"),
  TIMER("[TIMER]"),
  SUCCESS("[SUCCESS]"),
  WARN("[WARN]"),
  PROXY("[PROXY]"),
  INFO("[INFO]"),
  SURF("[SURF]"),
  SURF_WARN("[SURF WARN]"),
}

data class LogEntry(
  val id: Long,
  val timestamp: String,
  val level: LogLevel,
  val message: String,
)

data class DailyStatsRecord(
  val dateKey: String,
  val earningsRub: Double,
  val tasksCompleted: Int,
  val errorCount: Int,
  val runTimeSeconds: Long,
)

enum class MainNavTab(val label: String) {
  DASHBOARD("Dashboard"),
  AUTOMATION("Automation"),
  WALLET("Wallet"),
  STATS("Daily Stats"),
  SETTINGS("Proxy & Settings"),
}

enum class AutomationSubMode(val label: String) {
  LIVE_WEB("Live Web (2 Tabs)"),
  SPLIT("Split Grid"),
  CONSOLE("Console (Logs)"),
}

data class AutomationUiState(
  val status: EngineStatus = EngineStatus.IDLE,
  val currentStateLabel: String = "Engine idle · Ready to start",
  val selectedPreset: DurationPreset = DurationPreset.H4,
  val customHours: Int = 1,
  val customMinutes: Int = 30,
  val isNonStop: Boolean = false,
  val totalSelectedMillis: Long = 4L * 3600L * 1000L,
  val remainingMillis: Long = 4L * 3600L * 1000L,
  val currentTaskElapsedSec: Int = 0,
  val currentTaskTargetSec: Int = 0,
  val balanceRub: Double = 0.0,
  val todayEarningsRub: Double = 0.0,
  val sessionEarningsRub: Double = 0.0,
  val sessionTasks: Int = 0,
  val todayTasks: Int = 0,
  val sessionErrors: Int = 0,
  val todayRunTimeSeconds: Long = 0L,
  val proxyConfig: ProxyConfig = ProxyConfig(),
  val proxyHealthy: Boolean = true,
  val proxyStatusPill: String = "DIRECT IP",
  val proxyLatencyMs: Long? = null,
  val proxyLeakBlocked: Boolean = false,
  val proxyTestResult: ProxyTestResult = ProxyTestResult(),
  val settings: AutomationSettings = AutomationSettings(),
  val batteryOptimizationIgnored: Boolean = false,
  val activeWebTab: Int = 0,
  val automationSubMode: AutomationSubMode = AutomationSubMode.LIVE_WEB,
  val mainTabUrl: String = "https://aviso.bz/work-youtube",
  val viewerTabUrl: String = "about:blank",
  val surfMainTabUrl: String = "https://aviso.bz/tasks-surf",
  val surfViewerTabUrl: String = "about:blank",
  val surfEnabled: Boolean = false,
  val surfRunning: Boolean = false,
  val surfStateLabel: String = "Surf idle",
  val surfElapsedSec: Int = 0,
  val surfTargetSec: Int = 0,
  val surfSessionTasks: Int = 0,
  val surfSessionEarningsRub: Double = 0.0,
  val captchaActive: Boolean = false,
  val captchaRinging: Boolean = false,
  val captchaSilenced: Boolean = false,
  val captchaType: String = "",
  val captchaSourceTab: String = "",
  val captchaSourceTabIndex: Int = 0,
  val captchaInfo: String = "",
  val captchaTestPlaying: Boolean = false,
  val isFullscreenWeb: Boolean = false,
  val logs: List<LogEntry> = emptyList(),
  val dailyHistory: List<DailyStatsRecord> = emptyList(),
) {
  val isRunning: Boolean
    get() = status != EngineStatus.IDLE
}

data class ActiveRunSession(
  val running: Boolean = false,
  val isNonStop: Boolean = false,
  val totalSelectedMillis: Long = 0L,
  val endWallClockMs: Long = 0L,
  val selectedPreset: DurationPreset = DurationPreset.H4,
  val customHours: Int = 1,
  val customMinutes: Int = 30,
)
