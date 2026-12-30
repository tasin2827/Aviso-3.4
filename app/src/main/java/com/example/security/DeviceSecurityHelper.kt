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
    return false // Completely disabled: allow app running inside App Cloners, Dual Apps, & Parallel Space!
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
