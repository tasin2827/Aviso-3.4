package com.example.data

import android.content.Context
import android.os.SystemClock
import com.example.config.AppConfig
import com.example.model.AuthGateState
import com.example.model.PaymentMethod
import com.example.model.PaymentRequest
import com.example.model.PaymentStatus
import com.example.model.PlanType
import com.example.model.SubscriptionGateState
import com.example.model.UserProfile
import com.example.security.DeviceSecurityHelper
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class SubscriptionGatekeeper(
  private val appContext: Context,
  val authRepository: AuthRepository,
  val subscriptionRepository: SubscriptionRepository,
) {
  private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

  private val _authState = MutableStateFlow<AuthGateState>(
    runCatching {
      authRepository.currentUser()?.let {
        AuthGateState.Authenticated(it.uid, it.email.orEmpty())
      }
    }.getOrNull() ?: AuthGateState.Unauthenticated
  )
  val authState: StateFlow<AuthGateState> = _authState.asStateFlow()

  private val _gateState = MutableStateFlow(SubscriptionGateState())
  val gateState: StateFlow<SubscriptionGateState> = _gateState.asStateFlow()

  private var userListenerJob: Job? = null
  private var paymentListenerJob: Job? = null
  private var packagesListenerJob: Job? = null
  private var countdownTickerJob: Job? = null
  private var serviceExpiryMonitorJob: Job? = null

  @Volatile var onStopEngineDueToPlanExpired: (() -> Unit)? = null
  @Volatile var onStopEngineDueToDeviceKick: ((String) -> Unit)? = null
  @Volatile var onLogDiagnostic: ((String) -> Unit)? = null

  private val localDeviceId: String by lazy { authRepository.getPersistentDeviceId() }

  init {
    observeAuth()
  }

  private fun observeAuth() {
    scope.launch {
      authRepository.authStateFlow().collect { user ->
        if (user == null) {
          cancelUserListeners()
          _authState.value = AuthGateState.Unauthenticated
          _gateState.update { cur ->
            SubscriptionGateState(
              isLoading = false,
              forceLogoutReason = cur.forceLogoutReason,
              expiredNoticePending = false,
            )
          }
        } else {
          authRepository.awaitAuthBootstrapIfPending()
          if (authRepository.currentUser()?.uid != user.uid) {
            return@collect
          }
          _authState.value = AuthGateState.Authenticated(user.uid, user.email.orEmpty())
          startUserSession(user.uid, user.email.orEmpty())
        }
      }
    }
  }

  private fun cancelUserListeners() {
    userListenerJob?.cancel()
    userListenerJob = null
    paymentListenerJob?.cancel()
    paymentListenerJob = null
    packagesListenerJob?.cancel()
    packagesListenerJob = null
    countdownTickerJob?.cancel()
    countdownTickerJob = null
  }

  private fun startUserSession(uid: String, email: String) {
    cancelUserListeners()
    _gateState.update {
      it.copy(
        isLoading = true,
        forceLogoutReason = null,
      )
    }

    userListenerJob =
      scope.launch {
        if (DeviceSecurityHelper.isClonedEnvironment(appContext)) {
          val reason = DeviceSecurityHelper.CLONE_BLOCK_MESSAGE
          onLogDiagnostic?.invoke("[ENGINE STOP REASON] SubscriptionGatekeeper.startUserSession: $reason")
          onStopEngineDueToDeviceKick?.invoke(reason)
          _gateState.update {
            it.copy(isLoading = false, isPlanActive = false, forceLogoutReason = reason)
          }
          authRepository.signOut()
          return@launch
        }
        var deviceCheckFailure: Throwable? = null
        withContext(Dispatchers.IO) {
          try {
            withTimeoutOrNull(5000L) {
              authRepository.verifyStrictDeviceLockAndUpdateSession(uid, email)
            }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Throwable) {
            deviceCheckFailure = e
          }
          if (deviceCheckFailure is SecurityException) {
            val reason = deviceCheckFailure?.localizedMessage ?: AuthRepository.DEVICE_LOCK_DENIED_MESSAGE
            onLogDiagnostic?.invoke("[ENGINE STOP REASON] SubscriptionGatekeeper.startUserSession: $reason")
            onStopEngineDueToDeviceKick?.invoke(reason)
            _gateState.update {
              it.copy(isLoading = false, isPlanActive = false, forceLogoutReason = reason)
            }
            authRepository.signOut()
            return@withContext
          }
          runCatching {
            withTimeoutOrNull(4500L) {
              subscriptionRepository.syncServerTime(uid)
            }
          }
          val deviceUsed =
            runCatching {
              withTimeoutOrNull(8000L) {
                subscriptionRepository.hasDeviceUsedTrial(localDeviceId)
              }
            }.getOrNull()?.getOrElse { true } ?: true

          val freshProfile =
            runCatching {
              withTimeoutOrNull(4500L) {
                subscriptionRepository.fetchUserProfileFromServer(uid).getOrNull()
              }
            }.getOrNull()

          val freshPackages =
            runCatching {
              withTimeoutOrNull(6500L) {
                subscriptionRepository.fetchPackagesFromServer()
              }
            }.getOrNull()

          val freshReq =
            runCatching {
              withTimeoutOrNull(4500L) {
                subscriptionRepository.fetchLatestPaymentRequestFromServer(uid, email).getOrNull()
              }
            }.getOrNull()

          var effectiveProfile = freshProfile
          if (freshReq != null && PaymentStatus.fromRaw(freshReq.status) == PaymentStatus.APPROVED) {
            runCatching {
              subscriptionRepository.syncApprovedPaymentToUserProfile(
                uid,
                freshReq,
                freshPackages ?: _gateState.value.packages,
              )
              subscriptionRepository.fetchUserProfileFromServer(uid).getOrNull()?.let {
                effectiveProfile = it
              }
            }
          }

          _gateState.update { cur ->
            cur.copy(
              isLoading = false,
              userProfile = effectiveProfile ?: cur.userProfile,
              latestPaymentRequest = freshReq ?: cur.latestPaymentRequest,
              packages = freshPackages ?: cur.packages,
              trialAvailableForDevice = !deviceUsed,
              serverTimeSynced = (subscriptionRepository.currentTrueServerTimeMs() ?: 0L) > 0L,
            )
          }
          recomputePlanWindow()
        }

        while (isActive) {
          subscriptionRepository
            .observeUserProfile(uid)
            .catch { e ->
              if (e is CancellationException) throw e
              _gateState.update {
                it.copy(
                  isLoading = false,
                  snackbarMessage = e.localizedMessage ?: "Failed to sync account status.",
                )
              }
            }
            .collect { profile ->
              handleProfileSnapshot(uid, profile)
            }
          delay(3_000L)
        }
      }

    packagesListenerJob =
      scope.launch {
        while (isActive) {
          subscriptionRepository
            .observePackages()
            .catch { e ->
              if (e is CancellationException) throw e
            }
            .collect { livePackages ->
              _gateState.update { it.copy(packages = livePackages) }
              recomputePlanWindow()
            }
          delay(3_000L)
        }
      }

    paymentListenerJob =
      scope.launch {
        while (isActive) {
          subscriptionRepository
            .observeLatestPaymentRequest(uid, email)
            .catch { e ->
              if (e is CancellationException) throw e
            }
            .collect { latestReq ->
              handlePaymentSnapshot(uid, latestReq)
            }
          delay(3_000L)
        }
      }

    countdownTickerJob =
      scope.launch {
        while (isActive) {
          delay(1000L)
          recomputePlanWindow()
        }
      }
  }

  private suspend fun handleProfileSnapshot(uid: String, profile: UserProfile?) {
    if (DeviceSecurityHelper.isClonedEnvironment(appContext)) {
      val reason = DeviceSecurityHelper.CLONE_BLOCK_MESSAGE
      onLogDiagnostic?.invoke("[ENGINE STOP REASON] SubscriptionGatekeeper.handleProfileSnapshot: $reason")
      onStopEngineDueToDeviceKick?.invoke(reason)
      _gateState.update {
        it.copy(
          isLoading = false,
          isPlanActive = false,
          forceLogoutReason = reason,
        )
      }
      authRepository.signOut()
      return
    }
    val effectiveBoundDevice =
      profile?.boundDeviceId?.takeIf { it.isNotBlank() }
        ?: profile?.activeDeviceId?.takeIf { it.isNotBlank() }
    val expectedSessionToken = authRepository.currentSessionToken()
    val tokenMismatch =
      !expectedSessionToken.isNullOrBlank() &&
        profile != null &&
        profile.activeSessionToken.isNotBlank() &&
        profile.activeSessionToken != expectedSessionToken

    if (profile != null &&
      ((effectiveBoundDevice != null && effectiveBoundDevice != localDeviceId) || tokenMismatch)
    ) {
      // Never act on cached/partial offline snapshot metadata; verify directly against Source.SERVER first.
      val serverCheck =
        withContext(Dispatchers.IO) {
          withTimeoutOrNull(5_000L) {
            authRepository.fetchServerAccountGuardSnapshot(uid)
          }
        }
      if (serverCheck == null || serverCheck.isFailure) {
        onLogDiagnostic?.invoke(
          "Background profile snapshot mismatch ignored: Source.SERVER unavailable (${serverCheck?.exceptionOrNull()?.message ?: "timeout"})"
        )
        return
      }
      val serverSnap = serverCheck.getOrThrow()
      val serverBound = serverSnap.boundDeviceId.takeIf { it.isNotBlank() }
        ?: serverSnap.activeDeviceId.takeIf { it.isNotBlank() }
      val confirmedDeviceMismatch =
        serverSnap.exists && serverBound != null && serverBound != localDeviceId
      val confirmedTokenMismatch =
        serverSnap.exists &&
          !expectedSessionToken.isNullOrBlank() &&
          serverSnap.activeSessionToken.isNotBlank() &&
          serverSnap.activeSessionToken != expectedSessionToken
      if (!confirmedDeviceMismatch && !confirmedTokenMismatch) {
        onLogDiagnostic?.invoke("Cached profile snapshot differed from Source.SERVER -> keeping session active")
        return
      }
      val reason =
        if (confirmedDeviceMismatch) {
          AuthRepository.DEVICE_LOCK_DENIED_MESSAGE
        } else {
          "Session expired: account opened in another session."
        }
      onLogDiagnostic?.invoke("[ENGINE STOP REASON] SubscriptionGatekeeper.handleProfileSnapshot: $reason")
      onStopEngineDueToDeviceKick?.invoke(reason)
      _gateState.update {
        it.copy(
          isLoading = false,
          isPlanActive = false,
          forceLogoutReason = reason,
        )
      }
      authRepository.signOut()
      return
    }

    if ((subscriptionRepository.currentTrueServerTimeMs() ?: 0L) <= 0L) {
      runCatching {
        withContext(Dispatchers.IO) {
          withTimeoutOrNull(4_500L) {
            subscriptionRepository.syncServerTime(uid)
          }
        }
      }
    }

    _gateState.update { cur ->
      cur.copy(
        isLoading = false,
        userProfile = profile ?: cur.userProfile,
        serverTimeSynced = (subscriptionRepository.currentTrueServerTimeMs() ?: 0L) > 0L,
      )
    }
    recomputePlanWindow()
  }

  private fun handlePaymentSnapshot(uid: String, latestReq: PaymentRequest?) {
    _gateState.update { it.copy(latestPaymentRequest = latestReq) }
    recomputePlanWindow()

    if (latestReq != null && PaymentStatus.fromRaw(latestReq.status) == PaymentStatus.APPROVED) {
      val currentPackages = _gateState.value.packages
      scope.launch(Dispatchers.IO) {
        runCatching {
          subscriptionRepository.syncApprovedPaymentToUserProfile(uid, latestReq, currentPackages)
          val updatedProfile =
            withTimeoutOrNull(4_500L) {
              subscriptionRepository.fetchUserProfileFromServer(uid).getOrNull()
            }
          if (updatedProfile != null) {
            _gateState.update { cur -> cur.copy(userProfile = updatedProfile) }
          }
          recomputePlanWindow()
        }
      }
    }
  }

  private fun recomputePlanWindow() {
    val cur = _gateState.value
    val profile = cur.userProfile
    val latestReq = cur.latestPaymentRequest
    val trueServerMs = subscriptionRepository.currentTrueServerTimeMs()
    val hasValidServerClock = trueServerMs != null && trueServerMs > 0L
    val evalNowMs = if (hasValidServerClock) trueServerMs!! else System.currentTimeMillis()

    // 1. Profile-based subscription window
    val profilePlan = PlanType.fromRaw(profile?.planType)
    val explicitProfileExpiresMs = profile?.expiresAt?.toDate()?.time?.takeIf { it > 0L }
    val profileExpiresMs =
      if (profilePlan == PlanType.NONE) {
        null
      } else if (explicitProfileExpiresMs != null) {
        explicitProfileExpiresMs
      } else {
        // Admin directly set planType/status on users/{uid} without writing an expiresAt timestamp
        val fallbackDays =
          profile?.durationDays?.takeIf { it > 0 }
            ?: if (profilePlan == PlanType.TRIAL) 0 else cur.packages.forType(profile?.planType ?: "15d").durationDays
        if (fallbackDays > 0) {
          val startMs = profile?.updatedAt?.toDate()?.time?.takeIf { it > 0L } ?: evalNowMs
          startMs + fallbackDays * 86_400_000L
        } else {
          null
        }
      }
    val profileRemaining =
      if (profileExpiresMs != null && profileExpiresMs > 0L && profilePlan != PlanType.NONE) {
        (profileExpiresMs - evalNowMs).coerceAtLeast(0L)
      } else {
        0L
      }

    // 2. Approved payment request self-healing window (supports approved/accepted/active/verified/completed/complete/success/paid/done)
    val isReqApproved =
      latestReq != null && PaymentStatus.fromRaw(latestReq.status) == PaymentStatus.APPROVED
    val reqPlan =
      if (isReqApproved) {
        when (val parsed = PlanType.fromRaw(latestReq!!.packageType)) {
          PlanType.NONE -> PlanType.CUSTOM
          else -> parsed
        }
      } else {
        PlanType.NONE
      }

    val reqExpiresMs =
      if (isReqApproved) {
        subscriptionRepository.computeApprovedRequestExpiresAtMs(latestReq!!, evalNowMs, cur.packages)
      } else {
        null
      }

    val reqRemaining =
      if (reqExpiresMs != null && reqExpiresMs > 0L) {
        (reqExpiresMs - evalNowMs).coerceAtLeast(0L)
      } else {
        0L
      }

    // Determine effective active plan and remaining duration:
    // If Admin explicitly revoked or expired this synced request on users/{uid}, honor revocation.
    // Otherwise self-heal from approved payment_requests if users/{uid} wasn't updated yet.
    val requestAlreadySyncedToProfile =
      isReqApproved && profile != null && profile.lastApprovedRequestId == latestReq!!.id
    val adminExplicitlyRevoked =
      requestAlreadySyncedToProfile &&
        (
          profilePlan == PlanType.NONE ||
            (hasValidServerClock && explicitProfileExpiresMs != null && explicitProfileExpiresMs <= trueServerMs!!)
          )
    val (effectivePlan, effectiveRemaining, effectiveRawPlan) =
      if (adminExplicitlyRevoked) {
        Triple(PlanType.NONE, 0L, "")
      } else {
        when {
          profileRemaining > 0L && profileRemaining >= reqRemaining ->
            Triple(profilePlan, profileRemaining, profile?.planType.orEmpty())
          reqRemaining > 0L ->
            Triple(reqPlan, reqRemaining, latestReq?.packageType.orEmpty())
          profileRemaining > 0L ->
            Triple(profilePlan, profileRemaining, profile?.planType.orEmpty())
          else ->
            Triple(PlanType.NONE, 0L, "")
        }
      }

    val nowActive = effectivePlan != PlanType.NONE && effectiveRemaining > 0L
    val effectiveLabel =
      if (!nowActive) {
        ""
      } else if (effectivePlan == PlanType.TRIAL) {
        PlanType.TRIAL.displayLabel
      } else {
        val cleanRaw = effectiveRawPlan.trim()
        val matchedPkg =
          if (cleanRaw.isNotEmpty()) {
            cur.packages.items.firstOrNull {
              it.id.equals(cleanRaw, ignoreCase = true) ||
                it.packageType.equals(cleanRaw, ignoreCase = true) ||
                it.name.equals(cleanRaw, ignoreCase = true)
            }
          } else {
            null
          }
        matchedPkg?.name?.takeIf { it.isNotBlank() }
          ?: if (effectivePlan == PlanType.CUSTOM && cleanRaw.isNotEmpty() && !cleanRaw.equals("active", true)) {
            cleanRaw.uppercase()
          } else {
            effectivePlan.displayLabel
          }
      }

    val verifiedExpiresAtMs =
      if (adminExplicitlyRevoked) {
        explicitProfileExpiresMs ?: 0L
      } else {
        maxOf(explicitProfileExpiresMs ?: 0L, reqExpiresMs ?: 0L)
      }
    val trueNowMs = trueServerMs ?: 0L
    // ONLY treat as expired when true server clock (> 0L) AND verified expiration timestamp (> 0L)
    // genuinely confirm the plan has ended (trueServerNowMs >= verifiedExpiresAtMs).
    val hasVerifiedExpiry =
      hasValidServerClock &&
        trueNowMs > 0L &&
        verifiedExpiresAtMs > 0L &&
        trueNowMs >= verifiedExpiresAtMs
    val justExpired = cur.isPlanActive && !nowActive && hasVerifiedExpiry

    if (nowActive != cur.isPlanActive ||
      effectiveRemaining != cur.remainingMs ||
      effectivePlan != cur.activePlanType ||
      effectiveLabel != cur.activePlanLabel
    ) {
      _gateState.update {
        it.copy(
          isPlanActive = nowActive,
          activePlanType = if (nowActive) effectivePlan else PlanType.NONE,
          activePlanLabel = effectiveLabel,
          remainingMs = effectiveRemaining,
          expiredNoticePending = if (justExpired) true else it.expiredNoticePending,
        )
      }
    }

    if (justExpired) {
      onLogDiagnostic?.invoke(
        "[ENGINE STOP REASON] SubscriptionGatekeeper.recomputePlanWindow: serverNowMs=$trueNowMs >= expiresAtMs=$verifiedExpiresAtMs"
      )
      onStopEngineDueToPlanExpired?.invoke()
    }
  }

  private fun computeVerifiedExpiresAtMs(
    gateSnapshot: SubscriptionGateState,
    evalNowMs: Long,
  ): Long {
    val profile = gateSnapshot.userProfile
    val latestReq = gateSnapshot.latestPaymentRequest
    val profilePlan = PlanType.fromRaw(profile?.planType)
    val profileExpiresMs =
      if (profilePlan != PlanType.NONE) profile?.expiresAt?.toDate()?.time?.takeIf { it > 0L } ?: 0L
      else 0L

    val isReqApproved =
      latestReq != null && PaymentStatus.fromRaw(latestReq.status) == PaymentStatus.APPROVED
    val reqExpiresMs =
      if (isReqApproved) {
        subscriptionRepository.computeApprovedRequestExpiresAtMs(latestReq!!, evalNowMs, gateSnapshot.packages)
      } else {
        0L
      }

    val requestAlreadySyncedToProfile =
      isReqApproved && profile != null && profile.lastApprovedRequestId == latestReq!!.id
    val adminExplicitlyRevoked =
      requestAlreadySyncedToProfile &&
        (profilePlan == PlanType.NONE || (profileExpiresMs > 0L && evalNowMs > 0L && profileExpiresMs <= evalNowMs))
    return if (adminExplicitlyRevoked) {
      profileExpiresMs
    } else {
      maxOf(profileExpiresMs, reqExpiresMs)
    }
  }

  fun startServiceMonitoring() {
    if (serviceExpiryMonitorJob?.isActive == true) return
    serviceExpiryMonitorJob =
      scope.launch {
        var cycle = 0
        while (isActive) {
          try {
            val authUser = authRepository.currentUser()
            if (authUser == null) {
              onLogDiagnostic?.invoke(
                "[ENGINE STOP REASON] SubscriptionGatekeeper.startServiceMonitoring: authUser is null"
              )
              onStopEngineDueToDeviceKick?.invoke("Session signed out.")
              break
            }
            // Every 2 minutes (or if offset missing), re-sync server time cleanly via Source.SERVER.
            // Transient Firestore/network errors (UNAVAILABLE, timeout, offline) MUST NEVER stop automation.
            if (cycle % 4 == 0 || (subscriptionRepository.currentTrueServerTimeMs() ?: 0L) <= 0L) {
              runCatching {
                withContext(Dispatchers.IO) {
                  withTimeoutOrNull(5_000L) {
                    subscriptionRepository.syncServerTime(authUser.uid)
                  }
                }
              }
            }
            recomputePlanWindow()

            if (DeviceSecurityHelper.isClonedEnvironment(appContext)) {
              val reason = DeviceSecurityHelper.CLONE_BLOCK_MESSAGE
              onLogDiagnostic?.invoke("[ENGINE STOP REASON] SubscriptionGatekeeper.startServiceMonitoring: $reason")
              onStopEngineDueToDeviceKick?.invoke(reason)
              _gateState.update { it.copy(forceLogoutReason = reason, isPlanActive = false) }
              authRepository.signOut()
              break
            }

            val cur = _gateState.value
            val profile = cur.userProfile
            val effectiveBoundDevice =
              profile?.boundDeviceId?.takeIf { it.isNotBlank() }
                ?: profile?.activeDeviceId?.takeIf { it.isNotBlank() }
            val expectedSessionToken = authRepository.currentSessionToken()
            val tokenMismatch =
              !expectedSessionToken.isNullOrBlank() &&
                profile != null &&
                profile.activeSessionToken.isNotBlank() &&
                profile.activeSessionToken != expectedSessionToken

            if (profile != null &&
              ((effectiveBoundDevice != null && effectiveBoundDevice != localDeviceId) || tokenMismatch)
            ) {
              val serverCheck =
                withContext(Dispatchers.IO) {
                  withTimeoutOrNull(5_000L) {
                    authRepository.fetchServerAccountGuardSnapshot(authUser.uid)
                  }
                }
              val serverSnap = serverCheck?.getOrNull()
              if (serverSnap != null && serverSnap.exists) {
                val serverBound = serverSnap.boundDeviceId.takeIf { it.isNotBlank() }
                  ?: serverSnap.activeDeviceId.takeIf { it.isNotBlank() }
                val confirmedDeviceMismatch = serverBound != null && serverBound != localDeviceId
                val confirmedTokenMismatch =
                  !expectedSessionToken.isNullOrBlank() &&
                    serverSnap.activeSessionToken.isNotBlank() &&
                    serverSnap.activeSessionToken != expectedSessionToken
                if (confirmedDeviceMismatch || confirmedTokenMismatch) {
                  val reason =
                    if (confirmedDeviceMismatch) {
                      AuthRepository.DEVICE_LOCK_DENIED_MESSAGE
                    } else {
                      "Session expired: account opened in another session."
                    }
                  onLogDiagnostic?.invoke("[ENGINE STOP REASON] SubscriptionGatekeeper.startServiceMonitoring: $reason")
                  onStopEngineDueToDeviceKick?.invoke(reason)
                  _gateState.update { it.copy(forceLogoutReason = reason, isPlanActive = false) }
                  authRepository.signOut()
                  break
                }
              }
            }

            val trueServerNowMs = subscriptionRepository.currentTrueServerTimeMs() ?: 0L
            val gateSnapshot = _gateState.value
            val verifiedExpiresAtMs = computeVerifiedExpiresAtMs(gateSnapshot, trueServerNowMs)
            // Strict background stop rule:
            // NEVER stop on trueServerNowMs == 0L or transient errors; ONLY stop when BOTH
            // trueServerNowMs > 0L AND Source.SERVER verifies expiresAtMs > 0L && trueServerNowMs >= expiresAtMs.
            if (trueServerNowMs > 0L &&
              verifiedExpiresAtMs > 0L &&
              trueServerNowMs >= verifiedExpiresAtMs &&
              !gateSnapshot.isPlanActive
            ) {
              val serverCheck =
                withContext(Dispatchers.IO) {
                  withTimeoutOrNull(5_000L) {
                    authRepository.fetchServerAccountGuardSnapshot(authUser.uid)
                  }
                }
              val serverSnap = serverCheck?.getOrNull()
              val serverConfirmedExpired =
                serverSnap != null &&
                  serverSnap.exists &&
                  (
                    (serverSnap.expiresAtMs > 0L && trueServerNowMs >= serverSnap.expiresAtMs) ||
                      (serverSnap.expiresAtMs <= 0L && PlanType.fromRaw(serverSnap.planType) == PlanType.NONE)
                    )
              if (serverConfirmedExpired) {
                onLogDiagnostic?.invoke(
                  "[ENGINE STOP REASON] SubscriptionGatekeeper.startServiceMonitoring: verified server expiry (serverNowMs=$trueServerNowMs, serverExpiresAtMs=${serverSnap?.expiresAtMs ?: 0L})"
                )
                _gateState.update {
                  it.copy(isPlanActive = false, remainingMs = 0L, expiredNoticePending = true)
                }
                onStopEngineDueToPlanExpired?.invoke()
                break
              }
            }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Throwable) {
            // Transient Firestore/network failures must never terminate active background automation
            onLogDiagnostic?.invoke(
              "Transient subscription sync ignored in background: ${e.message ?: e.javaClass.simpleName}"
            )
          }

          cycle++
          delay(AppConfig.EXPIRY_CHECK_INTERVAL_MS)
        }
      }
  }

  fun stopServiceMonitoring() {
    serviceExpiryMonitorJob?.cancel()
    serviceExpiryMonitorJob = null
  }

  fun refreshSubscriptionStatus() {
    val authUser = authRepository.currentUser() ?: return
    val uid = authUser.uid
    val email = authUser.email.orEmpty()
    scope.launch(Dispatchers.IO) {
      _gateState.update { it.copy(isBusy = true) }
      subscriptionRepository.syncServerTime(uid)
      val deviceUsed = subscriptionRepository.hasDeviceUsedTrial(localDeviceId).getOrElse { true }
      val freshPackages = subscriptionRepository.fetchPackagesFromServer()
      val freshProfile = subscriptionRepository.fetchUserProfileFromServer(uid).getOrNull()
      val freshReq = subscriptionRepository.fetchLatestPaymentRequestFromServer(uid, email).getOrNull()

      var effectiveProfile = freshProfile
      if (freshReq != null && PaymentStatus.fromRaw(freshReq.status) == PaymentStatus.APPROVED) {
        runCatching {
          subscriptionRepository.syncApprovedPaymentToUserProfile(
            uid,
            freshReq,
            freshPackages ?: _gateState.value.packages,
          )
          subscriptionRepository.fetchUserProfileFromServer(uid).getOrNull()?.let {
            effectiveProfile = it
          }
        }
      }

      _gateState.update { cur ->
        cur.copy(
          isBusy = false,
          userProfile = effectiveProfile ?: cur.userProfile,
          latestPaymentRequest = freshReq ?: cur.latestPaymentRequest,
          packages = freshPackages ?: cur.packages,
          trialAvailableForDevice = !deviceUsed,
          serverTimeSynced = (subscriptionRepository.currentTrueServerTimeMs() ?: 0L) > 0L,
          snackbarMessage = "Status refreshed.",
        )
      }
      recomputePlanWindow()
    }
  }

  fun refreshPackagesSilent() {
    authRepository.currentUser()?.uid ?: return
    scope.launch(Dispatchers.IO) {
      val freshPackages =
        runCatching {
          withTimeoutOrNull(6500L) {
            subscriptionRepository.fetchPackagesFromServer()
          }
        }.getOrNull()
      if (freshPackages != null) {
        _gateState.update { cur -> cur.copy(packages = freshPackages) }
        recomputePlanWindow()
      }
    }
  }

  fun beginTelegramTrialFlow(onLaunchTelegram: () -> Unit) {
    val uid = authRepository.currentUser()?.uid ?: return
    scope.launch {
      _gateState.update { it.copy(isBusy = true) }
      val profileUsed = _gateState.value.userProfile?.hasUsedTrial == true
      val deviceUsed = subscriptionRepository.hasDeviceUsedTrial(localDeviceId).getOrElse { true }
      if (profileUsed || deviceUsed) {
        _gateState.update {
          it.copy(
            isBusy = false,
            trialAvailableForDevice = false,
            snackbarMessage = "Free trial already used on this device",
          )
        }
        return@launch
      }
      _gateState.update {
        it.copy(
          isBusy = false,
          awaitingTelegramTrial = true,
          leftAppElapsedMs = SystemClock.elapsedRealtime(),
        )
      }
      onLaunchTelegram()
    }
  }

  fun onAppResumed() {
    val cur = _gateState.value
    if (cur.awaitingTelegramTrial) {
      val awayMs = SystemClock.elapsedRealtime() - cur.leftAppElapsedMs
      _gateState.update { it.copy(awaitingTelegramTrial = false) }
      if (awayMs < AppConfig.TELEGRAM_MIN_AWAY_MS) {
        _gateState.update {
          it.copy(snackbarMessage = "Please visit and join the Telegram group first, then return.")
        }
        return
      }
      scope.launch {
        _gateState.update { it.copy(isBusy = true) }
        val res = subscriptionRepository.activateFreeTrial(localDeviceId)
        _gateState.update { state ->
          state.copy(
            isBusy = false,
            trialAvailableForDevice = if (res.isSuccess) false else state.trialAvailableForDevice,
            snackbarMessage =
              res.fold(
                onSuccess = { "5-hour Free Trial activated!" },
                onFailure = { it.localizedMessage ?: "Unable to activate free trial." },
              ),
          )
        }
      }
    } else {
      val authUser = authRepository.currentUser() ?: return
      val uid = authUser.uid
      val email = authUser.email.orEmpty()
      scope.launch(Dispatchers.IO) {
        subscriptionRepository.syncServerTime(uid)
        val deviceUsed = subscriptionRepository.hasDeviceUsedTrial(localDeviceId).getOrElse { true }
        val freshPackages = subscriptionRepository.fetchPackagesFromServer()
        val freshProfile = subscriptionRepository.fetchUserProfileFromServer(uid).getOrNull()
        val freshReq = subscriptionRepository.fetchLatestPaymentRequestFromServer(uid, email).getOrNull()
        var effectiveProfile = freshProfile
        if (freshReq != null && PaymentStatus.fromRaw(freshReq.status) == PaymentStatus.APPROVED) {
          runCatching {
            subscriptionRepository.syncApprovedPaymentToUserProfile(
              uid,
              freshReq,
              freshPackages ?: _gateState.value.packages,
            )
            subscriptionRepository.fetchUserProfileFromServer(uid).getOrNull()?.let {
              effectiveProfile = it
            }
          }
        }
        _gateState.update { state ->
          state.copy(
            userProfile = effectiveProfile ?: state.userProfile,
            latestPaymentRequest = freshReq ?: state.latestPaymentRequest,
            packages = freshPackages ?: state.packages,
            trialAvailableForDevice = !deviceUsed,
            serverTimeSynced = (subscriptionRepository.currentTrueServerTimeMs() ?: 0L) > 0L,
          )
        }
        recomputePlanWindow()
      }
    }
  }

  fun submitPayment(
    packageType: String,
    method: PaymentMethod,
    senderNumber: String,
    trxId: String,
    senderBinanceId: String = "",
    screenshotBase64: String = "",
    onSuccessCloseSheet: () -> Unit,
  ) {
    val authUser = authRepository.currentUser() ?: return
    val livePkg = _gateState.value.packages.forType(packageType)
    scope.launch {
      _gateState.update { it.copy(isBusy = true) }
      val res =
        subscriptionRepository.submitPaymentRequest(
          userEmail = authUser.email.orEmpty(),
          packageType = packageType,
          paymentMethod = method,
          senderNumber = senderNumber,
          trxId = trxId,
          livePackage = livePkg,
          senderBinanceId = senderBinanceId,
          screenshotBase64 = screenshotBase64,
          referredBy = _gateState.value.userProfile?.referredBy,
        )
      _gateState.update { state ->
        state.copy(
          isBusy = false,
          snackbarMessage =
            res.fold(
              onSuccess = {
                onSuccessCloseSheet()
                "Payment submitted! Waiting for admin approval."
              },
              onFailure = { it.localizedMessage ?: "Failed to submit payment." },
            ),
        )
      }
    }
  }

  fun redeemCode(code: String, boxPackageType: String, onSuccessClear: () -> Unit) {
    val liveDays = _gateState.value.packages.forType(boxPackageType).durationDays
    scope.launch {
      _gateState.update { it.copy(isBusy = true) }
      val res = subscriptionRepository.redeemActivationCode(code, boxPackageType, liveDays)
      _gateState.update { state ->
        state.copy(
          isBusy = false,
          snackbarMessage =
            res.fold(
              onSuccess = { activatedDays ->
                onSuccessClear()
                "$activatedDays Days plan activated successfully!"
              },
              onFailure = { it.localizedMessage ?: "Activation code failed." },
            ),
        )
      }
    }
  }

  fun consumeSnackbar() {
    _gateState.update { it.copy(snackbarMessage = null) }
  }

  fun clearExpiredNotice() {
    _gateState.update { it.copy(expiredNoticePending = false) }
  }

  fun clearForceLogoutReason() {
    _gateState.update { it.copy(forceLogoutReason = null) }
  }

  fun signOutUser(stopAutomationFirst: () -> Unit) {
    stopAutomationFirst()
    stopServiceMonitoring()
    scope.launch {
      authRepository.signOut()
    }
  }

  companion object {
    fun formatRemainingCompact(
      ms: Long,
      planType: PlanType,
      customLabel: String = "",
    ): String {
      val totalSec = (ms / 1000L).coerceAtLeast(0L)
      val days = totalSec / 86_400L
      val hours = (totalSec % 86_400L) / 3_600L
      val mins = (totalSec % 3_600L) / 60L
      val secs = totalSec % 60L
      val timeStr =
        when {
          days > 0L -> "${days}d ${hours}h left"
          hours > 0L -> "${hours}h ${mins}m left"
          mins > 0L -> "${mins}m left"
          else -> "${secs}s left"
        }
      val label = customLabel.ifBlank { planType.displayLabel }
      return "$label: $timeStr"
    }
  }
}
