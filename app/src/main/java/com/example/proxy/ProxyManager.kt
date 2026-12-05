package com.example.proxy

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.model.LogLevel
import com.example.model.ProxyConfig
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

  suspend fun testProxy(config: ProxyConfig): ProxyTestResult =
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
        val request = Request.Builder().url("https://api.ipify.org?format=json").get().build()
        client.newCall(request).execute().use { response ->
          val latency = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
          val body = response.body?.string().orEmpty()
          if (!response.isSuccessful) {
            if (_currentConfig.value.enabled && config.host == _currentConfig.value.host) {
              _proxyHealthy.value = false
              updateStatusPill(_currentConfig.value, false, null)
            }
            return@withContext ProxyTestResult(
              isTesting = false,
              success = false,
              latencyMs = latency,
              message = "Proxy HTTP ${response.code}: ${body.take(100)}",
            )
          }

          val ip = JSONObject(body).optString("ip", "").trim()
          if (ip.isBlank()) {
            return@withContext ProxyTestResult(
              isTesting = false,
              success = false,
              latencyMs = latency,
              message = "Unexpected ipify response: $body",
            )
          }

          if (_currentConfig.value.enabled && config.host == _currentConfig.value.host) {
            _proxyHealthy.value = true
            _leakBlocked.value = isLeakProtectionBlocking()
            _lastLatencyMs.value = latency
            updateStatusPill(_currentConfig.value, true, latency)
          }

          onLog(LogLevel.PROXY, "Verified IP $ip via ${config.protocol.label} in ${latency}ms")
          ProxyTestResult(
            isTesting = false,
            success = true,
            externalIp = ip,
            latencyMs = latency,
            message = "Verified via ${config.protocol.label} (${latency}ms)",
          )
        }
      } catch (e: Exception) {
        val msg = e.message ?: e.javaClass.simpleName
        if (_currentConfig.value.enabled && config.host == _currentConfig.value.host) {
          _proxyHealthy.value = false
          updateStatusPill(_currentConfig.value, false, null)
        }
        onLog(LogLevel.WARN, "Proxy test failed: $msg")
        ProxyTestResult(
          isTesting = false,
          success = false,
          message = msg,
        )
      } finally {
        tempBridge.destroy()
      }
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

  companion object {
    const val NORD_SOCKS_PORT = 1080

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

    suspend fun fetchDirectAppIp(): ProxyTestResult =
      withContext(Dispatchers.IO) {
        try {
          val client =
            OkHttpClient.Builder()
              .connectTimeout(12, TimeUnit.SECONDS)
              .readTimeout(12, TimeUnit.SECONDS)
              .build()
          val startMs = SystemClock.elapsedRealtime()
          val request = Request.Builder().url("https://api.ipify.org?format=json").get().build()
          client.newCall(request).execute().use { response ->
            val latency = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
              return@withContext ProxyTestResult(
                isTesting = false,
                success = false,
                latencyMs = latency,
                message = "HTTP ${response.code}: ${body.take(80)}",
              )
            }
            val ip = JSONObject(body).optString("ip", "").trim()
            if (ip.isBlank()) {
              return@withContext ProxyTestResult(
                isTesting = false,
                success = false,
                latencyMs = latency,
                message = "Unexpected response from ipify",
              )
            }
            ProxyTestResult(
              isTesting = false,
              success = true,
              externalIp = ip,
              latencyMs = latency,
              message = "Active App IP: $ip (${latency}ms)",
            )
          }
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
