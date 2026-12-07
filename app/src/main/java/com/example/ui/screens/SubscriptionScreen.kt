package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.config.AppConfig
import com.example.model.PaymentMethod
import com.example.model.PaymentStatus
import com.example.model.SubscriptionGateState
import com.example.model.SubscriptionPackageConfig
import com.example.ui.components.CyberAppBackground
import com.example.ui.components.CyberGlassCard
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.ShimmerChipButton
import com.example.ui.components.ShimmerGradientButton
import com.example.ui.components.ShimmerSmallButton
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberBg
import com.example.ui.theme.CyberCardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.cyberOutlinedTextFieldColors
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionScreen(
  userEmail: String,
  state: SubscriptionGateState,
  onStartTelegramTrial: (onLaunchTelegram: () -> Unit) -> Unit,
  onSubmitPayment: (
    packageType: String,
    method: PaymentMethod,
    senderNumber: String,
    trxId: String,
    senderBinanceId: String,
    screenshotBase64: String,
    onSuccessCloseSheet: () -> Unit,
  ) -> Unit,
  onRedeemCode: (code: String, boxPackageType: String, onSuccessClear: () -> Unit) -> Unit,
  onRefreshStatus: () -> Unit,
  onConsumeSnackbar: () -> Unit,
  onDismissExpiredNotice: () -> Unit,
  onLogout: () -> Unit,
  modifier: Modifier = Modifier,
  onScreenOpened: () -> Unit = {},
) {
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()

  var selectedBuyPackage by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(Unit) {
    onScreenOpened()
  }

  LaunchedEffect(state.snackbarMessage) {
    val msg = state.snackbarMessage
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      onConsumeSnackbar()
    }
  }

  val trialEligible =
    (state.userProfile?.hasUsedTrial != true) && state.trialAvailableForDevice

  val latestReq = state.latestPaymentRequest
  val latestStatus = PaymentStatus.fromRaw(latestReq?.status)

  CyberAppBackground(modifier = modifier) {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
      androidx.compose.foundation.layout.Box(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          modifier =
            Modifier.widthIn(max = 620.dp)
              .fillMaxSize()
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          // Header Row: Email + Refresh + Logout
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Activate Plan",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = CyberTextPrimary,
              )
              Text(
                text = userEmail.ifBlank { "Signed in" },
                style = MaterialTheme.typography.bodySmall,
                color = CyberTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ShimmerSmallButton(
                onClick = onRefreshStatus,
                enabled = !state.isBusy,
                shape = RoundedCornerShape(12.dp),
                minHeight = 42.dp,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                borderTint = CyberCyan.copy(alpha = 0.65f),
                modifier = Modifier.minimumInteractiveComponentSize().testTag("sub_refresh_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.Refresh,
                  contentDescription = "Refresh status",
                  tint = CyberCyan,
                  modifier = Modifier.size(18.dp),
                )
              }
              ShimmerSmallButton(
                onClick = onLogout,
                shape = RoundedCornerShape(12.dp),
                minHeight = 42.dp,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                borderTint = CyberRose.copy(alpha = 0.65f),
                modifier = Modifier.minimumInteractiveComponentSize().testTag("sub_logout_button"),
              ) {
                Icon(
                  imageVector = Icons.AutoMirrored.Filled.Logout,
                  contentDescription = "Logout",
                  tint = CyberRose,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }

          // Plan Expired Banner
          AnimatedVisibility(visible = state.expiredNoticePending) {
            CyberGlassCard(borderColor = CyberRose) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Row(
                  modifier = Modifier.weight(1f),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = "Plan Expired",
                    tint = CyberRose,
                  )
                  Column {
                    Text(
                      text = "Plan Expired",
                      style = MaterialTheme.typography.titleMedium,
                      fontWeight = FontWeight.Bold,
                      color = CyberRose,
                    )
                    Text(
                      text = "Your active time ended. Purchase a package or enter a code to resume.",
                      style = MaterialTheme.typography.bodySmall,
                      color = CyberTextSecondary,
                    )
                  }
                }
                Spacer(modifier = Modifier.width(8.dp))
                ShimmerSmallButton(
                  onClick = onDismissExpiredNotice,
                  borderTint = CyberRose.copy(alpha = 0.7f),
                  minHeight = 40.dp,
                ) {
                  Text("Dismiss", color = CyberTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
              }
            }
          }

          val payRefText =
            if (latestReq?.paymentMethod.equals("Binance", ignoreCase = true)) {
              "Binance ID: ${latestReq?.senderBinanceId.orEmpty()}"
            } else {
              "TrxID: ${latestReq?.trxId.orEmpty()}"
            }

          // Firestore Package Sync Error Banner (surfaces PERMISSION_DENIED or read failure visibly)
          val pkgSyncErr = state.packages.syncError
          AnimatedVisibility(visible = !pkgSyncErr.isNullOrBlank()) {
            CyberGlassCard(borderColor = CyberRose) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "Package Sync Issue",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = CyberRose,
                  )
                  Text(
                    text = pkgSyncErr.orEmpty(),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    color = CyberTextSecondary,
                  )
                }
                Spacer(modifier = Modifier.width(8.dp))
                ShimmerSmallButton(
                  onClick = onRefreshStatus,
                  enabled = !state.isBusy,
                  borderTint = CyberRose.copy(alpha = 0.7f),
                  minHeight = 40.dp,
                ) {
                  Text("Retry", color = CyberTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
              }
            }
          }

          // Approved Payment Request Status Banner
          AnimatedVisibility(visible = latestStatus == PaymentStatus.APPROVED) {
            CyberGlassCard(borderColor = CyberEmerald) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Row(
                  modifier = Modifier.weight(1f),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  PulsingStatusDot(color = CyberEmerald, active = true, size = 10.dp)
                  Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Payment Approved",
                    tint = CyberEmerald,
                  )
                  Column {
                    Text(
                      text = "Payment Approved!",
                      style = MaterialTheme.typography.titleMedium,
                      fontWeight = FontWeight.Bold,
                      color = CyberEmerald,
                    )
                    Text(
                      text =
                        "${latestReq?.packageType?.uppercase()} Activated • $payRefText",
                      fontFamily = JetBrainsMonoFontFamily,
                      fontSize = 11.sp,
                      color = CyberTextSecondary,
                    )
                  }
                }
                Spacer(modifier = Modifier.width(8.dp))
                ShimmerSmallButton(
                  onClick = onRefreshStatus,
                  enabled = !state.isBusy,
                  borderTint = CyberEmerald,
                  minHeight = 42.dp,
                  modifier = Modifier.testTag("approved_access_button"),
                ) {
                  Text("Enter App", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = CyberTextPrimary)
                }
              }
            }
          }

          // Pending / Rejected Payment Request Status Banner
          AnimatedVisibility(visible = latestStatus == PaymentStatus.PENDING) {
            CyberGlassCard(borderColor = CyberAmber) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Row(
                  modifier = Modifier.weight(1f),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  PulsingStatusDot(color = CyberAmber, active = true, size = 9.dp)
                  Icon(
                    imageVector = Icons.Filled.HourglassTop,
                    contentDescription = "Pending Approval",
                    tint = CyberAmber,
                  )
                  Column {
                    Text(
                      text = "Payment Pending Admin Approval",
                      style = MaterialTheme.typography.titleMedium,
                      fontWeight = FontWeight.Bold,
                      color = CyberAmber,
                    )
                    Text(
                      text =
                        "${latestReq?.packageType?.uppercase()} • ${latestReq?.paymentMethod} • $payRefText",
                      fontFamily = JetBrainsMonoFontFamily,
                      fontSize = 11.sp,
                      color = CyberTextSecondary,
                    )
                  }
                }
                Spacer(modifier = Modifier.width(8.dp))
                ShimmerSmallButton(
                  onClick = onRefreshStatus,
                  enabled = !state.isBusy,
                  borderTint = CyberAmber.copy(alpha = 0.75f),
                  minHeight = 42.dp,
                  modifier = Modifier.testTag("pending_refresh_button"),
                ) {
                  Text("Refresh", color = CyberTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
              }
            }
          }

          AnimatedVisibility(visible = latestStatus == PaymentStatus.REJECTED) {
            CyberGlassCard(borderColor = CyberRose) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = Icons.Filled.Warning,
                  contentDescription = "Payment Rejected",
                  tint = CyberRose,
                )
                Column {
                  Text(
                    text = "Last Payment Rejected ($payRefText)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = CyberRose,
                  )
                  Text(
                    text =
                      latestReq?.rejectReason?.takeIf { it.isNotBlank() }
                        ?: "Payment verification failed. You can submit a new request below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = CyberTextSecondary,
                  )
                }
              }
            }
          }

          // A. 5-Hour Free Trial Card (Telegram Group Flow)
          if (trialEligible) {
            CyberGlassCard(borderColor = CyberCyan) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                PulsingStatusDot(color = CyberCyan, active = true, size = 8.dp)
                Icon(
                  imageVector = Icons.Filled.Timer,
                  contentDescription = null,
                  tint = CyberCyan,
                  modifier = Modifier.size(20.dp),
                )
                Text(
                  text = "5-Hour Free Trial",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = CyberTextPrimary,
                )
              }
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = "Join our Telegram group and stay for a few seconds to unlock a one-time 5-hour trial on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = CyberTextSecondary,
              )
              Spacer(modifier = Modifier.height(12.dp))
              ShimmerGradientButton(
                onClick = {
                  onStartTelegramTrial {
                    val uri = Uri.parse(AppConfig.TELEGRAM_GROUP_URL)
                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                      val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                      }
                      runCatching {
                        context.startActivity(Intent.createChooser(browserIntent, "Open Telegram Group"))
                      }.onFailure {
                        scope.launch {
                          snackbarHostState.showSnackbar("Unable to open ${AppConfig.TELEGRAM_GROUP_URL}")
                        }
                      }
                    }
                  }
                },
                enabled = !state.isBusy,
                shape = RoundedCornerShape(14.dp),
                minHeight = 48.dp,
                borderTint = CyberCyan.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("free_trial_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.Send,
                  contentDescription = null,
                  tint = CyberCyan,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Get 5-Hour Free Trial", fontWeight = FontWeight.Bold, color = CyberTextPrimary)
              }
            }
          } else {
            CyberGlassCard(borderColor = CyberSurfaceBorder) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = Icons.Filled.CheckCircle,
                  contentDescription = null,
                  tint = CyberTextMuted,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = "Free trial already used on this device",
                  style = MaterialTheme.typography.bodyMedium,
                  color = CyberTextMuted,
                )
              }
            }
          }

          val activePackages = state.packages.activePackages()
          val accentPalette = listOf(CyberAccent, CyberEmerald, CyberCyan, CyberAmber)

          if (activePackages.isEmpty()) {
            CyberGlassCard(borderColor = CyberSurfaceBorder) {
              Text(
                text = "No active subscription packages available right now. Tap Refresh to sync.",
                style = MaterialTheme.typography.bodyMedium,
                color = CyberTextSecondary,
              )
            }
          } else {
            activePackages.forEachIndexed { index, pkg ->
              key(pkg.id) {
                val cardColor = accentPalette[index % accentPalette.size]
                val pkgHighlights =
                  pkg.features.ifEmpty {
                    listOf(
                      "${pkg.durationDays} Days Full Automation Access",
                      "YouTube & Surfing + Captcha Alert",
                      "Proxy Engine Included",
                    )
                  }
                PackageCard(
                  packageType = pkg.packageType,
                  title = pkg.name,
                  bdtPriceLabel = pkg.formattedBdt(),
                  usdPriceLabel = pkg.formattedUsdWithCents(),
                  durationLabel = pkg.durationLabel.ifBlank { "${pkg.durationDays} Days" },
                  description = pkg.description,
                  enabled = pkg.isAvailable,
                  highlightColor = cardColor,
                  highlights = pkgHighlights,
                  isBusy = state.isBusy,
                  hasPendingPayment = latestStatus == PaymentStatus.PENDING,
                  onBuyNow = { selectedBuyPackage = pkg.id },
                  onActivateCode = { code, clear -> onRedeemCode(code, pkg.packageType, clear) },
                )
              }
            }
          }

          val diagLine =
            "Sync: ${activePackages.size} pkgs (${state.packages.sourceName}) | Req: ${latestReq?.status ?: "none"} | ${state.packages.syncError ?: "OK"}"
          LaunchedEffect(diagLine) {
            android.util.Log.i("SubscriptionScreen", diagLine)
          }
          Text(
            text = diagLine,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            color = CyberTextMuted,
            modifier = Modifier.padding(horizontal = 4.dp).testTag("subscription_sync_diagnostic"),
          )

          Spacer(modifier = Modifier.height(12.dp))
        }
      }
    }
  }

  val pkgToBuy = selectedBuyPackage
  if (pkgToBuy != null) {
    val livePkg = state.packages.forType(pkgToBuy)
    val nagadNumber = state.packages.nagadNumber.ifBlank { AppConfig.NAGAD_PERSONAL_NUMBER }
    val bkashNumber = state.packages.bkashNumber.ifBlank { AppConfig.BKASH_PERSONAL_NUMBER }
    val binancePayId = state.packages.binancePayId.ifBlank { AppConfig.BINANCE_PAY_ID }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { selectedBuyPackage = null },
      sheetState = sheetState,
      containerColor = CyberSurfaceElevated,
      contentColor = CyberTextPrimary,
    ) {
      PaymentSheetContent(
        packageConfig = livePkg,
        nagadNumber = nagadNumber,
        bkashNumber = bkashNumber,
        binancePayId = binancePayId,
        isBusy = state.isBusy,
        onCopyNumber = { label, number ->
          val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          cm.setPrimaryClip(ClipData.newPlainText(label, number))
          scope.launch { snackbarHostState.showSnackbar("$label copied: $number") }
        },
        onValidationMessage = { msg ->
          scope.launch { snackbarHostState.showSnackbar(msg) }
        },
        onSubmit = { method, sender, trxId, binanceId, screenshotBase64 ->
          onSubmitPayment(pkgToBuy, method, sender, trxId, binanceId, screenshotBase64) {
            selectedBuyPackage = null
          }
        },
        onCancel = { selectedBuyPackage = null },
      )
    }
  }
}

