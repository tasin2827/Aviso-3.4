package com.example.data

import android.content.Context
import com.example.config.AppConfig
import com.example.security.DeviceSecurityHelper
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.auth.userProfileChangeRequest
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

class AuthRepository(
  private val appContext: Context,
) {
  data class ServerAccountGuardSnapshot(
    val exists: Boolean,
    val boundDeviceId: String,
    val activeDeviceId: String,
    val activeSessionToken: String,
    val planType: String,
    val expiresAtMs: Long,
  )

  companion object {
    const val DEVICE_LOCK_DENIED_MESSAGE =
      "Access Denied: This email is permanently locked to another device. You cannot use it on this phone."

    fun buildDefaultReferralCode(uid: String): String {
      val suffix = uid.filter { it.isLetterOrDigit() }.take(6).uppercase()
      return "AVS$suffix"
    }

    fun normalizeReferralCode(raw: String): String =
      raw.trim().uppercase().filter { it.isLetterOrDigit() || it == '_' || it == '-' }
  }

  private val auth: FirebaseAuth by lazy {
    runCatching { Firebase.auth }.getOrElse { FirebaseAuth.getInstance() }
  }
  private val db: FirebaseFirestore by lazy {
    runCatching { AppConfig.firestore(appContext) }.getOrElse { FirebaseFirestore.getInstance() }
  }

  @Volatile private var authBootstrapDeferred: CompletableDeferred<Result<Unit>>? = null
  @Volatile private var currentSessionToken: String? = null

  suspend fun awaitAuthBootstrapIfPending() {
    authBootstrapDeferred?.let { deferred ->
      runCatching { deferred.await() }
    }
  }

  fun currentSessionToken(): String? = currentSessionToken

  fun getPersistentDeviceId(): String = DeviceSecurityHelper.getHardwareDeviceId(appContext)

  fun currentUser(): FirebaseUser? = auth.currentUser

  fun authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
      trySend(firebaseAuth.currentUser)
    }
    auth.addAuthStateListener(listener)
    awaitClose { auth.removeAuthStateListener(listener) }
  }

  suspend fun signUpWithEmail(
    email: String,
    password: String,
    name: String = "",
    referralCode: String = "",
  ): Result<Unit> {
    if (DeviceSecurityHelper.isClonedEnvironment(appContext)) {
      return Result.failure(SecurityException(DeviceSecurityHelper.CLONE_BLOCK_MESSAGE))
    }
    val cleanEmail = email.trim()
    val cleanName = name.trim()
    val cleanRefCode = normalizeReferralCode(referralCode)
    if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
      return Result.failure(IllegalArgumentException("Enter a valid email address."))
    }
    if (password.length < 6) {
      return Result.failure(IllegalArgumentException("Password must be at least 6 characters."))
    }

    val bootstrapGate = CompletableDeferred<Result<Unit>>()
    authBootstrapDeferred = bootstrapGate
    return try {
      val result = auth.createUserWithEmailAndPassword(cleanEmail, password).awaitTask()
      val user = result.user ?: error("Account created but user is null.")
      if (cleanName.isNotEmpty()) {
        runCatching {
          user.updateProfile(userProfileChangeRequest { displayName = cleanName }).awaitTask()
        }
      }
      val hardwareDeviceId = getPersistentDeviceId()
      val sessionToken = UUID.randomUUID().toString()
      val myReferralCode = buildDefaultReferralCode(user.uid)

      // Exact single-doc lookup ONLY (never query /users or list referral_codes)
      var referrerUid: String? = null
      var validReferredByCode: String? = null
      if (cleanRefCode.isNotEmpty() && cleanRefCode != myReferralCode) {
        val refDoc =
          runCatching {
            db.collection("referral_codes").document(cleanRefCode).get(Source.SERVER).awaitTask()
          }.getOrNull()
        if (refDoc != null && refDoc.exists()) {
          val candidateUid = refDoc.getString("uid")?.trim().orEmpty()
          if (candidateUid.isNotEmpty() && candidateUid != user.uid) {
            referrerUid = candidateUid
            validReferredByCode = cleanRefCode
          }
        }
      }

      createLockedUserDocument(
        uid = user.uid,
        email = user.email ?: cleanEmail,
        hardwareDeviceId = hardwareDeviceId,
        sessionToken = sessionToken,
        name = cleanName,
        myReferralCode = myReferralCode,
        referredBy = referrerUid,
        referredByCode = validReferredByCode,
      )

      ensureReferralCodeRegistered(
        uid = user.uid,
        email = user.email ?: cleanEmail,
        code = myReferralCode,
      )

      if (!referrerUid.isNullOrEmpty()) {
        runCatching {
          val refPayload =
            hashMapOf<String, Any>(
              "referrerUid" to referrerUid,
              "referredUid" to user.uid,
              "referredEmail" to (user.email ?: cleanEmail),
              "createdAt" to FieldValue.serverTimestamp(),
            )
          if (!validReferredByCode.isNullOrEmpty()) {
            refPayload["referredCode"] = validReferredByCode
          }
          db.collection("referrals").document(user.uid).set(refPayload).awaitTask()
        }
      }

      currentSessionToken = sessionToken
      val success = Result.success(Unit)
      bootstrapGate.complete(success)
      success
    } catch (e: CancellationException) {
      runCatching { auth.signOut() }
      bootstrapGate.complete(Result.failure(e))
      throw e
    } catch (e: Exception) {
      runCatching { auth.signOut() }
      val failure = Result.failure<Unit>(e)
      bootstrapGate.complete(failure)
      failure
    } finally {
      if (authBootstrapDeferred === bootstrapGate) {
        authBootstrapDeferred = null
      }
    }
  }

  suspend fun loginWithEmail(email: String, password: String): Result<Unit> {
    if (DeviceSecurityHelper.isClonedEnvironment(appContext)) {
      return Result.failure(SecurityException(DeviceSecurityHelper.CLONE_BLOCK_MESSAGE))
    }
    val cleanEmail = email.trim()
    if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
      return Result.failure(IllegalArgumentException("Enter a valid email address."))
    }
    if (password.length < 6) {
      return Result.failure(IllegalArgumentException("Password must be at least 6 characters."))
    }

    val bootstrapGate = CompletableDeferred<Result<Unit>>()
    authBootstrapDeferred = bootstrapGate
    return try {
      val result = auth.signInWithEmailAndPassword(cleanEmail, password).awaitTask()
      val user = result.user ?: error("Authentication succeeded but user is null.")
      verifyStrictDeviceLockAndUpdateSession(
        uid = user.uid,
        email = user.email ?: cleanEmail,
      )
      val success = Result.success(Unit)
      bootstrapGate.complete(success)
      success
    } catch (e: CancellationException) {
      runCatching { auth.signOut() }
      bootstrapGate.complete(Result.failure(e))
      throw e
    } catch (e: Exception) {
      runCatching { auth.signOut() }
      val failure = Result.failure<Unit>(e)
      bootstrapGate.complete(failure)
      failure
    } finally {
      if (authBootstrapDeferred === bootstrapGate) {
        authBootstrapDeferred = null
      }
    }
  }

  suspend fun sendPasswordReset(email: String): Result<Unit> {
    if (DeviceSecurityHelper.isClonedEnvironment(appContext)) {
      return Result.failure(SecurityException(DeviceSecurityHelper.CLONE_BLOCK_MESSAGE))
    }
    val cleanEmail = email.trim()
    if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
      return Result.failure(IllegalArgumentException("Enter a valid email address first."))
    }
    return try {
      auth.sendPasswordResetEmail(cleanEmail).awaitTask()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun verifyStrictDeviceLockAndUpdateSession(uid: String, email: String) {
    if (DeviceSecurityHelper.isClonedEnvironment(appContext)) {
      throw SecurityException(DeviceSecurityHelper.CLONE_BLOCK_MESSAGE)
    }
    val hardwareDeviceId = getPersistentDeviceId()
    val docRef = db.collection("users").document(uid)
    val path = docRef.path
    try {
      val doc = docRef.get(Source.SERVER).awaitTask()
      if (!doc.exists()) {
        val sessionToken = UUID.randomUUID().toString()
        val myReferralCode = buildDefaultReferralCode(uid)
        createLockedUserDocument(
          uid = uid,
          email = email.trim(),
          hardwareDeviceId = hardwareDeviceId,
          sessionToken = sessionToken,
          myReferralCode = myReferralCode,
        )
        ensureReferralCodeRegistered(uid = uid, email = email.trim(), code = myReferralCode)
        currentSessionToken = sessionToken
        return
      }

      val existingBoundDevice =
        doc.getString("boundDeviceId")?.trim()?.takeIf { it.isNotEmpty() }

      if (!existingBoundDevice.isNullOrEmpty() && existingBoundDevice != hardwareDeviceId) {
        currentSessionToken = null
        runCatching { auth.signOut() }
        throw SecurityException(DEVICE_LOCK_DENIED_MESSAGE)
      }

      val existingRefCode =
        doc.getString("referralCode")?.trim()?.takeIf { it.isNotEmpty() }
      val myReferralCode = existingRefCode ?: buildDefaultReferralCode(uid)

      val sessionToken = UUID.randomUUID().toString()
      val mergePayload =
        mutableMapOf<String, Any>(
          "boundDeviceId" to (existingBoundDevice ?: hardwareDeviceId),
          "activeDeviceId" to hardwareDeviceId,
          "activeSessionToken" to sessionToken,
        )
      if (existingRefCode == null) {
        mergePayload["referralCode"] = myReferralCode
      }
      try {
        docRef.set(mergePayload, SetOptions.merge()).awaitTask()
      } catch (e: FirebaseFirestoreException) {
        if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
          val legacyMerge =
            mapOf(
              "boundDeviceId" to (existingBoundDevice ?: hardwareDeviceId),
              "activeDeviceId" to hardwareDeviceId,
              "activeSessionToken" to sessionToken,
            )
          try {
            docRef.set(legacyMerge, SetOptions.merge()).awaitTask()
          } catch (e2: FirebaseFirestoreException) {
            if (e2.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
              docRef.update(mapOf("activeDeviceId" to hardwareDeviceId)).awaitTask()
            } else {
              throw e2
            }
          }
        } else {
          throw e
        }
      }
      ensureReferralCodeRegistered(uid = uid, email = email.trim(), code = myReferralCode)
      currentSessionToken = sessionToken
    } catch (e: CancellationException) {
      throw e
    } catch (e: SecurityException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      throw e
    }
  }

  private suspend fun ensureReferralCodeRegistered(
    uid: String,
    email: String,
    code: String,
  ) {
    val cleanCode = normalizeReferralCode(code)
    if (cleanCode.isEmpty() || uid.isBlank()) return
    runCatching {
      val payload =
        mapOf(
          "uid" to uid,
          "code" to cleanCode,
          "email" to email.trim(),
        )
      db.collection("referral_codes").document(cleanCode).set(payload, SetOptions.merge()).awaitTask()
    }
  }

  private suspend fun createLockedUserDocument(
    uid: String,
    email: String,
    hardwareDeviceId: String,
    sessionToken: String,
    name: String = "",
    myReferralCode: String = buildDefaultReferralCode(uid),
    referredBy: String? = null,
    referredByCode: String? = null,
  ) {
    val docRef = db.collection("users").document(uid)
    val path = docRef.path
    val fullPayload =
      mutableMapOf<String, Any?>(
        "email" to email.trim(),
        "boundDeviceId" to hardwareDeviceId,
        "activeDeviceId" to hardwareDeviceId,
        "activeSessionToken" to sessionToken,
        "planType" to "none",
        "hasUsedTrial" to false,
        "expiresAt" to null,
        "referralCode" to myReferralCode,
        "createdAt" to FieldValue.serverTimestamp(),
      ).apply {
        if (!referredBy.isNullOrBlank()) {
          put("referredBy", referredBy)
        }
        if (!referredByCode.isNullOrBlank()) {
          put("referredByCode", referredByCode)
        }
      }
    try {
      try {
        docRef.set(fullPayload).awaitTask()
      } catch (e: FirebaseFirestoreException) {
        if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
          val basePayload =
            mapOf(
              "email" to email.trim(),
              "boundDeviceId" to hardwareDeviceId,
              "activeDeviceId" to hardwareDeviceId,
              "activeSessionToken" to sessionToken,
              "planType" to "none",
              "hasUsedTrial" to false,
              "expiresAt" to null,
              "createdAt" to FieldValue.serverTimestamp(),
            )
          try {
            docRef.set(basePayload).awaitTask()
          } catch (e2: FirebaseFirestoreException) {
            if (e2.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
              val fallbackPayload =
                mapOf(
                  "email" to email.trim(),
                  "activeDeviceId" to hardwareDeviceId,
                  "planType" to "none",
                  "hasUsedTrial" to false,
                  "expiresAt" to null,
                  "createdAt" to FieldValue.serverTimestamp(),
                )
              docRef.set(fallbackPayload).awaitTask()
            } else {
              throw e2
            }
          }
        } else {
          throw e
        }
      }
      if (name.isNotBlank()) {
        runCatching { docRef.update("name", name.trim()).awaitTask() }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      throw e
    }
  }

  suspend fun fetchServerAccountGuardSnapshot(uid: String): Result<ServerAccountGuardSnapshot> {
    val docRef = db.collection("users").document(uid)
    return try {
      val doc = docRef.get(Source.SERVER).awaitTask()
      if (!doc.exists()) {
        return Result.success(
          ServerAccountGuardSnapshot(
            exists = false,
            boundDeviceId = "",
            activeDeviceId = "",
            activeSessionToken = "",
            planType = "none",
            expiresAtMs = 0L,
          )
        )
      }
      val bound = doc.getString("boundDeviceId")?.trim().orEmpty()
      val active = doc.getString("activeDeviceId")?.trim().orEmpty()
      val token = doc.getString("activeSessionToken")?.trim().orEmpty()
      val plan = doc.getString("planType")?.trim().orEmpty()
      val expMs =
        when (val raw = doc.get("expiresAt")) {
          is com.google.firebase.Timestamp -> raw.toDate().time
          is Number -> raw.toLong()
          else -> 0L
        }
      Result.success(
        ServerAccountGuardSnapshot(
          exists = true,
          boundDeviceId = bound,
          activeDeviceId = active,
          activeSessionToken = token,
          planType = plan,
          expiresAtMs = expMs,
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun signOut() {
    currentSessionToken = null
    withContext(NonCancellable) {
      runCatching { auth.signOut() }
    }
  }
}
