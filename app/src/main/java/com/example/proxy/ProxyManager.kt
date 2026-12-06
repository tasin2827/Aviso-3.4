package com.example.proxy

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.model.LogLevel
import com.example.model.ProxyConfig
import com.example.model.ProxyProtocol
import com.example.model.ProxyTestResult
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

class ProxyManager(
  private val onLog: (LogLevel, String) -> Unit,
) {
  private val mainHandler = Handler(Looper.getMainLooper())
  private val mainExecutor = Executor { runnable -> mainHandler.post(runnable) }

  private val _currentConfig = MutableStateFlow(ProxyConfig())
  val currentConfig: StateFlow<ProxyConfig> = _currentConfig.asStateFlow()

  private val _proxyHealthy = MutableStateFlow(true)
  val proxyHealthy: StateFlow<Boolean> = _proxyHealthy.asStateFlow()

  private val _leakBlocked = MutableStateFlow(false)
  val leakBlocked: StateFlow<Boolean> = _leakBlocked.asStateFlow()

  private val _lastLatencyMs = MutableStateFlow<Long?>(null)
  val lastLatencyMs: StateFlow<Long?> = _lastLatencyMs.asStateFlow()

  private val _statusPill = MutableStateFlow("DIRECT IP")
  val statusPill: StateFlow<String> = _statusPill.asStateFlow()

  @Volatile private var proxyOverrideApplied: Boolean = false

  private val bridge =
    LocalProxyBridge { healthy, detail ->
      val cfg = _currentConfig.value
      if (cfg.enabled) {
        _proxyHealthy.value = healthy
        // Only enforce WebView-level request blocking when bridge or ProxyOverride itself is broken;
        // once ProxyOverride points to 127.0.0.1:<port>, LocalProxyBridge handles fail-closed routing
        // per request so transient third-party timeouts never deadlock WebView clicks/requests.
        val bridgeOrOverrideBroken = !cfg.isValid() || !proxyOverrideApplied || bridgePortSafe() <= 0
        _leakBlocked.value = bridgeOrOverrideBroken
        updateStatusPill(cfg, healthy, _lastLatencyMs.value)
        if (!healthy) {
          onLog(LogLevel.PROXY, "Proxy warning: $detail")
        }
      }
    }

  private fun bridgePortSafe(): Int = runCatching { bridge.localPort }.getOrDefault(-1)

  suspend fun applyProxyConfig(config: ProxyConfig) {
    _currentConfig.value = config
    if (!config.enabled) {
      proxyOverrideApplied = false
      _leakBlocked.value = false
      _proxyHealthy.value = true
      _lastLatencyMs.value = null
      _statusPill.value = "DIRECT IP"
      bridge.stop()
      clearWebViewProxyOverride()
      onLog(LogLevel.PROXY, "Proxy disabled -> DIRECT IP mode")
      return
    }

    if (!config.isValid()) {
      proxyOverrideApplied = false
      _proxyHealthy.value = false
      _leakBlocked.value = true
      _statusPill.value = "${config.protocol.label} · INVALID"
      bridge.stop()
      clearWebViewProxyOverride()
      onLog(LogLevel.PROXY, "Proxy enabled with invalid host/port -> Traffic blocked (No-Leak)")
      return
    }

    val port =
      withContext(Dispatchers.IO) {
        bridge.start(config)
      }

    // Apply WebView ProxyOverride BEFORE clearing leak block so no direct request slips through.
    val applied = setWebViewProxyOverride("127.0.0.1:$port")
    proxyOverrideApplied = applied

    if (applied) {
      _proxyHealthy.value = true
      _leakBlocked.value = false
      updateStatusPill(config, true, _lastLatencyMs.value)
      onLog(
        LogLevel.PROXY,
        "Bridge 127.0.0.1:$port -> ${config.protocol.label} ${config.maskedHost()}:${config.port}",
      )
    } else {
      _proxyHealthy.value = false
      _leakBlocked.value = true
      updateStatusPill(config, false, null)
      onLog(LogLevel.WARN, "WebView ProxyOverride unsupported on this WebView -> Blocking traffic")
    }
  }

  /**
   * Fail-closed guard at WebViewClient layer:
   * Blocks HTTP/HTTPS requests whenever Proxy is ON and either config is invalid,
   * the local bridge is not bound, or Chromium ProxyOverride failed to apply.
   */
  fun isLeakProtectionBlocking(): Boolean {
    val cfg = _currentConfig.value
    return cfg.enabled && (!cfg.isValid() || bridge.localPort <= 0 || !proxyOverrideApplied)
  }

  suspend fun testProxy(config: ProxyConfig): ProxyTestResult {
    val result = verifyProxyViaBridge(config)
    if (result.success == true) {
      if (_currentConfig.value.enabled && config.host == _currentConfig.value.host) {
        _proxyHealthy.value = true
        _leakBlocked.value = isLeakProtectionBlocking()
        _lastLatencyMs.value = result.latencyMs
        updateStatusPill(_currentConfig.value, true, result.latencyMs)
      }
      onLog(LogLevel.PROXY, "Verified IP ${result.externalIp} via ${config.protocol.label} in ${result.latencyMs}ms")
    } else {
      if (_currentConfig.value.enabled && config.host == _currentConfig.value.host) {
        _proxyHealthy.value = false
        updateStatusPill(_currentConfig.value, false, null)
      }
      onLog(LogLevel.WARN, "Proxy test failed: ${result.message}")
    }
    return result
  }

  private fun updateStatusPill(config: ProxyConfig, healthy: Boolean, latencyMs: Long?) {
    if (!config.enabled) {
      _statusPill.value = "DIRECT IP"
      return
    }
    val base = "${config.protocol.label} • ${config.maskedHost()}"
    _statusPill.value =
      when {
        isLeakProtectionBlocking() -> "$base • LOCKED"
        !healthy -> "$base • ERROR"
        latencyMs != null -> "$base • ${latencyMs}ms"
        else -> base
      }
  }

  private suspend fun setWebViewProxyOverride(proxyRule: String): Boolean =
    withContext(Dispatchers.Main) {
      if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
        return@withContext false
      }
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

  fun shutdown() {
    bridge.destroy()
  }

  data class NordVpnServer(
    val host: String,
    val label: String,
  ) {
    val displayText: String get() = "$label ($host)"
  }

  data class NordCountry(
    val id: Int,
    val name: String,
    val code: String,
    val flag: String,
  ) {
    val displayText: String get() = "$flag $name"
  }

  data class NordConnectResult(
    val success: Boolean,
    val config: ProxyConfig? = null,
    val country: NordCountry? = null,
    val externalIp: String = "",
    val verifiedCountry: String = "",
    val latencyMs: Long = 0L,
    val message: String = "",
  )

  companion object {
    const val NORD_PROXY_SSL_PORT = 89
    const val NORD_SOCKS_PORT = 1080

    @Volatile private var cachedCountries: List<NordCountry>? = null

    val NORD_SOCKS_SERVERS: List<NordVpnServer> =
      listOf(
        NordVpnServer("us.socks.nordhold.net", "USA"),
        NordVpnServer("new-york.us.socks.nordhold.net", "New York"),
        NordVpnServer("atlanta.us.socks.nordhold.net", "Atlanta"),
        NordVpnServer("chicago.us.socks.nordhold.net", "Chicago"),
        NordVpnServer("dallas.us.socks.nordhold.net", "Dallas"),
        NordVpnServer("los-angeles.us.socks.nordhold.net", "Los Angeles"),
        NordVpnServer("nl.socks.nordhold.net", "Netherlands"),
        NordVpnServer("amsterdam.nl.socks.nordhold.net", "Amsterdam"),
        NordVpnServer("se.socks.nordhold.net", "Sweden"),
        NordVpnServer("stockholm.se.socks.nordhold.net", "Stockholm"),
      )

    fun countryCodeToFlag(rawCode: String): String {
      val normalized =
        when (rawCode.trim().uppercase()) {
          "UK" -> "GB"
          else -> rawCode.trim().uppercase()
        }
      if (normalized.length != 2 || !normalized[0].isLetter() || !normalized[1].isLetter()) {
        return "🌐"
      }
      val first = Character.toChars(0x1F1E6 + (normalized[0].code - 'A'.code))
      val second = Character.toChars(0x1F1E6 + (normalized[1].code - 'A'.code))
      return String(first) + String(second)
    }

    private fun country(id: Int, name: String, code: String): NordCountry =
      NordCountry(id = id, name = name, code = code, flag = countryCodeToFlag(code))

    val NORD_FALLBACK_COUNTRIES: List<NordCountry> =
      listOf(
        country(228, "United States", "US"),
        country(227, "United Kingdom", "GB"),
        country(38, "Canada", "CA"),
        country(81, "Germany", "DE"),
        country(74, "France", "FR"),
        country(153, "Netherlands", "NL"),
        country(208, "Sweden", "SE"),
        country(13, "Australia", "AU"),
        country(108, "Japan", "JP"),
        country(195, "Singapore", "SG"),
        country(100, "India", "IN"),
        country(30, "Brazil", "BR"),
        country(106, "Italy", "IT"),
        country(202, "Spain", "ES"),
        country(174, "Poland", "PL"),
        country(209, "Switzerland", "CH"),
        country(163, "Norway", "NO"),
        country(58, "Denmark", "DK"),
        country(73, "Finland", "FI"),
        country(21, "Belgium", "BE"),
        country(14, "Austria", "AT"),
        country(104, "Ireland", "IE"),
        country(175, "Portugal", "PT"),
        country(57, "Czechia", "CZ"),
        country(179, "Romania", "RO"),
        country(97, "Hungary", "HU"),
        country(84, "Greece", "GR"),
        country(220, "Turkey", "TR"),
        country(200, "South Africa", "ZA"),
        country(140, "Mexico", "MX"),
        country(10, "Argentina", "AR"),
        country(43, "Chile", "CL"),
        country(47, "Colombia", "CO"),
        country(114, "South Korea", "KR"),
        country(96, "Hong Kong", "HK"),
        country(211, "Taiwan", "TW"),
        country(101, "Indonesia", "ID"),
        country(131, "Malaysia", "MY"),
        country(214, "Thailand", "TH"),
        country(234, "Vietnam", "VN"),
        country(172, "Philippines", "PH"),
        country(156, "New Zealand", "NZ"),
        country(105, "Israel", "IL"),
        country(226, "United Arab Emirates", "AE"),
        country(225, "Ukraine", "UA"),
        country(33, "Bulgaria", "BG"),
        country(54, "Croatia", "HR"),
        country(192, "Serbia", "RS"),
        country(196, "Slovakia", "SK"),
        country(197, "Slovenia", "SI"),
        country(68, "Estonia", "EE"),
        country(119, "Latvia", "LV"),
        country(124, "Lithuania", "LT"),
        country(126, "Luxembourg", "LU"),
        country(99, "Iceland", "IS"),
        country(143, "Moldova", "MD"),
        country(2, "Albania", "AL"),
        country(27, "Bosnia and Herzegovina", "BA"),
        country(56, "Cyprus", "CY"),
        country(80, "Georgia", "GE"),
        country(110, "Kazakhstan", "KZ"),
        country(160, "North Macedonia", "MK"),
        country(51, "Costa Rica", "CR"),
        country(169, "Panama", "PA"),
        country(171, "Peru", "PE"),
      )

    suspend fun fetchNordCountries(): List<NordCountry> =
      withContext(Dispatchers.IO) {
        cachedCountries?.let { if (it.isNotEmpty()) return@withContext it }
        try {
          val client =
            OkHttpClient.Builder()
              .connectTimeout(10, TimeUnit.SECONDS)
              .readTimeout(10, TimeUnit.SECONDS)
              .build()
          val req =
            Request.Builder()
              .url("https://api.nordvpn.com/v1/servers/countries")
              .header("Accept", "application/json")
              .get()
              .build()
          client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || body.isBlank()) {
              return@withContext NORD_FALLBACK_COUNTRIES
            }
            val arr = JSONArray(body)
            val parsed = ArrayList<NordCountry>(arr.length())
            for (i in 0 until arr.length()) {
              val obj = arr.optJSONObject(i) ?: continue
              val id = obj.optInt("id", -1)
              val name = obj.optString("name", "").trim()
              val code = obj.optString("code", "").trim()
              if (id > 0 && name.isNotBlank()) {
                parsed.add(NordCountry(id = id, name = name, code = code, flag = countryCodeToFlag(code)))
              }
            }
            if (parsed.isNotEmpty()) {
              val sorted = parsed.sortedBy { it.name.lowercase() }
              cachedCountries = sorted
              return@withContext sorted
            }
          }
        } catch (_: Exception) {
          // Offline fallback
        }
        NORD_FALLBACK_COUNTRIES
      }

    private fun queryNordRecommendedHostname(
      client: OkHttpClient,
      technologyId: String,
      countryId: Int,
    ): String? {
      val url =
        "https://api.nordvpn.com/v1/servers/recommendations" +
          "?filters[servers_technologies][identifier]=$technologyId" +
          "&filters[country_id]=$countryId&limit=1"
      val req = Request.Builder().url(url).header("Accept", "application/json").get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return null
        val body = resp.body?.string().orEmpty()
        if (body.isBlank()) return null
        val arr = JSONArray(body)
        if (arr.length() == 0) return null
        val hostname = arr.getJSONObject(0).optString("hostname", "").trim()
        return hostname.takeIf { it.isNotBlank() }
      }
    }

    suspend fun connectNordCountry(
      country: NordCountry,
      username: String,
      password: String,
    ): NordConnectResult =
      withContext(Dispatchers.IO) {
        val cleanUser = username.trim()
        if (cleanUser.isBlank() || password.isBlank()) {
          return@withContext NordConnectResult(
            success = false,
            country = country,
            message = "Enter NordVPN Service Username & Password first (from Manual Setup).",
          )
        }

        val apiClient =
          OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        val candidateConfig =
          try {
            val sslHost = queryNordRecommendedHostname(apiClient, "proxy_ssl", country.id)
            if (sslHost != null) {
              ProxyConfig(
                enabled = true,
                protocol = ProxyProtocol.HTTPS,
                host = sslHost,
                port = NORD_PROXY_SSL_PORT,
                username = cleanUser,
                password = password,
              )
            } else {
              val socksHost = queryNordRecommendedHostname(apiClient, "socks", country.id)
              if (socksHost != null) {
                ProxyConfig(
                  enabled = true,
                  protocol = ProxyProtocol.SOCKS5,
                  host = socksHost,
                  port = NORD_SOCKS_PORT,
                  username = cleanUser,
                  password = password,
                )
              } else {
                null
              }
            }
          } catch (e: Exception) {
            return@withContext NordConnectResult(
              success = false,
              country = country,
              message = "Failed to fetch ${country.name} server: ${e.message ?: e.javaClass.simpleName}",
            )
          }

        if (candidateConfig == null) {
          return@withContext NordConnectResult(
            success = false,
            country = country,
            message = "No proxy_ssl (Port 89) or SOCKS5 server available for ${country.name}. Pick another country.",
          )
        }

        val verification = verifyProxyViaBridge(candidateConfig)
        if (verification.success != true) {
          return@withContext NordConnectResult(
            success = false,
            config = candidateConfig,
            country = country,
            latencyMs = verification.latencyMs,
            message = verification.message.ifBlank { "NordVPN authentication/connection failed" },
          )
        }

        val detectedCountry =
          verification.message
            .substringAfter("CONNECTED • ", "")
            .substringBefore(" (IP:")
            .trim()
            .ifBlank { country.name }

        NordConnectResult(
          success = true,
          config = candidateConfig,
          country = country,
          externalIp = verification.externalIp,
          verifiedCountry = detectedCountry,
          latencyMs = verification.latencyMs,
          message = "CONNECTED • $detectedCountry (IP: ${verification.externalIp})",
        )
      }

    private fun parseIpAndCountry(client: OkHttpClient): Pair<String, String> {
      runCatching {
        val req = Request.Builder().url("https://ipwho.is/").header("Accept", "application/json").get().build()
        client.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty()
          if (resp.isSuccessful && body.isNotBlank()) {
            val json = JSONObject(body)
            val ok = json.optBoolean("success", true)
            val ip = json.optString("ip", "").trim()
            val country = json.optString("country", "").trim()
            if (ok && ip.isNotBlank()) {
              return ip to country
            }
          }
        }
      }
      val fallbackReq = Request.Builder().url("https://api.ipify.org?format=json").get().build()
      client.newCall(fallbackReq).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          throw IllegalStateException("HTTP ${resp.code}: ${body.take(80)}")
        }
        val ip = JSONObject(body).optString("ip", "").trim()
        if (ip.isBlank()) {
          throw IllegalStateException("Unexpected IP verification response")
        }
        return ip to ""
      }
    }

    suspend fun verifyProxyViaBridge(config: ProxyConfig): ProxyTestResult =
      withContext(Dispatchers.IO) {
        if (!config.isValid()) {
          return@withContext ProxyTestResult(
            isTesting = false,
            success = false,
            message = "Enter a valid proxy host and port (1-65535)",
          )
        }

        val tempBridge = LocalProxyBridge()
        try {
          val port = tempBridge.start(config)
          val client =
            OkHttpClient.Builder()
              .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
              .connectTimeout(15, TimeUnit.SECONDS)
              .readTimeout(15, TimeUnit.SECONDS)
              .writeTimeout(15, TimeUnit.SECONDS)
              .build()

          val startMs = SystemClock.elapsedRealtime()
          val (ip, country) = parseIpAndCountry(client)
          val latency = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
          val msg =
            if (country.isNotBlank()) {
              "CONNECTED • $country (IP: $ip) · ${latency}ms"
            } else {
              "Verified via ${config.protocol.label} (${latency}ms)"
            }
          ProxyTestResult(
            isTesting = false,
            success = true,
            externalIp = ip,
            latencyMs = latency,
            message = msg,
          )
        } catch (e: Exception) {
          val bridgeErr = tempBridge.lastErrorDetail.trim()
          val rawMsg = e.message ?: e.javaClass.simpleName
          val msg =
            when {
              bridgeErr.contains("407") || bridgeErr.contains("authentication", ignoreCase = true) ->
                "Authentication failed ($bridgeErr) — verify Service Username & Password"
              bridgeErr.isNotBlank() && (rawMsg.contains("502") || rawMsg.contains("authenticate", ignoreCase = true)) ->
                bridgeErr
              else -> rawMsg
            }
          ProxyTestResult(
            isTesting = false,
            success = false,
            message = msg,
          )
        } finally {
          tempBridge.destroy()
        }
      }

    suspend fun fetchDirectAppIp(): ProxyTestResult =
      withContext(Dispatchers.IO) {
        try {
          val client =
            OkHttpClient.Builder()
              .connectTimeout(12, TimeUnit.SECONDS)
              .readTimeout(12, TimeUnit.SECONDS)
              .build()
          val startMs = SystemClock.elapsedRealtime()
          val (ip, country) = parseIpAndCountry(client)
          val latency = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
          val msg =
            if (country.isNotBlank()) {
              "App IP: $ip · $country (${latency}ms)"
            } else {
              "Active App IP: $ip (${latency}ms)"
            }
          ProxyTestResult(
            isTesting = false,
            success = true,
            externalIp = ip,
            latencyMs = latency,
            message = msg,
          )
        } catch (e: Exception) {
          ProxyTestResult(
            isTesting = false,
            success = false,
            message = e.message ?: e.javaClass.simpleName,
          )
        }
      }
  }
}
