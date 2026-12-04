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
  private val appContext: Context,
) {
  private val db: FirebaseFirestore by lazy {
    runCatching { AppConfig.firestore(appContext) }.getOrElse { FirebaseFirestore.getInstance() }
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
      val rawPlan =
        extractString(
          findFieldAny(
            data,
            "planType",
            "plan_type",
            "plan",
            "packageType",
            "package_type",
            "package",
            "subscriptionPlan",
            "subscription_plan",
            "subscription",
          ),
        ) ?: "none"

      val rawExpires =
        findFieldAny(
          data,
          "expiresAt",
          "expires_at",
          "expireAt",
          "expire_at",
          "expiryDate",
          "expiry_date",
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
          "planExpiresAt",
          "expiry",
          "expires",
          "date",
        )

      val expiresAtTs = parseTimestampField(rawExpires)
      val createdTs = parseTimestampField(findFieldAny(data, "createdAt", "created_at"))

      UserProfile(
        uid = snapshot.id,
        email = extractString(findFieldAny(data, "email")).orEmpty(),
        boundDeviceId = extractString(findFieldAny(data, "boundDeviceId", "bound_device_id")).orEmpty(),
        activeDeviceId = extractString(findFieldAny(data, "activeDeviceId", "active_device_id")).orEmpty(),
        activeSessionToken = extractString(findFieldAny(data, "activeSessionToken", "active_session_token")).orEmpty(),
        planType = rawPlan,
        expiresAt = expiresAtTs,
        hasUsedTrial = extractBool(findFieldAny(data, "hasUsedTrial", "has_used_trial"), defaultValue = false),
        lastApprovedRequestId = extractString(findFieldAny(data, "lastApprovedRequestId", "last_approved_request_id")),
        activatedCode = extractString(findFieldAny(data, "activatedCode", "activated_code")),
        createdAt = createdTs,
      )
    } catch (_: Exception) {
      snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
    }
  }

  fun parsePaymentRequestFromSnapshot(snapshot: DocumentSnapshot?): PaymentRequest? {
    if (snapshot == null || !snapshot.exists()) return null
    return try {
      val id = snapshot.id
      val uid = snapshot.getString("uid").orEmpty()
      val userEmail = snapshot.getString("userEmail").orEmpty()
      val packageType =
        snapshot.getString("packageType")
          ?: snapshot.getString("planType")
          ?: snapshot.getString("plan")
          ?: snapshot.getString("package")
          ?: snapshot.getString("duration")
          ?: "15d"
      val amount =
        (snapshot.get("amount") as? Number)?.toLong()
          ?: (snapshot.get("amountBdt") as? Number)?.toLong()
          ?: snapshot.getString("amount")?.toLongOrNull()
          ?: 50L
      val amountBdt =
        (snapshot.get("amountBdt") as? Number)?.toLong()
          ?: (snapshot.get("amount") as? Number)?.toLong()
      val amountUsd = (snapshot.get("amountUsd") as? Number)?.toDouble()
      val amountCents = extractPositiveInt(snapshot.get("amountCents"))
      val durationDays =
        extractPositiveInt(
          snapshot.get("durationDays")
            ?: snapshot.get("days")
            ?: snapshot.get("validityDays"),
        )
      val paymentMethod = snapshot.getString("paymentMethod") ?: "Nagad"
      val senderNumber = snapshot.getString("senderNumber").orEmpty()
      val trxId = snapshot.getString("trxId").orEmpty()
      val binanceReceiverId = snapshot.getString("binanceReceiverId")
      val senderBinanceId = snapshot.getString("senderBinanceId")
      val screenshotBase64 = snapshot.getString("screenshotBase64")
      val status = snapshot.getString("status")?.trim() ?: "pending"
      val rejectReason = snapshot.getString("rejectReason")
      val approvedAt =
        parseTimestampField(snapshot.get("approvedAt") ?: snapshot.get("acceptedAt"))
      val updatedAt = parseTimestampField(snapshot.get("updatedAt"))
      val expiresAt =
        parseTimestampField(
          snapshot.get("expiresAt")
            ?: snapshot.get("expireAt")
            ?: snapshot.get("validUntil")
            ?: snapshot.get("expiryDate"),
        )
      val createdAt = parseTimestampField(snapshot.get("createdAt"))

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
        clean == "15days" || clean == "15_days" || clean == "15day" || clean == "15_day" ||
        clean == "1" || clean.contains("basic") || clean.contains("starter") || clean.contains("15") -> "15d"
      clean == "30d" || clean == "pro" || clean == "pkg2" || clean == "pkg_2" ||
        clean == "plan2" || clean == "plan_2" || clean == "package2" || clean == "package_2" ||
        clean == "slot2" || clean == "slot_2" || clean == "tier2" || clean == "tier_2" ||
        clean == "proplan" || clean == "pro_plan" || clean == "plan30d" || clean == "plan_30d" ||
        clean == "premium" || clean == "gold" || clean == "vip" || clean == "ultra" || clean == "plus" ||
        clean == "30days" || clean == "30_days" || clean == "30day" || clean == "30_day" ||
        clean == "month" || clean == "monthly" || clean == "1month" || clean == "1_month" ||
        clean == "2" || clean.contains("pro") || clean.contains("premium") || clean.contains("30") -> "30d"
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
      "name",
      "title",
      "label",
      "displayName",
      "packageName",
      "planName",
    )
    for (k in stringKeys) {
      resolveSlotFromKey(findFieldAny(data, k) as? String)?.let { return it }
    }
    val orderNum =
      extractNonNegativeInt(
        findFieldAny(data, "order", "slot", "index", "sortOrder", "sort_order", "position"),
      )
    return if (zeroBasedOrder) {
      when (orderNum) {
        0 -> "15d"
        1 -> "30d"
        else -> null
      }
    } else {
      when (orderNum) {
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
    val slot = resolveSlotFromMap(docId, data) ?: fallback.packageType
    val price =
      extractPositiveInt(
        findFieldAny(
          data,
          "price",
          "amount",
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
          "priceBdt",
          "price_bdt",
          "taka",
          "rate",
          "value",
        ),
      ) ?: fallback.price
    val (durationDays, durationLabel) = extractDurationDaysAndLabel(data, fallback, referenceNowMs)
    val name =
      (extractString(
        findFieldAny(
          data,
          "name",
          "title",
          "label",
          "displayName",
          "display_name",
          "packageName",
          "package_name",
          "planName",
          "plan_name",
          "heading",
        ),
      )) ?: fallback.name
    val enabled =
      extractBool(
        findFieldAny(
          data,
          "enabled",
          "active",
          "isActive",
          "is_active",
          "available",
          "isAvailable",
          "is_available",
          "isEnabled",
          "is_enabled",
          "status",
        ),
        defaultValue = fallback.enabled,
      )
    val description =
      (extractString(
        findFieldAny(
          data,
          "description",
          "desc",
          "subtitle",
          "summary",
          "tagline",
          "note",
          "details",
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
      packageType = slot,
      name = name,
      price = price,
      durationDays = durationDays,
      enabled = enabled,
      description = description,
      features = features,
      durationLabel = durationLabel,
      usdRate = usdRate,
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
      return if (incoming.updatedMs >= current.updatedMs) incoming else current
    }
    if (incoming.updatedMs > 0L && current.updatedMs == 0L) {
      return incoming
    }
    if (current.updatedMs > 0L && incoming.updatedMs == 0L) {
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
    syncError: String? = null,
    syncDebugInfo: String = "",
  ): SubscriptionPackagesState {
    val defaults = SubscriptionPackagesState()
    var basicCand: PackageCandidate? = null
    var proCand: PackageCandidate? = null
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

    fun offerSlot(slot: String, config: SubscriptionPackageConfig, updatedMs: Long, priorityWeight: Int) {
      if (slot == "15d") {
        basicCand = pickWinningCandidate(basicCand, PackageCandidate(config.copy(packageType = "15d"), updatedMs, priorityWeight), defaults.basic)
      } else if (slot == "30d") {
        proCand = pickWinningCandidate(proCand, PackageCandidate(config.copy(packageType = "30d"), updatedMs, priorityWeight), defaults.pro)
      }
    }

    fun inspectConfigContainer(
      container: Any?,
      docUpdatedMs: Long,
      unmatched: MutableList<Pair<SubscriptionPackageConfig, Long>>,
    ) {
      when (container) {
        is Map<*, *> -> {
          val map = container as Map<String, Any?>
          val directSlot = resolveSlotFromMap(null, map)
          val hasPkgFields =
            findFieldAny(
              map,
              "price",
              "amount",
              "priceTk",
              "priceBdt",
              "durationDays",
              "days",
              "duration",
              "date",
              "validUntil",
              "expiryDate",
              "name",
              "title",
            ) != null
          if (directSlot != null && hasPkgFields) {
            val base = if (directSlot == "30d") defaults.pro else defaults.basic
            val parsed = parsePackageMap(directSlot, map, base, referenceNowMs)
            val ts = extractUpdatedMs(map).takeIf { it > 0L } ?: docUpdatedMs
            offerSlot(directSlot, parsed, ts, priorityWeight = 1)
          }
          for ((k, v) in map) {
            val normK = normalizeKey(k)
            val tsChild = (v as? Map<String, Any?>)?.let { extractUpdatedMs(it) }?.takeIf { it > 0L } ?: docUpdatedMs
            if (v is Map<*, *>) {
              val nestedMap = v as Map<String, Any?>
              val keySlot = resolveSlotFromKey(k) ?: resolveSlotFromMap(k, nestedMap)
              if (keySlot != null) {
                val base = if (keySlot == "30d") defaults.pro else defaults.basic
                offerSlot(keySlot, parsePackageMap(k, nestedMap, base, referenceNowMs), tsChild, priorityWeight = 1)
              } else if (normK in setOf("packages", "plans", "items", "tiers", "subscriptions", "subscriptionpackages", "pricing", "data", "settings", "config")) {
                inspectConfigContainer(nestedMap, tsChild, unmatched)
              }
            } else if (v is Iterable<*> && normK in setOf("packages", "plans", "items", "tiers", "subscriptions", "subscriptionpackages")) {
              inspectConfigContainer(v, docUpdatedMs, unmatched)
            }
          }
        }
        is Iterable<*> -> {
          container.forEachIndexed { idx, item ->
            val itemMap = item as? Map<String, Any?> ?: return@forEachIndexed
            val ts = extractUpdatedMs(itemMap).takeIf { it > 0L } ?: docUpdatedMs
            val slot = resolveSlotFromMap(null, itemMap)
            if (slot != null) {
              val base = if (slot == "30d") defaults.pro else defaults.basic
              offerSlot(slot, parsePackageMap(slot, itemMap, base, referenceNowMs), ts, priorityWeight = 1)
            } else {
              val fallbackBase = if (idx == 0) defaults.basic else defaults.pro
              unmatched += parsePackageMap(null, itemMap, fallbackBase, referenceNowMs) to ts
            }
          }
        }
      }
    }

    // 1. Parse all app_config/* and settings/* documents (sorted oldest->newest by updatedAt)
    val allConfigEntries = (settingsEntries + configEntries).sortedBy { extractUpdatedMs(it.second) }
    val configUnmatched = mutableListOf<Pair<SubscriptionPackageConfig, Long>>()
    for ((docId, configData) in allConfigEntries) {
      val docUpdatedMs = extractUpdatedMs(configData)
      extractPaymentNumbersFromMap(configData)

      val nestedBasicMap =
        findMapField(
          configData,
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
        offerSlot("15d", parsePackageMap("15d", nestedBasicMap, defaults.basic, referenceNowMs), ts, priorityWeight = 1)
      }

      val nestedProMap =
        findMapField(
          configData,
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
        offerSlot("30d", parsePackageMap("30d", nestedProMap, defaults.pro, referenceNowMs), ts, priorityWeight = 1)
      }

      for (containerKey in listOf("packages", "plans", "items", "tiers", "subscriptions", "subscriptionPackages", "pricing", "data", "settings", "config")) {
        findFieldAny(configData, containerKey)?.let { containerVal ->
          inspectConfigContainer(containerVal, docUpdatedMs, configUnmatched)
        }
      }

      // Flat fields on app_config / settings doc (e.g. basicPrice, proPrice, 15dPrice, basicDate, proDate)
      val flatBasicPrice =
        extractPositiveInt(
          findFieldAny(configData, "basicPrice", "basic_price", "15dPrice", "15d_price", "price15d", "priceBasic", "basicAmount", "pkg1Price", "plan1Price"),
        )
      val flatBasicPriceUsd =
        extractPositiveDouble(
          findFieldAny(configData, "basicPriceUsd", "basic_price_usd", "15dPriceUsd", "pkg1PriceUsd", "basicUsd"),
        )
      val flatBasicUsdCents =
        extractPositiveInt(
          findFieldAny(configData, "basicUsdCents", "basic_usd_cents", "15dUsdCents", "basicCents"),
        )
      val flatBasicDayRaw =
        findFieldAny(
          configData,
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
        extractString(findFieldAny(configData, "basicDateLabel", "basicDurationLabel", "15dDateLabel", "15dDurationLabel"))
          ?: flatBasicDateLabel
      val flatBasicName =
        extractString(findFieldAny(configData, "basicName", "basic_name", "15dName", "15d_name", "plan1Name"))
      val flatBasicDesc =
        extractString(findFieldAny(configData, "basicDescription", "basic_description", "basicDetails", "15dDescription"))
      val flatBasicEnabled =
        findFieldAny(configData, "basicEnabled", "basic_enabled", "15dEnabled", "basicActive")
      val flatBasicFeatures =
        findFieldAny(configData, "basicFeatures", "basic_features", "15dFeatures")
      if (flatBasicPrice != null || flatBasicPriceUsd != null || flatBasicUsdCents != null ||
        flatBasicDays != null || flatBasicLabel != null || flatBasicName != null ||
        flatBasicDesc != null || flatBasicEnabled != null || flatBasicFeatures != null
      ) {
        val base = basicCand?.config ?: defaults.basic
        offerSlot(
          "15d",
          base.copy(
            name = flatBasicName ?: base.name,
            price = flatBasicPrice ?: base.price,
            durationDays = flatBasicDays ?: base.durationDays,
            enabled = extractBool(flatBasicEnabled, base.enabled),
            description = flatBasicDesc ?: base.description,
            features = extractFeatures(flatBasicFeatures, base.features),
            durationLabel = flatBasicLabel ?: base.durationLabel,
            priceUsd = flatBasicPriceUsd ?: base.priceUsd,
            usdCents = flatBasicUsdCents ?: base.usdCents,
          ),
          docUpdatedMs,
          priorityWeight = 1,
        )
      }

      val flatProPrice =
        extractPositiveInt(
          findFieldAny(configData, "proPrice", "pro_price", "30dPrice", "30d_price", "price30d", "pricePro", "proAmount", "pkg2Price", "plan2Price"),
        )
      val flatProPriceUsd =
        extractPositiveDouble(
          findFieldAny(configData, "proPriceUsd", "pro_price_usd", "30dPriceUsd", "pkg2PriceUsd", "proUsd"),
        )
      val flatProUsdCents =
        extractPositiveInt(
          findFieldAny(configData, "proUsdCents", "pro_usd_cents", "30dUsdCents", "proCents"),
        )
      val flatProDayRaw =
        findFieldAny(
          configData,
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
        extractString(findFieldAny(configData, "proDateLabel", "proDurationLabel", "30dDateLabel", "30dDurationLabel"))
          ?: flatProDateLabel
      val flatProName =
        extractString(findFieldAny(configData, "proName", "pro_name", "30dName", "30d_name", "plan2Name"))
      val flatProDesc =
        extractString(findFieldAny(configData, "proDescription", "pro_description", "proDetails", "30dDescription"))
      val flatProEnabled =
        findFieldAny(configData, "proEnabled", "pro_enabled", "30dEnabled", "proActive")
      val flatProFeatures =
        findFieldAny(configData, "proFeatures", "pro_features", "30dFeatures")
      if (flatProPrice != null || flatProPriceUsd != null || flatProUsdCents != null ||
        flatProDays != null || flatProLabel != null || flatProName != null ||
        flatProDesc != null || flatProEnabled != null || flatProFeatures != null
      ) {
        val base = proCand?.config ?: defaults.pro
        offerSlot(
          "30d",
          base.copy(
            name = flatProName ?: base.name,
            price = flatProPrice ?: base.price,
            durationDays = flatProDays ?: base.durationDays,
            enabled = extractBool(flatProEnabled, base.enabled),
            description = flatProDesc ?: base.description,
            features = extractFeatures(flatProFeatures, base.features),
            durationLabel = flatProLabel ?: base.durationLabel,
            priceUsd = flatProPriceUsd ?: base.priceUsd,
            usdCents = flatProUsdCents ?: base.usdCents,
          ),
          docUpdatedMs,
          priorityWeight = 1,
        )
      }

      // If someone put a single package directly at root of app_config/{slot}
      val docSlot = resolveSlotFromKey(docId)
      if (docSlot != null && nestedBasicMap == null && nestedProMap == null) {
        val base = if (docSlot == "30d") defaults.pro else defaults.basic
        offerSlot(docSlot, parsePackageMap(docId, configData, base, referenceNowMs), docUpdatedMs, priorityWeight = 1)
      }
    }

    // 2. Parse all plans/{planId} and packages/{packageId} documents
    // Canonical packages ("15d", "30d") receive weight 4; other matched packages/plans receive weight 3;
    // unmatched docs (sorted by order -> durationDays -> price) receive weight 2 (> app_config weight 1).
    val combinedPkgEntries =
      planEntries.map { it to false } + packageEntries.map { it to true }
    val hasZeroOrder =
      combinedPkgEntries.any { (entry, _) ->
        extractNonNegativeInt(
          findFieldAny(entry.second, "order", "slot", "index", "sortOrder", "sort_order", "position"),
        ) == 0
      }
    val sortedPkgEntries = combinedPkgEntries.sortedBy { extractUpdatedMs(it.first.second) }
    val pkgUnmatched = mutableListOf<Triple<SubscriptionPackageConfig, Long, Int>>()
    for ((entry, isPackagesColl) in sortedPkgEntries) {
      val (docId, data) = entry
      extractPaymentNumbersFromMap(data)
      val docUpdatedMs = extractUpdatedMs(data)
      val slot = resolveSlotFromMap(docId, data, zeroBasedOrder = hasZeroOrder)
      val cleanDocId = docId.trim().lowercase(Locale.US)
      val isCanonicalId = (cleanDocId == "15d" || cleanDocId == "30d")
      val weight =
        when {
          isPackagesColl && isCanonicalId -> 4
          isPackagesColl -> 3
          isCanonicalId -> 3
          else -> 2
        }
      when (slot) {
        "15d" -> offerSlot("15d", parsePackageMap(docId, data, defaults.basic, referenceNowMs), docUpdatedMs, priorityWeight = weight)
        "30d" -> offerSlot("30d", parsePackageMap(docId, data, defaults.pro, referenceNowMs), docUpdatedMs, priorityWeight = weight)
        else -> {
          val orderIdx =
            extractNonNegativeInt(
              findFieldAny(data, "order", "slot", "index", "sortOrder", "sort_order", "position"),
            ) ?: Int.MAX_VALUE
          val parsed = parsePackageMap(docId, data, defaults.basic, referenceNowMs)
          pkgUnmatched += Triple(parsed, docUpdatedMs, orderIdx)
        }
      }
    }

    val sortedPkgUnmatched =
      pkgUnmatched.sortedWith(
        compareBy<Triple<SubscriptionPackageConfig, Long, Int>> { it.third }
          .thenBy { it.first.durationDays }
          .thenBy { it.first.price },
      )
    for ((idx, item) in sortedPkgUnmatched.withIndex()) {
      val (cfg, ts, _) = item
      val targetSlot = if (idx == 0) "15d" else "30d"
      offerSlot(targetSlot, cfg, ts, priorityWeight = 2)
    }

    val sortedCfgUnmatched = configUnmatched.sortedBy { it.first.durationDays }
    for ((cfg, ts) in sortedCfgUnmatched) {
      if (basicCand == null) {
        basicCand = PackageCandidate(cfg.copy(packageType = "15d"), ts, priorityWeight = 1)
      } else if (proCand == null) {
        proCand = PackageCandidate(cfg.copy(packageType = "30d"), ts, priorityWeight = 1)
      }
    }

    val resolvedRate = (globalUsdRate ?: AppConfig.DEFAULT_BDT_PER_USD).takeIf { it > 0.0 } ?: AppConfig.DEFAULT_BDT_PER_USD
    val finalBasic = (basicCand?.config ?: defaults.basic).let { cfg ->
      if (globalUsdRate != null && cfg.usdRate == defaults.basic.usdRate) cfg.copy(usdRate = resolvedRate) else cfg
    }
    val finalPro = (proCand?.config ?: defaults.pro).let { cfg ->
      if (globalUsdRate != null && cfg.usdRate == defaults.pro.usdRate) cfg.copy(usdRate = resolvedRate) else cfg
    }

    return SubscriptionPackagesState(
      basic = finalBasic,
      pro = finalPro,
      nagadNumber = nagadNumber,
      bkashNumber = bkashNumber,
      binancePayId = binancePayId,
      usdRate = resolvedRate,
      syncError = syncError,
      syncDebugInfo = syncDebugInfo,
    )
  }

  private fun mergePackagesSources(
    packageDocs: List<DocumentSnapshot>,
    planDocs: List<DocumentSnapshot>,
    configDocs: List<DocumentSnapshot>,
    settingsDocs: List<DocumentSnapshot>,
    syncError: String? = null,
    syncDebugInfo: String = "",
  ): SubscriptionPackagesState {
    val pkgEntries =
      packageDocs.mapNotNull { doc ->
        val data = doc.takeIf { it.exists() }?.data ?: return@mapNotNull null
        doc.id to data
      }
    val planEntries =
      planDocs.mapNotNull { doc ->
        val data = doc.takeIf { it.exists() }?.data ?: return@mapNotNull null
        doc.id to data
      }
    val cfgEntries =
      configDocs.mapNotNull { doc ->
        val data = doc.takeIf { it.exists() }?.data ?: return@mapNotNull null
        doc.id to data
      }
    val settingsEntries =
      settingsDocs.mapNotNull { doc ->
        val data = doc.takeIf { it.exists() }?.data ?: return@mapNotNull null
        doc.id to data
      }
    val state =
      mergePackagesFromMaps(
        packageEntries = pkgEntries,
        configEntries = cfgEntries,
        planEntries = planEntries,
        settingsEntries = settingsEntries,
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
    var latestConfigDocs: List<DocumentSnapshot> = emptyList()
    var latestSettingsDocs: List<DocumentSnapshot> = emptyList()
    var hasAnySnapshot = false
    var packagesFromServer = false
    var plansFromServer = false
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
            "pkg=${latestPackageDocs.size}, plans=${latestPlanDocs.size}, cfg=${latestConfigDocs.size}, set=${latestSettingsDocs.size}"
          val totalDocs =
            latestPackageDocs.size + latestPlanDocs.size + latestConfigDocs.size + latestSettingsDocs.size
          val errSummary = if (totalDocs == 0 || collectionErrors.values.any { it.contains("PERMISSION_DENIED", true) }) {
            buildErrorSummary()
          } else {
            null
          }
          mergePackagesSources(
            packageDocs = latestPackageDocs,
            planDocs = latestPlanDocs,
            configDocs = latestConfigDocs,
            settingsDocs = latestSettingsDocs,
            syncError = errSummary,
            syncDebugInfo = debugSummary,
          )
        }
      android.util.Log.i(
        "SubscriptionRepo",
        "Packages synced [${merged.syncDebugInfo}]: basic=${merged.basic.price}TK/${merged.basic.durationDays}d, pro=${merged.pro.price}TK/${merged.pro.durationDays}d, err=${merged.syncError}",
      )
      trySend(merged)
    }

    // Immediately pull fresh server copy on attach and seed local snapshot state cleanly
    launch {
      fetchPackageSnapshotsFromServer()?.let { snaps ->
        synchronized(stateLock) {
          if (isClosed) return@launch
          if (!packagesFromServer || snaps.packagesFromServer) {
            latestPackageDocs = snaps.packageDocs
            if (snaps.packagesFromServer) packagesFromServer = true
          }
          if (!plansFromServer || snaps.plansFromServer) {
            latestPlanDocs = snaps.planDocs
            if (snaps.plansFromServer) plansFromServer = true
          }
          if (!configFromServer || snaps.configFromServer) {
            latestConfigDocs = snaps.configDocs
            if (snaps.configFromServer) configFromServer = true
          }
          if (!settingsFromServer || snaps.settingsFromServer) {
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
              if (!isClosed) {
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
      configReg?.remove()
      settingsReg?.remove()
    }
  }

  private data class ServerPackageSnapshots(
    val packageDocs: List<DocumentSnapshot>,
    val packagesFromServer: Boolean,
    val planDocs: List<DocumentSnapshot>,
    val plansFromServer: Boolean,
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
        val cfgDeferred = async { fetchCollectionDocs("app_config") }
        val setDeferred = async { fetchCollectionDocs("settings") }
        val (pkgDocs, pkgServer, pkgErr) = pkgDeferred.await()
        val (planDocs, planServer, planErr) = planDeferred.await()
        val (cfgDocs, cfgServer, cfgErr) = cfgDeferred.await()
        val (setDocs, setServer, setErr) = setDeferred.await()
        val errs = buildMap {
          if (pkgErr != null) put("packages", pkgErr)
          if (planErr != null) put("plans", planErr)
          if (cfgErr != null) put("app_config", cfgErr)
          if (setErr != null) put("settings", setErr)
        }
        ServerPackageSnapshots(
          packageDocs = pkgDocs,
          packagesFromServer = pkgServer,
          planDocs = planDocs,
          plansFromServer = planServer,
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
    val totalDocs = snaps.packageDocs.size + snaps.planDocs.size + snaps.configDocs.size + snaps.settingsDocs.size
    val debugInfo =
      "pkg=${snaps.packageDocs.size}, plans=${snaps.planDocs.size}, cfg=${snaps.configDocs.size}, set=${snaps.settingsDocs.size}"
    val syncErr =
      if (totalDocs == 0 || snaps.errors.values.any { it.contains("PERMISSION_DENIED", true) }) {
        snaps.errors.entries.takeIf { it.isNotEmpty() }?.joinToString("; ") { "${it.key}: ${it.value}" }
      } else {
        null
      }
    return mergePackagesSources(
      packageDocs = snaps.packageDocs,
      planDocs = snaps.planDocs,
      configDocs = snaps.configDocs,
      settingsDocs = snaps.settingsDocs,
      syncError = syncErr,
      syncDebugInfo = debugInfo,
    )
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
        .filter { req ->
          val explicitExpires = req.expiresAt?.toDate()?.time
          val expiresMs =
            if (explicitExpires != null && explicitExpires > 0L) {
              explicitExpires
            } else {
              val durationDays =
                req.durationDays?.takeIf { it > 0 }
                  ?: packages.forType(req.packageType).durationDays
              val durationMs = durationDays * 86_400_000L
              val startMs =
                req.approvedAt?.toDate()?.time
                  ?: req.updatedAt?.toDate()?.time
                  ?: req.createdAt?.toDate()?.time
                  ?: nowMs
              startMs + durationMs
            }
          expiresMs > nowMs
        }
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
    val reg =
      docRef.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
        if (error != null) {
          if (auth.currentUser?.uid == uid) {
            handleFirestoreError(error, OperationType.GET, docRef.path)
          }
          close(error)
          return@addSnapshotListener
        }
        val profile = parseUserProfileFromSnapshot(snapshot)
        trySend(profile)
      }
    awaitClose { reg.remove() }
  }

  fun observeLatestPaymentRequest(uid: String): Flow<PaymentRequest?> = callbackFlow {
    val path = "payment_requests"
    val reg =
      db.collection(path)
        .whereEqualTo("uid", uid)
        .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
          if (error != null) {
            if (auth.currentUser?.uid == uid) {
              handleFirestoreError(error, OperationType.LIST, path)
            }
            close(error)
            return@addSnapshotListener
          }
          val allRequests =
            snapshot?.documents?.mapNotNull { doc -> parsePaymentRequestFromSnapshot(doc) }.orEmpty()
          val nowMs = currentTrueServerTimeMs() ?: System.currentTimeMillis()
          trySend(pickBestPaymentRequest(allRequests, nowMs, latestSyncedPackages ?: SubscriptionPackagesState()))
        }
    awaitClose { reg.remove() }
  }

  suspend fun fetchUserProfileFromServer(uid: String): Result<UserProfile?> {
    val docRef = db.collection("users").document(uid)
    return try {
      val snap =
        runCatching { docRef.get(Source.SERVER).awaitTask() }
          .getOrElse { docRef.get().awaitTask() }
      Result.success(parseUserProfileFromSnapshot(snap))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.GET, docRef.path)
      Result.failure(e)
    }
  }

  suspend fun fetchLatestPaymentRequestFromServer(uid: String): Result<PaymentRequest?> {
    val query = db.collection("payment_requests").whereEqualTo("uid", uid)
    return try {
      val snap =
        runCatching { query.get(Source.SERVER).awaitTask() }
          .getOrElse { query.get().awaitTask() }
      val allRequests = snap.documents.mapNotNull { doc -> parsePaymentRequestFromSnapshot(doc) }
      val nowMs = currentTrueServerTimeMs() ?: System.currentTimeMillis()
      Result.success(pickBestPaymentRequest(allRequests, nowMs, latestSyncedPackages ?: SubscriptionPackagesState()))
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
      val currentLastReqId = userSnap.getString("lastApprovedRequestId")
      if (currentLastReqId == approvedRequest.id) {
        return Result.success(Unit)
      }
      val currentPlan = PlanType.fromRaw(userSnap.getString("planType") ?: userSnap.getString("plan"))
      val currentExpiresMs =
        parseExpiryMillis(
          userSnap.get("expiresAt")
            ?: userSnap.get("expireAt")
            ?: userSnap.get("expiryDate")
            ?: userSnap.get("validUntil"),
        ) ?: 0L

      val plan = PlanType.fromRaw(approvedRequest.packageType)
      val durationDays =
        approvedRequest.durationDays?.takeIf { it > 0 }
          ?: packages.forType(approvedRequest.packageType).durationDays
      val durationMs = durationDays * 86_400_000L
      val nowMs = currentTrueServerTimeMs() ?: System.currentTimeMillis()

      val explicitReqExpiresMs = approvedRequest.expiresAt?.toDate()?.time
      val newExpiresMs =
        if (explicitReqExpiresMs != null && explicitReqExpiresMs > 0L) {
          explicitReqExpiresMs
        } else {
          val startMs =
            approvedRequest.approvedAt?.toDate()?.time
              ?: approvedRequest.updatedAt?.toDate()?.time
              ?: approvedRequest.createdAt?.toDate()?.time
              ?: nowMs
          startMs + durationMs
        }

      if (newExpiresMs > nowMs && (currentPlan == PlanType.NONE || currentExpiresMs < newExpiresMs)) {
        val normalizedPlan = if (plan == PlanType.DAYS_30) "30d" else "15d"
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
    return try {
      val uid = requireUserId()
      val serverNowMs = syncServerTime(uid).getOrThrow()
      val userRef = db.collection("users").document(uid)
      val trialRef = db.collection("trial_devices").document(deviceId)
      val expiresAtMs = serverNowMs + AppConfig.TRIAL_DURATION_MS
      val expiresTs = Timestamp(Date(expiresAtMs))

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
        tx.update(
          userRef,
          mapOf(
            "hasUsedTrial" to true,
            "planType" to "trial",
            "expiresAt" to expiresTs,
          ),
        )
        null
      }.awaitTask()

      Result.success(expiresAtMs)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, "trial_devices/$deviceId")
      Result.failure(e)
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
  ): Result<Unit> {
    if (packageType != "15d" && packageType != "30d") {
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
      val resolvedPkg = serverPackages?.forType(packageType) ?: livePackage ?: SubscriptionPackagesState().forType(packageType)
      if (!resolvedPkg.enabled) {
        return Result.failure(IllegalStateException("This package is currently disabled by Admin."))
      }
      val amount = resolvedPkg.price.coerceIn(1, 100_000)
      val durationDays = resolvedPkg.durationDays.coerceIn(1, 365)
      val amountCents = resolvedPkg.effectiveUsdCents()
      val amountUsd = resolvedPkg.effectiveUsd()

      val existingReqs =
        db.collection("payment_requests")
          .whereEqualTo("uid", uid)
          .get(Source.SERVER)
          .awaitTask()
      val hasPending =
        existingReqs.documents.any { it.getString("status") == "pending" }
      if (hasPending) {
        return Result.failure(
          IllegalStateException("You already have a pending payment request awaiting approval."),
        )
      }

      val requestRef = db.collection("payment_requests").document()

      if (isBinance) {
        val receiverId =
          serverPackages?.binancePayId?.takeIf { it.isNotBlank() } ?: AppConfig.BINANCE_PAY_ID
        requestRef.set(
          mapOf(
            "uid" to uid,
            "userEmail" to userEmail.trim(),
            "packageType" to packageType,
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
          ),
        ).awaitTask()
      } else {
        val usedTrxRef = db.collection("used_trx_ids").document(normalizedTrx)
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
          tx.set(
            requestRef,
            mapOf(
              "uid" to uid,
              "userEmail" to userEmail.trim(),
              "packageType" to packageType,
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
            ),
          )
          null
        }.awaitTask()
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
    if (boxPackageType != "15d" && boxPackageType != "30d") {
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
      if (initTarget != "any" && initTarget != boxPackageType) {
        return Result.failure(IllegalArgumentException("Invalid code for this package"))
      }

      val serverNowMs = syncServerTime(uid).getOrThrow()
      val serverPkgDays = fetchPackagesFromServer()?.forType(boxPackageType)?.durationDays
      val codeDays =
        extractPositiveInt(
          initialSnap.get("durationDays")
            ?: initialSnap.get("days")
            ?: initialSnap.get("validityDays"),
        )
      val durationDays =
        (codeDays
          ?: serverPkgDays?.takeIf { it > 0 }
          ?: liveDurationDays?.takeIf { it > 0 }
          ?: SubscriptionPackagesState().forType(boxPackageType).durationDays).coerceIn(1, 365)

      val expiresAtMs = serverNowMs + durationDays * 24L * 60L * 60L * 1000L
      val expiresTs = Timestamp(Date(expiresAtMs))
      val userRef = db.collection("users").document(uid)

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
        if (target != "any" && target != boxPackageType) {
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
        tx.update(
          userRef,
          mapOf(
            "planType" to boxPackageType,
            "expiresAt" to expiresTs,
            "activatedCode" to cleanCode,
          ),
        )
        null
      }.awaitTask()

      Result.success(durationDays)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, codeRef.path)
      Result.failure(e)
    }
  }
}