@Composable
private fun PackageCard(
  packageType: String,
  title: String,
  bdtPriceLabel: String,
  usdPriceLabel: String,
  durationLabel: String,
  description: String,
  enabled: Boolean,
  highlightColor: Color,
  highlights: List<String>,
  isBusy: Boolean,
  hasPendingPayment: Boolean,
  onBuyNow: () -> Unit,
  onActivateCode: (code: String, onClear: () -> Unit) -> Unit,
) {
  var enteredCode by remember(packageType) { mutableStateOf("") }

  CyberGlassCard(borderColor = highlightColor.copy(alpha = 0.7f)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector =
            if (packageType.equals("30d", true) ||
              title.contains("pro", ignoreCase = true) ||
              title.contains("vip", ignoreCase = true)
            ) {
              Icons.Filled.Star
            } else {
              Icons.Filled.Bolt
            },
          contentDescription = null,
          tint = highlightColor,
          modifier = Modifier.size(20.dp),
        )
        Column {
          Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = CyberTextPrimary,
          )
          Text(
            text = durationLabel,
            style = MaterialTheme.typography.bodySmall,
            color = CyberTextSecondary,
          )
        }
      }
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = highlightColor.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, highlightColor.copy(alpha = 0.55f)),
      ) {
        Column(
          horizontalAlignment = Alignment.End,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
          Text(
            text = bdtPriceLabel,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            color = highlightColor,
          )
          Text(
            text = usdPriceLabel,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            color = CyberTextPrimary,
          )
        }
      }
    }

    if (description.isNotBlank()) {
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = description,
        style = MaterialTheme.typography.bodySmall,
        color = CyberTextSecondary,
      )
    }

    Spacer(modifier = Modifier.height(10.dp))

    highlights.forEach { line ->
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(vertical = 2.dp),
      ) {
        Icon(
          imageVector = Icons.Filled.Verified,
          contentDescription = null,
          tint = highlightColor,
          modifier = Modifier.size(14.dp),
        )
        Text(
          text = line,
          style = MaterialTheme.typography.bodySmall,
          color = CyberTextSecondary,
        )
      }
    }

    Spacer(modifier = Modifier.height(12.dp))

    ShimmerGradientButton(
      onClick = onBuyNow,
      enabled = !isBusy && !hasPendingPayment && enabled,
      shape = RoundedCornerShape(14.dp),
      minHeight = 48.dp,
      borderTint = highlightColor,
      modifier = Modifier.fillMaxWidth().height(48.dp).testTag("buy_now_$packageType"),
    ) {
      Text(
        text =
          when {
            !enabled -> "Unavailable"
            hasPendingPayment -> "Payment Pending"
            else -> "Buy Now"
          },
        fontWeight = FontWeight.Bold,
        color = CyberTextPrimary,
      )
    }

    Spacer(modifier = Modifier.height(10.dp))

    // Compact Activation Code row
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedTextField(
        value = enteredCode,
        onValueChange = { enteredCode = it },
        placeholder = { Text("Activation Code", fontSize = 12.sp, color = CyberTextMuted) },
        leadingIcon = {
          Icon(
            Icons.Filled.Key,
            contentDescription = null,
            tint = CyberTextSecondary,
            modifier = Modifier.size(16.dp),
          )
        },
        singleLine = true,
        colors = cyberOutlinedTextFieldColors(focusedBorderColor = highlightColor),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.weight(1f).testTag("activation_code_input_$packageType"),
      )
      ShimmerSmallButton(
        onClick = {
          onActivateCode(enteredCode) { enteredCode = "" }
        },
        enabled = !isBusy && enteredCode.isNotBlank(),
        borderTint = highlightColor.copy(alpha = 0.75f),
        shape = RoundedCornerShape(14.dp),
        minHeight = 52.dp,
        contentPadding = PaddingValues(horizontal = 14.dp),
        modifier = Modifier.height(52.dp).testTag("activate_code_btn_$packageType"),
      ) {
        Text("Activate", color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
      }
    }
  }
}

