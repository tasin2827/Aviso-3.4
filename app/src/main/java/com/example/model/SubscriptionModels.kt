package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.util.Locale
import kotlin.math.roundToInt

enum class PlanType(val raw: String, val displayLabel: String) {
  NONE("none", "No Plan"),
  TRIAL("trial", "Trial"),
  DAYS_15("15d", "15D Plan"),
  DAYS_30("30d", "30D Plan");

  companion object {
    fun fromRaw(raw: String?): PlanType {
      val clean = raw?.trim()?.lowercase() ?: return NONE
      return when {
        clean == "30d" || clean == "30" || clean == "30days" || clean == "30 days" || clean == "30day" ||
          clean.contains("pro") || clean.contains("month") -> DAYS_30
        clean == "15d" || clean == "15" || clean == "15days" || clean == "15 days" || clean == "15day" ||
          clean.contains("basic") -> DAYS_15
        clean == "trial" || clean.contains("trial") || clean == "free" -> TRIAL
        else -> entries.firstOrNull { it.raw.equals(clean, ignoreCase = true) } ?: NONE
      }
    }
  }
}

enum class PaymentMethod(val label: String) {
  NAGAD("Nagad"),
  BKASH("bKash"),
  BINANCE("Binance"),
}

enum class PaymentStatus(val raw: String) {
  PENDING("pending"),
  APPROVED("approved"),
  REJECTED("rejected");

  companion object {
    fun fromRaw(raw: String?): PaymentStatus? {
      val clean = raw?.trim()?.lowercase() ?: return null
      return when {
        clean == "approved" || clean == "accepted" || clean == "success" || clean == "done" -> APPROVED
        clean == "pending" || clean == "processing" || clean == "waiting" -> PENDING
        clean == "rejected" || clean == "declined" || clean == "failed" || clean == "cancelled" -> REJECTED
        else -> entries.firstOrNull { it.raw.equals(clean, ignoreCase = true) }
      }
    }
  }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
  @DocumentId val uid: String = "",
  val email: String = "",
  val boundDeviceId: String = "",
  val activeDeviceId: String = "",
  val activeSessionToken: String = "",
  val planType: String = "none",
  val expiresAt: Timestamp? = null,
  val hasUsedTrial: Boolean = false,
  val lastApprovedRequestId: String? = null,
  val activatedCode: String? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class PaymentRequest(
  @DocumentId val id: String = "",
  val uid: String = "",
  val userEmail: String = "",
  val packageType: String = "15d",
  val amount: Long = 50L,
  val amountBdt: Long? = null,
  val amountUsd: Double? = null,
  val amountCents: Int? = null,
  val durationDays: Int? = null,
  val paymentMethod: String = "Nagad",
  val senderNumber: String = "",
  val trxId: String = "",
  val binanceReceiverId: String? = null,
  val senderBinanceId: String? = null,
  val screenshotBase64: String? = null,
  val status: String = "pending",
  val rejectReason: String? = null,
  val approvedAt: Timestamp? = null,
  val updatedAt: Timestamp? = null,
  val expiresAt: Timestamp? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class SubscriptionPackageConfig(
  val packageType: String = "15d",
  val name: String = "Basic Plan",
  val price: Int = 50,
  val durationDays: Int = 15,
  val enabled: Boolean = true,
  val description: String = "",
  val features: List<String> = emptyList(),
  val durationLabel: String = "",
  val usdRate: Double = 125.0,
  val priceUsd: Double? = null,
  val usdCents: Int? = null,
) {
  fun effectiveUsdCents(): Int {
    val explicitCents = usdCents
    if (explicitCents != null && explicitCents > 0) return explicitCents
    val explicitUsd = priceUsd
    if (explicitUsd != null && explicitUsd > 0.0) {
      return (explicitUsd * 100.0).roundToInt().coerceAtLeast(1)
    }
    val rate = usdRate.takeIf { it > 0.0 } ?: 125.0
    return ((price.toDouble() / rate) * 100.0).roundToInt().coerceAtLeast(1)
  }

  fun effectiveUsd(): Double = effectiveUsdCents() / 100.0

  fun formattedUsd(): String = String.format(Locale.US, "$%.2f", effectiveUsd())

  fun formattedUsdWithCents(): String = "${formattedUsd()} (${effectiveUsdCents()} Cents)"

  fun formattedBdt(): String = "$price ৳"

  fun formattedCombinedPrice(): String = "$price ৳ • ${formattedUsdWithCents()}"
}

data class SubscriptionPackagesState(
  val basic: SubscriptionPackageConfig =
    SubscriptionPackageConfig(
      packageType = "15d",
      name = "Basic Plan",
      price = 50,
      durationDays = 15,
      enabled = true,
    ),
  val pro: SubscriptionPackageConfig =
    SubscriptionPackageConfig(
      packageType = "30d",
      name = "Pro Plan",
      price = 100,
      durationDays = 30,
      enabled = true,
    ),
  val nagadNumber: String = "",
  val bkashNumber: String = "",
  val binancePayId: String = "",
  val usdRate: Double = 125.0,
  val syncError: String? = null,
  val syncDebugInfo: String = "",
) {
  fun forType(packageType: String): SubscriptionPackageConfig {
    val clean = packageType.trim().lowercase()
    return if (clean == "30d" || clean == "pro" || clean == "pkg2" || clean == "pkg_2" ||
      clean == "plan2" || clean == "plan_2" || clean == "slot2" || clean == "2" ||
      clean.contains("pro") || clean.contains("30")
    ) {
      pro
    } else {
      basic
    }
  }
}

sealed interface AuthGateState {
  data object Loading : AuthGateState
  data object Unauthenticated : AuthGateState
  data class Authenticated(val uid: String, val email: String) : AuthGateState
}

data class SubscriptionGateState(
  val isLoading: Boolean = true,
  val isBusy: Boolean = false,
  val userProfile: UserProfile? = null,
  val isPlanActive: Boolean = false,
  val activePlanType: PlanType = PlanType.NONE,
  val remainingMs: Long = 0L,
  val trialAvailableForDevice: Boolean = true,
  val latestPaymentRequest: PaymentRequest? = null,
  val packages: SubscriptionPackagesState = SubscriptionPackagesState(),
  val serverTimeSynced: Boolean = false,
  val awaitingTelegramTrial: Boolean = false,
  val leftAppElapsedMs: Long = 0L,
  val forceLogoutReason: String? = null,
  val expiredNoticePending: Boolean = false,
  val snackbarMessage: String? = null,
)
