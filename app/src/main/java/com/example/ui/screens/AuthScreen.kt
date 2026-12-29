package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.security.DeviceSecurityHelper
import com.example.ui.AuthFormUiState
import com.example.ui.components.CyberAppBackground
import com.example.ui.components.CyberGlassCard
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.ShimmerChipButton
import com.example.ui.components.ShimmerGradientButton
import com.example.ui.components.ShimmerSmallButton
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberCardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.cyberOutlinedTextFieldColors

@Composable
fun CloneBlockedScreen(
  modifier: Modifier = Modifier,
) {
  CyberAppBackground(
    modifier = modifier.windowInsetsPadding(WindowInsets.safeDrawing),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      CyberGlassCard(borderColor = CyberRose) {
        Column(
          modifier = Modifier.fillMaxWidth(),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.GppBad,
            contentDescription = "Clone Security Block",
            tint = CyberRose,
            modifier = Modifier.size(52.dp),
          )
          Text(
            text = "SECURITY LOCK",
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            color = CyberRose,
          )
          Text(
            text = DeviceSecurityHelper.CLONE_BLOCK_MESSAGE,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = CyberTextPrimary,
            textAlign = TextAlign.Center,
          )
          Text(
            text = "Install and run Aviso Pulse directly from your primary device profile.",
            style = MaterialTheme.typography.bodySmall,
            color = CyberTextSecondary,
            textAlign = TextAlign.Center,
          )
        }
      }
    }
  }
}

