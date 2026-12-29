package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.model.CloneProfile
import com.example.model.CloneProxySettings
import com.example.model.CloneRunState
import com.example.model.CloneStatus
import com.example.model.ProxyConfig
import com.example.model.ProxyProtocol
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

class CloneStorageRepository(private val context: Context) {

  private val baseDir: File
    get() = context.filesDir

  private fun profilesFile(): File = File(baseDir, "clone_profiles.json")
  private fun proxyFile(slotId: Int): File = File(baseDir, "clone_proxy_$slotId.json")
  private fun statusFile(slotId: Int): File = File(baseDir, "clone_status_$slotId.json")
  fun previewFile(slotId: Int): File = File(baseDir, "clone_preview_$slotId.jpg")

  private fun writeAtomic(target: File, content: ByteArray) {
    runCatching {
      val tmp = File(target.parentFile, "${target.name}.${android.os.Process.myPid()}.tmp")
      tmp.writeBytes(content)
      if (!tmp.renameTo(target)) {
        target.writeBytes(content)
        tmp.delete()
      }
    }
  }

  private fun writeAtomicText(target: File, text: String) {
    writeAtomic(target, text.toByteArray(Charsets.UTF_8))
  }

  fun loadProfiles(): List<CloneProfile> {
    val file = profilesFile()
    if (!file.exists()) return emptyList()
    return runCatching {
      val arr = JSONArray(file.readText(Charsets.UTF_8))
      val list = ArrayList<CloneProfile>(arr.length())
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val slotId = obj.optInt("slotId", -1)
        if (slotId !in 1..MAX_CLONES) continue
        list.add(
          CloneProfile(
            slotId = slotId,
            name = obj.optString("name", "Clone #$slotId").ifBlank { "Clone #$slotId" },
            userAgentPresetId = obj.optString("userAgentPresetId", "device_default").ifBlank { "device_default" },
            customUserAgent = obj.optString("customUserAgent", ""),
            createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
          ),
        )
      }
      list.sortedBy { it.slotId }
    }.getOrDefault(emptyList())
  }

  fun saveProfiles(profiles: List<CloneProfile>) {
    val arr = JSONArray()
    profiles.sortedBy { it.slotId }.forEach { p ->
      val obj =
        JSONObject()
          .put("slotId", p.slotId)
          .put("name", p.name)
          .put("userAgentPresetId", p.userAgentPresetId)
          .put("customUserAgent", p.customUserAgent)
          .put("createdAtMs", p.createdAtMs)
      arr.put(obj)
    }
    writeAtomicText(profilesFile(), arr.toString())
  }

  fun addNextClone(): CloneProfile? {
    val existing = loadProfiles().toMutableList()
    val usedSlots = existing.map { it.slotId }.toSet()
    val nextSlot = (1..MAX_CLONES).firstOrNull { it !in usedSlots } ?: return null
    val profile = CloneProfile(slotId = nextSlot, name = "Clone #$nextSlot")
    existing.add(profile)
    saveProfiles(existing)
    return profile
  }

  fun updateProfile(profile: CloneProfile) {
    val existing = loadProfiles().toMutableList()
    val idx = existing.indexOfFirst { it.slotId == profile.slotId }
    if (idx >= 0) {
      existing[idx] = profile
    } else {
      existing.add(profile)
    }
    saveProfiles(existing)
  }

  fun deleteClone(slotId: Int) {
    val existing = loadProfiles().filterNot { it.slotId == slotId }
    saveProfiles(existing)
    runCatching { proxyFile(slotId).delete() }
    runCatching { statusFile(slotId).delete() }
    runCatching { previewFile(slotId).delete() }
  }

  fun loadProxySettings(slotId: Int): CloneProxySettings {
    val file = proxyFile(slotId)
    if (!file.exists()) return CloneProxySettings(slotId = slotId)
    return runCatching {
      val obj = JSONObject(file.readText(Charsets.UTF_8))
      val protocol =
        runCatching { ProxyProtocol.valueOf(obj.optString("protocol", "SOCKS5")) }
          .getOrDefault(ProxyProtocol.SOCKS5)
      val useProxy = obj.optBoolean("useProxy", false)
      CloneProxySettings(
        slotId = slotId,
        useProxy = useProxy,
        proxyConfig =
          ProxyConfig(
            enabled = useProxy,
            protocol = protocol,
            host = obj.optString("host", ""),
            port = obj.optInt("port", 1080),
            username = obj.optString("username", ""),
            password = obj.optString("password", ""),
          ),
        nordCountryId = obj.optInt("nordCountryId", -1),
        nordCountryName = obj.optString("nordCountryName", ""),
        lastVerifiedIp = obj.optString("lastVerifiedIp", ""),
        lastLatencyMs = obj.optLong("lastLatencyMs", 0L),
        lastError = obj.optString("lastError", ""),
      )
    }.getOrDefault(CloneProxySettings(slotId = slotId))
  }

  fun saveProxySettings(settings: CloneProxySettings) {
    val cfg = settings.proxyConfig
    val obj =
      JSONObject()
        .put("slotId", settings.slotId)
        .put("useProxy", settings.useProxy)
        .put("protocol", cfg.protocol.name)
        .put("host", cfg.host.trim())
        .put("port", cfg.port.coerceIn(1, 65535))
        .put("username", cfg.username.trim())
        .put("password", cfg.password)
        .put("nordCountryId", settings.nordCountryId)
        .put("nordCountryName", settings.nordCountryName)
        .put("lastVerifiedIp", settings.lastVerifiedIp)
        .put("lastLatencyMs", settings.lastLatencyMs)
        .put("lastError", settings.lastError)
    writeAtomicText(proxyFile(settings.slotId), obj.toString())
  }

  fun loadStatus(slotId: Int): CloneStatus {
    val file = statusFile(slotId)
    if (!file.exists()) return CloneStatus(slotId = slotId)
    return runCatching {
      val obj = JSONObject(file.readText(Charsets.UTF_8))
      val runState =
        runCatching { CloneRunState.valueOf(obj.optString("runState", "IDLE")) }
          .getOrDefault(CloneRunState.IDLE)
      CloneStatus(
        slotId = slotId,
        runState = runState,
        statusMessage = obj.optString("statusMessage", "Idle"),
        activeTab = obj.optInt("activeTab", 0),
        currentUrl = obj.optString("currentUrl", "https://aviso.bz/tasks-youtube"),
        externalIp = obj.optString("externalIp", ""),
        proxyEnabled = obj.optBoolean("proxyEnabled", false),
        ytCompleted = obj.optInt("ytCompleted", 0),
        sfCompleted = obj.optInt("sfCompleted", 0),
        balanceRub = obj.optDouble("balanceRub", 0.0),
        selectedHours = obj.optInt("selectedHours", 4),
        remainingSeconds = obj.optLong("remainingSeconds", 0L),
        updatedAtMs = obj.optLong("updatedAtMs", 0L),
      )
    }.getOrDefault(CloneStatus(slotId = slotId))
  }

  fun saveStatus(status: CloneStatus) {
    val obj =
      JSONObject()
        .put("slotId", status.slotId)
        .put("runState", status.runState.name)
        .put("statusMessage", status.statusMessage)
        .put("activeTab", status.activeTab)
        .put("currentUrl", status.currentUrl)
        .put("externalIp", status.externalIp)
        .put("proxyEnabled", status.proxyEnabled)
        .put("ytCompleted", status.ytCompleted)
        .put("sfCompleted", status.sfCompleted)
        .put("balanceRub", status.balanceRub)
        .put("selectedHours", status.selectedHours)
        .put("remainingSeconds", status.remainingSeconds)
        .put("updatedAtMs", System.currentTimeMillis())
    writeAtomicText(statusFile(status.slotId), obj.toString())
  }

  fun savePreviewBitmap(slotId: Int, source: Bitmap) {
    runCatching {
      val targetWidth = 360
      val scale =
        if (source.width > targetWidth) targetWidth.toFloat() / source.width.toFloat() else 1f
      val scaled =
        if (scale < 1f) {
          Bitmap.createScaledBitmap(
            source,
            targetWidth,
            (source.height * scale).toInt().coerceAtLeast(1),
            true,
          )
        } else {
          source
        }
      val out = ByteArrayOutputStream()
      scaled.compress(Bitmap.CompressFormat.JPEG, 45, out)
      writeAtomic(previewFile(slotId), out.toByteArray())
      if (scaled !== source) scaled.recycle()
    }
  }

  fun loadPreviewBitmap(slotId: Int): Bitmap? {
    val file = previewFile(slotId)
    if (!file.exists() || file.length() == 0L) return null
    return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
  }

  fun detectDuplicateIps(statuses: Map<Int, CloneStatus>, proxies: Map<Int, CloneProxySettings>): Set<String> {
    val counts = mutableMapOf<String, Int>()
    statuses.values.forEach { st ->
      val ip = st.externalIp.ifBlank { proxies[st.slotId]?.lastVerifiedIp.orEmpty() }.trim()
      if (ip.isNotBlank()) {
        counts[ip] = (counts[ip] ?: 0) + 1
      }
    }
    return counts.filter { it.value > 1 }.keys
  }

  fun bulkAssignProxies(rawLines: String): Int {
    val profiles = loadProfiles()
    if (profiles.isEmpty()) return 0
    val configs =
      rawLines
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .mapNotNull { SettingsRepository.parseProxyQuickString(it, currentEnabled = true) }
        .toList()
    if (configs.isEmpty()) return 0
    var assigned = 0
    profiles.forEachIndexed { idx, profile ->
      if (idx < configs.size) {
        val cfg = configs[idx].copy(enabled = true)
        saveProxySettings(
          CloneProxySettings(
            slotId = profile.slotId,
            useProxy = true,
            proxyConfig = cfg,
          ),
        )
        assigned++
      }
    }
    return assigned
  }

  companion object {
    const val MAX_CLONES = 30
  }
}
