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
  DAYS_30("30d", "30D Plan"),
  CUSTOM("custom", "Active Plan");

  companion object {
    fun fromRaw(raw: String?): PlanType {
      val clean = raw?.trim()?.lowercase(Locale.US) ?: return NONE
      if (clean.isEmpty() || clean == "none" || clean == "null" || clean == "expired" ||
        clean == "inactive" || clean == "revoked" || clean == "disabled"
      ) {
        return NONE
      }
      return when {
        clean == "30d" || clean == "30" || clean == "30days" || clean == "30 days" || clean == "30day" ||
          clean.contains("pro") || clean.contains("month") -> DAYS_30
        clean == "15d" || clean == "15" || clean == "15days" || clean == "15 days" || clean == "15day" ||
          clean.contains("basic") -> DAYS_15
        clean == "trial" || clean.contains("trial") || clean == "free" -> TRIAL
        else -> CUSTOM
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
    private val APPROVED_ALIASES =
      setOf("approved", "accepted", "active", "verified", "completed", "complete", "success", "paid", "done")
    private val PENDING_ALIASES = setOf("pending", "processing", "waiting")
    private val REJECTED_ALIASES = setOf("rejected", "declined", "failed", "cancelled", "canceled")

    fun fromRaw(raw: String?): PaymentStatus? {
      val clean = raw?.trim()?.lowercase(Locale.US) ?: return null
      return when {
        clean in APPROVED_ALIASES -> APPROVED
        clean in PENDING_ALIASES -> PENDING
        clean in REJECTED_ALIASES -> REJECTED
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
  val updatedAt: Timestamp? = null,
  val durationDays: Int? = null,
  val subscriptionStatus: String? = null,
  val referralCode: String? = null,
  val referredBy: String? = null,
  val referredByCode: String? = null,
  val walletBalanceBdt: Double = 0.0,
  val totalReferralEarningsBdt: Double = 0.0,
  val totalReferrals: Long = 0L,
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
  val referredBy: String? = null,
  val commissionPercent: Double? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class SubscriptionPackageConfig(
  val id: String = "15d",
  val packageType: String = "15d",
  val name: String = "Basic Plan",
  val description: String = "",
  val price: Int = 50,
  val durationDays: Int = 15,
  val usdRate: Double = 125.0,
  val active: Boolean = true,
  val sortOrder: Int = Int.MAX_VALUE,
  val enabled: Boolean = active,
  val features: List<String> = emptyList(),
  val durationLabel: String = "",
  val priceUsd: Double? = null,
  val usdCents: Int? = null,
) {
  val priceBdt: Int
    get() = price

  val isAvailable: Boolean
    get() = active && enabled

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
  val items: List<SubscriptionPackageConfig> = defaultPackages(),
  val basic: SubscriptionPackageConfig = defaultBasic(),
  val pro: SubscriptionPackageConfig = defaultPro(),
  val nagadNumber: String = "",
  val bkashNumber: String = "",
  val binancePayId: String = "",
  val usdRate: Double = 125.0,
  val sourceName: String = "defaults",
  val isLiveSynced: Boolean = false,
  val syncError: String? = null,
  val syncDebugInfo: String = "",
) {
  fun activePackages(): List<SubscriptionPackageConfig> {
    return items
      .filter { it.isAvailable }
      .sortedWith(
        compareBy<SubscriptionPackageConfig> { it.sortOrder }
          .thenBy { it.price }
          .thenBy { it.durationDays }
          .thenBy { it.name.lowercase(Locale.US) },
      )
  }

  fun forType(packageType: String): SubscriptionPackageConfig {
    val clean = packageType.trim().lowercase(Locale.US)
    if (clean.isNotEmpty()) {
      items.firstOrNull {
        it.id.equals(clean, ignoreCase = true) ||
          it.packageType.equals(clean, ignoreCase = true) ||
          it.name.equals(clean, ignoreCase = true)
      }?.let { return it }
    }
    return if (clean == "30d" || clean == "pro" || clean == "pkg2" || clean == "pkg_2" ||
      clean == "plan2" || clean == "plan_2" || clean == "slot2" || clean == "2" ||
      clean.contains("pro") || clean.contains("30")
    ) {
      items.firstOrNull { it.packageType.equals("30d", ignoreCase = true) } ?: pro
    } else {
      items.firstOrNull { it.packageType.equals("15d", ignoreCase = true) }
        ?: items.firstOrNull()
        ?: basic
    }
  }

  companion object {
    fun defaultBasic(): SubscriptionPackageConfig =
      SubscriptionPackageConfig(
        id = "15d",
        packageType = "15d",
        name = "Basic Plan",
        price = 50,
        durationDays = 15,
        active = true,
        sortOrder = 1,
        enabled = true,
      )

    fun defaultPro(): SubscriptionPackageConfig =
      SubscriptionPackageConfig(
        id = "30d",
        packageType = "30d",
        name = "Pro Plan",
        price = 100,
        durationDays = 30,
        active = true,
        sortOrder = 2,
        enabled = true,
      )

    fun defaultPackages(): List<SubscriptionPackageConfig> = listOf(defaultBasic(), defaultPro())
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
  val activePlanLabel: String = "",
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