@Composable
private fun PaymentSheetContent(
  packageConfig: SubscriptionPackageConfig,
  nagadNumber: String,
  bkashNumber: String,
  binancePayId: String,
  isBusy: Boolean,
  onCopyNumber: (label: String, number: String) -> Unit,
  onValidationMessage: (String) -> Unit,
  onSubmit: (
    method: PaymentMethod,
    senderNumber: String,
    trxId: String,
    senderBinanceId: String,
    screenshotBase64: String,
  ) -> Unit,
  onCancel: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var selectedMethod by remember { mutableStateOf(PaymentMethod.NAGAD) }
  var senderNumber by remember { mutableStateOf("") }
  var trxId by remember { mutableStateOf("") }
  var senderBinanceId by remember { mutableStateOf("") }
  var screenshotBase64 by remember { mutableStateOf("") }
  var screenshotPreview by remember { mutableStateOf<ImageBitmap?>(null) }
  var screenshotSizeKb by remember { mutableStateOf(0) }
  var isCompressingImage by remember { mutableStateOf(false) }
  var localFormError by remember { mutableStateOf<String?>(null) }

  val handlePickedUri: (Uri?) -> Unit = { uri ->
    if (uri != null) {
      localFormError = null
      isCompressingImage = true
      scope.launch {
        val result =
          withContext(Dispatchers.IO) {
            compressScreenshotToBase64(context, uri)
          }
        isCompressingImage = false
        if (result == null) {
          localFormError = "Unable to read or compress image. Please pick another screenshot."
          onValidationMessage(localFormError!!)
        } else {
          screenshotBase64 = result.base64
          screenshotPreview = result.preview
          screenshotSizeKb = result.sizeKb
        }
      }
    }
  }

  val photoPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      handlePickedUri(uri)
    }

  val fallbackContentPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
      handlePickedUri(uri)
    }

  val pkgTitle =
    "${packageConfig.name} — ${packageConfig.formattedCombinedPrice()} / ${packageConfig.durationLabel.ifBlank { "${packageConfig.durationDays} Days" }}"

  Column(
    modifier =
      Modifier.fillMaxWidth()
        .animateContentSize(tween(250))
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      text = "Complete Payment",
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.Bold,
      color = CyberTextPrimary,
    )
    Text(
      text = pkgTitle,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.SemiBold,
      color = CyberCyan,
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      PaymentMethod.entries.forEach { method ->
        val selected = selectedMethod == method
        ShimmerChipButton(
          selected = selected,
          onClick = {
            selectedMethod = method
            localFormError = null
          },
          minHeight = 48.dp,
          modifier = Modifier.weight(1f).height(48.dp).testTag("pay_method_${method.name.lowercase()}"),
        ) {
          Text(
            text = method.label,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = if (selected) CyberTextPrimary else CyberTextSecondary,
          )
        }
      }
    }

    if (selectedMethod == PaymentMethod.BINANCE) {
      PaymentNumberRow(
        label = "Binance Pay ID",
        number = binancePayId,
        accent = CyberAmber,
        copyButtonLabel = "Copy ID",
        onCopy = { onCopyNumber("Binance Pay ID", binancePayId) },
      )

      Surface(
        shape = RoundedCornerShape(12.dp),
        color = CyberCyan.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = "Pay: ${packageConfig.formattedUsdWithCents()} / ${packageConfig.formattedBdt()}",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          color = CyberCyan,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
      }

      Surface(
        shape = RoundedCornerShape(12.dp),
        color = CyberAmber.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, CyberAmber.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = "Binance Pay (Internal Transfer) দিয়ে $binancePayId আইডিতে পেমেন্ট করে আপনার Binance ID এবং পেমেন্টের Screenshot জমা দিন।",
          fontWeight = FontWeight.SemiBold,
          fontSize = 13.sp,
          color = CyberAmber,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
      }

      OutlinedTextField(
        value = senderBinanceId,
        onValueChange = {
          senderBinanceId = it
          localFormError = null
        },
        label = { Text("Your Binance ID") },
        placeholder = { Text("e.g. 123456789") },
        singleLine = true,
        colors = cyberOutlinedTextFieldColors(focusedBorderColor = CyberAmber),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("payment_binance_id_input"),
      )

      ShimmerSmallButton(
        onClick = {
          runCatching {
            photoPickerLauncher.launch(
              PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
          }.onFailure {
            runCatching { fallbackContentPickerLauncher.launch("image/*") }
          }
        },
        enabled = !isBusy && !isCompressingImage,
        borderTint = CyberAmber.copy(alpha = 0.75f),
        shape = RoundedCornerShape(14.dp),
        minHeight = 50.dp,
        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("pick_binance_screenshot_button"),
      ) {
        if (isCompressingImage) {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            color = CyberAmber,
            strokeWidth = 2.dp,
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text("Compressing Screenshot...", color = CyberTextPrimary, fontWeight = FontWeight.Bold)
        } else {
          Icon(
            imageVector = Icons.Filled.Image,
            contentDescription = "Select Payment Screenshot",
            tint = CyberAmber,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text =
              if (screenshotPreview == null) {
                "Select Payment Screenshot"
              } else {
                "Change Payment Screenshot"
              },
            color = CyberTextPrimary,
            fontWeight = FontWeight.Bold,
          )
        }
      }

      val preview = screenshotPreview
      if (preview != null) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = CyberFieldBg.copy(alpha = 0.90f),
          border = BorderStroke(1.dp, CyberEmerald.copy(alpha = 0.55f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Screenshot Attached ($screenshotSizeKb KB)",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                color = CyberEmerald,
                fontWeight = FontWeight.Bold,
              )
              ShimmerSmallButton(
                onClick = {
                  screenshotBase64 = ""
                  screenshotPreview = null
                  screenshotSizeKb = 0
                },
                borderTint = CyberRose.copy(alpha = 0.65f),
                minHeight = 32.dp,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
              ) {
                Text("Remove", fontSize = 11.sp, color = CyberRose, fontWeight = FontWeight.Bold)
              }
            }
            Image(
              bitmap = preview,
              contentDescription = "Selected Binance payment screenshot preview",
              contentScale = ContentScale.Fit,
              modifier =
                Modifier.fillMaxWidth()
                  .height(170.dp)
                  .clip(RoundedCornerShape(10.dp)),
            )
          }
        }
      }
    } else {
      // Personal Payment Numbers with Copy
      PaymentNumberRow(
        label = "Nagad (Personal)",
        number = nagadNumber,
        accent = CyberAmber,
        onCopy = { onCopyNumber("Nagad", nagadNumber) },
      )
      PaymentNumberRow(
        label = "bKash (Personal)",
        number = bkashNumber,
        accent = CyberRose,
        onCopy = { onCopyNumber("bKash", bkashNumber) },
      )

      Surface(
        shape = RoundedCornerShape(12.dp),
        color = CyberAmber.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, CyberAmber.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = "Send Money করুন (Cash Out নয়)",
          fontWeight = FontWeight.Bold,
          color = CyberAmber,
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
      }

      OutlinedTextField(
        value = senderNumber,
        onValueChange = { input ->
          senderNumber = input.filter { it.isDigit() }.take(11)
          localFormError = null
        },
        label = { Text("Your Payment Number (01XXXXXXXXX)") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        colors = cyberOutlinedTextFieldColors(),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("payment_sender_input"),
      )

      OutlinedTextField(
        value = trxId,
        onValueChange = {
          trxId = it
          localFormError = null
        },
        label = { Text("Transaction ID (TrxID)") },
        singleLine = true,
        colors = cyberOutlinedTextFieldColors(),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("payment_trx_input"),
      )
    }

    if (!localFormError.isNullOrBlank()) {
      Text(
        text = localFormError.orEmpty(),
        color = CyberRose,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      ShimmerSmallButton(
        onClick = onCancel,
        shape = RoundedCornerShape(14.dp),
        minHeight = 50.dp,
        gradientColors = listOf(CyberCardSurface, CyberFieldBg),
        borderTint = CyberSurfaceBorder.copy(alpha = 0.7f),
        modifier = Modifier.weight(1f).height(50.dp),
      ) {
        Text("Cancel", color = CyberTextSecondary, fontWeight = FontWeight.SemiBold)
      }
      ShimmerGradientButton(
        onClick = {
          if (selectedMethod == PaymentMethod.BINANCE) {
            val cleanId = senderBinanceId.trim()
            if (cleanId.length < 2) {
              localFormError = "Please enter your Binance ID."
              return@ShimmerGradientButton
            }
            if (screenshotBase64.isBlank()) {
              localFormError = "Please upload your payment screenshot."
              return@ShimmerGradientButton
            }
            onSubmit(PaymentMethod.BINANCE, "", "", cleanId, screenshotBase64)
          } else {
            onSubmit(selectedMethod, senderNumber, trxId, "", "")
          }
        },
        enabled = !isBusy && !isCompressingImage,
        shape = RoundedCornerShape(14.dp),
        minHeight = 50.dp,
        modifier = Modifier.weight(1.5f).height(50.dp).testTag("submit_payment_button"),
      ) {
        Text("Submit Payment", fontWeight = FontWeight.Bold, color = CyberTextPrimary)
      }
    }
  }
}

