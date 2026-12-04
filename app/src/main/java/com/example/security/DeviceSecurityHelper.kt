package com.example.security

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaDrm
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Base64
import com.example.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.util.UUID

object DeviceSecurityHelper {
  const val CLONE_BLOCK_MESSAGE =
    "Security Block: App cloning, Dual Apps, and Virtual Containers are strictly prohibited."

  private val WIDEVINE_UUID: UUID = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")

  private val UNAMBIGUOUS_CLONER_TOKENS =
    listOf(
      "parallel",
      "dualspace",
      "dualaid",
      "excelliance",
      "libva++",
      "exposed",
      "lbe",
      "ludashi",
      "2accounts",
      "cloner",
      "shelter",
      "island",
      "sandhook",
    )

  private val ALL_PATH_CLONER_TOKENS = UNAMBIGUOUS_CLONER_TOKENS + listOf("virtual", "multi")

  @Volatile private var cachedHardwareId: String? = null

  fun isClonedEnvironment(context: Context): Boolean {
    val appCtx = context.applicationContext
    val pkg = appCtx.packageName

    // 1. Kernel Multi-User / Dual-App Check (Primary profile is always User 0)
    if (Process.myUid() / 100_000 != 0) {
      return true
    }

    // 2. Package Name Integrity Check (blocks renamed/repackaged APK clones)
    if (!pkg.equals(BuildConfig.APPLICATION_ID, ignoreCase = false)) {
      return true
    }

    // 3. Primary App Data Directory Prefix Check
    val lowerPkg = pkg.lowercase()
    val filesPath = runCatching { appCtx.filesDir.absolutePath.lowercase() }.getOrDefault("")
    val expectedPrefix1 = "/data/user/0/$lowerPkg"
    val expectedPrefix2 = "/data/data/$lowerPkg"
    if (
      filesPath.isBlank() ||
        (!filesPath.startsWith(expectedPrefix1) && !filesPath.startsWith(expectedPrefix2))
    ) {
      return true
    }

    // 4. Scan filesDir and applicationInfo.dataDir for cloner/container signatures
    val dataDir = runCatching { appCtx.applicationInfo.dataDir.orEmpty().lowercase() }.getOrDefault("")
    for (token in ALL_PATH_CLONER_TOKENS) {
      if (filesPath.contains(token) || dataDir.contains(token)) {
        return true
      }
    }

    // 5. Scan /proc/self/maps safely inside try-catch for virtual container & hook libraries
    try {
      val mapsFile = File("/proc/self/maps")
      if (mapsFile.exists() && mapsFile.canRead()) {
        mapsFile.bufferedReader().useLines { lines ->
          for (rawLine in lines) {
            val line = rawLine.lowercase()
            for (token in UNAMBIGUOUS_CLONER_TOKENS) {
              if (line.contains(token)) {
                return true
              }
            }
            if (
              line.contains("virtualapp") ||
                line.contains("multiapp") ||
                line.contains("multiaccount") ||
                (line.contains("/data/") &&
                  !line.contains(lowerPkg) &&
                  (line.contains("virtual") || line.contains("multi")))
            ) {
              return true
            }
          }
        }
      }
    } catch (_: Throwable) {
      // /proc/self/maps may be restricted by SELinux on some hardened devices; ignore safely.
    }

    return false
  }

  @SuppressLint("HardwareIds")
  fun getHardwareDeviceId(context: Context): String {
    cachedHardwareId?.let { return it }

    val widevinePart = readWidevineUniqueId().orEmpty()
    val androidId =
      runCatching {
        Settings.Secure.getString(
          context.applicationContext.contentResolver,
          Settings.Secure.ANDROID_ID,
        )
      }.getOrNull()?.trim().orEmpty()

    val hardwareRaw =
      listOf(
        "wv:$widevinePart",
        "aid:$androidId",
        Build.BRAND.orEmpty(),
        Build.MODEL.orEmpty(),
        Build.HARDWARE.orEmpty(),
        Build.BOARD.orEmpty(),
      ).joinToString(separator = "|")

    val hashed = sha256Hex(hardwareRaw)
    cachedHardwareId = hashed
    return hashed
  }

  private fun readWidevineUniqueId(): String? {
    var drm: MediaDrm? = null
    return try {
      drm = MediaDrm(WIDEVINE_UUID)
      val bytes = drm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID)
      if (bytes.isNotEmpty()) {
        Base64.encodeToString(bytes, Base64.NO_WRAP)
      } else {
        null
      }
    } catch (_: Throwable) {
      null
    } finally {
      if (drm != null) {
        runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            drm.close()
          } else {
            @Suppress("DEPRECATION")
            drm.release()
          }
        }
      }
    }
  }

  private fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return digest.joinToString(separator = "") { b -> "%02x".format(b) }
  }
}
