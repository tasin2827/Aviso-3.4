package com.example

import com.example.automation.AutomationEngine
import com.example.data.SettingsRepository
import com.example.model.DurationPreset
import com.example.model.ProxyConfig
import com.example.model.ProxyProtocol
import com.example.proxy.LocalProxyBridge
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyAndParserUnitTest {

  @Test
  fun parseProxyQuickString_supportsAllFormats() {
    val p1 = SettingsRepository.parseProxyQuickString("192.168.1.10:1080:alice:secret", true)
    assertNotNull(p1)
    assertEquals(ProxyProtocol.SOCKS5, p1!!.protocol)
    assertEquals("192.168.1.10", p1.host)
    assertEquals(1080, p1.port)
    assertEquals("alice", p1.username)
    assertEquals("secret", p1.password)
    assertTrue(p1.enabled)

    val p2 = SettingsRepository.parseProxyQuickString("socks5://bob:pw123@71.203.10.5:9050", false)
    assertNotNull(p2)
    assertEquals(ProxyProtocol.SOCKS5, p2!!.protocol)
    assertEquals("71.203.10.5", p2.host)
    assertEquals(9050, p2.port)
    assertEquals("bob", p2.username)
    assertEquals("pw123", p2.password)
    assertFalse(p2.enabled)

    val p3 = SettingsRepository.parseProxyQuickString("http://10.0.0.2:8080", true)
    assertNotNull(p3)
    assertEquals(ProxyProtocol.HTTP, p3!!.protocol)
    assertEquals("10.0.0.2", p3.host)
    assertEquals(8080, p3.port)

    assertNull(SettingsRepository.parseProxyQuickString("invalid-string", true))
    assertNull(SettingsRepository.parseProxyQuickString("1.2.3.4:99999", true))
  }

  @Test
  fun computeDurationMillis_calculatesCorrectly() {
    assertEquals(4L * 3600L * 1000L, AutomationEngine.computeDurationMillis(DurationPreset.H4, 0, 0))
    assertEquals(0L, AutomationEngine.computeDurationMillis(DurationPreset.NON_STOP, 0, 0))
    assertEquals(
      90L * 60_000L,
      AutomationEngine.computeDurationMillis(DurationPreset.CUSTOM, 1, 30),
    )
    assertEquals("03:59:42", AutomationEngine.formatDurationMs((3 * 3600 + 59 * 60 + 42) * 1000L))
  }

  @Test
  fun localProxyBridge_performsRfc1928And1929Socks5AuthAndTunnels() {
    val capturedUser = AtomicReference("")
    val capturedPass = AtomicReference("")
    val capturedTarget = AtomicReference("")
    val mockSocksServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))

    val serverThread = thread {
      mockSocksServer.accept().use { sock ->
        val inp = sock.getInputStream()
        val out = sock.getOutputStream()

        // Read greeting: VER(5), NMETHODS(2), 0x00, 0x02
        val ver = inp.read()
        val nMethods = inp.read()
        val methods = ByteArray(nMethods)
        inp.read(methods)
        assertEquals(5, ver)

        // Select Username/Password auth (0x02)
        out.write(byteArrayOf(0x05, 0x02))
        out.flush()

        // Read RFC 1929 auth
        val authVer = inp.read()
        assertEquals(1, authVer)
        val uLen = inp.read()
        val uBytes = ByteArray(uLen)
        inp.read(uBytes)
        val pLen = inp.read()
        val pBytes = ByteArray(pLen)
        inp.read(pBytes)
        capturedUser.set(String(uBytes, StandardCharsets.UTF_8))
        capturedPass.set(String(pBytes, StandardCharsets.UTF_8))

        // Reply auth success
        out.write(byteArrayOf(0x01, 0x00))
        out.flush()

        // Read CONNECT request
        val reqHead = ByteArray(4)
        inp.read(reqHead)
        assertEquals(0x05, reqHead[0].toInt())
        assertEquals(0x01, reqHead[1].toInt())
        assertEquals(0x03, reqHead[3].toInt()) // Domain name
        val hostLen = inp.read()
        val hostBytes = ByteArray(hostLen)
        inp.read(hostBytes)
        val portHi = inp.read()
        val portLo = inp.read()
        val port = (portHi shl 8) or portLo
        capturedTarget.set("${String(hostBytes, StandardCharsets.UTF_8)}:$port")

        // Send SOCKS5 success reply
        out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 80))
        out.flush()

        // Echo payload back
        val buf = ByteArray(64)
        val n = inp.read(buf)
        if (n > 0) {
          out.write("ECHO:".toByteArray() + buf.copyOfRange(0, n))
          out.flush()
        }
      }
    }

    val bridge = LocalProxyBridge()
    try {
      val localPort =
        bridge.start(
          ProxyConfig(
            enabled = true,
            protocol = ProxyProtocol.SOCKS5,
            host = "127.0.0.1",
            port = mockSocksServer.localPort,
            username = "testuser",
            password = "testpass",
          )
        )

      Socket().use { client ->
        client.connect(InetSocketAddress("127.0.0.1", localPort), 5000)
        client.soTimeout = 5000
        val out = client.getOutputStream()
        val inp = client.getInputStream()

        out.write("CONNECT api.ipify.org:443 HTTP/1.1\r\nHost: api.ipify.org:443\r\n\r\n".toByteArray())
        out.flush()

        val respBuf = ByteArray(1024)
        val n = inp.read(respBuf)
        val respStr = String(respBuf, 0, n, StandardCharsets.ISO_8859_1)
        assertTrue(respStr.startsWith("HTTP/1.1 200 Connection Established"))

        out.write("PING".toByteArray())
        out.flush()

        val echoBuf = ByteArray(64)
        val en = inp.read(echoBuf)
        assertEquals("ECHO:PING", String(echoBuf, 0, en))
      }

      serverThread.join(3000)
      assertEquals("testuser", capturedUser.get())
      assertEquals("testpass", capturedPass.get())
      assertEquals("api.ipify.org:443", capturedTarget.get())
    } finally {
      bridge.destroy()
      mockSocksServer.close()
    }
  }

  @Test
  fun localProxyBridge_failsClosedWith502WhenUpstreamUnreachable() {
    val healthFlag = AtomicBoolean(true)
    val deadServer = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val deadPort = deadServer.localPort
    deadServer.close() // Guaranteed closed port

    val bridge = LocalProxyBridge { healthy, _ -> healthFlag.set(healthy) }
    try {
      val localPort =
        bridge.start(
          ProxyConfig(
            enabled = true,
            protocol = ProxyProtocol.SOCKS5,
            host = "127.0.0.1",
            port = deadPort,
          )
        )

      Socket().use { client ->
        client.connect(InetSocketAddress("127.0.0.1", localPort), 5000)
        client.soTimeout = 5000
        client.getOutputStream().write("CONNECT aviso.bz:443 HTTP/1.1\r\nHost: aviso.bz:443\r\n\r\n".toByteArray())
        client.getOutputStream().flush()

        val outBytes = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (true) {
          val r = client.getInputStream().read(buf)
          if (r <= 0) break
          outBytes.write(buf, 0, r)
        }
        val response = outBytes.toString(StandardCharsets.UTF_8.name())
        assertTrue(response.contains("502 Bad Gateway"))
        assertFalse(healthFlag.get())
      }
    } finally {
      bridge.destroy()
    }
  }
}