private data class CompressedScreenshotResult(
  val base64: String,
  val preview: ImageBitmap,
  val sizeKb: Int,
)

private fun compressScreenshotToBase64(context: Context, uri: Uri): CompressedScreenshotResult? {
  var tempFile: File? = null
  return try {
    tempFile = File.createTempFile("binance_ss_", ".img", context.cacheDir)
    val copied = copyUriToTempFile(context, uri, tempFile)
    if (!copied || tempFile.length() <= 0L) {
      return null
    }

    val decoded = decodeBitmapFromFile(tempFile, maxDim = 960) ?: return null
    val rgbBitmap = ensureSoftwareRgbBitmap(decoded)

    var workBitmap = rgbBitmap
    var jpegBytes = ByteArray(0)
    val scaleSteps = listOf(1.0f, 0.78f, 0.60f, 0.45f)
    val qualities = listOf(78, 65, 50, 38, 28)

    for (scale in scaleSteps) {
      val candidate =
        if (scale >= 0.99f) {
          workBitmap
        } else {
          val tw = (rgbBitmap.width * scale).toInt().coerceAtLeast(1)
          val th = (rgbBitmap.height * scale).toInt().coerceAtLeast(1)
          Bitmap.createScaledBitmap(rgbBitmap, tw, th, true)
        }
      for (q in qualities) {
        val baos = ByteArrayOutputStream()
        if (candidate.compress(Bitmap.CompressFormat.JPEG, q, baos)) {
          jpegBytes = baos.toByteArray()
          if (jpegBytes.size in 1..120_000) {
            workBitmap = candidate
            break
          }
        }
      }
      if (jpegBytes.size in 1..120_000) {
        if (workBitmap !== rgbBitmap) {
          rgbBitmap.recycle()
        }
        break
      }
      if (candidate !== rgbBitmap && candidate !== workBitmap) {
        candidate.recycle()
      }
    }

    if (jpegBytes.isEmpty()) return null
    val base64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
    val preview = workBitmap.asImageBitmap()
    val sizeKb = ((jpegBytes.size + 1023) / 1024).coerceAtLeast(1)
    CompressedScreenshotResult(base64 = base64, preview = preview, sizeKb = sizeKb)
  } catch (_: Throwable) {
    null
  } finally {
    runCatching { tempFile?.delete() }
  }
}

