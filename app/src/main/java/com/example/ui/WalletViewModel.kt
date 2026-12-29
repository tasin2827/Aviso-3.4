package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AuthRepository
import com.example.data.SubscriptionGatekeeper
import com.example.data.WalletRepository
import com.example.model.AuthGateState
import com.example.model.PaymentMethod
import com.example.model.WalletUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class WalletViewModel(
  private val walletRepository: WalletRepository,
  private val gatekeeper: SubscriptionGatekeeper,
) : ViewModel() {

  private val _uiState = MutableStateFlow(WalletUiState())
  val uiState: StateFlow<WalletUiState> = _uiState.asStateFlow()

  private var userJobs: List<Job> = emptyList()
  private var activeUid: String = ""

  init {
    viewModelScope.launch {
      walletRepository.observeReferralSettings()
        .catch { }
        .collect { settings ->
          _uiState.update { it.copy(referralSettings = settings) }
        }
    }
    viewModelScope.launch {
      walletRepository.observePaymentMethods()
        .catch { }
        .collect { methods ->
          _uiState.update { it.copy(paymentMethods = methods) }
        }
    }
    viewModelScope.launch {
      gatekeeper.gateState.collect { gate ->
        val profile = gate.userProfile
        _uiState.update { cur ->
          val fallbackCode =
            if (cur.uid.isNotBlank()) AuthRepository.buildDefaultReferralCode(cur.uid) else ""
          cur.copy(
            referralCode = profile?.referralCode?.takeIf { it.isNotBlank() } ?: cur.referralCode.ifBlank { fallbackCode },
            walletBalanceBdt = profile?.walletBalanceBdt ?: cur.walletBalanceBdt,
            totalReferralEarningsBdt = profile?.totalReferralEarningsBdt ?: cur.totalReferralEarningsBdt,
          )
        }
      }
    }
    viewModelScope.launch {
      gatekeeper.authState.collect { auth ->
        when (auth) {
          is AuthGateState.Authenticated -> {
            if (auth.uid != activeUid) {
              activeUid = auth.uid
              attachUserListeners(auth.uid, auth.email)
            }
          }
          else -> {
            activeUid = ""
            cancelUserListeners()
            _uiState.update {
              WalletUiState(
                isLoading = false,
                referralSettings = it.referralSettings,
                paymentMethods = it.paymentMethods,
              )
            }
          }
        }
      }
    }
  }

  private fun cancelUserListeners() {
    userJobs.forEach { it.cancel() }
    userJobs = emptyList()
  }

  private fun attachUserListeners(uid: String, email: String) {
    cancelUserListeners()
    val defaultCode = AuthRepository.buildDefaultReferralCode(uid)
    _uiState.update {
      it.copy(
        isLoading = true,
        uid = uid,
        email = email,
        referralCode =
          gatekeeper.gateState.value.userProfile?.referralCode?.takeIf { c -> c.isNotBlank() }
            ?: defaultCode,
      )
    }
    val j1 =
      viewModelScope.launch {
        walletRepository.observeLiveReferralsCount(uid)
          .catch { }
          .collect { count ->
            _uiState.update { it.copy(totalReferralsCount = count, isLoading = false) }
          }
      }
    val j2 =
      viewModelScope.launch {
        walletRepository.observeReferralCommissions(uid)
          .catch { }
          .collect { items ->
            _uiState.update { it.copy(commissions = items) }
          }
      }
    val j3 =
      viewModelScope.launch {
        walletRepository.observeWalletDeposits(uid)
          .catch { }
          .collect { items ->
            _uiState.update { it.copy(deposits = items, isLoading = false) }
          }
      }
    val j4 =
      viewModelScope.launch {
        walletRepository.observeWithdrawals(uid)
          .catch { }
          .collect { items ->
            _uiState.update { it.copy(withdrawals = items, isLoading = false) }
          }
      }
    userJobs = listOf(j1, j2, j3, j4)
  }

  fun submitDeposit(
    method: PaymentMethod,
    amountText: String,
    senderNumber: String,
    trxId: String,
    senderBinanceId: String,
    screenshotBase64: String,
    onSuccess: () -> Unit,
  ) {
    val cur = _uiState.value
    val amountBdt = amountText.trim().toDoubleOrNull() ?: 0.0
    val receiverNum =
      when (method) {
        PaymentMethod.NAGAD -> cur.paymentMethods.nagadNumber
        PaymentMethod.BKASH -> cur.paymentMethods.bkashNumber
        PaymentMethod.BINANCE -> ""
      }
    viewModelScope.launch {
      _uiState.update { it.copy(isSubmitting = true, errorMessage = null) }
      val result =
        walletRepository.submitWalletDeposit(
          uid = cur.uid,
          userEmail = cur.email,
          method = method,
          amountBdt = amountBdt,
          senderNumber = senderNumber,
          trxId = trxId,
          receiverNumber = receiverNum,
          senderBinanceId = senderBinanceId,
          binanceReceiverId = cur.paymentMethods.binancePayId,
          screenshotBase64 = screenshotBase64,
        )
      _uiState.update { state ->
        state.copy(
          isSubmitting = false,
          snackbarMessage =
            result.fold(
              onSuccess = {
                onSuccess()
                "Deposit request submitted! Waiting for admin approval."
              },
              onFailure = { it.localizedMessage ?: "Failed to submit deposit." },
            ),
        )
      }
    }
  }

  fun submitWithdrawal(
    method: PaymentMethod,
    receiverAccount: String,
    amountText: String,
    note: String,
    onSuccess: () -> Unit,
  ) {
    val cur = _uiState.value
    val amountBdt = amountText.trim().toDoubleOrNull() ?: 0.0
    viewModelScope.launch {
      _uiState.update { it.copy(isSubmitting = true, errorMessage = null) }
      val result =
        walletRepository.submitWithdrawalRequest(
          uid = cur.uid,
          userEmail = cur.email,
          method = method,
          receiverAccount = receiverAccount,
          amountBdt = amountBdt,
          minWithdrawBdt = cur.referralSettings.minWithdrawBdt,
          availableBalanceBdt = cur.availableWalletBalanceBdt,
          note = note,
        )
      _uiState.update { state ->
        state.copy(
          isSubmitting = false,
          snackbarMessage =
            result.fold(
              onSuccess = {
                onSuccess()
                "Withdrawal request submitted! Waiting for admin payout."
              },
              onFailure = { it.localizedMessage ?: "Failed to submit withdrawal." },
            ),
        )
      }
    }
  }

  fun consumeSnackbar() {
    _uiState.update { it.copy(snackbarMessage = null) }
  }
}