@Composable
fun AuthScreen(
  formState: AuthFormUiState,
  forceLogoutReason: String?,
  onToggleMode: (Boolean) -> Unit,
  onForgotPassword: (email: String) -> Unit,
  onSubmit: (
    name: String,
    email: String,
    password: String,
    confirmPassword: String,
    referralCode: String,
  ) -> Unit,
  modifier: Modifier = Modifier,
) {
  var name by remember { mutableStateOf("") }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  var confirmPassword by remember { mutableStateOf("") }
  var referralCode by remember { mutableStateOf("") }
  var passwordVisible by remember { mutableStateOf(false) }
  var confirmPasswordVisible by remember { mutableStateOf(false) }

  val fieldColors = cyberOutlinedTextFieldColors()

  CyberAppBackground(
    modifier = modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier =
        Modifier.widthIn(max = 460.dp)
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp, vertical = 24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Surface(
        shape = RoundedCornerShape(50),
        color = CyberCardSurface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.5f)),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          PulsingStatusDot(color = CyberEmerald, active = true, size = 8.dp)
          Icon(
            imageVector = Icons.Filled.Security,
            contentDescription = null,
            tint = CyberAccent,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "AVISO PULSE",
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            color = CyberTextPrimary,
          )
        }
      }

      Text(
        text = if (formState.isSignUpMode) "Create Your Account" else "Welcome Back",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        color = CyberTextPrimary,
      )
      Text(
        text =
          if (formState.isSignUpMode) {
            "Sign up with email and password. Your account permanently binds to this device."
          } else {
            "Login with your registered email and password on your bound device."
          },
        style = MaterialTheme.typography.bodyMedium,
        color = CyberTextSecondary,
        textAlign = TextAlign.Center,
      )

      AnimatedVisibility(visible = !forceLogoutReason.isNullOrBlank()) {
        CyberGlassCard(borderColor = CyberAmber) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Warning,
              contentDescription = "Session Notice",
              tint = CyberAmber,
              modifier = Modifier.size(22.dp),
            )
            Text(
              text = forceLogoutReason.orEmpty(),
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.SemiBold,
              color = CyberAmber,
            )
          }
        }
      }

      CyberGlassCard {
        Row(
          modifier = Modifier.fillMaxWidth().animateContentSize(tween(250)),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val modes = listOf(false to "Login", true to "Sign Up")
          modes.forEach { (isSignUp, label) ->
            val selected = formState.isSignUpMode == isSignUp
            ShimmerChipButton(
              selected = selected,
              onClick = { onToggleMode(isSignUp) },
              enabled = !formState.isLoading,
              minHeight = 48.dp,
              modifier =
                Modifier.weight(1f)
                  .height(48.dp)
                  .testTag(if (isSignUp) "auth_tab_signup" else "auth_tab_login"),
            ) {
              Text(
                text = label,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 13.sp,
                color = if (selected) CyberTextPrimary else CyberTextSecondary,
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        AnimatedVisibility(visible = formState.isSignUpMode) {
          Column {
            OutlinedTextField(
              value = name,
              onValueChange = { name = it },
              label = { Text("Name") },
              leadingIcon = {
                Icon(Icons.Filled.Person, contentDescription = null, tint = CyberAccent)
              },
              singleLine = true,
              keyboardOptions =
                KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
              colors = fieldColors,
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier.fillMaxWidth().testTag("auth_name_input"),
            )
            Spacer(modifier = Modifier.height(12.dp))
          }
        }

        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("Email") },
          leadingIcon = {
            Icon(Icons.Filled.Email, contentDescription = null, tint = CyberAccent)
          },
          singleLine = true,
          keyboardOptions =
            KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
          colors = fieldColors,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("auth_email_input"),
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password") },
          leadingIcon = {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = CyberAccent)
          },
          trailingIcon = {
            IconButton(
              onClick = { passwordVisible = !passwordVisible },
              modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
              Icon(
                imageVector =
                  if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                contentDescription = if (passwordVisible) "Hide password" else "Show password",
                tint = CyberTextSecondary,
              )
            }
          },
          visualTransformation =
            if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
          singleLine = true,
          keyboardOptions =
            KeyboardOptions(
              keyboardType = KeyboardType.Password,
              imeAction = if (formState.isSignUpMode) ImeAction.Next else ImeAction.Done,
            ),
          colors = fieldColors,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("auth_password_input"),
        )

        AnimatedVisibility(visible = !formState.isSignUpMode) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.End,
          ) {
            ShimmerSmallButton(
              onClick = { onForgotPassword(email) },
              enabled = !formState.isLoading,
              minHeight = 36.dp,
              shape = RoundedCornerShape(10.dp),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              gradientColors = listOf(CyberFieldBg, CyberCardSurface),
              borderTint = CyberAccent.copy(alpha = 0.55f),
              modifier = Modifier.minimumInteractiveComponentSize().testTag("auth_forgot_password_button"),
            ) {
              Text(
                text = "Forgot Password?",
                color = CyberTextSecondary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }

        AnimatedVisibility(visible = formState.isSignUpMode) {
          Column {
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
              value = confirmPassword,
              onValueChange = { confirmPassword = it },
              label = { Text("Confirm Password") },
              leadingIcon = {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = CyberAccent)
              },
              trailingIcon = {
                IconButton(
                  onClick = { confirmPasswordVisible = !confirmPasswordVisible },
                  modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                  Icon(
                    imageVector =
                      if (confirmPasswordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription =
                      if (confirmPasswordVisible) "Hide confirm password" else "Show confirm password",
                    tint = CyberTextSecondary,
                  )
                }
              },
              visualTransformation =
                if (confirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
              singleLine = true,
              keyboardOptions =
                KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
              colors = fieldColors,
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier.fillMaxWidth().testTag("auth_confirm_password_input"),
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
              value = referralCode,
              onValueChange = { referralCode = it.uppercase() },
              label = { Text("Referral Code (Optional)") },
              placeholder = { Text("e.g. AVS1A2B3C") },
              leadingIcon = {
                Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = CyberAccent)
              },
              singleLine = true,
              keyboardOptions =
                KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
              colors = fieldColors,
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier.fillMaxWidth().testTag("auth_referral_code_input"),
            )
          }
        }

        AnimatedVisibility(visible = !formState.successMessage.isNullOrBlank()) {
          Surface(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            shape = RoundedCornerShape(12.dp),
            color = CyberEmerald.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, CyberEmerald.copy(alpha = 0.5f)),
          ) {
            Row(
              modifier = Modifier.padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = "Success",
                tint = CyberEmerald,
                modifier = Modifier.size(18.dp),
              )
              Text(
                text = formState.successMessage.orEmpty(),
                color = CyberEmerald,
                style = MaterialTheme.typography.bodySmall,
              )
            }
          }
        }

        AnimatedVisibility(visible = !formState.errorMessage.isNullOrBlank()) {
          Surface(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            shape = RoundedCornerShape(12.dp),
            color = CyberRose.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, CyberRose.copy(alpha = 0.5f)),
          ) {
            Text(
              text = formState.errorMessage.orEmpty(),
              color = CyberRose,
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.padding(12.dp),
            )
          }
        }

        Spacer(modifier = Modifier.height(18.dp))

        ShimmerGradientButton(
          onClick = {
            if (!formState.isLoading) {
              onSubmit(name, email, password, confirmPassword, referralCode)
            }
          },
          enabled = !formState.isLoading,
          isLoading = formState.isLoading,
          shape = RoundedCornerShape(16.dp),
          minHeight = 54.dp,
          modifier = Modifier.fillMaxWidth().height(54.dp).testTag("auth_submit_button"),
        ) {
          Text(
            text = if (formState.isSignUpMode) "Create Account" else "Login",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = CyberTextPrimary,
          )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
          text = "Strict 1-Device Lock & Anti-Clone Protection active: each email binds permanently to one physical phone.",
          style = MaterialTheme.typography.labelSmall,
          color = CyberTextMuted,
        )
      }
    }
  }
}

@Composable
private fun CyberAppBackground(
  modifier: Modifier = Modifier,
  contentAlignment: Alignment = Alignment.TopStart,
  content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
  com.example.ui.components.CyberAppBackground(modifier = modifier) {
    androidx.compose.foundation.layout.Box(
      modifier = Modifier.fillMaxSize(),
      contentAlignment = contentAlignment,
      content = content,
    )
  }
}
