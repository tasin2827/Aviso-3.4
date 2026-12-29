package com.example.data

import android.content.Context
import com.example.config.AppConfig
import com.example.model.PaymentMethod
import com.example.model.ReferralCommissionRecord
import com.example.model.ReferralSettings
import com.example.model.WalletDepositRecord
import com.example.model.WalletPaymentMethodsConfig
import com.example.model.WithdrawalRequestRecord
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import java.util.Date
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class WalletRepository(
  private val appContext: Context,
) {
  private val db: FirebaseFirestore by lazy {
    runCatching { AppConfig.firestore(appContext) }.getOrElse { FirebaseFirestore.getInstance() }
  }

  private fun parseDoubleFlexible(raw: Any?): Double? {
    return when (raw) {
      is Int -> raw.toDouble()
      is Long -> raw.toDouble()
      is Double -> raw.takeIf { it.isFinite() }
      is Float -> raw.toDouble().takeIf { it.isFinite() }
      is Number -> raw.toDouble().takeIf { it.isFinite() }
      is String -> {
        val cleaned = raw.trim().replace("%", "").replace("৳", "").replace("$", "").replace(",", "")
        cleaned.toDoubleOrNull()?.takeIf { it.isFinite() }
          ?: Regex("\\d+(?:\\.\\d+)?").find(cleaned)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() }
      }
      else -> null
    }
  }

  private fun parseTimestampFlexible(raw: Any?): Timestamp? {
    return when (raw) {
      is Timestamp -> raw
      is Date -> Timestamp(raw)
      is Number -> {
        val v = raw.toLong()
        if (v <= 0L) null
        else Timestamp(Date(if (v < 1_000_000_000_000L) v * 1000L else v))
      }
      else -> null
    }
  }

  private fun findValue(data: Map<String, Any?>, vararg keys: String): Any? {
    for (k in keys) {
      if (data.containsKey(k) && data[k] != null) return data[k]
    }
    return null
  }

  fun observeReferralSettings(): Flow<ReferralSettings> = callbackFlow {
    var primaryReg: ListenerRegistration? = null
    var fallbackReg: ListenerRegistration? = null
    var primaryHasDoc = false

    fun emitFrom(snap: DocumentSnapshot?) {
      val data = snap?.data.orEmpty()
      val pct =
        parseDoubleFlexible(
          findValue(data, "commissionPercent", "commission_percent", "referralPercent", "percent", "commission"),
        )?.coerceIn(0.0, 100.0) ?: 0.0
      val minW =
        parseDoubleFlexible(
          findValue(data, "minWithdrawBdt", "min_withdraw_bdt", "minWithdraw", "min_withdraw", "minimumWithdraw"),
        )?.coerceAtLeast(1.0) ?: 100.0
      trySend(ReferralSettings(commissionPercent = pct, minWithdrawBdt = minW))
    }

    primaryReg =
      db.collection("app_config").document("referral_settings")
        .addSnapshotListener(MetadataChanges.INCLUDE) { snap, err ->
          if (err == null && snap != null && snap.exists()) {
            primaryHasDoc = true
            emitFrom(snap)
          } else if (!primaryHasDoc && fallbackReg == null) {
            fallbackReg =
              db.collection("settings").document("referral")
                .addSnapshotListener(MetadataChanges.INCLUDE) { fbSnap, fbErr ->
                  if (primaryHasDoc) return@addSnapshotListener
                  if (fbErr == null && fbSnap != null && fbSnap.exists()) {
                    emitFrom(fbSnap)
                  } else {
                    trySend(ReferralSettings(commissionPercent = 0.0, minWithdrawBdt = 100.0))
                  }
                }
          }
        }

    awaitClose {
      primaryReg?.remove()
      fallbackReg?.remove()
    }
  }

  fun observePaymentMethods(): Flow<WalletPaymentMethodsConfig> = callbackFlow {
    val reg =
      db.collection("app_config").document("payment_methods")
        .addSnapshotListener(MetadataChanges.INCLUDE) { snap, err ->
          if (err != null || snap == null || !snap.exists()) {
            trySend(WalletPaymentMethodsConfig())
            return@addSnapshotListener
          }
          val data = snap.data.orEmpty()
          val nagad =
            (findValue(data, "nagadNumber", "nagad_number", "nagad", "nagadPersonal") as? String)
              ?.trim()?.takeIf { it.isNotEmpty() } ?: AppConfig.NAGAD_PERSONAL_NUMBER
          val bkash =
            (findValue(data, "bkashNumber", "bkash_number", "bkash", "bkashPersonal") as? String)
              ?.trim()?.takeIf { it.isNotEmpty() } ?: AppConfig.BKASH_PERSONAL_NUMBER
          val binance =
            (findValue(data, "binancePayId", "binance_pay_id", "binanceId", "binance") as? String)
              ?.trim()?.takeIf { it.isNotEmpty() } ?: AppConfig.BINANCE_PAY_ID
          val rate =
            parseDoubleFlexible(findValue(data, "bdtPerUsd", "usdRate", "bdt_per_usd", "dollarRate"))
              ?.takeIf { it > 0.0 } ?: AppConfig.DEFAULT_BDT_PER_USD
          trySend(
            WalletPaymentMethodsConfig(
              nagadNumber = nagad,
              bkashNumber = bkash,
              binancePayId = binance,
              bdtPerUsd = rate,
            )
          )
        }
    awaitClose { reg.remove() }
  }

  fun observeLiveReferralsCount(uid: String): Flow<Int> = callbackFlow {
    if (uid.isBlank()) {
      trySend(0)
      awaitClose { }
      return@callbackFlow
    }
    var lastSyncedCount = -1
    val reg =
      db.collection("referrals")
        .whereEqualTo("referrerUid", uid)
        .addSnapshotListener { snap, err ->
          if (err != null) {
            trySend(0)
            return@addSnapshotListener
          }
          val liveCount = snap?.size() ?: 0
          trySend(liveCount)
          if (liveCount != lastSyncedCount) {
            lastSyncedCount = liveCount
            // Optional best-effort sync; silently ignored if firestore.rules locks totalReferrals
            try {
              db.collection("users").document(uid)
                .update("totalReferrals", liveCount.toLong())
                .addOnFailureListener { /* Ignored intentionally */ }
            } catch (_: Exception) {
              // Ignored intentionally to never block live referrals count
            }
          }
        }
    awaitClose { reg.remove() }
  }

  fun observeReferralCommissions(uid: String): Flow<List<ReferralCommissionRecord>> = callbackFlow {
    if (uid.isBlank()) {
      trySend(emptyList())
      awaitClose { }
      return@callbackFlow
    }
    val reg =
      db.collection("referral_commissions")
        .whereEqualTo("referrerUid", uid)
        .addSnapshotListener { snap, err ->
          if (err != null) {
            trySend(emptyList())
            return@addSnapshotListener
          }
          val list =
            snap?.documents.orEmpty().map { doc ->
              val d = doc.data.orEmpty()
              ReferralCommissionRecord(
                id = doc.id,
                referrerUid = (d["referrerUid"] as? String).orEmpty(),
                referredUid = (d["referredUid"] as? String).orEmpty(),
                referredEmail = (findValue(d, "referredEmail", "userEmail", "email") as? String).orEmpty(),
                amountBdt = parseDoubleFlexible(findValue(d, "amountBdt", "commissionBdt", "amount")) ?: 0.0,
                commissionPercent = parseDoubleFlexible(findValue(d, "commissionPercent", "percent")) ?: 0.0,
                sourcePackage = (findValue(d, "sourcePackage", "packageType", "packageName") as? String).orEmpty(),
                createdAt = parseTimestampFlexible(findValue(d, "createdAt", "created_at")),
              )
            }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
          trySend(list)
        }
    awaitClose { reg.remove() }
  }

  fun observeWalletDeposits(uid: String): Flow<List<WalletDepositRecord>> = callbackFlow {
    if (uid.isBlank()) {
      trySend(emptyList())
      awaitClose { }
      return@callbackFlow
    }
    val reg =
      db.collection("wallet_deposits")
        .whereEqualTo("uid", uid)
        .addSnapshotListener { snap, err ->
          if (err != null) {
            trySend(emptyList())
            return@addSnapshotListener
          }
          val list =
            snap?.documents.orEmpty().map { doc ->
              val d = doc.data.orEmpty()
              WalletDepositRecord(
                id = doc.id,
                uid = (d["uid"] as? String).orEmpty(),
                userEmail = (d["userEmail"] as? String).orEmpty(),
                amountBdt = parseDoubleFlexible(findValue(d, "amountBdt", "amount")) ?: 0.0,
                paymentMethod = (d["paymentMethod"] as? String) ?: "Nagad",
                senderNumber = (d["senderNumber"] as? String).orEmpty(),
                trxId = (d["trxId"] as? String).orEmpty(),
                senderBinanceId = (d["senderBinanceId"] as? String).orEmpty(),
                status = (d["status"] as? String) ?: "pending",
                rejectReason = d["rejectReason"] as? String,
                createdAt = parseTimestampFlexible(findValue(d, "createdAt", "created_at")),
              )
            }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
          trySend(list)
        }
    awaitClose { reg.remove() }
  }

  fun observeWithdrawals(uid: String): Flow<List<WithdrawalRequestRecord>> = callbackFlow {
    if (uid.isBlank()) {
      trySend(emptyList())
      awaitClose { }
      return@callbackFlow
    }
    val reg =
      db.collection("withdrawal_requests")
        .whereEqualTo("uid", uid)
        .addSnapshotListener { snap, err ->
          if (err != null) {
            trySend(emptyList())
            return@addSnapshotListener
          }
          val list =
            snap?.documents.orEmpty().map { doc ->
              val d = doc.data.orEmpty()
              WithdrawalRequestRecord(
                id = doc.id,
                uid = (d["uid"] as? String).orEmpty(),
                userEmail = (d["userEmail"] as? String).orEmpty(),
                method = (d["method"] as? String) ?: "bKash",
                receiverAccount = (d["receiverAccount"] as? String).orEmpty(),
                amountBdt = parseDoubleFlexible(findValue(d, "amountBdt", "amount")) ?: 0.0,
                note = d["note"] as? String,
                status = (d["status"] as? String) ?: "pending",
                rejectReason = d["rejectReason"] as? String,
                createdAt = parseTimestampFlexible(findValue(d, "createdAt", "created_at")),
              )
            }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
          trySend(list)
        }
    awaitClose { reg.remove() }
  }

  suspend fun submitWalletDeposit(
    uid: String,
    userEmail: String,
    method: PaymentMethod,
    amountBdt: Double,
    senderNumber: String,
    trxId: String,
    receiverNumber: String,
    senderBinanceId: String,
    binanceReceiverId: String,
    screenshotBase64: String,
  ): Result<Unit> {
    if (uid.isBlank()) {
      return Result.failure(IllegalStateException("Please sign in first."))
    }
    if (!amountBdt.isFinite() || amountBdt < 20.0) {
      return Result.failure(IllegalArgumentException("Minimum deposit amount is 20 TK."))
    }
    if (amountBdt > 500_000.0) {
      return Result.failure(IllegalArgumentException("Deposit amount exceeds limit."))
    }

    return try {
      val depositRef = db.collection("wallet_deposits").document()
      if (method == PaymentMethod.BINANCE) {
        val cleanSenderId = senderBinanceId.trim()
        val cleanShot = screenshotBase64.trim()
        if (cleanSenderId.length < 2 || cleanSenderId.length > 100) {
          return Result.failure(IllegalArgumentException("Enter your valid Binance Sender ID."))
        }
        if (cleanShot.length < 20 || cleanShot.length > 220_000) {
          return Result.failure(IllegalArgumentException("Attach a payment screenshot (under 150 KB)."))
        }
        val payload =
          mutableMapOf<String, Any>(
            "uid" to uid,
            "userEmail" to userEmail.trim(),
            "amountBdt" to amountBdt,
            "paymentMethod" to "Binance",
            "binanceReceiverId" to binanceReceiverId.ifBlank { AppConfig.BINANCE_PAY_ID },
            "senderBinanceId" to cleanSenderId,
            "screenshotBase64" to cleanShot,
            "status" to "pending",
            "createdAt" to FieldValue.serverTimestamp(),
          )
        depositRef.set(payload).awaitTask()
      } else {
        val cleanPhone = senderNumber.trim()
        val cleanTrx = trxId.trim().uppercase(Locale.US)
        if (!Regex("^01\\d{9}$").matches(cleanPhone)) {
          return Result.failure(IllegalArgumentException("Enter a valid 11-digit sender number starting with 01."))
        }
        if (!Regex("^[A-Z0-9_\\-]{4,64}$").matches(cleanTrx)) {
          return Result.failure(IllegalArgumentException("Enter a valid TrxID (4-64 letters/digits)."))
        }
        val usedTrxRef = db.collection("used_trx_ids").document(cleanTrx)
        db.runTransaction { tx ->
          val existingTrx = tx.get(usedTrxRef)
          if (existingTrx.exists()) {
            throw IllegalStateException("This Transaction ID has already been used.")
          }
          tx.set(
            usedTrxRef,
            mapOf(
              "uid" to uid,
              "createdAt" to FieldValue.serverTimestamp(),
            ),
          )
          val payload =
            mutableMapOf<String, Any>(
              "uid" to uid,
              "userEmail" to userEmail.trim(),
              "amountBdt" to amountBdt,
              "paymentMethod" to method.label,
              "senderNumber" to cleanPhone,
              "trxId" to cleanTrx,
              "receiverNumber" to receiverNumber.trim(),
              "status" to "pending",
              "createdAt" to FieldValue.serverTimestamp(),
            )
          tx.set(depositRef, payload)
          null
        }.awaitTask()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, "wallet_deposits")
      Result.failure(e)
    }
  }

  /**
   * Creates a pending withdrawal request.
   * CRITICAL SECURITY: NEVER deducts users/{uid}.walletBalanceBdt from the client!
   */
  suspend fun submitWithdrawalRequest(
    uid: String,
    userEmail: String,
    method: PaymentMethod,
    receiverAccount: String,
    amountBdt: Double,
    minWithdrawBdt: Double,
    availableBalanceBdt: Double,
    note: String = "",
  ): Result<Unit> {
    if (uid.isBlank()) {
      return Result.failure(IllegalStateException("Please sign in first."))
    }
    val cleanReceiver = receiverAccount.trim()
    if (method == PaymentMethod.BINANCE) {
      if (cleanReceiver.length < 3 || cleanReceiver.length > 120) {
        return Result.failure(IllegalArgumentException("Enter a valid Binance Pay ID or email."))
      }
    } else {
      if (!Regex("^01\\d{9}$").matches(cleanReceiver)) {
        return Result.failure(IllegalArgumentException("Enter a valid 11-digit ${method.label} number starting with 01."))
      }
    }
    if (!amountBdt.isFinite() || amountBdt < minWithdrawBdt) {
      return Result.failure(
        IllegalArgumentException(
          String.format(Locale.US, "Minimum withdrawal amount is ৳%.0f.", minWithdrawBdt),
        ),
      )
    }
    if (amountBdt > availableBalanceBdt + 0.001) {
      return Result.failure(
        IllegalArgumentException(
          String.format(Locale.US, "Insufficient available balance (৳%.2f available).", availableBalanceBdt),
        ),
      )
    }

    return try {
      val reqRef = db.collection("withdrawal_requests").document()
      val payload =
        mutableMapOf<String, Any>(
          "uid" to uid,
          "userEmail" to userEmail.trim(),
          "method" to method.label,
          "receiverAccount" to cleanReceiver,
          "amountBdt" to amountBdt,
          "status" to "pending",
          "createdAt" to FieldValue.serverTimestamp(),
        ).apply {
          val cleanNote = note.trim()
          if (cleanNote.isNotEmpty()) put("note", cleanNote.take(300))
        }
      reqRef.set(payload).awaitTask()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, "withdrawal_requests")
      Result.failure(e)
    }
  }
}
