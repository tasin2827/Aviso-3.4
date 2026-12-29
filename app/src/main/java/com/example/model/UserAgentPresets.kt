package com.example.model

import android.content.Context
import android.webkit.WebSettings

data class UserAgentPreset(
  val id: String,
  val label: String,
  val subtitle: String,
  val userAgent: String,
)

object UserAgentPresets {
  const val ID_DEVICE_DEFAULT = "device_default"
  const val ID_CUSTOM = "custom"

  val PRESETS: List<UserAgentPreset> =
    listOf(
      UserAgentPreset(
        id = ID_DEVICE_DEFAULT,
        label = "Device Default (Clean Chrome)",
        subtitle = "Strips WebView markers (; wv, Version/x.x)",
        userAgent = "",
      ),
      UserAgentPreset(
        id = "pixel_8_pro",
        label = "Pixel 8 Pro · Android 14",
        subtitle = "Chrome 131 Mobile",
        userAgent =
          "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.200 Mobile Safari/537.36",
      ),
      UserAgentPreset(
        id = "samsung_s24_ultra",
        label = "Samsung S24 Ultra · Android 14",
        subtitle = "Chrome 130 Mobile",
        userAgent =
          "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.6723.102 Mobile Safari/537.36",
      ),
      UserAgentPreset(
        id = "redmi_note_13",
        label = "Redmi Note 13 · Android 14",
        subtitle = "Chrome 129 Mobile",
        userAgent =
          "Mozilla/5.0 (Linux; Android 14; 2312DRA50G) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.6668.100 Mobile Safari/537.36",
      ),
      UserAgentPreset(
        id = "oneplus_12",
        label = "OnePlus 12 · Android 14",
        subtitle = "Chrome 131 Mobile",
        userAgent =
          "Mozilla/5.0 (Linux; Android 14; CPH2581) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36",
      ),
      UserAgentPreset(
        id = "iphone_15_safari",
        label = "iPhone 15 Pro · iOS 17",
        subtitle = "Safari Mobile",
        userAgent =
          "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1",
      ),
      UserAgentPreset(
        id = "desktop_chrome_win",
        label = "Windows 11 · Desktop Chrome",
        subtitle = "Chrome 131 Desktop",
        userAgent =
          "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
      ),
      UserAgentPreset(
        id = ID_CUSTOM,
        label = "Custom User-Agent",
        subtitle = "Enter your own UA string",
        userAgent = "",
      ),
    )

  fun cleanDefaultUserAgent(context: Context): String {
    val raw =
      runCatching { WebSettings.getDefaultUserAgent(context) }
        .getOrDefault(
          "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        )
    return raw
      .replace("; wv", "")
      .replace(Regex("Version/\\d+\\.\\d+\\s*"), "")
      .replace(Regex("\\s{2,}"), " ")
      .trim()
  }

  fun resolveUserAgent(
    context: Context,
    presetId: String,
    customUserAgent: String,
  ): String {
    return when {
      presetId == ID_CUSTOM && customUserAgent.isNotBlank() -> customUserAgent.trim()
      presetId == ID_DEVICE_DEFAULT -> cleanDefaultUserAgent(context)
      else ->
        PRESETS.firstOrNull { it.id == presetId && it.userAgent.isNotBlank() }?.userAgent
          ?: cleanDefaultUserAgent(context)
    }
  }

  fun labelFor(presetId: String): String =
    PRESETS.firstOrNull { it.id == presetId }?.label ?: "Device Default"
}
