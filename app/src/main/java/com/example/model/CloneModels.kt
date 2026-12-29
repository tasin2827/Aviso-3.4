package com.example.model

enum class CloneRunState(val label: String) {
  IDLE("IDLE"),
  STARTING("STARTING"),
  RUNNING("RUNNING"),
  PAUSED_LOGIN("LOGIN"),
  PAUSED_CAPTCHA("CAPTCHA"),
  PROXY_ERROR("PROXY ERR"),
  STOPPED("STOPPED"),
}

enum class CloneHourPreset(val label: String, val hours: Int) {
  H1("1H", 1),
  H2("2H", 2),
  H4("4H", 4),
  H8("8H", 8),
  H12("12H", 12),
  H24("24H", 24),
  INFINITE("∞", -1),
}

data class CloneProfile(
  val slotId: Int,
  val name: String = "Clone #$slotId",
  val userAgentPresetId: String = "device_default",
  val customUserAgent: String = "",
  val createdAtMs: Long = System.currentTimeMillis(),
)

data class CloneProxySettings(
  val slotId: Int,
  val useProxy: Boolean = false,
  val proxyConfig: ProxyConfig = ProxyConfig(enabled = false),
  val nordCountryId: Int = -1,
  val nordCountryName: String = "",
  val lastVerifiedIp: String = "",
  val lastLatencyMs: Long = 0L,
  val lastError: String = "",
)

data class CloneStatus(
  val slotId: Int,
  val runState: CloneRunState = CloneRunState.IDLE,
  val statusMessage: String = "Idle",
  val activeTab: Int = 0, // 0 = YT/Aviso, 1 = Surf
  val currentUrl: String = "https://aviso.bz/tasks-youtube",
  val externalIp: String = "",
  val proxyEnabled: Boolean = false,
  val ytCompleted: Int = 0,
  val sfCompleted: Int = 0,
  val balanceRub: Double = 0.0,
  val selectedHours: Int = 4, // -1 = infinite
  val remainingSeconds: Long = 0L,
  val updatedAtMs: Long = 0L,
)