private fun copyUriToTempFile(context: Context, uri: Uri, dest: File): Boolean {
  val resolver = context.contentResolver

  fun copyStream(stream: InputStream): Boolean {
    dest.outputStream().use { out ->
      val buf = ByteArray(16 * 1024)
      var total = 0L
      while (true) {
        val n = stream.read(buf)
        if (n == -1) break
        if (n > 0) {
          out.write(buf, 0, n)
          total += n
        }
      }
      out.flush()
      return total > 0L
    }
  }

  runCatching {
    resolver.openInputStream(uri)?.use { input ->
      if (copyStream(input)) return true
    }
  }

  runCatching {
    resolver.openTypedAssetFileDescriptor(uri, "image/*", null)?.use { afd ->
      afd.createInputStream().use { input ->
        if (copyStream(input)) return true
      }
    }
  }

  runCatching {
    resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
      afd.createInputStream().use { input ->
        if (copyStream(input)) return true
      }
    }
  }

  runCatching {
    resolver.openFileDescriptor(uri, "r")?.use { pfd ->
      FileInputStream(pfd.fileDescriptor).use { input ->
        if (copyStream(input)) return true
      }
    }
  }

  if (uri.scheme.equals("file", ignoreCase = true)) {
    val path = uri.path
    if (!path.isNullOrBlank()) {
      runCatching {
        File(path).inputStream().use { input ->
          if (copyStream(input)) return true
        }
      }
    }
  }

  return false
}

