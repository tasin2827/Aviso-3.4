package com.example.proxy

import android.util.Base64
import com.example.model.ProxyConfig
import com.example.model.ProxyProtocol
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Embedded localhost HTTP/CONNECT proxy server (127.0.0.1:<port>) that tunnels all WebView
 * and diagnostic traffic upstream to SOCKS5 (RFC 1928 + RFC 1929 Username/Password auth)
 * or HTTP/HTTPS proxies (with Basic Proxy-Authorization).
 *
 * Strictly fail-closed: if the upstream proxy is unreachable or fails auth, it returns
 * 502 Bad Gateway and NEVER falls back to direct device connections.
 *
 * Uses raw byte-stream HTTP header scanning (never BufferedReader/Scanner) so zero initial
 * TLS ClientHello bytes are ever buffered or dropped during HTTPS CONNECT handshakes.
 */
class LocalProxyBridge(
  private val onHealthChanged: (healthy: Boolean, detail: String) -> Unit = { _, _ -> },
) {
  private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
  private var serverSocket: ServerSocket? = null
  private var acceptJob: Job? = null
  private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
  private val running = AtomicBoolean(false)

  @Volatile private var currentConfig: ProxyConfig = ProxyConfig()
  @Volatile var lastErrorDetail: String = ""
    private set

  val localPort: Int
    get() = serverSocket?.localPort ?: -1

  fun start(config: ProxyConfig): Int {
    val prev = currentConfig
    currentConfig = config
    if (running.get() && serverSocket != null && !serverSocket!!.isClosed) {
      if (prev != config) {
        closeActiveTunnels()
      }
      return localPort
    }

    stop()

    // Bind strictly to IPv4 loopback (127.0.0.1) so Android Chromium ProxyController routes cleanly.
    val server = ServerSocket(0, 128, InetAddress.getByName("127.0.0.1"))
    serverSocket = server
    running.set(true)

    acceptJob =
      scope.launch {
        while (isActive && running.get() && !server.isClosed) {
          try {
            val client = server.accept()
            activeSockets.add(client)
            launch { handleClient(client) }
          } catch (_: IOException) {
            if (!running.get() || server.isClosed) break
          }
        }
      }

    return server.localPort
  }

  fun updateConfig(config: ProxyConfig) {
    val prev = currentConfig
    currentConfig = config
    if (prev != config) {
      closeActiveTunnels()
    }
  }

  private fun closeActiveTunnels() {
    val server = serverSocket
    activeSockets.forEach { sock ->
      runCatching { sock.close() }
    }
    activeSockets.clear()
    if (server != null && server.isClosed) {
      running.set(false)
    }
  }

  fun stop() {
    running.set(false)
    acceptJob?.cancel()
    acceptJob = null
    runCatching { serverSocket?.close() }
    serverSocket = null
    activeSockets.forEach { sock -> runCatching { sock.close() } }
    activeSockets.clear()
  }

  fun destroy() {
    stop()
    scope.cancel()
  }

  private suspend fun handleClient(client: Socket) {
    var upstream: Socket? = null
    try {
      runCatching {
        client.tcpNoDelay = true
        client.soTimeout = 30_000
      }
      val clientIn = client.getInputStream()
      val clientOut = client.getOutputStream()

      // Read initial request header purely as raw bytes; return silently on idle preconnect EOF/timeout.
      val headerResult =
        try {
          readHttpHeaderBlock(clientIn, ignoreInitialTimeout = true)
        } catch (_: SocketTimeoutException) {
          return
        }
      if (headerResult == null) return

      val headerText = String(headerResult.headerBytes, StandardCharsets.ISO_8859_1)
      val lines = headerText.split("\r\n")
      if (lines.isEmpty()) return

      val requestLine = lines[0].trim()
      val parts = requestLine.split(" ")
      if (parts.size < 3) {
        sendBadGateway(clientOut, "Malformed HTTP request line")
        return
      }

      val method = parts[0].uppercase()
      val target = parts[1]
      val httpVersion = parts[2]
      val headers = lines.drop(1).filter { it.contains(":") }

      val config = currentConfig
      if (!config.isValid()) {
        onHealthChanged(false, "Invalid proxy host/port configuration")
        sendBadGateway(clientOut, "Invalid proxy configuration")
        return
      }

      if (method == "CONNECT") {
        val (targetHost, targetPort) = parseHostPort(target, 443)
        if (targetHost.isBlank()) {
          sendBadGateway(clientOut, "Missing CONNECT target host")
          return
        }

        val upstreamConn =
          connectThroughUpstream(
            config = config,
            targetHost = targetHost,
            targetPort = targetPort,
            isConnectMethod = true,
            clientOut = clientOut,
          ) ?: return
        upstream = upstreamConn.socket

        // Always confirm tunnel establishment cleanly to WebView for SOCKS5, HTTP, and HTTPS TLS upstream.
        clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
        if (upstreamConn.leftover.isNotEmpty()) {
          clientOut.write(upstreamConn.leftover)
        }
        clientOut.flush()

        if (headerResult.leftover.isNotEmpty()) {
          upstream.getOutputStream().write(headerResult.leftover)
          upstream.getOutputStream().flush()
        }

        lastErrorDetail = ""
        onHealthChanged(true, "${config.protocol.label} tunnel active")
        pumpBidirectional(client, upstream)
      } else {
        val uri = runCatching { URI(target) }.getOrNull()
        val hostHeader =
          headers.firstOrNull { it.startsWith("Host:", ignoreCase = true) }?.substringAfter(":")?.trim()
        val rawAuthority = uri?.rawAuthority?.takeIf { it.isNotBlank() } ?: hostHeader ?: ""
        val defaultPort = if (uri?.scheme.equals("https", ignoreCase = true)) 443 else 80
        val (targetHost, targetPort) = parseHostPort(rawAuthority, defaultPort)

        if (targetHost.isBlank()) {
          sendBadGateway(clientOut, "Missing target host")
          return
        }

        if (config.protocol == ProxyProtocol.SOCKS5) {
          val upstreamConn =
            connectThroughUpstream(
              config = config,
              targetHost = targetHost,
              targetPort = targetPort,
              isConnectMethod = false,
              clientOut = clientOut,
            ) ?: return
          upstream = upstreamConn.socket

          val path =
            buildString {
              val rawPath = uri?.rawPath?.takeIf { it.isNotEmpty() } ?: if (target.startsWith("/")) target.substringBefore("?") else "/"
              append(rawPath)
              val rawQuery = uri?.rawQuery ?: if (target.startsWith("/") && target.contains("?")) target.substringAfter("?") else null
              if (!rawQuery.isNullOrEmpty()) {
                append("?").append(rawQuery)
              }
            }
          val rewritten = buildRewrittenHttpRequest(method, path, httpVersion, headers, targetHost, targetPort)
          val upOut = upstream.getOutputStream()
          upOut.write(rewritten)
          if (headerResult.leftover.isNotEmpty()) {
            upOut.write(headerResult.leftover)
          }
          upOut.flush()
        } else {
          upstream =
            try {
              openUpstreamProxySocket(config).also { activeSockets.add(it) }
            } catch (e: Exception) {
              val err = e.message ?: "Upstream proxy unreachable"
              if (isProxyInfraFailure(e)) {
                onHealthChanged(false, err)
              }
              sendBadGateway(clientOut, err)
              return
            }

          val fullTargetUrl =
            if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
              requestLine
            } else {
              val scheme = if (targetPort == 443) "https" else "http"
              val portSuffix = if ((scheme == "http" && targetPort == 80) || (scheme == "https" && targetPort == 443)) "" else ":$targetPort"
              val hostFormatted = if (targetHost.contains(":") && !targetHost.startsWith("[")) "[$targetHost]" else targetHost
              "$method $scheme://$hostFormatted$portSuffix$target $httpVersion"
            }

          val forwarded = buildUpstreamProxyHttpRequest(fullTargetUrl, headers, config)
          val upOut = upstream.getOutputStream()
          upOut.write(forwarded)
          if (headerResult.leftover.isNotEmpty()) {
            upOut.write(headerResult.leftover)
          }
          upOut.flush()
        }

        onHealthChanged(true, "${config.protocol.label} HTTP active")
        pumpBidirectional(client, upstream)
      }
    } catch (e: Exception) {
      val msg = e.message ?: e.javaClass.simpleName
      if (isProxyInfraFailure(e)) {
        onHealthChanged(false, "Proxy error: $msg")
      }
      runCatching {
        if (!client.isClosed) {
          sendBadGateway(client.getOutputStream(), msg)
        }
      }
    } finally {
      runCatching { upstream?.close() }
      upstream?.let { activeSockets.remove(it) }
      runCatching { client.close() }
      activeSockets.remove(client)
    }
  }

  private fun isTlsUpstream(config: ProxyConfig): Boolean {
    val host = config.host.trim()
    return config.protocol == ProxyProtocol.HTTPS ||
      (config.port == 89 && host.endsWith(".nordvpn.com", ignoreCase = true))
  }

  private fun openUpstreamProxySocket(config: ProxyConfig): Socket {
    val connectTimeoutMs = 15_000
    val handshakeTimeoutMs = 20_000
    val host = config.host.trim()
    return if (isTlsUpstream(config)) {
      val base = Socket()
      base.tcpNoDelay = true
      base.connect(InetSocketAddress(host, config.port), connectTimeoutMs)
      base.soTimeout = handshakeTimeoutMs
      val ssl =
        (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(
          base,
          host,
          config.port,
          true,
        ) as SSLSocket
      ssl.tcpNoDelay = true
      ssl.soTimeout = handshakeTimeoutMs
      ssl.startHandshake()
      ssl
    } else {
      val socket = Socket()
      socket.tcpNoDelay = true
      socket.connect(InetSocketAddress(host, config.port), connectTimeoutMs)
      socket.soTimeout = handshakeTimeoutMs
      socket
    }
  }

  private data class UpstreamConnection(
    val socket: Socket,
    val leftover: ByteArray,
  )

  private fun connectThroughUpstream(
    config: ProxyConfig,
    targetHost: String,
    targetPort: Int,
    isConnectMethod: Boolean,
    clientOut: OutputStream,
  ): UpstreamConnection? {
    val upstream =
      try {
        openUpstreamProxySocket(config)
      } catch (e: Exception) {
        val err = e.message ?: "Upstream proxy unreachable"
        lastErrorDetail = err
        onHealthChanged(false, err)
        sendBadGateway(clientOut, err)
        return null
      }

    activeSockets.add(upstream)

    return try {
      val leftover =
        when (config.protocol) {
          ProxyProtocol.SOCKS5 -> {
            performSocks5Handshake(upstream, config, targetHost, targetPort)
            ByteArray(0)
          }
          ProxyProtocol.HTTP,
          ProxyProtocol.HTTPS -> {
            if (isConnectMethod) {
              performHttpProxyConnect(upstream, config, targetHost, targetPort)
            } else {
              ByteArray(0)
            }
          }
        }
      UpstreamConnection(upstream, leftover)
    } catch (e: ProxyAuthOrInfraException) {
      runCatching { upstream.close() }
      activeSockets.remove(upstream)
      val err = e.message ?: "Proxy handshake/auth failed"
      lastErrorDetail = err
      onHealthChanged(false, err)
      sendBadGateway(clientOut, err)
      null
    } catch (e: Exception) {
      runCatching { upstream.close() }
      activeSockets.remove(upstream)
      val err = e.message ?: "Target tunnel rejected"
      // Only penalize bridge health for proxy infrastructure/auth failures, not per-target rejections
      if (isProxyInfraFailure(e)) {
        lastErrorDetail = err
        onHealthChanged(false, err)
      }
      sendBadGateway(clientOut, err)
      null
    }
  }

  private class ProxyAuthOrInfraException(message: String) : IOException(message)

  private fun performSocks5Handshake(
    socket: Socket,
    config: ProxyConfig,
    targetHost: String,
    targetPort: Int,
  ) {
    val input = socket.getInputStream()
    val output = socket.getOutputStream()

    val hasAuth = config.username.isNotEmpty() || config.password.isNotEmpty()
    // RFC 1928 Greeting: offer both 0x00 and 0x02 when credentials exist; otherwise 0x00
    if (hasAuth) {
      output.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
    } else {
      output.write(byteArrayOf(0x05, 0x01, 0x00))
    }
    output.flush()

    val greetingResp = readExact(input, 2)
    if (greetingResp[0] != 0x05.toByte()) {
      throw ProxyAuthOrInfraException("Invalid SOCKS5 version response: ${greetingResp[0]}")
    }

    when (val chosenMethod = greetingResp[1].toInt() and 0xFF) {
      0x00 -> {
        // No authentication required
      }
      0x02 -> {
        // RFC 1929 Username / Password auth
        val userBytes = config.username.toByteArray(StandardCharsets.UTF_8)
        val passBytes = config.password.toByteArray(StandardCharsets.UTF_8)
        if (userBytes.size > 255 || passBytes.size > 255) {
          throw ProxyAuthOrInfraException("SOCKS5 credentials exceed 255 bytes")
        }
        val authPacket = ByteArrayOutputStream()
        authPacket.write(0x01)
        authPacket.write(userBytes.size)
        authPacket.write(userBytes)
        authPacket.write(passBytes.size)
        authPacket.write(passBytes)
        output.write(authPacket.toByteArray())
        output.flush()

        val authResp = readExact(input, 2)
        if (authResp[1] != 0x00.toByte()) {
          throw ProxyAuthOrInfraException("SOCKS5 authentication failed (status=${authResp[1].toInt() and 0xFF})")
        }
      }
      0xFF -> throw ProxyAuthOrInfraException("SOCKS5 proxy rejected authentication methods")
      else -> throw ProxyAuthOrInfraException("Unsupported SOCKS5 auth method: $chosenMethod")
    }

    // RFC 1928 CONNECT request
    val cleanHost = targetHost.trim().removePrefix("[").removeSuffix("]")
    val connectPacket = ByteArrayOutputStream()
    connectPacket.write(0x05) // VER
    connectPacket.write(0x01) // CMD: CONNECT
    connectPacket.write(0x00) // RSV

    val ipv4Literal = parseIpv4LiteralOrNull(cleanHost)
    val ipv6Literal = if (ipv4Literal == null) parseIpv6LiteralOrNull(cleanHost) else null
    when {
      ipv4Literal != null -> {
        connectPacket.write(0x01) // ATYP IPv4
        connectPacket.write(ipv4Literal)
      }
      ipv6Literal != null -> {
        connectPacket.write(0x04) // ATYP IPv6
        connectPacket.write(ipv6Literal)
      }
      else -> {
        // Remote DNS resolution via SOCKS5 ATYP=0x03 (ZERO local DNS leak)
        val hostBytes = cleanHost.toByteArray(StandardCharsets.UTF_8)
        if (hostBytes.size > 255) throw IOException("Target hostname too long")
        connectPacket.write(0x03)
        connectPacket.write(hostBytes.size)
        connectPacket.write(hostBytes)
      }
    }

    connectPacket.write((targetPort ushr 8) and 0xFF)
    connectPacket.write(targetPort and 0xFF)
    output.write(connectPacket.toByteArray())
    output.flush()

    val replyHead = readExact(input, 4)
    if (replyHead[0] != 0x05.toByte()) {
      throw ProxyAuthOrInfraException("Invalid SOCKS5 connect reply version")
    }
    val rep = replyHead[1].toInt() and 0xFF
    if (rep != 0x00) {
      throw IOException("SOCKS5 CONNECT rejected (rep=0x${rep.toString(16)})")
    }

    // Properly drain BND.ADDR + BND.PORT before starting TLS/HTTP stream pump
    when (val atyp = replyHead[3].toInt() and 0xFF) {
      0x01 -> readExact(input, 4 + 2)
      0x03 -> {
        val len = readExact(input, 1)[0].toInt() and 0xFF
        readExact(input, len + 2)
      }
      0x04 -> readExact(input, 16 + 2)
      else -> throw ProxyAuthOrInfraException("Unknown SOCKS5 ATYP: $atyp")
    }
  }

  private fun performHttpProxyConnect(
    upstream: Socket,
    config: ProxyConfig,
    targetHost: String,
    targetPort: Int,
  ): ByteArray {
    val upOut = upstream.getOutputStream()
    val upIn = upstream.getInputStream()

    val authority =
      if (targetHost.contains(":") && !targetHost.startsWith("[")) {
        "[$targetHost]:$targetPort"
      } else {
        "$targetHost:$targetPort"
      }

    val req =
      buildString {
        append("CONNECT ").append(authority).append(" HTTP/1.1\r\n")
        append("Host: ").append(authority).append("\r\n")
        if (config.username.isNotEmpty() || config.password.isNotEmpty()) {
          val creds = "${config.username}:${config.password}".toByteArray(StandardCharsets.UTF_8)
          val encoded = Base64.encodeToString(creds, Base64.NO_WRAP)
          append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
        }
        append("Proxy-Connection: Keep-Alive\r\n")
        append("\r\n")
      }
    upOut.write(req.toByteArray(StandardCharsets.ISO_8859_1))
    upOut.flush()

    val respHeader =
      readHttpHeaderBlock(upIn, ignoreInitialTimeout = false)
        ?: throw ProxyAuthOrInfraException("Empty CONNECT response from ${config.protocol.label} proxy")
    val respText = String(respHeader.headerBytes, StandardCharsets.ISO_8859_1)
    val statusLine = respText.substringBefore("\r\n")
    val code = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: 502

    if (code == 407) {
      throw ProxyAuthOrInfraException("${config.protocol.label} proxy authentication required (407)")
    }
    if (code !in 200..299) {
      throw IOException("${config.protocol.label} proxy rejected CONNECT: $statusLine")
    }

    return respHeader.leftover
  }

  private fun buildRewrittenHttpRequest(
    method: String,
    path: String,
    version: String,
    headers: List<String>,
    targetHost: String,
    targetPort: Int,
  ): ByteArray {
    val sb = StringBuilder()
    sb.append(method).append(" ").append(path).append(" ").append(version).append("\r\n")
    var hasHost = false
    var isUpgrade = false
    for (h in headers) {
      val name = h.substringBefore(":").trim().lowercase()
      if (name == "upgrade") isUpgrade = true
      if (name == "proxy-connection" || name == "proxy-authorization") continue
      if (name == "connection" && !isUpgrade) continue
      if (name == "host") hasHost = true
      sb.append(h).append("\r\n")
    }
    if (!hasHost) {
      val hostVal = if (targetPort == 80) targetHost else "$targetHost:$targetPort"
      sb.append("Host: ").append(hostVal).append("\r\n")
    }
    if (!isUpgrade) {
      sb.append("Connection: close\r\n")
    }
    sb.append("\r\n")
    return sb.toString().toByteArray(StandardCharsets.ISO_8859_1)
  }

  private fun buildUpstreamProxyHttpRequest(
    requestLine: String,
    headers: List<String>,
    config: ProxyConfig,
  ): ByteArray {
    val sb = StringBuilder()
    sb.append(requestLine).append("\r\n")
    var isUpgrade = false
    for (h in headers) {
      val name = h.substringBefore(":").trim().lowercase()
      if (name == "upgrade") isUpgrade = true
      if (name == "proxy-authorization" || name == "proxy-connection") continue
      if (name == "connection" && !isUpgrade) continue
      sb.append(h).append("\r\n")
    }
    if (config.username.isNotEmpty() || config.password.isNotEmpty()) {
      val creds = "${config.username}:${config.password}".toByteArray(StandardCharsets.UTF_8)
      val encoded = Base64.encodeToString(creds, Base64.NO_WRAP)
      sb.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
    }
    sb.append("Proxy-Connection: keep-alive\r\n")
    if (!isUpgrade) {
      sb.append("Connection: close\r\n")
    }
    sb.append("\r\n")
    return sb.toString().toByteArray(StandardCharsets.ISO_8859_1)
  }

  private suspend fun pumpBidirectional(client: Socket, upstream: Socket) = coroutineScope {
    runCatching {
      client.soTimeout = 120_000
      upstream.soTimeout = 120_000
    }
    val job1 =
      launch(Dispatchers.IO) {
        copyStream(client.getInputStream(), upstream.getOutputStream())
        if (upstream !is SSLSocket) {
          runCatching { upstream.shutdownOutput() }
        }
      }
    val job2 =
      launch(Dispatchers.IO) {
        copyStream(upstream.getInputStream(), client.getOutputStream())
        if (client !is SSLSocket) {
          runCatching { client.shutdownOutput() }
        }
      }
    job1.join()
    job2.join()
  }

  private fun copyStream(input: InputStream, output: OutputStream) {
    val buf = ByteArray(16 * 1024)
    try {
      while (true) {
        val read = input.read(buf)
        if (read == -1) break
        if (read > 0) {
          output.write(buf, 0, read)
          output.flush()
        }
      }
    } catch (_: IOException) {
      // Stream closed or timed out cleanly
    }
  }

  private data class HeaderReadResult(val headerBytes: ByteArray, val leftover: ByteArray)

  private fun readHttpHeaderBlock(input: InputStream, ignoreInitialTimeout: Boolean): HeaderReadResult? {
    val buffer = ByteArrayOutputStream()
    val tmp = ByteArray(2048)
    var total = 0
    while (total < 65_536) {
      val read =
        try {
          input.read(tmp)
        } catch (e: SocketTimeoutException) {
          if (ignoreInitialTimeout && total == 0) return null
          throw e
        }
      if (read == -1) return null
      buffer.write(tmp, 0, read)
      total += read
      val raw = buffer.toByteArray()
      val sepIdx = findHeaderEnd(raw)
      if (sepIdx >= 0) {
        val headerOnly = raw.copyOfRange(0, sepIdx)
        val leftover = raw.copyOfRange(sepIdx + 4, raw.size)
        return HeaderReadResult(headerOnly, leftover)
      }
    }
    throw IOException("HTTP header exceeded 64KB")
  }

  private fun findHeaderEnd(data: ByteArray): Int {
    for (i in 0..data.size - 4) {
      if (
        data[i] == '\r'.code.toByte() &&
          data[i + 1] == '\n'.code.toByte() &&
          data[i + 2] == '\r'.code.toByte() &&
          data[i + 3] == '\n'.code.toByte()
      ) {
        return i
      }
    }
    return -1
  }

  private fun readExact(input: InputStream, count: Int): ByteArray {
    val buf = ByteArray(count)
    var offset = 0
    while (offset < count) {
      val n = input.read(buf, offset, count - offset)
      if (n == -1) throw IOException("Unexpected EOF from proxy upstream")
      offset += n
    }
    return buf
  }

  private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int> {
    val clean = authority.trim()
    if (clean.startsWith("[")) {
      val endBracket = clean.indexOf(']')
      if (endBracket > 0) {
        val host = clean.substring(1, endBracket)
        val port = clean.substring(endBracket + 1).removePrefix(":").toIntOrNull() ?: defaultPort
        return host to port
      }
    }
    val colonIdx = clean.lastIndexOf(':')
    val firstColonIdx = clean.indexOf(':')
    return if (colonIdx > 0 && colonIdx == firstColonIdx) {
      val host = clean.substring(0, colonIdx)
      val port = clean.substring(colonIdx + 1).toIntOrNull() ?: defaultPort
      host to port
    } else if (colonIdx > 0 && clean.substring(colonIdx + 1).all { it.isDigit() } && clean.count { it == ':' } == 1) {
      val host = clean.substring(0, colonIdx)
      val port = clean.substring(colonIdx + 1).toIntOrNull() ?: defaultPort
      host to port
    } else {
      clean to defaultPort
    }
  }

  private fun parseIpv4LiteralOrNull(host: String): ByteArray? {
    val parts = host.split(".")
    if (parts.size != 4) return null
    val bytes = ByteArray(4)
    for (i in 0 until 4) {
      val v = parts[i].toIntOrNull() ?: return null
      if (v !in 0..255) return null
      bytes[i] = v.toByte()
    }
    return runCatching { (InetAddress.getByAddress(bytes) as Inet4Address).address }.getOrNull()
  }

  private fun parseIpv6LiteralOrNull(host: String): ByteArray? {
    if (!host.contains(':')) return null
    val clean = host.removePrefix("[").removeSuffix("]")
    if (clean.any { !it.isDigit() && it !in 'a'..'f' && it !in 'A'..'F' && it != ':' && it != '.' }) {
      return null
    }
    return runCatching {
      val addr = InetAddress.getByName(clean)
      if (addr is Inet6Address) addr.address else null
    }.getOrNull()
  }

  private fun isProxyInfraFailure(e: Throwable): Boolean {
    return e is ProxyAuthOrInfraException ||
      e is ConnectException ||
      e is UnknownHostException ||
      e is SSLException
  }

  private fun sendBadGateway(out: OutputStream, reason: String) {
    runCatching {
      val safeReason = reason.replace("\r", " ").replace("\n", " ").take(120)
      val body = "Proxy Tunnel Error (Fail-Closed No-Leak): $safeReason"
      val resp =
        "HTTP/1.1 502 Bad Gateway\r\n" +
          "Content-Type: text/plain; charset=utf-8\r\n" +
          "Content-Length: ${body.toByteArray(StandardCharsets.UTF_8).size}\r\n" +
          "Connection: close\r\n\r\n$body"
      out.write(resp.toByteArray(StandardCharsets.UTF_8))
      out.flush()
    }
  }
}
