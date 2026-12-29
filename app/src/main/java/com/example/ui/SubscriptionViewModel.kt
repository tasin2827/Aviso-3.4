package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SubscriptionGatekeeper
import com.example.model.AuthGateState
import com.example.model.PaymentMethod
import com.example.model.SubscriptionGateState
import com.example.security.DeviceSecurityHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthFormUiState(
  val isSignUpMode: Boolean = false,
  val isLoading: Boolean = false,
  val errorMessage: String? = null,
  val successMessage: String? = null,
)

class SubscriptionViewModel(
  private val gatekeeper: SubscriptionGatekeeper,
) : ViewModel() {

  val authState: StateFlow<AuthGateState> = gatekeeper.authState
  val gateState: StateFlow<SubscriptionGateState> = gatekeeper.gateState

  private val _authFormState = MutableStateFlow(AuthFormUiState())
  val authFormState: StateFlow<AuthFormUiState> = _authFormState.asStateFlow()

  init {
    viewModelScope.launch {
      authState.collect { state ->
        if (state is AuthGateState.Authenticated) {
          _authFormState.update { it.copy(isLoading = false, errorMessage = null, successMessage = null) }
        }
      }
    }
  }

  fun setAuthMode(signUp: Boolean) {
    gatekeeper.clearForceLogoutReason()
    _authFormState.update { it.copy(isSignUpMode = signUp, errorMessage = null, successMessage = null) }
  }

  fun clearAuthMessages() {
    _authFormState.update { it.copy(errorMessage = null, successMessage = null) }
    gatekeeper.clearForceLogoutReason()
  }

  fun submitEmailAuth(
    context: Context,
    email: String,
    password: String,
    confirmPassword: String,
    name: String = "",
    referralCode: String = "",
  ) {
    if (_authFormState.value.isLoading) return
    if (DeviceSecurityHelper.isClonedEnvironment(context)) {
      _authFormState.update {
        it.copy(
          isLoading = false,
          errorMessage = DeviceSecurityHelper.CLONE_BLOCK_MESSAGE,
          successMessage = null,
        )
      }
      return
    }

    val isSignUp = _authFormState.value.isSignUpMode
    val cleanName = name.trim()
    val cleanEmail = email.trim()
    if (isSignUp && cleanName.isBlank()) {
      _authFormState.update {
        it.copy(errorMessage = "Please enter your name.", successMessage = null)
      }
      return
    }
    if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
      _authFormState.update {
        it.copy(errorMessage = "Please enter a valid email address.", successMessage = null)
      }
      return
    }
    if (password.length < 6) {
      _authFormState.update {
        it.copy(errorMessage = "Password must be at least 6 characters.", successMessage = null)
      }
      return
    }
    if (isSignUp && password != confirmPassword) {
      _authFormState.update {
        it.copy(errorMessage = "Passwords do not match.", successMessage = null)
      }
      return
    }

    viewModelScope.launch {
      _authFormState.update { it.copy(isLoading = true, errorMessage = null, successMessage = null) }
      gatekeeper.clearForceLogoutReason()
      val result =
        if (isSignUp) {
          gatekeeper.authRepository.signUpWithEmail(cleanEmail, password, cleanName, referralCode)
        } else {
          gatekeeper.authRepository.loginWithEmail(cleanEmail, password)
        }
      _authFormState.update {
        it.copy(
          isLoading = false,
          errorMessage = result.exceptionOrNull()?.localizedMessage ?: result.exceptionOrNull()?.message,
        )
      }
    }
  }

  fun sendPasswordReset(context: Context, email: String) {
    if (_authFormState.value.isLoading) return
    if (DeviceSecurityHelper.isClonedEnvironment(context)) {
      _authFormState.update {
        it.copy(
          isLoading = false,
          errorMessage = DeviceSecurityHelper.CLONE_BLOCK_MESSAGE,
          successMessage = null,
        )
      }
      return
    }

    val cleanEmail = email.trim()
    if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
      _authFormState.update {
        it.copy(
          errorMessage = "Enter your email address first to reset your password.",
          successMessage = null,
        )
      }
      return
    }

    viewModelScope.launch {
      _authFormState.update { it.copy(isLoading = true, errorMessage = null, successMessage = null) }
      val result = gatekeeper.authRepository.sendPasswordReset(cleanEmail)
      _authFormState.update {
        it.copy(
          isLoading = false,
          errorMessage = result.exceptionOrNull()?.localizedMessage ?: result.exceptionOrNull()?.message,
          successMessage =
            if (result.isSuccess) {
              "Password reset email sent to $cleanEmail. Check your inbox or spam folder."
            } else {
              null
            },
        )
      }
    }
  }

  fun onAppResumed() {
    gatekeeper.onAppResumed()
  }

  fun startTelegramTrial(onLaunchTelegram: () -> Unit) {
    gatekeeper.beginTelegramTrialFlow(onLaunchTelegram)
  }

  fun refreshStatus() {
    gatekeeper.refreshSubscriptionStatus()
  }

  fun refreshPackagesSilent() {
    gatekeeper.refreshPackagesSilent()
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
    gatekeeper.submitPayment(
      packageType = packageType,
      method = method,
      senderNumber = senderNumber,
      trxId = trxId,
      senderBinanceId = senderBinanceId,
      screenshotBase64 = screenshotBase64,
      onSuccessCloseSheet = onSuccessCloseSheet,
    )
  }

  fun redeemCode(code: String, boxPackageType: String, onSuccessClear: () -> Unit) {
    gatekeeper.redeemCode(code, boxPackageType, onSuccessClear)
  }

  fun consumeSnackbar() {
    gatekeeper.consumeSnackbar()
  }

  fun clearExpiredNotice() {
    gatekeeper.clearExpiredNotice()
  }

  fun logout(stopAutomationFirst: () -> Unit) {
    gatekeeper.signOutUser(stopAutomationFirst)
  }
}