private fun decodeBitmapFromFile(file: File, maxDim: Int): Bitmap? {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    val decodedByImageDecoder =
      runCatching {
        val source = ImageDecoder.createSource(file)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
          decoder.isMutableRequired = false
          val w = info.size.width
          val h = info.size.height
          if (w > 0 && h > 0 && (w > maxDim || h > maxDim)) {
            val ratio = minOf(maxDim.toFloat() / w.toFloat(), maxDim.toFloat() / h.toFloat())
            decoder.setTargetSize(
              (w * ratio).toInt().coerceAtLeast(1),
              (h * ratio).toInt().coerceAtLeast(1),
            )
          }
        }
      }.getOrNull()
    if (decodedByImageDecoder != null) return decodedByImageDecoder
  }

  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(file.absolutePath, bounds)
  if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
    val streamBmp =
      runCatching {
        file.inputStream().buffered().use { BitmapFactory.decodeStream(it) }
      }.getOrNull() ?: return null
    return scaleDownIfNeeded(streamBmp, maxDim)
  }

  var sampleSize = 1
  while ((bounds.outWidth / sampleSize) > maxDim * 2 || (bounds.outHeight / sampleSize) > maxDim * 2) {
    sampleSize *= 2
  }
  val opts = BitmapFactory.Options().apply {
    inSampleSize = sampleSize
    inPreferredConfig = Bitmap.Config.ARGB_8888
  }
  val decoded =
    BitmapFactory.decodeFile(file.absolutePath, opts)
      ?: file.inputStream().buffered().use { BitmapFactory.decodeStream(it, null, opts) }
      ?: return null
  return scaleDownIfNeeded(decoded, maxDim)
}

