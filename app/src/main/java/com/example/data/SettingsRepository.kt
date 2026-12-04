package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.ActiveRunSession
import com.example.model.AutomationSettings
import com.example.model.AutomationTaskMode
import com.example.model.DurationPreset
import com.example.model.ProxyConfig
import com.example.model.ProxyProtocol
import com.example.model.UserAgentMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "aviso_pulse_settings")

data class PersistedAppConfig(
  val proxyConfig: ProxyConfig = ProxyConfig(),
  val settings: AutomationSettings = AutomationSettings(),
  val selectedPreset: DurationPreset = DurationPreset.H4,
  val customHours: Int = 1,
  val customMinutes: Int = 30,
  val lastKnownBalanceRub: Double = 0.0,
  val surfEnabled: Boolean = false,
)

class SettingsRepository(private val context: Context) {

  private object Keys {
    val PROXY_ENABLED = booleanPreferencesKey("proxy_enabled")
    val PROXY_PROTOCOL = stringPreferencesKey("proxy_protocol")
    val PROXY_HOST = stringPreferencesKey("proxy_host")
    val PROXY_PORT = intPreferencesKey("proxy_port")
    val PROXY_USER = stringPreferencesKey("proxy_user")
    val PROXY_PASS = stringPreferencesKey("proxy_pass")

    val BUFFER_SECONDS = intPreferencesKey("buffer_seconds")
    val EMPTY_SLEEP_SECONDS = intPreferencesKey("empty_sleep_seconds")
    val EMPTY_SLEEP_V2_SET = booleanPreferencesKey("empty_sleep_v2_set")
    val USER_AGENT_MODE = stringPreferencesKey("user_agent_mode")
    val TASK_MODE = stringPreferencesKey("task_mode")
    val CAPTCHA_ALERT_VOLUME = intPreferencesKey("captcha_alert_volume")

    val DURATION_PRESET = stringPreferencesKey("duration_preset")
    val CUSTOM_HOURS = intPreferencesKey("custom_hours")
    val CUSTOM_MINUTES = intPreferencesKey("custom_minutes")
    val LAST_BALANCE_RUB = doublePreferencesKey("last_balance_rub")

    val ACTIVE_RUN_ENABLED = booleanPreferencesKey("active_run_enabled")
    val ACTIVE_RUN_NON_STOP = booleanPreferencesKey("active_run_non_stop")
    val ACTIVE_RUN_TOTAL_MS = longPreferencesKey("active_run_total_ms")
    val ACTIVE_RUN_END_MS = longPreferencesKey("active_run_end_ms")
    val ACTIVE_RUN_PRESET = stringPreferencesKey("active_run_preset")
    val ACTIVE_RUN_CUSTOM_H = intPreferencesKey("active_run_custom_h")
    val ACTIVE_RUN_CUSTOM_M = intPreferencesKey("active_run_custom_m")
    val SURF_ENABLED = booleanPreferencesKey("surf_enabled")
  }

