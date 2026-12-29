package com.example.data

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.example.config.AppConfig
import com.example.model.PaymentMethod
import com.example.model.PaymentRequest
import com.example.model.PaymentStatus
import com.example.model.PlanType
import com.example.model.SubscriptionPackageConfig
import com.example.model.SubscriptionPackagesState
import com.example.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

class SubscriptionRepository(
  private val appContext: Context? = null,
) {
  private val db: FirebaseFirestore by lazy {
    runCatching { appContext?.let { AppConfig.firestore(it) } ?: FirebaseFirestore.getInstance() }
      .getOrElse { FirebaseFirestore.getInstance() }
  }
  private val auth: FirebaseAuth by lazy {
    runCatching { Firebase.auth }.getOrElse { FirebaseAuth.getInstance() }
  }
  @Volatile private var cachedServerOffsetMs: Long? = null
  @Volatile private var latestSyncedPackages: SubscriptionPackagesState? = null

  private fun requireUserId(): String {
    return auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in before accessing subscription data.")
  }

  fun currentTrueServerTimeMs(): Long? {
    val offset = cachedServerOffsetMs ?: return null
    val computed = SystemClock.elapsedRealtime() + offset
    return if (computed > 0L) computed else null
  }

  suspend fun syncServerTime(uid: String? = auth.currentUser?.uid): Result<Long> {
    val targetUid = uid ?: return Result.failure(IllegalStateException("Not authenticated"))
    val pingDocRef = db.collection("users").document(targetUid).collection("meta").document("time")
    return try {
      pingDocRef.set(mapOf("serverPing" to FieldValue.serverTimestamp())).awaitTask()
      val serverSnap = pingDocRef.get(Source.SERVER).awaitTask()
      val serverTs =
        serverSnap.getTimestamp("serverPing")
          ?: throw IllegalStateException("Server timestamp missing from server ping.")
      val serverNowMs = serverTs.toDate().time
      if (serverNowMs <= 0L) {
        throw IllegalStateException("Invalid server timestamp returned: $serverNowMs")
      }
      cachedServerOffsetMs = serverNowMs - SystemClock.elapsedRealtime()
      Result.success(serverNowMs)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, pingDocRef.path)
      Result.failure(e)
    }
  }

  /**
   * Parses Firestore Timestamp, Date, Number (Long/Double, auto-detecting Unix seconds < 1e12 vs ms),
   * or ISO-8601 / numeric strings into epoch milliseconds.
   */
  fun parseExpiryMillis(value: Any?): Long? {
    return when (value) {
      null -> null
      is Timestamp -> value.toDate().time.takeIf { it > 0L }
      is Date -> value.time.takeIf { it > 0L }
      is Number -> {
        val raw = value.toLong()
        if (raw <= 0L) null
        else if (raw < 1_000_000_000_000L) raw * 1000L
        else raw
      }
      is String -> {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val asLong = trimmed.toLongOrNull() ?: trimmed.toDoubleOrNull()?.toLong()
        if (asLong != null) {
          return if (asLong <= 0L) null
          else if (asLong < 1_000_000_000_000L) asLong * 1000L
          else asLong
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          val instant = runCatching { Instant.parse(trimmed) }.getOrNull()
          if (instant != null) return instant.toEpochMilli().takeIf { it > 0L }
        }
        val patterns =
          listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd",
            "dd/MM/yyyy",
            "dd-MM-yyyy",
            "MM/dd/yyyy",
            "d MMM yyyy",
            "MMM d, yyyy",
            "d MMMM yyyy",
            "MMMM d, yyyy",
          )
        for (pattern in patterns) {
          val parsed =
            runCatching {
              SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("UTC")
              }.parse(trimmed)
            }.getOrNull()
          if (parsed != null && parsed.time > 0L) {
            return parsed.time
          }
        }
        null
      }
      else -> null
    }
  }

  fun parseTimestampField(raw: Any?): Timestamp? {
    val millis = parseExpiryMillis(raw) ?: return null
    return Timestamp(Date(millis))
  }

  fun parseUserProfileFromSnapshot(snapshot: DocumentSnapshot?): UserProfile? {
    if (snapshot == null || !snapshot.exists()) return null
    return try {
      val data = snapshot.data.orEmpty()
      val rawStatus =
        extractString(
          findFieldAny(
            data,
            "subscriptionStatus",
            "subscription_status",
            "status",
            "planStatus",
            "plan_status",
          ),
        )
      val explicitPlan =
        extractString(
          findFieldAny(
            data,
            "planType",
            "plan_type",
            "plan",
            "packageType",
            "package_type",
            "package",
            "packageId",
            "package_id",
            "planId",
            "plan_id",
            "subscriptionPlan",
            "subscription_plan",
            "subscription",
          ),
        )

      val rawExpires =
        findFieldAny(
          data,
          "expiresAt",
          "expires_at",
          "expireAt",
          "expire_at",
          "expiryDate",
          "expiry_date",
          "expiryTime",
          "expiry_time",
          "planExpiry",
          "plan_expiry",
          "planExpiresAt",
          "plan_expires_at",
          "subscriptionExpiresAt",
          "subscription_expires_at",
          "subscriptionExpiry",
          "subscription_expiry",
          "expireDate",
          "expire_date",
          "expiredAt",
          "expired_at",
          "validUntil",
          "valid_until",
          "validTo",
          "valid_to",
          "endDate",
          "end_date",
          "expiry",
          "expires",
          "date",
        )

      val expiresAtTs = parseTimestampField(rawExpires)
      val createdTs = parseTimestampField(findFieldAny(data, "createdAt", "created_at"))
      val updatedTs =
        parseTimestampField(
          findFieldAny(
            data,
            "updatedAt",
            "updated_at",
            "modifiedAt",
            "modified_at",
            "approvedAt",
            "approved_at",
            "activatedAt",
            "activated_at",
          ),
        )
      val durationDays =
        extractPositiveInt(
          findFieldAny(data, "durationDays", "duration_days", "days", "validityDays", "validity_days"),
        )
      val rawStatusLower = rawStatus?.trim()?.lowercase(Locale.US)
      val isStatusActive =
        rawStatusLower in
          setOf("active", "approved", "accepted", "verified", "completed", "complete", "success", "paid", "done") ||
          extractBool(findFieldAny(data, "isActive", "active", "isSubscribed", "is_active", "is_subscribed"), defaultValue = false)
      val resolvedPlan =
        when {
          !explicitPlan.isNullOrBlank() -> explicitPlan
          isStatusActive -> "active"
          else -> "none"
        }

      val walletBalance =
        runCatching {
          extractNonNegativeDouble(
            findFieldAny(data, "walletBalanceBdt", "wallet_balance_bdt", "walletBalance", "wallet_balance"),
          ) ?: 0.0
        }.getOrDefault(0.0)
      val totalRefEarnings =
        runCatching {
          extractNonNegativeDouble(
            findFieldAny(data, "totalReferralEarningsBdt", "total_referral_earnings_bdt", "referralEarnings"),
          ) ?: 0.0
        }.getOrDefault(0.0)
      val totalRefs =
        runCatching {
          (findFieldAny(data, "totalReferrals", "total_referrals") as? Number)?.toLong()
            ?: extractNonNegativeInt(findFieldAny(data, "totalReferrals", "total_referrals"))?.toLong()
            ?: 0L
        }.getOrDefault(0L)
      val activatedCodeStr =
        runCatching {
          extractString(findFieldAny(data, "activatedByCode", "activatedCode", "activated_code"))
        }.getOrNull()

      UserProfile(
        uid = snapshot.id,
        email = runCatching { extractString(findFieldAny(data, "email", "userEmail", "user_email")).orEmpty() }.getOrDefault(""),
        boundDeviceId = runCatching { extractString(findFieldAny(data, "boundDeviceId", "bound_device_id")).orEmpty() }.getOrDefault(""),
        activeDeviceId = runCatching { extractString(findFieldAny(data, "activeDeviceId", "active_device_id")).orEmpty() }.getOrDefault(""),
        activeSessionToken = runCatching { extractString(findFieldAny(data, "activeSessionToken", "active_session_token")).orEmpty() }.getOrDefault(""),
        planType = resolvedPlan,
        expiresAt = expiresAtTs,
        hasUsedTrial = runCatching { extractBool(findFieldAny(data, "hasUsedTrial", "has_used_trial"), defaultValue = false) }.getOrDefault(false),
        lastApprovedRequestId =
          runCatching {
            extractString(
              findFieldAny(
                data,
                "lastApprovedRequestId",
                "last_approved_request_id",
                "approvedRequestId",
                "approved_request_id",
              ),
            )
          }.getOrNull(),
        activatedCode = activatedCodeStr,
        createdAt = createdTs,
        updatedAt = updatedTs,
        durationDays = durationDays,
        subscriptionStatus = rawStatus,
        referralCode = runCatching { extractString(findFieldAny(data, "referralCode", "referral_code")) }.getOrNull(),
        referredBy = runCatching { extractString(findFieldAny(data, "referredBy", "referred_by")) }.getOrNull(),
        referredByCode = runCatching { extractString(findFieldAny(data, "referredByCode", "referred_by_code")) }.getOrNull(),
        walletBalanceBdt = walletBalance,
        totalReferralEarningsBdt = totalRefEarnings,
        totalReferrals = totalRefs,
      )
    } catch (_: Exception) {
      runCatching {
        snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
      }.getOrNull()
    }
  }

  fun parsePaymentRequestFromSnapshot(snapshot: DocumentSnapshot?): PaymentRequest? {
    if (snapshot == null || !snapshot.exists()) return null
    return try {
      val data = snapshot.data.orEmpty()
      val id = snapshot.id
      val uid =
        extractString(findFieldAny(data, "uid", "userId", "user_id")).orEmpty()
      val userEmail =
        extractString(findFieldAny(data, "userEmail", "user_email", "email")).orEmpty()
      val packageType =
        extractString(
          findFieldAny(
            data,
            "packageType",
            "package_type",
            "planType",
            "plan_type",
            "packageId",
            "package_id",
            "planId",
            "plan_id",
            "plan",
            "package",
            "packageName",
            "package_name",
          ),
        ) ?: "15d"
      val rawAmount =
        findFieldAny(
          data,
          "amount",
          "amountBdt",
          "amount_bdt",
          "price",
          "priceBdt",
          "price_bdt",
          "tk",
        )
      val amount =
        (rawAmount as? Number)?.toLong()
          ?: extractPositiveInt(rawAmount)?.toLong()
          ?: 50L
      val rawAmountBdt = findFieldAny(data, "amountBdt", "amount_bdt", "amount", "priceBdt", "price_bdt")
      val amountBdt =
        (rawAmountBdt as? Number)?.toLong()
          ?: extractPositiveInt(rawAmountBdt)?.toLong()
      val amountUsd =
        extractPositiveDouble(findFieldAny(data, "amountUsd", "amount_usd", "priceUsd", "price_usd", "usd"))
      val amountCents =
        extractPositiveInt(findFieldAny(data, "amountCents", "amount_cents", "usdCents", "usd_cents", "cents"))
      val durationDays =
        extractPositiveInt(
          findFieldAny(
            data,
            "durationDays",
            "duration_days",
            "days",
            "validityDays",
            "validity_days",
            "validity",
            "duration",
          ),
        )
      val paymentMethod =
        extractString(findFieldAny(data, "paymentMethod", "payment_method", "method")) ?: "Nagad"
      val senderNumber =
        extractString(findFieldAny(data, "senderNumber", "sender_number", "senderPhone", "sender_phone", "phone"))
          .orEmpty()
      val trxId =
        extractString(findFieldAny(data, "trxId", "trx_id", "transactionId", "transaction_id"))
          .orEmpty()
      val binanceReceiverId =
        extractString(findFieldAny(data, "binanceReceiverId", "binance_receiver_id", "binancePayId"))
      val senderBinanceId =
        extractString(findFieldAny(data, "senderBinanceId", "sender_binance_id", "binanceId"))
      val screenshotBase64 =
        extractString(findFieldAny(data, "screenshotBase64", "screenshot_base64", "screenshot"))
      val rawStatusStr =
        extractString(
          findFieldAny(data, "status", "paymentStatus", "payment_status", "requestStatus", "request_status", "state"),
        )?.trim() ?: "pending"
      val boolApproved =
        extractBool(
          findFieldAny(data, "approved", "isApproved", "is_approved", "accepted", "isAccepted", "verified", "isVerified"),
          defaultValue = false,
        )
      val status =
        if (PaymentStatus.fromRaw(rawStatusStr) == PaymentStatus.PENDING && boolApproved) "approved"
        else rawStatusStr
      val rejectReason =
        extractString(findFieldAny(data, "rejectReason", "reject_reason", "reason", "adminNote"))
      val approvedAt =
        parseTimestampField(
          findFieldAny(
            data,
            "approvedAt",
            "approved_at",
            "acceptedAt",
            "accepted_at",
            "verifiedAt",
            "verified_at",
          ),
        )
      val updatedAt =
        parseTimestampField(findFieldAny(data, "updatedAt", "updated_at", "modifiedAt", "modified_at"))
      val expiresAt =
        parseTimestampField(
          findFieldAny(
            data,
            "expiresAt",
            "expires_at",
            "expireAt",
            "expire_at",
            "expiryDate",
            "expiry_date",
            "expiryTime",
            "expiry_time",
            "planExpiry",
            "plan_expiry",
            "subscriptionExpiresAt",
            "subscription_expires_at",
            "validUntil",
            "valid_until",
            "endDate",
            "end_date",
          ),
        )
      val createdAt =
        parseTimestampField(findFieldAny(data, "createdAt", "created_at", "submittedAt", "submitted_at"))

      PaymentRequest(
        id = id,
        uid = uid,
        userEmail = userEmail,
        packageType = packageType,
        amount = amount,
        amountBdt = amountBdt,
        amountUsd = amountUsd,
        amountCents = amountCents,
        durationDays = durationDays,
        paymentMethod = paymentMethod,
        senderNumber = senderNumber,
        trxId = trxId,
        binanceReceiverId = binanceReceiverId,
        senderBinanceId = senderBinanceId,
        screenshotBase64 = screenshotBase64,
        status = status,
        rejectReason = rejectReason,
        approvedAt = approvedAt,
        updatedAt = updatedAt,
        expiresAt = expiresAt,
        createdAt = createdAt,
      )
    } catch (_: Exception) {
      snapshot.toObject(PaymentRequest::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
    }
  }

  private fun normalizeKey(key: String): String =
    key.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")

  private fun findFieldAny(data: Map<String, Any?>, vararg aliases: String): Any? {
    for (alias in aliases) {
      if (data.containsKey(alias) && data[alias] != null) return data[alias]
    }
    val normalizedAliases = aliases.map(::normalizeKey)
    for (target in normalizedAliases) {
      for ((k, v) in data) {
        if (v != null && normalizeKey(k) == target) return v
      }
    }
    return null
  }

  @Suppress("UNCHECKED_CAST")
  private fun findMapField(data: Map<String, Any?>, vararg aliases: String): Map<String, Any?>? {
    return findFieldAny(data, *aliases) as? Map<String, Any?>
  }

  private fun extractNonNegativeInt(raw: Any?): Int? {
    return when (raw) {
      is Number -> raw.toInt().takeIf { it >= 0 }
      is String -> {
        val clean = raw.trim()
        clean.toIntOrNull()?.takeIf { it >= 0 }
          ?: clean.toDoubleOrNull()?.toInt()?.takeIf { it >= 0 }
          ?: Regex("\\d+").find(clean)?.value?.toIntOrNull()?.takeIf { it >= 0 }
      }
      else -> null
    }
  }

  private fun extractPositiveInt(raw: Any?): Int? {
    return when (raw) {
      is Number -> raw.toInt().takeIf { it > 0 }
      is String -> {
        val clean = raw.trim()
        clean.toIntOrNull()?.takeIf { it > 0 }
          ?: clean.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
          ?: Regex("\\d+").find(clean)?.value?.toIntOrNull()?.takeIf { it > 0 }
      }
      else -> null
    }
  }

  private fun extractPositiveDouble(raw: Any?): Double? {
    return when (raw) {
      is Number -> raw.toDouble().takeIf { it > 0.0 && it.isFinite() }
      is String -> {
        val clean = raw.trim().replace("$", "").replace(",", "")
        clean.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() }
          ?: Regex("\\d+(?:\\.\\d+)?").find(clean)?.value?.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() }
      }
      else -> null
    }
  }

  private fun extractNonNegativeDouble(raw: Any?): Double? {
    return when (raw) {
      is Number -> raw.toDouble().takeIf { it >= 0.0 && it.isFinite() }
      is String -> {
        val clean = raw.trim().replace("$", "").replace("৳", "").replace(",", "").replace("%", "")
        clean.toDoubleOrNull()?.takeIf { it >= 0.0 && it.isFinite() }
          ?: Regex("\\d+(?:\\.\\d+)?").find(clean)?.value?.toDoubleOrNull()?.takeIf { it >= 0.0 && it.isFinite() }
      }
      else -> null
    }
  }

  private fun looksLikeCalendarDateString(raw: String): Boolean {
    val clean = raw.trim()
    return Regex("^\\d{4}-\\d{1,2}-\\d{1,2}.*").matches(clean) ||
      Regex("^\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}.*").matches(clean) ||
      Regex(".*\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec|january|february|march|april|june|july|august|september|october|november|december)\\b.*\\b20\\d{2}\\b.*", RegexOption.IGNORE_CASE).matches(clean)
  }

  private fun parseDurationToken(
    raw: Any?,
    referenceNowMs: Long,
  ): Pair<Int?, String?> {
    if (raw == null) return null to null
    when (raw) {
      is Number -> return raw.toInt().takeIf { it > 0 }?.coerceIn(1, 365) to null
      is Timestamp, is Date -> {
        val targetMs = parseExpiryMillis(raw) ?: return null to null
        val diffMs = targetMs - referenceNowMs
        if (diffMs <= 0L) return null to null
        val days = ceil(diffMs / 86_400_000.0).toInt().coerceIn(1, 365)
        val formattedDate =
          SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
          }.format(Date(targetMs))
        return days to "Until $formattedDate ($days Days)"
      }
      is String -> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null to null
        trimmed.toIntOrNull()?.let { n ->
          return n.takeIf { it > 0 }?.coerceIn(1, 365) to null
        }
        if (looksLikeCalendarDateString(trimmed)) {
          val targetMs = parseExpiryMillis(trimmed) ?: return null to trimmed
          val diffMs = targetMs - referenceNowMs
          if (diffMs <= 0L) return null to trimmed
          val days = ceil(diffMs / 86_400_000.0).toInt().coerceIn(1, 365)
          return days to "Until $trimmed ($days Days)"
        }
        val lower = trimmed.lowercase(Locale.US)
        val digitNum = Regex("\\d+").find(trimmed)?.value?.toIntOrNull()
        if (lower.contains("month") || trimmed.contains("মাস")) {
          val months = (digitNum ?: 1).coerceAtLeast(1)
          return (months * 30).coerceIn(1, 365) to null
        }
        if (lower.contains("week") || trimmed.contains("সপ্তাহ")) {
          val weeks = (digitNum ?: 1).coerceAtLeast(1)
          return (weeks * 7).coerceIn(1, 365) to null
        }
        val parsedDays = digitNum?.takeIf { it > 0 }?.coerceIn(1, 365)
        return parsedDays to null
      }
      else -> return null to null
    }
  }

  private fun extractDurationDaysAndLabel(
    data: Map<String, Any?>,
    fallback: SubscriptionPackageConfig,
    referenceNowMs: Long,
  ): Pair<Int, String> {
    val explicitLabel =
      extractString(
        findFieldAny(
          data,
          "durationLabel",
          "duration_label",
          "dateLabel",
          "date_label",
          "validityText",
          "validity_text",
          "durationText",
          "duration_text",
          "dateText",
          "date_text",
        ),
      )

    val dayCandidate =
      findFieldAny(
        data,
        "durationDays",
        "duration_days",
        "days",
        "duration",
        "validityDays",
        "validity_days",
        "validity",
        "durationDay",
        "day",
        "daysCount",
        "days_count",
        "periodDays",
        "period",
        "validDays",
        "valid_days",
        "expiryDays",
        "expireDays",
        "expiry_days",
        "expire_days",
        "planDays",
        "plan_days",
        "packageDays",
        "package_days",
        "durationInDays",
        "duration_in_days",
        "validFor",
        "valid_for",
        "time",
      )
    val dateCandidate =
      findFieldAny(
        data,
        "date",
        "packageDate",
        "package_date",
        "planDate",
        "plan_date",
        "expiryDate",
        "expiry_date",
        "expireDate",
        "expire_date",
        "validUntil",
        "valid_until",
        "endDate",
        "end_date",
        "expiresAt",
        "expires_at",
        "expireAt",
        "expire_at",
      )

    val (dayVal, dayAutoLabel) = parseDurationToken(dayCandidate, referenceNowMs)
    val (dateVal, dateAutoLabel) = parseDurationToken(dateCandidate, referenceNowMs)

    val finalDays = dayVal ?: dateVal ?: fallback.durationDays
    val finalLabel = explicitLabel ?: dayAutoLabel ?: dateAutoLabel ?: fallback.durationLabel
    return finalDays to finalLabel
  }

  private fun extractBool(raw: Any?, defaultValue: Boolean = true): Boolean {
    return when (raw) {
      is Boolean -> raw
      is String -> {
        when (raw.trim().lowercase()) {
          "false", "0", "no", "off", "disabled", "inactive", "hidden" -> false
          "true", "1", "yes", "on", "enabled", "active", "live", "available" -> true
          else -> defaultValue
        }
      }
      is Number -> raw.toInt() != 0
      else -> defaultValue
    }
  }

  private fun extractString(raw: Any?): String? {
    return when (raw) {
      is String -> raw.trim().takeIf { it.isNotEmpty() }
      is Number -> raw.toString()
      else -> null
    }
  }

  private fun extractFeatures(raw: Any?, fallback: List<String>): List<String> {
    return when (raw) {
      is Iterable<*> -> raw.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
      is String -> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) emptyList()
        else trimmed.split('\n', '|', ';', ',').map { it.trim().trimStart('•', '-', '*') }.filter { it.isNotEmpty() }
      }
      else -> emptyList()
    }.ifEmpty { fallback }
  }

  private fun resolveSlotFromKey(rawKey: String?): String? {
    val clean = rawKey?.trim()?.lowercase()?.ifEmpty { null } ?: return null
    return when {
      clean == "15d" || clean == "basic" || clean == "pkg1" || clean == "pkg_1" ||
        clean == "plan1" || clean == "plan_1" || clean == "package1" || clean == "package_1" ||
        clean == "slot1" || clean == "slot_1" || clean == "tier1" || clean == "tier_1" ||
        clean == "basicplan" || clean == "basic_plan" || clean == "plan15d" || clean == "plan_15d" ||
        clean == "starter" || clean == "silver" || clean == "lite" || clean == "standard" ||
        clean == "15days" || clean == "15_days" || clean == "15day" || clean == "15_day" -> "15d"
      clean == "30d" || clean == "pro" || clean == "pkg2" || clean == "pkg_2" ||
        clean == "plan2" || clean == "plan_2" || clean == "package2" || clean == "package_2" ||
        clean == "slot2" || clean == "slot_2" || clean == "tier2" || clean == "tier_2" ||
        clean == "proplan" || clean == "pro_plan" || clean == "plan30d" || clean == "plan_30d" ||
        clean == "premium" || clean == "gold" || clean == "30days" || clean == "30_days" ||
        clean == "30day" || clean == "30_day" -> "30d"
      else -> null
    }
  }

  private fun resolveSlotFromMap(
    docId: String?,
    data: Map<String, Any?>,
    zeroBasedOrder: Boolean = false,
  ): String? {
    resolveSlotFromKey(docId)?.let { return it }
    val stringKeys = listOf(
      "packageType",
      "package_type",
      "planType",
      "plan_type",
      "id",
      "type",
      "slug",
      "key",
      "code",
      "tier",
      "slot",
    )
    for (k in stringKeys) {
      resolveSlotFromKey(findFieldAny(data, k) as? String)?.let { return it }
    }
    return if (zeroBasedOrder) {
      when (extractNonNegativeInt(findFieldAny(data, "slot"))) {
        0 -> "15d"
        1 -> "30d"
        else -> null
      }
    } else {
      when (extractNonNegativeInt(findFieldAny(data, "slot"))) {
        1 -> "15d"
        2 -> "30d"
        else -> null
      }
    }
  }

  private fun parsePackageMap(
    docId: String?,
    data: Map<String, Any?>,
    fallback: SubscriptionPackageConfig,
    referenceNowMs: Long = currentTrueServerTimeMs() ?: System.currentTimeMillis(),
  ): SubscriptionPackageConfig {
    val cleanDocId = docId?.trim()?.ifEmpty { null }
    val explicitPkgType =
      extractString(
        findFieldAny(
          data,
          "packageType",
          "package_type",
          "planType",
          "plan_type",
          "type",
          "slug",
          "key",
          "id",
        ),
      )
    val slot = resolveSlotFromMap(docId, data)
    val resolvedId = cleanDocId ?: explicitPkgType ?: slot ?: fallback.id
    val resolvedPackageType = explicitPkgType ?: cleanDocId ?: slot ?: fallback.packageType
    val price =
      extractPositiveInt(
        findFieldAny(
          data,
          "price",
          "priceBdt",
          "price_bdt",
          "amount",
          "amountBdt",
          "amount_bdt",
          "cost",
          "tk",
          "fee",
          "bdt",
          "priceTk",
          "price_tk",
          "packagePrice",
          "package_price",
          "planPrice",
          "plan_price",
          "taka",
          "rate",
          "value",
        ),
      ) ?: fallback.price
    val (durationDays, durationLabel) = extractDurationDaysAndLabel(data, fallback, referenceNowMs)
    val rawName =
      extractString(
        findFieldAny(
          data,
          "name",
          "title",
          "packageName",
          "package_name",
          "label",
          "displayName",
          "display_name",
          "planName",
          "plan_name",
          "heading",
        ),
      )
    val name =
      rawName ?: if (durationDays > 0) "$durationDays Days Plan" else fallback.name
    val rawVisible =
      extractBool(
        findFieldAny(data, "visible", "isVisible", "is_visible", "show", "published"),
        defaultValue = true,
      )
    val rawDisabled =
      extractBool(
        findFieldAny(data, "disabled", "isDisabled", "is_disabled", "hidden", "isHidden", "is_hidden"),
        defaultValue = false,
      )
    val rawActive =
      extractBool(
        findFieldAny(
          data,
          "active",
          "isActive",
          "is_active",
          "enabled",
          "isEnabled",
          "is_enabled",
          "available",
          "isAvailable",
          "is_available",
          "status",
        ),
        defaultValue = true,
      )
    val active = rawActive && rawVisible && !rawDisabled
    val sortOrder =
      extractNonNegativeInt(
        findFieldAny(data, "sortOrder", "sort_order", "order", "index", "position", "slot"),
      ) ?: Int.MAX_VALUE
    val description =
      (extractString(
        findFieldAny(
          data,
          "description",
          "details",
          "subtitle",
          "info",
          "desc",
          "summary",
          "tagline",
          "note",
        ),
      )) ?: fallback.description
    val features =
      extractFeatures(
        findFieldAny(
          data,
          "features",
          "highlights",
          "benefits",
          "perks",
          "bullets",
          "points",
        ),
        fallback = fallback.features,
      )
    val usdRate =
      extractPositiveDouble(
        findFieldAny(
          data,
          "usdRate",
          "usd_rate",
          "bdtPerUsd",
          "bdt_per_usd",
          "dollarRate",
          "dollar_rate",
          "exchangeRate",
          "exchange_rate",
          "usdToBdt",
          "usd_to_bdt",
        ),
      ) ?: fallback.usdRate
    val priceUsd =
      extractPositiveDouble(
        findFieldAny(
          data,
          "priceUsd",
          "price_usd",
          "usdPrice",
          "usd_price",
          "usd",
          "dollarPrice",
          "dollar_price",
          "amountUsd",
          "amount_usd",
        ),
      ) ?: fallback.priceUsd
    val usdCents =
      extractPositiveInt(
        findFieldAny(
          data,
          "usdCents",
          "usd_cents",
          "priceCents",
          "price_cents",
          "cents",
          "amountCents",
          "amount_cents",
        ),
      ) ?: fallback.usdCents
    return SubscriptionPackageConfig(
      id = resolvedId,
      packageType = resolvedPackageType,
      name = name,
      description = description,
      price = price,
      durationDays = durationDays,
      usdRate = usdRate,
      active = active,
      sortOrder = sortOrder,
      enabled = active,
      features = features,
      durationLabel = durationLabel,
      priceUsd = priceUsd,
      usdCents = usdCents,
    )
  }

  private fun extractUpdatedMs(data: Map<String, Any?>): Long {
    val raw =
      findFieldAny(
        data,
        "updatedAt",
        "updated_at",
        "modifiedAt",
        "modified_at",
        "lastUpdated",
        "last_updated",
        "updated",
        "editedAt",
        "edited_at",
      )
    return parseExpiryMillis(raw) ?: 0L
  }

  private data class PackageCandidate(
    val canonicalKey: String,
    val sourceName: String,
    val config: SubscriptionPackageConfig,
    val updatedMs: Long,
    val priorityWeight: Int,
  )

  private fun pickWinningCandidate(
    current: PackageCandidate?,
    incoming: PackageCandidate,
    defaultConfig: SubscriptionPackageConfig,
  ): PackageCandidate {
    if (current == null) return incoming
    if (incoming.updatedMs > 0L && current.updatedMs > 0L) {
      if (incoming.updatedMs != current.updatedMs) {
        return if (incoming.updatedMs > current.updatedMs) incoming else current
      }
    } else if (incoming.updatedMs > 0L && current.updatedMs == 0L) {
      return incoming
    } else if (current.updatedMs > 0L && incoming.updatedMs == 0L) {
      return current
    }
    if (incoming.priorityWeight != current.priorityWeight) {
      return if (incoming.priorityWeight > current.priorityWeight) incoming else current
    }
    val incomingCustomized = incoming.config != defaultConfig
    val currentCustomized = current.config != defaultConfig
    if (incomingCustomized && !currentCustomized) return incoming
    if (currentCustomized && !incomingCustomized) return current
    return incoming
  }

  @Suppress("UNCHECKED_CAST")
  internal fun mergePackagesFromMaps(
    packageEntries: List<Pair<String, Map<String, Any?>>>,
    configEntries: List<Pair<String, Map<String, Any?>>>,
    referenceNowMs: Long = currentTrueServerTimeMs() ?: System.currentTimeMillis(),
    planEntries: List<Pair<String, Map<String, Any?>>> = emptyList(),
    settingsEntries: List<Pair<String, Map<String, Any?>>> = emptyList(),
    subPackageEntries: List<Pair<String, Map<String, Any?>>> = emptyList(),
    appPackageEntries: List<Pair<String, Map<String, Any?>>> = emptyList(),
    syncError: String? = null,
    syncDebugInfo: String = "",
  ): SubscriptionPackagesState {
    val defaults = SubscriptionPackagesState()
    val candidatesByKey = linkedMapOf<String, PackageCandidate>()
    var nagadNumber = ""
    var bkashNumber = ""
    var binancePayId = ""
    var globalUsdRate: Double? = null

    fun extractPaymentNumbersFromMap(source: Map<String, Any?>) {
      extractString(
        findFieldAny(
          source,
          "nagadNumber",
          "nagad_number",
          "nagadNo",
          "nagad_no",
          "nagadPhone",
          "nagad_phone",
          "nagadPersonal",
          "nagad_personal",
          "nagadAccount",
          "nagad_account",
          "nagad",
        ),
      )?.let { nagadNumber = it }
      extractString(
        findFieldAny(
          source,
          "bkashNumber",
          "bkash_number",
          "bkashNo",
          "bkash_no",
          "bkashPhone",
          "bkash_phone",
          "bkashPersonal",
          "bkash_personal",
          "bkashAccount",
          "bkash_account",
          "bkash",
        ),
      )?.let { bkashNumber = it }
      extractString(
        findFieldAny(
          source,
          "binancePayId",
          "binance_pay_id",
          "binanceId",
          "binance_id",
          "binanceReceiverId",
          "binance_receiver_id",
          "binance",
        ),
      )?.let { binancePayId = it }
      extractPositiveDouble(
        findFieldAny(
          source,
          "usdRate",
          "usd_rate",
          "bdtPerUsd",
          "bdt_per_usd",
          "dollarRate",
          "dollar_rate",
          "exchangeRate",
          "exchange_rate",
          "usdToBdt",
          "usd_to_bdt",
        ),
      )?.let { globalUsdRate = it }
      for (nestedKey in listOf("payment", "payments", "settings", "contact", "config", "data")) {
        findMapField(source, nestedKey)?.let { nested ->
          extractPaymentNumbersFromMap(nested)
        }
      }
    }

    fun hasPackageFields(map: Map<String, Any?>): Boolean {
      return findFieldAny(
        map,
        "price",
        "priceBdt",
        "price_bdt",
        "amount",
        "amountBdt",
        "amount_bdt",
        "priceTk",
        "price_tk",
        "tk",
        "priceUsd",
        "price_usd",
        "usdCents",
        "usd_cents",
        "durationDays",
        "duration_days",
        "days",
        "duration",
        "validityDays",
        "validity_days",
        "date",
        "validUntil",
        "expiryDate",
        "name",
        "title",
        "packageName",
        "package_name",
        "planName",
        "plan_name",
        "active",
        "isActive",
        "enabled",
        "isEnabled",
        "disabled",
        "isDisabled",
        "hidden",
        "visible",
        "features",
      ) != null
    }

    fun defaultBaseFor(canonKey: String, rawKey: String?): SubscriptionPackageConfig {
      return when (canonKey) {
        "15d" -> defaults.basic
        "30d" -> defaults.pro
        else ->
          SubscriptionPackageConfig(
            id = rawKey?.trim()?.ifEmpty { null } ?: canonKey,
            packageType = rawKey?.trim()?.ifEmpty { null } ?: canonKey,
            name = "Custom Plan",
            price = 50,
            durationDays = 15,
            active = true,
          )
      }
    }

    fun offerCandidate(
      rawKey: String?,
      config: SubscriptionPackageConfig,
      updatedMs: Long,
      priorityWeight: Int,
      sourceName: String,
      slotHint: String? = null,
    ) {
      val cleanKey = rawKey?.trim()?.ifEmpty { null } ?: config.packageType.trim().ifEmpty { null } ?: config.id.trim()
      val canonKey = (slotHint ?: cleanKey).lowercase(Locale.US).ifEmpty { return }
      val normalizedConfig =
        if (slotHint != null && config.packageType != slotHint) {
          config.copy(packageType = slotHint)
        } else {
          config
        }
      val base = defaultBaseFor(canonKey, cleanKey)
      val incoming =
        PackageCandidate(
          canonicalKey = canonKey,
          sourceName = sourceName,
          config = normalizedConfig,
          updatedMs = updatedMs,
          priorityWeight = priorityWeight,
        )
      candidatesByKey[canonKey] = pickWinningCandidate(candidatesByKey[canonKey], incoming, base)
    }

    val containerKeys =
      setOf("packages", "plans", "items", "tiers", "subscriptions", "subscriptionpackages", "pricing", "data", "settings", "config")

    fun inspectContainer(
      container: Any?,
      docUpdatedMs: Long,
      priorityWeight: Int,
      sourceName: String,
      depth: Int = 0,
    ) {
      if (depth > 4) return
      when (container) {
        is Map<*, *> -> {
          val map = container as Map<String, Any?>
          val directSlot = resolveSlotFromMap(null, map)
          if (directSlot != null && hasPackageFields(map)) {
            val base = defaultBaseFor(directSlot, directSlot)
            val parsed = parsePackageMap(directSlot, map, base, referenceNowMs)
            val ts = extractUpdatedMs(map).takeIf { it > 0L } ?: docUpdatedMs
            offerCandidate(directSlot, parsed, ts, priorityWeight, sourceName, slotHint = directSlot)
          }
          for ((k, v) in map) {
            val normK = normalizeKey(k)
            val tsChild = (v as? Map<String, Any?>)?.let { extractUpdatedMs(it) }?.takeIf { it > 0L } ?: docUpdatedMs
            if (v is Map<*, *>) {
              val nestedMap = v as Map<String, Any?>
              val keySlot = resolveSlotFromKey(k) ?: resolveSlotFromMap(k, nestedMap)
              if (keySlot != null) {
                val base = defaultBaseFor(keySlot, k)
                val parsed = parsePackageMap(k, nestedMap, base, referenceNowMs)
                offerCandidate(k, parsed, tsChild, priorityWeight, sourceName, slotHint = keySlot)
              } else if (normK in containerKeys) {
                inspectContainer(nestedMap, tsChild, priorityWeight, sourceName, depth + 1)
              } else if (hasPackageFields(nestedMap)) {
                val base = defaultBaseFor(k.lowercase(Locale.US), k)
                val parsed = parsePackageMap(k, nestedMap, base, referenceNowMs)
                offerCandidate(k, parsed, tsChild, priorityWeight, sourceName, slotHint = null)
              }
            } else if (v is Iterable<*> && normK in containerKeys) {
              inspectContainer(v, docUpdatedMs, priorityWeight, sourceName, depth + 1)
            }
          }
        }
        is Iterable<*> -> {
          container.forEachIndexed { idx, item ->
            val itemMap = item as? Map<String, Any?> ?: return@forEachIndexed
            val ts = extractUpdatedMs(itemMap).takeIf { it > 0L } ?: docUpdatedMs
            val slot = resolveSlotFromMap(null, itemMap)
            val explicitId =
              extractString(findFieldAny(itemMap, "id", "packageType", "package_type", "planType", "plan_type", "slug", "key"))
            val itemKey = explicitId ?: slot ?: "pkg_${idx + 1}"
            val canon = (slot ?: itemKey).lowercase(Locale.US)
            val fallbackBase = defaultBaseFor(canon, itemKey)
            val parsed = parsePackageMap(itemKey, itemMap, fallbackBase, referenceNowMs)
            offerCandidate(itemKey, parsed, ts, priorityWeight, sourceName, slotHint = slot)
          }
        }
      }
    }

    data class SourceEntry(
      val sourceName: String,
      val priorityWeight: Int,
      val isDedicatedCollection: Boolean,
      val docId: String,
      val data: Map<String, Any?>,
      val updatedMs: Long,
    )

    val allSources = buildList {
      settingsEntries.forEach { (id, d) -> add(SourceEntry("settings", 1, false, id, d, extractUpdatedMs(d))) }
      configEntries.forEach { (id, d) -> add(SourceEntry("app_config", 2, false, id, d, extractUpdatedMs(d))) }
      appPackageEntries.forEach { (id, d) -> add(SourceEntry("app_packages", 3, true, id, d, extractUpdatedMs(d))) }
      subPackageEntries.forEach { (id, d) -> add(SourceEntry("subscription_packages", 4, true, id, d, extractUpdatedMs(d))) }
      planEntries.forEach { (id, d) -> add(SourceEntry("plans", 5, true, id, d, extractUpdatedMs(d))) }
      packageEntries.forEach { (id, d) -> add(SourceEntry("packages", 6, true, id, d, extractUpdatedMs(d))) }
    }

    // 1. Extract payment numbers & global USD rate sorted oldest -> newest across ALL collections
    // When updatedAt is missing (0L), settings/app_config take precedence over package docs.
    val sortedForGlobals =
      allSources.sortedWith(
        compareBy<SourceEntry> { it.updatedMs }
          .thenBy { if (!it.isDedicatedCollection) 10 + (3 - it.priorityWeight) else it.priorityWeight },
      )
    for (entry in sortedForGlobals) {
      extractPaymentNumbersFromMap(entry.data)
    }

    // 2. Extract package candidates from ALL 6 collections (direct docs, nested maps/arrays, flat fields)
    for (entry in allSources) {
      val docId = entry.docId
      val data = entry.data
      val docUpdatedMs = entry.updatedMs
      val weight = entry.priorityWeight
      val source = entry.sourceName

      val nestedBasicMap =
        findMapField(
          data,
          "basic",
          "15d",
          "package1",
          "plan1",
          "pkg1",
          "basicPlan",
          "plan15d",
          "tier1",
          "slot1",
        )
      if (nestedBasicMap != null) {
        val ts = extractUpdatedMs(nestedBasicMap).takeIf { it > 0L } ?: docUpdatedMs
        val parsed = parsePackageMap("15d", nestedBasicMap, defaults.basic, referenceNowMs)
        offerCandidate("15d", parsed, ts, weight, source, slotHint = "15d")
      }

      val nestedProMap =
        findMapField(
          data,
          "pro",
          "30d",
          "package2",
          "plan2",
          "pkg2",
          "proPlan",
          "plan30d",
          "tier2",
          "slot2",
        )
      if (nestedProMap != null) {
        val ts = extractUpdatedMs(nestedProMap).takeIf { it > 0L } ?: docUpdatedMs
        val parsed = parsePackageMap("30d", nestedProMap, defaults.pro, referenceNowMs)
        offerCandidate("30d", parsed, ts, weight, source, slotHint = "30d")
      }

      var hasNestedContainer = (nestedBasicMap != null || nestedProMap != null)
      for (containerKey in listOf("packages", "plans", "items", "tiers", "subscriptions", "subscriptionPackages", "pricing", "data", "settings", "config")) {
        findFieldAny(data, containerKey)?.let { containerVal ->
          if (containerVal is Map<*, *> || containerVal is Iterable<*>) {
            hasNestedContainer = true
            inspectContainer(containerVal, docUpdatedMs, weight, source)
          }
        }
      }

      // Flat fields on app_config / settings / wrapper docs (e.g. basicPrice, proPrice, 15dDays)
      val flatBasicPrice =
        extractPositiveInt(
          findFieldAny(data, "basicPrice", "basic_price", "15dPrice", "15d_price", "price15d", "priceBasic", "basicAmount", "pkg1Price", "plan1Price"),
        )
      val flatBasicPriceUsd =
        extractPositiveDouble(
          findFieldAny(data, "basicPriceUsd", "basic_price_usd", "15dPriceUsd", "pkg1PriceUsd", "basicUsd"),
        )
      val flatBasicUsdCents =
        extractPositiveInt(
          findFieldAny(data, "basicUsdCents", "basic_usd_cents", "15dUsdCents", "basicCents"),
        )
      val flatBasicDayRaw =
        findFieldAny(
          data,
          "basicDays",
          "basic_days",
          "15dDays",
          "15d_days",
          "basicDurationDays",
          "basicDuration",
          "basic_duration",
          "basicValidity",
          "basicValidDays",
          "15dDuration",
          "basicDate",
          "basic_date",
          "15dDate",
          "15d_date",
          "pkg1Days",
          "pkg1Date",
          "plan1Days",
          "plan1Date",
        )
      val (flatBasicDays, flatBasicDateLabel) = parseDurationToken(flatBasicDayRaw, referenceNowMs)
      val flatBasicLabel =
        extractString(findFieldAny(data, "basicDateLabel", "basicDurationLabel", "15dDateLabel", "15dDurationLabel"))
          ?: flatBasicDateLabel
      val flatBasicName =
        extractString(findFieldAny(data, "basicName", "basic_name", "15dName", "15d_name", "plan1Name"))
      val flatBasicDesc =
        extractString(findFieldAny(data, "basicDescription", "basic_description", "basicDetails", "15dDescription"))
      val flatBasicEnabled =
        findFieldAny(data, "basicEnabled", "basic_enabled", "15dEnabled", "basicActive")
      val flatBasicFeatures =
        findFieldAny(data, "basicFeatures", "basic_features", "15dFeatures")
      if (flatBasicPrice != null || flatBasicPriceUsd != null || flatBasicUsdCents != null ||
        flatBasicDays != null || flatBasicLabel != null || flatBasicName != null ||
        flatBasicDesc != null || flatBasicEnabled != null || flatBasicFeatures != null
      ) {
        val base = candidatesByKey["15d"]?.config ?: defaults.basic
        val updated =
          base.copy(
            id = "15d",
            packageType = "15d",
            name = flatBasicName ?: base.name,
            price = flatBasicPrice ?: base.price,
            durationDays = flatBasicDays ?: base.durationDays,
            active = extractBool(flatBasicEnabled, base.active),
            enabled = extractBool(flatBasicEnabled, base.enabled),
            description = flatBasicDesc ?: base.description,
            features = extractFeatures(flatBasicFeatures, base.features),
            durationLabel = flatBasicLabel ?: base.durationLabel,
            priceUsd = flatBasicPriceUsd ?: base.priceUsd,
            usdCents = flatBasicUsdCents ?: base.usdCents,
          )
        offerCandidate("15d", updated, docUpdatedMs, weight, source, slotHint = "15d")
      }

      val flatProPrice =
        extractPositiveInt(
          findFieldAny(data, "proPrice", "pro_price", "30dPrice", "30d_price", "price30d", "pricePro", "proAmount", "pkg2Price", "plan2Price"),
        )
      val flatProPriceUsd =
        extractPositiveDouble(
          findFieldAny(data, "proPriceUsd", "pro_price_usd", "30dPriceUsd", "pkg2PriceUsd", "proUsd"),
        )
      val flatProUsdCents =
        extractPositiveInt(
          findFieldAny(data, "proUsdCents", "pro_usd_cents", "30dUsdCents", "proCents"),
        )
      val flatProDayRaw =
        findFieldAny(
          data,
          "proDays",
          "pro_days",
          "30dDays",
          "30d_days",
          "proDurationDays",
          "proDuration",
          "pro_duration",
          "proValidity",
          "proValidDays",
          "30dDuration",
          "proDate",
          "pro_date",
          "30dDate",
          "30d_date",
          "pkg2Days",
          "pkg2Date",
          "plan2Days",
          "plan2Date",
        )
      val (flatProDays, flatProDateLabel) = parseDurationToken(flatProDayRaw, referenceNowMs)
      val flatProLabel =
        extractString(findFieldAny(data, "proDateLabel", "proDurationLabel", "30dDateLabel", "30dDurationLabel"))
          ?: flatProDateLabel
      val flatProName =
        extractString(findFieldAny(data, "proName", "pro_name", "30dName", "30d_name", "plan2Name"))
      val flatProDesc =
        extractString(findFieldAny(data, "proDescription", "pro_description", "proDetails", "30dDescription"))
      val flatProEnabled =
        findFieldAny(data, "proEnabled", "pro_enabled", "30dEnabled", "proActive")
      val flatProFeatures =
        findFieldAny(data, "proFeatures", "pro_features", "30dFeatures")
      if (flatProPrice != null || flatProPriceUsd != null || flatProUsdCents != null ||
        flatProDays != null || flatProLabel != null || flatProName != null ||
        flatProDesc != null || flatProEnabled != null || flatProFeatures != null
      ) {
        val base = candidatesByKey["30d"]?.config ?: defaults.pro
        val updated =
          base.copy(
            id = "30d",
            packageType = "30d",
            name = flatProName ?: base.name,
            price = flatProPrice ?: base.price,
            durationDays = flatProDays ?: base.durationDays,
            active = extractBool(flatProEnabled, base.active),
            enabled = extractBool(flatProEnabled, base.enabled),
            description = flatProDesc ?: base.description,
            features = extractFeatures(flatProFeatures, base.features),
            durationLabel = flatProLabel ?: base.durationLabel,
            priceUsd = flatProPriceUsd ?: base.priceUsd,
            usdCents = flatProUsdCents ?: base.usdCents,
          )
        offerCandidate("30d", updated, docUpdatedMs, weight, source, slotHint = "30d")
      }

      // Direct package document at root (e.g., packages/{docId}, plans/{docId}, or app_config/{slot})
      val docSlot = resolveSlotFromMap(docId, data)
      val directPkgFields = hasPackageFields(data)
      val isRootPackageDoc =
        if (entry.isDedicatedCollection) {
          directPkgFields || (!hasNestedContainer && !docId.equals("settings", true) && !docId.equals("config", true) && !docId.equals("payment", true))
        } else {
          docSlot != null && nestedBasicMap == null && nestedProMap == null && directPkgFields
        }
      if (isRootPackageDoc) {
        val canon = (docSlot ?: docId).lowercase(Locale.US)
        val base = defaultBaseFor(canon, docId)
        val parsed = parsePackageMap(docId, data, base, referenceNowMs)
        offerCandidate(docId, parsed, docUpdatedMs, weight, source, slotHint = docSlot)
      }
    }

    val resolvedRate =
      (globalUsdRate ?: AppConfig.DEFAULT_BDT_PER_USD).takeIf { it > 0.0 } ?: AppConfig.DEFAULT_BDT_PER_USD

    val winnerCandidates = candidatesByKey.values.toList()
    val hasLivePackages = winnerCandidates.isNotEmpty()
    val primarySourceName =
      if (!hasLivePackages) {
        "defaults"
      } else {
        winnerCandidates
          .maxWithOrNull(compareBy<PackageCandidate> { it.updatedMs }.thenBy { it.priorityWeight })
          ?.sourceName
          ?: "packages"
      }

    val dynamicItems =
      if (hasLivePackages) {
        winnerCandidates.map { cand ->
          val cfg = cand.config
          if (globalUsdRate != null && cfg.usdRate == 125.0) {
            cfg.copy(usdRate = resolvedRate)
          } else {
            cfg
          }
        }.sortedWith(
          compareBy<SubscriptionPackageConfig> { it.sortOrder }
            .thenBy { it.price }
            .thenBy { it.durationDays }
            .thenBy { it.name.lowercase(Locale.US) },
        )
      } else {
        defaults.items.map { cfg ->
          if (globalUsdRate != null) cfg.copy(usdRate = resolvedRate) else cfg
        }
      }

    val finalBasic =
      dynamicItems.firstOrNull {
        it.packageType.equals("15d", true) || it.id.equals("15d", true)
      } ?: candidatesByKey["15d"]?.config
      ?: dynamicItems.getOrNull(0)
      ?: defaults.basic
    val finalPro =
      dynamicItems.firstOrNull {
        it.packageType.equals("30d", true) || it.id.equals("30d", true)
      } ?: candidatesByKey["30d"]?.config
      ?: dynamicItems.getOrNull(1)
      ?: dynamicItems.getOrNull(0)
      ?: defaults.pro

    return SubscriptionPackagesState(
      items = dynamicItems,
      basic = finalBasic,
      pro = finalPro,
      nagadNumber = nagadNumber,
      bkashNumber = bkashNumber,
      binancePayId = binancePayId,
      usdRate = resolvedRate,
      sourceName = primarySourceName,
      isLiveSynced = hasLivePackages,
      syncError = syncError,
      syncDebugInfo = syncDebugInfo,
    )
  }

  private fun mergePackagesSources(
    packageDocs: List<DocumentSnapshot>,
    planDocs: List<DocumentSnapshot>,
    subPackageDocs: List<DocumentSnapshot>,
    appPackageDocs: List<DocumentSnapshot>,
    configDocs: List<DocumentSnapshot>,
    settingsDocs: List<DocumentSnapshot>,
    syncError: String? = null,
    syncDebugInfo: String = "",
  ): SubscriptionPackagesState {
    fun toEntries(docs: List<DocumentSnapshot>) =
      docs.mapNotNull { doc ->
        val data = doc.takeIf { it.exists() }?.data ?: return@mapNotNull null
        doc.id to data
      }
    val state =
      mergePackagesFromMaps(
        packageEntries = toEntries(packageDocs),
        configEntries = toEntries(configDocs),
        planEntries = toEntries(planDocs),
        settingsEntries = toEntries(settingsDocs),
        subPackageEntries = toEntries(subPackageDocs),
        appPackageEntries = toEntries(appPackageDocs),
        syncError = syncError,
        syncDebugInfo = syncDebugInfo,
      )
    latestSyncedPackages = state
    return state
  }

  fun observePackages(): Flow<SubscriptionPackagesState> = callbackFlow {
    val stateLock = Any()
    var latestPackageDocs: List<DocumentSnapshot> = emptyList()
    var latestPlanDocs: List<DocumentSnapshot> = emptyList()
    var latestSubPackageDocs: List<DocumentSnapshot> = emptyList()
    var latestAppPackageDocs: List<DocumentSnapshot> = emptyList()
    var latestConfigDocs: List<DocumentSnapshot> = emptyList()
    var latestSettingsDocs: List<DocumentSnapshot> = emptyList()
    var hasAnySnapshot = false
    var packagesFromServer = false
    var plansFromServer = false
    var subPackagesFromServer = false
    var appPackagesFromServer = false
    var configFromServer = false
    var settingsFromServer = false
    val collectionErrors = mutableMapOf<String, String>()
    var isClosed = false

    fun buildErrorSummary(): String? {
      if (collectionErrors.isEmpty()) return null
      return collectionErrors.entries.joinToString("; ") { "${it.key}: ${it.value}" }
    }

    fun emitMergedIfReady() {
      val merged =
        synchronized(stateLock) {
          if (isClosed || !hasAnySnapshot) return
          val debugSummary =
            "pkg=${latestPackageDocs.size}, plans=${latestPlanDocs.size}, sub=${latestSubPackageDocs.size}, app=${latestAppPackageDocs.size}, cfg=${latestConfigDocs.size}, set=${latestSettingsDocs.size}"
          val preMerged =
            mergePackagesSources(
              packageDocs = latestPackageDocs,
              planDocs = latestPlanDocs,
              subPackageDocs = latestSubPackageDocs,
              appPackageDocs = latestAppPackageDocs,
              configDocs = latestConfigDocs,
              settingsDocs = latestSettingsDocs,
              syncError = null,
              syncDebugInfo = debugSummary,
            )
          val errSummary =
            if (!preMerged.isLiveSynced) buildErrorSummary()
            else null
          if (errSummary != null) {
            preMerged.copy(syncError = errSummary).also { latestSyncedPackages = it }
          } else {
            preMerged
          }
        }
      android.util.Log.i(
        "SubscriptionRepo",
        "Packages synced [src=${merged.sourceName}, count=${merged.items.size}, ${merged.syncDebugInfo}], err=${merged.syncError}",
      )
      trySend(merged)
    }

    // Immediately pull fresh server copy on attach ONLY for collections that have not yet emitted from server
    launch {
      fetchPackageSnapshotsFromServer()?.let { snaps ->
        synchronized(stateLock) {
          if (isClosed) return@launch
          if (!packagesFromServer) {
            latestPackageDocs = snaps.packageDocs
            if (snaps.packagesFromServer) packagesFromServer = true
          }
          if (!plansFromServer) {
            latestPlanDocs = snaps.planDocs
            if (snaps.plansFromServer) plansFromServer = true
          }
          if (!subPackagesFromServer) {
            latestSubPackageDocs = snaps.subPackageDocs
            if (snaps.subPackagesFromServer) subPackagesFromServer = true
          }
          if (!appPackagesFromServer) {
            latestAppPackageDocs = snaps.appPackageDocs
            if (snaps.appPackagesFromServer) appPackagesFromServer = true
          }
          if (!configFromServer) {
            latestConfigDocs = snaps.configDocs
            if (snaps.configFromServer) configFromServer = true
          }
          if (!settingsFromServer) {
            latestSettingsDocs = snaps.settingsDocs
            if (snaps.settingsFromServer) settingsFromServer = true
          }
          snaps.errors.forEach { (k, v) -> collectionErrors[k] = v }
          hasAnySnapshot = true
        }
        emitMergedIfReady()
      }
    }

    var packagesReg: com.google.firebase.firestore.ListenerRegistration? = null
    var plansReg: com.google.firebase.firestore.ListenerRegistration? = null
    var subPackagesReg: com.google.firebase.firestore.ListenerRegistration? = null
    var appPackagesReg: com.google.firebase.firestore.ListenerRegistration? = null
    var configReg: com.google.firebase.firestore.ListenerRegistration? = null
    var settingsReg: com.google.firebase.firestore.ListenerRegistration? = null

    fun listenCollection(
      collectionName: String,
      assignReg: (com.google.firebase.firestore.ListenerRegistration) -> Unit,
      alreadyFromServer: () -> Boolean,
      onUpdate: (docs: List<DocumentSnapshot>, isFromCache: Boolean) -> Unit,
    ) {
      val reg =
        db.collection(collectionName)
          .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (error != null) {
              val msg = error.message ?: error.code.name
              android.util.Log.w("SubscriptionRepo", "observePackages($collectionName): $msg")
              synchronized(stateLock) {
                collectionErrors[collectionName] = msg
                hasAnySnapshot = true
              }
              emitMergedIfReady()
              if (!isClosed && !msg.contains("PERMISSION_DENIED", ignoreCase = true)) {
                launch {
                  delay(3_000L)
                  if (!isClosed) listenCollection(collectionName, assignReg, alreadyFromServer, onUpdate)
                }
              }
              return@addSnapshotListener
            }
            val isFromCache = snapshot?.metadata?.isFromCache == true
            val docs = snapshot?.documents.orEmpty()
            android.util.Log.d(
              "SubscriptionRepo",
              "observePackages($collectionName) cache=$isFromCache docs=${docs.map { it.id }}",
            )
            val shouldEmit =
              synchronized(stateLock) {
                collectionErrors.remove(collectionName)
                if (isClosed) false
                else if (isFromCache && alreadyFromServer()) false
                else {
                  onUpdate(docs, isFromCache)
                  hasAnySnapshot = true
                  true
                }
              }
            if (shouldEmit) emitMergedIfReady()
          }
      assignReg(reg)
    }

    listenCollection(
      collectionName = "packages",
      assignReg = { packagesReg?.remove(); packagesReg = it },
      alreadyFromServer = { packagesFromServer },
      onUpdate = { docs, isFromCache ->
        latestPackageDocs = docs
        if (!isFromCache) packagesFromServer = true
      },
    )
    listenCollection(
      collectionName = "plans",
      assignReg = { plansReg?.remove(); plansReg = it },
      alreadyFromServer = { plansFromServer },
      onUpdate = { docs, isFromCache ->
        latestPlanDocs = docs
        if (!isFromCache) plansFromServer = true
      },
    )
    listenCollection(
      collectionName = "subscription_packages",
      assignReg = { subPackagesReg?.remove(); subPackagesReg = it },
      alreadyFromServer = { subPackagesFromServer },
      onUpdate = { docs, isFromCache ->
        latestSubPackageDocs = docs
        if (!isFromCache) subPackagesFromServer = true
      },
    )
    listenCollection(
      collectionName = "app_packages",
      assignReg = { appPackagesReg?.remove(); appPackagesReg = it },
      alreadyFromServer = { appPackagesFromServer },
      onUpdate = { docs, isFromCache ->
        latestAppPackageDocs = docs
        if (!isFromCache) appPackagesFromServer = true
      },
    )
    listenCollection(
      collectionName = "app_config",
      assignReg = { configReg?.remove(); configReg = it },
      alreadyFromServer = { configFromServer },
      onUpdate = { docs, isFromCache ->
        latestConfigDocs = docs
        if (!isFromCache) configFromServer = true
      },
    )
    listenCollection(
      collectionName = "settings",
      assignReg = { settingsReg?.remove(); settingsReg = it },
      alreadyFromServer = { settingsFromServer },
      onUpdate = { docs, isFromCache ->
        latestSettingsDocs = docs
        if (!isFromCache) settingsFromServer = true
      },
    )

    awaitClose {
      synchronized(stateLock) {
        isClosed = true
      }
      packagesReg?.remove()
      plansReg?.remove()
      subPackagesReg?.remove()
      appPackagesReg?.remove()
      configReg?.remove()
      settingsReg?.remove()
    }
  }

  private data class ServerPackageSnapshots(
    val packageDocs: List<DocumentSnapshot>,
    val packagesFromServer: Boolean,
    val planDocs: List<DocumentSnapshot>,
    val plansFromServer: Boolean,
    val subPackageDocs: List<DocumentSnapshot>,
    val subPackagesFromServer: Boolean,
    val appPackageDocs: List<DocumentSnapshot>,
    val appPackagesFromServer: Boolean,
    val configDocs: List<DocumentSnapshot>,
    val configFromServer: Boolean,
    val settingsDocs: List<DocumentSnapshot>,
    val settingsFromServer: Boolean,
    val errors: Map<String, String> = emptyMap(),
  )

  private suspend fun fetchCollectionDocs(collectionName: String): Triple<List<DocumentSnapshot>, Boolean, String?> {
    return try {
      val serverSnap = db.collection(collectionName).get(Source.SERVER).awaitTask()
      android.util.Log.i(
        "SubscriptionRepo",
        "SERVER read $collectionName -> ${serverSnap.documents.size} docs: ${serverSnap.documents.map { "${it.id}=${it.data}" }}",
      )
      Triple(serverSnap.documents, true, null)
    } catch (e: CancellationException) {
      throw e
    } catch (serverErr: Exception) {
      val errMsg = serverErr.message ?: serverErr.javaClass.simpleName
      android.util.Log.w("SubscriptionRepo", "SERVER read $collectionName failed: $errMsg")
      val cacheSnap = runCatching { db.collection(collectionName).get().awaitTask() }.getOrNull()
      if (cacheSnap != null) {
        Triple(cacheSnap.documents, false, errMsg)
      } else {
        Triple(emptyList(), false, errMsg)
      }
    }
  }

  private suspend fun fetchPackageSnapshotsFromServer(): ServerPackageSnapshots? {
    return try {
      coroutineScope {
        val pkgDeferred = async { fetchCollectionDocs("packages") }
        val planDeferred = async { fetchCollectionDocs("plans") }
        val subPkgDeferred = async { fetchCollectionDocs("subscription_packages") }
        val appPkgDeferred = async { fetchCollectionDocs("app_packages") }
        val cfgDeferred = async { fetchCollectionDocs("app_config") }
        val setDeferred = async { fetchCollectionDocs("settings") }
        val (pkgDocs, pkgServer, pkgErr) = pkgDeferred.await()
        val (planDocs, planServer, planErr) = planDeferred.await()
        val (subPkgDocs, subPkgServer, subPkgErr) = subPkgDeferred.await()
        val (appPkgDocs, appPkgServer, appPkgErr) = appPkgDeferred.await()
        val (cfgDocs, cfgServer, cfgErr) = cfgDeferred.await()
        val (setDocs, setServer, setErr) = setDeferred.await()
        val errs = buildMap {
          if (pkgErr != null) put("packages", pkgErr)
          if (planErr != null) put("plans", planErr)
          if (subPkgErr != null) put("subscription_packages", subPkgErr)
          if (appPkgErr != null) put("app_packages", appPkgErr)
          if (cfgErr != null) put("app_config", cfgErr)
          if (setErr != null) put("settings", setErr)
        }
        ServerPackageSnapshots(
          packageDocs = pkgDocs,
          packagesFromServer = pkgServer,
          planDocs = planDocs,
          plansFromServer = planServer,
          subPackageDocs = subPkgDocs,
          subPackagesFromServer = subPkgServer,
          appPackageDocs = appPkgDocs,
          appPackagesFromServer = appPkgServer,
          configDocs = cfgDocs,
          configFromServer = cfgServer,
          settingsDocs = setDocs,
          settingsFromServer = setServer,
          errors = errs,
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      android.util.Log.w("SubscriptionRepo", "fetchPackagesFromServer: ${e.message}")
      null
    }
  }

  suspend fun fetchPackagesFromServer(): SubscriptionPackagesState? {
    val snaps = fetchPackageSnapshotsFromServer() ?: return null
    val debugInfo =
      "pkg=${snaps.packageDocs.size}, plans=${snaps.planDocs.size}, sub=${snaps.subPackageDocs.size}, app=${snaps.appPackageDocs.size}, cfg=${snaps.configDocs.size}, set=${snaps.settingsDocs.size}"
    val merged =
      mergePackagesSources(
        packageDocs = snaps.packageDocs,
        planDocs = snaps.planDocs,
        subPackageDocs = snaps.subPackageDocs,
        appPackageDocs = snaps.appPackageDocs,
        configDocs = snaps.configDocs,
        settingsDocs = snaps.settingsDocs,
        syncError = null,
        syncDebugInfo = debugInfo,
      )
    val syncErr =
      if (!merged.isLiveSynced && snaps.errors.isNotEmpty()) {
        snaps.errors.entries.joinToString("; ") { "${it.key}: ${it.value}" }
      } else {
        null
      }
    return if (syncErr != null) {
      merged.copy(syncError = syncErr).also { latestSyncedPackages = it }
    } else {
      merged
    }
  }

  internal fun computeApprovedRequestExpiresAtMs(
    req: PaymentRequest,
    nowMs: Long,
    packages: SubscriptionPackagesState = SubscriptionPackagesState(),
  ): Long {
    val explicitExpires = req.expiresAt?.toDate()?.time
    if (explicitExpires != null && explicitExpires > 0L) {
      return explicitExpires
    }
    val durationDays =
      req.durationDays?.takeIf { it > 0 }
        ?: packages.forType(req.packageType).durationDays
    val durationMs = durationDays * 86_400_000L
    val explicitApprovalMs =
      req.approvedAt?.toDate()?.time?.takeIf { it > 0L }
        ?: req.updatedAt?.toDate()?.time?.takeIf { it > 0L }
    if (explicitApprovalMs != null) {
      return explicitApprovalMs + durationMs
    }
    val createdMs = req.createdAt?.toDate()?.time?.takeIf { it > 0L }
    if (createdMs != null) {
      val createdEndMs = createdMs + durationMs
      if (createdEndMs > nowMs) return createdEndMs
      // Admin approved without setting approvedAt/updatedAt/expiresAt after the original duration window:
      // grant duration starting from nowMs if submitted within 30 days.
      if (nowMs - createdMs <= 30L * 86_400_000L) {
        return nowMs + durationMs
      }
      return createdEndMs
    }
    return nowMs + durationMs
  }

  fun pickBestPaymentRequest(
    allRequests: List<PaymentRequest>,
    nowMs: Long,
    packages: SubscriptionPackagesState = SubscriptionPackagesState(),
  ): PaymentRequest? {
    if (allRequests.isEmpty()) return null
    val activeApproved =
      allRequests
        .filter { PaymentStatus.fromRaw(it.status) == PaymentStatus.APPROVED }
        .filter { req -> computeApprovedRequestExpiresAtMs(req, nowMs, packages) > nowMs }
        .maxByOrNull { req ->
          req.expiresAt?.toDate()?.time
            ?: req.approvedAt?.toDate()?.time
            ?: req.updatedAt?.toDate()?.time
            ?: req.createdAt?.toDate()?.time
            ?: 0L
        }

    return activeApproved
      ?: allRequests.maxByOrNull { req ->
        req.approvedAt?.toDate()?.time
          ?: req.updatedAt?.toDate()?.time
          ?: req.createdAt?.toDate()?.time
          ?: 0L
      }
  }

  fun observeUserProfile(uid: String): Flow<UserProfile?> = callbackFlow {
    val docRef = db.collection("users").document(uid)
    var isClosed = false
    var activeReg: com.google.firebase.firestore.ListenerRegistration? = null

    fun attachListener() {
      if (isClosed) return
      activeReg?.remove()
      activeReg =
        docRef.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
          if (error != null) {
            if (auth.currentUser?.uid == uid) {
              handleFirestoreError(error, OperationType.GET, docRef.path)
            }
            if (!isClosed) {
              launch {
                delay(3_000L)
                if (!isClosed) attachListener()
              }
            }
            return@addSnapshotListener
          }
          val profile = parseUserProfileFromSnapshot(snapshot)
          trySend(profile)
        }
    }

    attachListener()
    awaitClose {
      isClosed = true
      activeReg?.remove()
    }
  }

  fun observeLatestPaymentRequest(
    uid: String,
    userEmail: String = "",
  ): Flow<PaymentRequest?> = callbackFlow {
    val path = "payment_requests"
    val stateLock = Any()
    val byQuery = mutableMapOf<String, Map<String, PaymentRequest>>()
    var isClosed = false
    var uidReg: com.google.firebase.firestore.ListenerRegistration? = null
    var userIdReg: com.google.firebase.firestore.ListenerRegistration? = null
    var emailReg: com.google.firebase.firestore.ListenerRegistration? = null

    fun emitBest() {
      val merged =
        synchronized(stateLock) {
          if (isClosed) return
          val combined = linkedMapOf<String, PaymentRequest>()
          byQuery.values.forEach { combined.putAll(it) }
          combined.values.toList()
        }
      val nowMs = currentTrueServerTimeMs() ?: System.currentTimeMillis()
      val best = pickBestPaymentRequest(merged, nowMs, latestSyncedPackages ?: SubscriptionPackagesState())
      android.util.Log.i(
        "SubscriptionRepo",
        "observeLatestPaymentRequest uid=$uid totalDocs=${merged.size} bestId=${best?.id} status=${best?.status} pkg=${best?.packageType}",
      )
      trySend(best)
    }

    fun attachQueryListener(
      key: String,
      field: String,
      value: String,
      isPrimary: Boolean,
      assignReg: (com.google.firebase.firestore.ListenerRegistration) -> Unit,
    ) {
      if (isClosed || value.isBlank()) return
      val reg =
        db.collection(path)
          .whereEqualTo(field, value)
          .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (error != null) {
              val msg = error.message ?: error.code.name
              android.util.Log.w("SubscriptionRepo", "observeLatestPaymentRequest($key): $msg")
              if (isPrimary && auth.currentUser?.uid == uid) {
                handleFirestoreError(error, OperationType.LIST, path)
              }
              if (!isClosed && (isPrimary || !msg.contains("PERMISSION_DENIED", ignoreCase = true))) {
                launch {
                  delay(3_000L)
                  if (!isClosed) attachQueryListener(key, field, value, isPrimary, assignReg)
                }
              }
              return@addSnapshotListener
            }
            val parsedMap =
              snapshot?.documents
                ?.mapNotNull { doc -> parsePaymentRequestFromSnapshot(doc) }
                ?.associateBy { it.id }
                .orEmpty()
            synchronized(stateLock) {
              byQuery[key] = parsedMap
            }
            emitBest()
          }
      assignReg(reg)
    }

    attachQueryListener("uid", "uid", uid, isPrimary = true) {
      uidReg?.remove()
      uidReg = it
    }
    attachQueryListener("userId", "userId", uid, isPrimary = false) {
      userIdReg?.remove()
      userIdReg = it
    }
    val cleanEmail = userEmail.trim()
    if (cleanEmail.isNotBlank()) {
      attachQueryListener("userEmail", "userEmail", cleanEmail, isPrimary = false) {
        emailReg?.remove()
        emailReg = it
      }
    }

    awaitClose {
      synchronized(stateLock) {
        isClosed = true
      }
      uidReg?.remove()
      userIdReg?.remove()
      emailReg?.remove()
    }
  }

  suspend fun fetchUserProfileFromServer(uid: String): Result<UserProfile?> {
    val docRef = db.collection("users").document(uid)
    return try {
      val snap =
        runCatching { docRef.get(Source.SERVER).awaitTask() }
          .getOrElse { docRef.get().awaitTask() }
      val profile = parseUserProfileFromSnapshot(snap)
      // Read secondary fields defensively so malformed values never block plan unlocking
      runCatching {
        val data = snap.data.orEmpty()
        val isBlocked = extractBool(findFieldAny(data, "isBlocked", "is_blocked", "blocked"), defaultValue = false)
        if (isBlocked) {
          android.util.Log.w("SubscriptionRepo", "fetchUserProfileFromServer uid=$uid flagged isBlocked=true")
        }
      }
      Result.success(profile)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, docRef.path)
      Result.failure(e)
    }
  }

  suspend fun fetchLatestPaymentRequestFromServer(
    uid: String,
    userEmail: String = "",
  ): Result<PaymentRequest?> {
    val uidQuery = db.collection("payment_requests").whereEqualTo("uid", uid)
    return try {
      val combined = linkedMapOf<String, PaymentRequest>()
      val primarySnap =
        runCatching { uidQuery.get(Source.SERVER).awaitTask() }
          .getOrElse { uidQuery.get().awaitTask() }
      primarySnap.documents.mapNotNull { parsePaymentRequestFromSnapshot(it) }.forEach {
        combined[it.id] = it
      }

      // Optional fallback queries if Admin App wrote userId or userEmail instead of uid
      runCatching {
        db.collection("payment_requests").whereEqualTo("userId", uid).get(Source.SERVER).awaitTask()
      }.getOrNull()?.documents?.mapNotNull { parsePaymentRequestFromSnapshot(it) }?.forEach {
        combined[it.id] = it
      }

      val cleanEmail = userEmail.trim()
      if (cleanEmail.isNotBlank()) {
        runCatching {
          db.collection("payment_requests").whereEqualTo("userEmail", cleanEmail).get(Source.SERVER).awaitTask()
        }.getOrNull()?.documents?.mapNotNull { parsePaymentRequestFromSnapshot(it) }?.forEach {
          combined[it.id] = it
        }
      }

      val nowMs = currentTrueServerTimeMs() ?: System.currentTimeMillis()
      val best =
        pickBestPaymentRequest(
          combined.values.toList(),
          nowMs,
          latestSyncedPackages ?: SubscriptionPackagesState(),
        )
      android.util.Log.i(
        "SubscriptionRepo",
        "fetchLatestPaymentRequestFromServer uid=$uid total=${combined.size} bestId=${best?.id} status=${best?.status}",
      )
      Result.success(best)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.LIST, "payment_requests")
      Result.failure(e)
    }
  }

  suspend fun syncApprovedPaymentToUserProfile(
    uid: String,
    approvedRequest: PaymentRequest,
    packages: SubscriptionPackagesState = SubscriptionPackagesState(),
  ): Result<Unit> {
    if (PaymentStatus.fromRaw(approvedRequest.status) != PaymentStatus.APPROVED) {
      return Result.success(Unit)
    }
    val targetUid = uid.ifBlank { requireUserId() }
    val userRef = db.collection("users").document(targetUid)

    return try {
      val userSnap = userRef.get(Source.SERVER).awaitTask()
      val parsedProfile = parseUserProfileFromSnapshot(userSnap)
      val currentLastReqId = parsedProfile?.lastApprovedRequestId ?: userSnap.getString("lastApprovedRequestId")
      val currentPlan = PlanType.fromRaw(parsedProfile?.planType)
      val currentExpiresMs = parsedProfile?.expiresAt?.toDate()?.time ?: 0L

      val nowMs = currentTrueServerTimeMs() ?: System.currentTimeMillis()
      val newExpiresMs = computeApprovedRequestExpiresAtMs(approvedRequest, nowMs, packages)

      // If this request was already synced and Admin revoked the plan (PlanType.NONE) or profile already has >= expiry, do not overwrite.
      if (currentLastReqId == approvedRequest.id && (currentPlan == PlanType.NONE || currentExpiresMs >= newExpiresMs)) {
        return Result.success(Unit)
      }

      if (newExpiresMs > nowMs && (currentPlan == PlanType.NONE || currentExpiresMs < newExpiresMs || currentLastReqId != approvedRequest.id)) {
        val rawPkgId = approvedRequest.packageType.trim()
        val normalizedPlan =
          if (Regex("^[a-zA-Z0-9_\\-]{1,128}$").matches(rawPkgId) && !rawPkgId.equals("none", true)) {
            rawPkgId
          } else if (PlanType.fromRaw(rawPkgId) == PlanType.DAYS_30) {
            "30d"
          } else {
            "15d"
          }
        userRef.set(
          mapOf(
            "planType" to normalizedPlan,
            "expiresAt" to Timestamp(Date(newExpiresMs)),
            "lastApprovedRequestId" to approvedRequest.id,
          ),
          SetOptions.merge(),
        ).awaitTask()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      android.util.Log.w("SubscriptionRepo", "syncApprovedPaymentToUserProfile: ${e.message}")
      Result.failure(e)
    }
  }

  suspend fun hasDeviceUsedTrial(deviceId: String): Result<Boolean> {
    val docRef = db.collection("trial_devices").document(deviceId)
    return try {
      val snap = docRef.get(Source.SERVER).awaitTask()
      Result.success(snap.exists())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, docRef.path)
      Result.failure(e)
    }
  }

  suspend fun activateFreeTrial(deviceId: String): Result<Long> {
    val cleanDeviceId = deviceId.trim()
    val trialRef = db.collection("trial_devices").document(cleanDeviceId)
    return try {
      val uid = requireUserId()
      val serverNowMs = syncServerTime(uid).getOrElse { err ->
        val exactMsg = err.message ?: err.javaClass.simpleName
        android.util.Log.e("SubscriptionRepo", "activateFreeTrial syncServerTime failed: $exactMsg", err)
        return Result.failure(IllegalStateException("Trial time sync failed: $exactMsg", err))
      }
      val userRef = db.collection("users").document(uid)

      // Pre-check trial_devices/{deviceId} safely before attempting creation
      val existingTrialSnap =
        try {
          trialRef.get(Source.SERVER).awaitTask()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          android.util.Log.w(
            "SubscriptionRepo",
            "activateFreeTrial trial_devices pre-check get() failed: ${e.javaClass.simpleName}: ${e.message}",
            e,
          )
          null
        }
      if (existingTrialSnap != null && existingTrialSnap.exists()) {
        val msg = "Free trial already used on this device"
        android.util.Log.w("SubscriptionRepo", "activateFreeTrial blocked: $msg ($cleanDeviceId)")
        return Result.failure(IllegalStateException(msg))
      }

      val fourHoursMs = 4L * 60L * 60L * 1000L
      val safeTrialDurationMs = minOf(AppConfig.TRIAL_DURATION_MS, fourHoursMs - 60_000L)
      val expiresAtMs = serverNowMs + safeTrialDurationMs
      val expiresTs = Timestamp(Date(expiresAtMs))

      val fullTrialUpdate =
        mapOf<String, Any>(
          "hasUsedTrial" to true,
          "planType" to "trial",
          "expiresAt" to expiresTs,
          "planExpiresAt" to expiresTs,
          "updatedAt" to FieldValue.serverTimestamp(),
        )
      val minimalTrialUpdate =
        mapOf<String, Any>(
          "hasUsedTrial" to true,
          "planType" to "trial",
          "expiresAt" to expiresTs,
        )

      suspend fun runTrialTransaction(userUpdates: Map<String, Any>) {
        db.runTransaction { tx ->
          val trialSnap = tx.get(trialRef)
          if (trialSnap.exists()) {
            throw IllegalStateException("Free trial already used on this device")
          }
          val userSnap = tx.get(userRef)
          if (userSnap.getBoolean("hasUsedTrial") == true) {
            throw IllegalStateException("Free trial already used on this account.")
          }
          tx.set(
            trialRef,
            mapOf(
              "uid" to uid,
              "usedAt" to FieldValue.serverTimestamp(),
            ),
          )
          tx.update(userRef, userUpdates)
          null
        }.awaitTask()
      }

      try {
        runTrialTransaction(fullTrialUpdate)
      } catch (e: CancellationException) {
        throw e
      } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
        if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
          android.util.Log.w(
            "SubscriptionRepo",
            "activateFreeTrial 5-field update got PERMISSION_DENIED (${e.message}); retrying with minimal fields",
          )
          runTrialTransaction(minimalTrialUpdate)
        } else {
          throw e
        }
      }

      Result.success(expiresAtMs)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      val exactMsg = e.localizedMessage ?: e.message ?: e.javaClass.simpleName
      android.util.Log.e(
        "SubscriptionRepo",
        "activateFreeTrial failed for device=$cleanDeviceId: ${e.javaClass.simpleName}: $exactMsg",
        e,
      )
      handleFirestoreError(e, OperationType.WRITE, "trial_devices/$cleanDeviceId")
      Result.failure(
        if (e is IllegalStateException) e
        else IllegalStateException(exactMsg, e),
      )
    }
  }

  suspend fun submitPaymentRequest(
    userEmail: String,
    packageType: String,
    paymentMethod: PaymentMethod,
    senderNumber: String = "",
    trxId: String = "",
    livePackage: SubscriptionPackageConfig? = null,
    senderBinanceId: String = "",
    screenshotBase64: String = "",
    referredBy: String? = null,
  ): Result<Unit> {
    val cleanPackageType = packageType.trim()
    if (!Regex("^[a-zA-Z0-9_\\-]{1,128}$").matches(cleanPackageType) || cleanPackageType.equals("none", true)) {
      return Result.failure(IllegalArgumentException("Invalid package selected."))
    }

    val isBinance = paymentMethod == PaymentMethod.BINANCE
    val cleanBinanceId = senderBinanceId.trim()
    val cleanScreenshot = screenshotBase64.trim()
    val normalizedPhone = senderNumber.trim()
    val normalizedTrx = trxId.trim().uppercase()

    if (isBinance) {
      if (cleanBinanceId.length < 2 || cleanBinanceId.length > 100) {
        return Result.failure(IllegalArgumentException("Enter your valid Binance ID."))
      }
      if (cleanScreenshot.length < 20 || cleanScreenshot.length > 220_000) {
        return Result.failure(IllegalArgumentException("Select a payment screenshot (max 150 KB)."))
      }
    } else {
      if (!Regex("^01\\d{9}$").matches(normalizedPhone)) {
        return Result.failure(IllegalArgumentException("Enter a valid 11-digit number starting with 01."))
      }
      if (!Regex("^[A-Z0-9_\\-]{4,64}$").matches(normalizedTrx)) {
        return Result.failure(
          IllegalArgumentException("Enter a valid Transaction ID (4-64 letters/digits)."),
        )
      }
    }

    return try {
      val uid = requireUserId()
      val serverPackages = fetchPackagesFromServer()
      val resolvedPkg = serverPackages?.forType(cleanPackageType) ?: livePackage ?: SubscriptionPackagesState().forType(cleanPackageType)
      if (!resolvedPkg.isAvailable) {
        return Result.failure(IllegalStateException("This package is currently disabled by Admin."))
      }
      val amount = resolvedPkg.price.coerceIn(1, 100_000)
      val durationDays = resolvedPkg.durationDays.coerceIn(1, 365)
      val amountCents = resolvedPkg.effectiveUsdCents()
      val amountUsd = resolvedPkg.effectiveUsd()
      val targetPackageKey =
        resolvedPkg.packageType.trim().takeIf { Regex("^[a-zA-Z0-9_\\-]{1,128}$").matches(it) }
          ?: cleanPackageType

      val existingReqs =
        db.collection("payment_requests")
          .whereEqualTo("uid", uid)
          .get(Source.SERVER)
          .awaitTask()
      val hasPending =
        existingReqs.documents.any { PaymentStatus.fromRaw(it.getString("status")) == PaymentStatus.PENDING }
      if (hasPending) {
        return Result.failure(
          IllegalStateException("You already have a pending payment request awaiting approval."),
        )
      }

      val requestRef = db.collection("payment_requests").document()

      // Resolve live referral commissionPercent from app_config/referral_settings (fallback settings/referral)
      val liveCommissionPercent: Double? =
        runCatching {
          val doc1 = runCatching {
            db.collection("app_config").document("referral_settings").get(Source.SERVER).awaitTask()
          }.getOrNull()
          val doc2 = if (doc1 == null || !doc1.exists()) {
            runCatching { db.collection("settings").document("referral").get(Source.SERVER).awaitTask() }.getOrNull()
          } else null
          val targetDoc = if (doc1 != null && doc1.exists()) doc1 else doc2
          val data = targetDoc?.data.orEmpty()
          extractNonNegativeDouble(
            findFieldAny(data, "commissionPercent", "commission_percent", "referralPercent", "percent", "commission"),
          )?.coerceIn(0.0, 100.0)
        }.getOrNull()

      val cleanReferredBy =
        referredBy?.trim()?.takeIf { it.isNotEmpty() && it != uid && Regex("^[a-zA-Z0-9_\\-]{1,128}$").matches(it) }

      if (isBinance) {
        val receiverId =
          serverPackages?.binancePayId?.takeIf { it.isNotBlank() } ?: AppConfig.BINANCE_PAY_ID
        val baseBinanceMap =
          mutableMapOf<String, Any>(
            "uid" to uid,
            "userEmail" to userEmail.trim(),
            "packageType" to targetPackageKey,
            "durationDays" to durationDays,
            "amount" to amount,
            "amountBdt" to amount,
            "amountUsd" to amountUsd,
            "amountCents" to amountCents,
            "paymentMethod" to paymentMethod.label,
            "binanceReceiverId" to receiverId,
            "senderBinanceId" to cleanBinanceId,
            "screenshotBase64" to cleanScreenshot,
            "status" to "pending",
            "createdAt" to FieldValue.serverTimestamp(),
          )
        val fullBinanceMap = HashMap(baseBinanceMap).apply {
          if (cleanReferredBy != null) put("referredBy", cleanReferredBy)
          if (liveCommissionPercent != null) put("commissionPercent", liveCommissionPercent)
        }
        try {
          requestRef.set(fullBinanceMap).awaitTask()
        } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
          if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED &&
            fullBinanceMap.size != baseBinanceMap.size
          ) {
            requestRef.set(baseBinanceMap).awaitTask()
          } else {
            throw e
          }
        }
      } else {
        val usedTrxRef = db.collection("used_trx_ids").document(normalizedTrx)
        val baseMfsMap =
          mutableMapOf<String, Any>(
            "uid" to uid,
            "userEmail" to userEmail.trim(),
            "packageType" to targetPackageKey,
            "amount" to amount,
            "amountBdt" to amount,
            "amountUsd" to amountUsd,
            "amountCents" to amountCents,
            "durationDays" to durationDays,
            "paymentMethod" to paymentMethod.label,
            "senderNumber" to normalizedPhone,
            "trxId" to normalizedTrx,
            "status" to "pending",
            "createdAt" to FieldValue.serverTimestamp(),
          )
        val fullMfsMap = HashMap(baseMfsMap).apply {
          if (cleanReferredBy != null) put("referredBy", cleanReferredBy)
          if (liveCommissionPercent != null) put("commissionPercent", liveCommissionPercent)
        }
        val submitMfs: suspend (Map<String, Any>) -> Unit = { payload ->
          db.runTransaction { tx ->
            val usedSnap = tx.get(usedTrxRef)
            if (usedSnap.exists()) {
              throw IllegalStateException("This Transaction ID has already been submitted.")
            }
            tx.set(
              usedTrxRef,
              mapOf(
                "uid" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
              ),
            )
            tx.set(requestRef, payload)
            null
          }.awaitTask()
        }
        try {
          submitMfs(fullMfsMap)
        } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
          if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED &&
            fullMfsMap.size != baseMfsMap.size
          ) {
            submitMfs(baseMfsMap)
          } else {
            throw e
          }
        }
      }

      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, "payment_requests")
      Result.failure(e)
    }
  }

  suspend fun redeemActivationCode(
    enteredCode: String,
    boxPackageType: String,
    liveDurationDays: Int? = null,
  ): Result<Int> {
    val cleanCode = enteredCode.trim()
    if (cleanCode.isEmpty() || !Regex("^[a-zA-Z0-9_\\-]{1,128}$").matches(cleanCode)) {
      return Result.failure(IllegalArgumentException("Enter a valid activation code."))
    }
    val cleanBoxPackage = boxPackageType.trim()
    if (!Regex("^[a-zA-Z0-9_\\-]{1,128}$").matches(cleanBoxPackage) || cleanBoxPackage.equals("none", true)) {
      return Result.failure(IllegalArgumentException("Invalid target package."))
    }

    val codeRef = db.collection("activation_codes").document(cleanCode)
    return try {
      val uid = requireUserId()
      val initialSnap = codeRef.get(Source.SERVER).awaitTask()
      if (!initialSnap.exists()) {
        return Result.failure(IllegalArgumentException("Invalid activation code."))
      }
      val initActive = initialSnap.getBoolean("active") == true
      val initMaxUses = initialSnap.getLong("maxUses") ?: 0L
      val initUsedCount = initialSnap.getLong("usedCount") ?: 0L
      val initTarget = initialSnap.getString("targetPackage")?.trim() ?: ""

      if (!initActive || (initMaxUses != -1L && initUsedCount >= initMaxUses)) {
        return Result.failure(IllegalStateException("This activation code is expired or fully used."))
      }
      if (!initTarget.equals("any", ignoreCase = true) && !initTarget.equals(cleanBoxPackage, ignoreCase = true)) {
        return Result.failure(IllegalArgumentException("Invalid code for this package"))
      }

      val serverNowMs = syncServerTime(uid).getOrThrow()
      val serverPkgDays = fetchPackagesFromServer()?.forType(cleanBoxPackage)?.durationDays
      val codeDays =
        extractPositiveInt(
          initialSnap.get("durationDays")
            ?: initialSnap.get("days")
            ?: initialSnap.get("validityDays"),
        )
      val durationDays =
        (if (initTarget.equals("any", ignoreCase = true)) {
          serverPkgDays?.takeIf { it > 0 }
            ?: liveDurationDays?.takeIf { it > 0 }
            ?: codeDays
            ?: SubscriptionPackagesState().forType(cleanBoxPackage).durationDays
        } else {
          codeDays
            ?: serverPkgDays?.takeIf { it > 0 }
            ?: liveDurationDays?.takeIf { it > 0 }
            ?: SubscriptionPackagesState().forType(cleanBoxPackage).durationDays
        }).coerceIn(1, 365)

      val expiresAtMs = serverNowMs + durationDays * 24L * 60L * 60L * 1000L
      val expiresTs = Timestamp(Date(expiresAtMs))
      val userRef = db.collection("users").document(uid)

      val fullCodeUserUpdate =
        mapOf<String, Any>(
          "planType" to cleanBoxPackage,
          "expiresAt" to expiresTs,
          "planExpiresAt" to expiresTs,
          "activatedByCode" to cleanCode,
        )
      val legacyCodeUserUpdate =
        mapOf<String, Any>(
          "planType" to cleanBoxPackage,
          "expiresAt" to expiresTs,
          "activatedCode" to cleanCode,
        )

      suspend fun runCodeTransaction(userUpdates: Map<String, Any>) {
        db.runTransaction { tx ->
          val snap = tx.get(codeRef)
          if (!snap.exists()) {
            throw IllegalArgumentException("Invalid activation code.")
          }
          val active = snap.getBoolean("active") == true
          val maxUses = snap.getLong("maxUses") ?: 0L
          val usedCount = snap.getLong("usedCount") ?: 0L
          val target = snap.getString("targetPackage")?.trim() ?: ""

          if (!active || (maxUses != -1L && usedCount >= maxUses)) {
            throw IllegalStateException("This activation code is expired or fully used.")
          }
          if (!target.equals("any", ignoreCase = true) && !target.equals(cleanBoxPackage, ignoreCase = true)) {
            throw IllegalArgumentException("Invalid code for this package")
          }

          val nextUsedCount = usedCount + 1L
          val nextActive = (maxUses == -1L) || (nextUsedCount < maxUses)

          tx.update(
            codeRef,
            mapOf(
              "usedCount" to nextUsedCount,
              "active" to nextActive,
            ),
          )
          tx.update(userRef, userUpdates)
          null
        }.awaitTask()
      }

      try {
        runCodeTransaction(fullCodeUserUpdate)
      } catch (e: CancellationException) {
        throw e
      } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
        if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
          android.util.Log.w(
            "SubscriptionRepo",
            "redeemActivationCode activatedByCode update got PERMISSION_DENIED (${e.message}); retrying with legacy fields",
          )
          runCodeTransaction(legacyCodeUserUpdate)
        } else {
          throw e
        }
      }

      Result.success(durationDays)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, codeRef.path)
      Result.failure(e)
    }
  }
}