private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
  val w = bitmap.width
  val h = bitmap.height
  if (w <= maxDim && h <= maxDim) return bitmap
  val ratio = minOf(maxDim.toFloat() / w.toFloat(), maxDim.toFloat() / h.toFloat())
  val targetW = (w * ratio).toInt().coerceAtLeast(1)
  val targetH = (h * ratio).toInt().coerceAtLeast(1)
  return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true).also {
    if (it !== bitmap) bitmap.recycle()
  }
}

private fun ensureSoftwareRgbBitmap(bitmap: Bitmap): Bitmap {
  val needsFlatten =
    bitmap.hasAlpha() ||
      (bitmap.config != Bitmap.Config.ARGB_8888 && bitmap.config != Bitmap.Config.RGB_565)
  if (!needsFlatten) return bitmap
  val out = Bitmap.createBitmap(bitmap.width.coerceAtLeast(1), bitmap.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
  val canvas = Canvas(out)
  canvas.drawColor(android.graphics.Color.WHITE)
  canvas.drawBitmap(bitmap, 0f, 0f, null)
  bitmap.recycle()
  return out
}

@Composable
private fun PaymentNumberRow(
  label: String,
  number: String,
  accent: Color,
  copyButtonLabel: String = "Copy",
  onCopy: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = CyberFieldBg.copy(alpha = 0.90f),
    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = accent)
        Text(
          text = number,
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 15.sp,
          color = CyberTextPrimary,
        )
      }
      ShimmerSmallButton(
        onClick = onCopy,
        borderTint = accent.copy(alpha = 0.7f),
        shape = RoundedCornerShape(10.dp),
        minHeight = 38.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        modifier = Modifier.minimumInteractiveComponentSize(),
      ) {
        Icon(
          imageVector = Icons.Filled.ContentCopy,
          contentDescription = "Copy $label",
          tint = accent,
          modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(copyButtonLabel, color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
      }
    }
  }
}