  val configFlow: Flow<PersistedAppConfig> =
    context.settingsDataStore.data.map { prefs ->
      val protocol =
        runCatching { ProxyProtocol.valueOf(prefs[Keys.PROXY_PROTOCOL] ?: "SOCKS5") }
          .getOrDefault(ProxyProtocol.SOCKS5)
      val uaMode =
        runCatching { UserAgentMode.valueOf(prefs[Keys.USER_AGENT_MODE] ?: "MOBILE_ANDROID") }
          .getOrDefault(UserAgentMode.MOBILE_ANDROID)
      val taskMode =
        runCatching { AutomationTaskMode.valueOf(prefs[Keys.TASK_MODE] ?: "YOUTUBE") }
          .getOrDefault(AutomationTaskMode.YOUTUBE)
      val preset =
        runCatching { DurationPreset.valueOf(prefs[Keys.DURATION_PRESET] ?: "H4") }
          .getOrDefault(DurationPreset.H4)

      PersistedAppConfig(
        proxyConfig =
          ProxyConfig(
            enabled = prefs[Keys.PROXY_ENABLED] ?: false,
            protocol = protocol,
            host = prefs[Keys.PROXY_HOST] ?: "",
            port = prefs[Keys.PROXY_PORT] ?: 1080,
            username = prefs[Keys.PROXY_USER] ?: "",
            password = prefs[Keys.PROXY_PASS] ?: "",
          ),
        settings =
          AutomationSettings(
            bufferSeconds = (prefs[Keys.BUFFER_SECONDS] ?: 4).coerceIn(2, 10),
            emptyQueueSleepSeconds =
              if (prefs[Keys.EMPTY_SLEEP_V2_SET] == true) {
                (prefs[Keys.EMPTY_SLEEP_SECONDS] ?: 2).coerceIn(2, 120)
              } else {
                2
              },
            userAgentMode = uaMode,
            taskMode = taskMode,
            captchaAlertVolume = (prefs[Keys.CAPTCHA_ALERT_VOLUME] ?: 80).coerceIn(0, 100),
          ),
        selectedPreset = preset,
        customHours = (prefs[Keys.CUSTOM_HOURS] ?: 1).coerceIn(0, 99),
        customMinutes = (prefs[Keys.CUSTOM_MINUTES] ?: 30).coerceIn(0, 59),
        lastKnownBalanceRub = prefs[Keys.LAST_BALANCE_RUB] ?: 0.0,
        surfEnabled = prefs[Keys.SURF_ENABLED] ?: false,
      )
    }

  suspend fun getCurrentConfig(): PersistedAppConfig = configFlow.first()

