package com.example.model

import androidx.annotation.Keep
import com.example.config.AppConfig
import com.google.firebase.Timestamp

@Keep
data class ReferralSettings(
  val commissionPercent: Double = 10.0,
  val minWithdrawBdt: Double = 100.0,
)

@Keep
data class WalletPaymentMethodsConfig(
  val nagadNumber: String = AppConfig.NAGAD_PERSONAL_NUMBER,
  val bkashNumber: String = AppConfig.BKASH_PERSONAL_NUMBER,
  val binancePayId: String = AppConfig.BINANCE_PAY_ID,
  val bdtPerUsd: Double = AppConfig.DEFAULT_BDT_PER_USD,
)

@Keep
data class WalletDepositRecord(
  val id: String = "",
  val uid: String = "",
  val userEmail: String = "",
  val amountBdt: Double = 0.0,
  val paymentMethod: String = "Nagad",
  val senderNumber: String = "",
  val trxId: String = "",
  val senderBinanceId: String = "",
  val status: String = "pending",
  val rejectReason: String? = null,
  val createdAt: Timestamp? = null,
)

@Keep
data class WithdrawalRequestRecord(
  val id: String = "",
  val uid: String = "",
  val userEmail: String = "",
  val method: String = "bKash",
  val receiverAccount: String = "",
  val amountBdt: Double = 0.0,
  val note: String? = null,
  val status: String = "pending",
  val rejectReason: String? = null,
  val createdAt: Timestamp? = null,
)

@Keep
data class ReferralCommissionRecord(
  val id: String = "",
  val referrerUid: String = "",
  val referredUid: String = "",
  val referredEmail: String = "",
  val amountBdt: Double = 0.0,
  val commissionPercent: Double = 0.0,
  val sourcePackage: String = "",
  val createdAt: Timestamp? = null,
)

data class WalletUiState(
  val isLoading: Boolean = true,
  val isSubmitting: Boolean = false,
  val uid: String = "",
  val email: String = "",
  val referralCode: String = "",
  val walletBalanceBdt: Double = 0.0,
  val totalReferralEarningsBdt: Double = 0.0,
  val totalReferralsCount: Int = 0,
  val referralSettings: ReferralSettings = ReferralSettings(),
  val paymentMethods: WalletPaymentMethodsConfig = WalletPaymentMethodsConfig(),
  val deposits: List<WalletDepositRecord> = emptyList(),
  val withdrawals: List<WithdrawalRequestRecord> = emptyList(),
  val commissions: List<ReferralCommissionRecord> = emptyList(),
  val snackbarMessage: String? = null,
  val errorMessage: String? = null,
) {
  val pendingWithdrawTotalBdt: Double
    get() =
      withdrawals
        .filter { it.status.equals("pending", ignoreCase = true) }
        .sumOf { it.amountBdt }

  val availableWalletBalanceBdt: Double
    get() = (walletBalanceBdt - pendingWithdrawTotalBdt).coerceAtLeast(0.0)

  val walletBalanceUsd: Double
    get() {
      val rate = paymentMethods.bdtPerUsd.takeIf { it > 0.0 } ?: AppConfig.DEFAULT_BDT_PER_USD
      return walletBalanceBdt / rate
    }
}