  suspend fun saveProxyConfig(config: ProxyConfig) {
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.PROXY_ENABLED] = config.enabled
      prefs[Keys.PROXY_PROTOCOL] = config.protocol.name
      prefs[Keys.PROXY_HOST] = config.host.trim()
      prefs[Keys.PROXY_PORT] = config.port.coerceIn(1, 65535)
      prefs[Keys.PROXY_USER] = config.username.trim()
      prefs[Keys.PROXY_PASS] = config.password
    }
  }

  suspend fun saveAutomationSettings(settings: AutomationSettings) {
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.BUFFER_SECONDS] = settings.bufferSeconds.coerceIn(2, 10)
      prefs[Keys.EMPTY_SLEEP_SECONDS] = settings.emptyQueueSleepSeconds.coerceIn(2, 120)
      prefs[Keys.EMPTY_SLEEP_V2_SET] = true
      prefs[Keys.USER_AGENT_MODE] = settings.userAgentMode.name
      prefs[Keys.TASK_MODE] = settings.taskMode.name
      prefs[Keys.CAPTCHA_ALERT_VOLUME] = settings.captchaAlertVolume.coerceIn(0, 100)
    }
  }

  suspend fun saveDurationSelection(
    preset: DurationPreset,
    customHours: Int,
    customMinutes: Int,
  ) {
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.DURATION_PRESET] = preset.name
      prefs[Keys.CUSTOM_HOURS] = customHours.coerceIn(0, 99)
      prefs[Keys.CUSTOM_MINUTES] = customMinutes.coerceIn(0, 59)
    }
  }

  suspend fun saveLastBalance(balanceRub: Double) {
    context.settingsDataStore.edit { prefs -> prefs[Keys.LAST_BALANCE_RUB] = balanceRub }
  }

  suspend fun saveSurfEnabled(enabled: Boolean) {
    context.settingsDataStore.edit { prefs -> prefs[Keys.SURF_ENABLED] = enabled }
  }

  suspend fun saveActiveSession(session: ActiveRunSession) {
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.ACTIVE_RUN_ENABLED] = session.running
      prefs[Keys.ACTIVE_RUN_NON_STOP] = session.isNonStop
      prefs[Keys.ACTIVE_RUN_TOTAL_MS] = session.totalSelectedMillis
      prefs[Keys.ACTIVE_RUN_END_MS] = session.endWallClockMs
      prefs[Keys.ACTIVE_RUN_PRESET] = session.selectedPreset.name
      prefs[Keys.ACTIVE_RUN_CUSTOM_H] = session.customHours
      prefs[Keys.ACTIVE_RUN_CUSTOM_M] = session.customMinutes
    }
  }

  suspend fun clearActiveSession() {
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.ACTIVE_RUN_ENABLED] = false
      prefs[Keys.ACTIVE_RUN_END_MS] = 0L
    }
  }

  suspend fun getActiveSession(): ActiveRunSession {
    val prefs = context.settingsDataStore.data.first()
    val preset =
      runCatching { DurationPreset.valueOf(prefs[Keys.ACTIVE_RUN_PRESET] ?: "H4") }
        .getOrDefault(DurationPreset.H4)
    return ActiveRunSession(
      running = prefs[Keys.ACTIVE_RUN_ENABLED] ?: false,
      isNonStop = prefs[Keys.ACTIVE_RUN_NON_STOP] ?: false,
      totalSelectedMillis = prefs[Keys.ACTIVE_RUN_TOTAL_MS] ?: 0L,
      endWallClockMs = prefs[Keys.ACTIVE_RUN_END_MS] ?: 0L,
      selectedPreset = preset,
      customHours = (prefs[Keys.ACTIVE_RUN_CUSTOM_H] ?: 1).coerceIn(0, 99),
      customMinutes = (prefs[Keys.ACTIVE_RUN_CUSTOM_M] ?: 30).coerceIn(0, 59),
    )
  }

  companion object {
    /**
     * Parses formats:
     * - socks5://user:pass@ip:port
     * - http://user:pass@ip:port
     * - https://user:pass@ip:port
     * - socks5://ip:port
     * - user:pass@ip:port
     * - ip:port:user:pass
     * - ip:port
     */
    fun parseProxyQuickString(raw: String, currentEnabled: Boolean): ProxyConfig? {
      val input = raw.trim()
      if (input.isBlank()) return null

      var working = input
      var protocol = ProxyProtocol.SOCKS5

      when {
        working.startsWith("socks5://", ignoreCase = true) -> {
          protocol = ProxyProtocol.SOCKS5
          working = working.substring(9)
        }
        working.startsWith("socks://", ignoreCase = true) -> {
          protocol = ProxyProtocol.SOCKS5
          working = working.substring(8)
        }
        working.startsWith("https://", ignoreCase = true) -> {
          protocol = ProxyProtocol.HTTPS
          working = working.substring(8)
        }
        working.startsWith("http://", ignoreCase = true) -> {
          protocol = ProxyProtocol.HTTP
          working = working.substring(7)
        }
      }

      working = working.substringBefore("/").trim()

      // Case 1: user:pass@host:port
      if (working.contains("@")) {
        val credsPart = working.substringBeforeLast("@")
        val hostPart = working.substringAfterLast("@")
        val hostPieces = hostPart.split(":")
        if (hostPieces.size != 2) return null
        val host = hostPieces[0].trim()
        val port = hostPieces[1].trim().toIntOrNull() ?: return null
        if (host.isBlank() || port !in 1..65535) return null
        val user = credsPart.substringBefore(":")
        val pass = if (credsPart.contains(":")) credsPart.substringAfter(":") else ""
        return ProxyConfig(
          enabled = currentEnabled,
          protocol = protocol,
          host = host,
          port = port,
          username = user,
          password = pass,
        )
      }

      // Case 2: ip:port:user:pass or ip:port
      val parts = working.split(":")
      return when {
        parts.size == 2 -> {
          val host = parts[0].trim()
          val port = parts[1].trim().toIntOrNull() ?: return null
          if (host.isBlank() || port !in 1..65535) return null
          ProxyConfig(
            enabled = currentEnabled,
            protocol = protocol,
            host = host,
            port = port,
            username = "",
            password = "",
          )
        }
        parts.size >= 4 -> {
          val host = parts[0].trim()
          val port = parts[1].trim().toIntOrNull() ?: return null
          if (host.isBlank() || port !in 1..65535) return null
          val user = parts[2].trim()
          val pass = parts.drop(3).joinToString(":")
          ProxyConfig(
            enabled = currentEnabled,
            protocol = protocol,
            host = host,
            port = port,
            username = user,
            password = pass,
          )
        }
        else -> null
      }
    }
  }
}
