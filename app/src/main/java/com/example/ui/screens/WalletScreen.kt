package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.PaymentMethod
import com.example.model.ReferralCommissionRecord
import com.example.model.WalletDepositRecord
import com.example.model.WalletUiState
import com.example.model.WithdrawalRequestRecord
import com.example.ui.components.CyberGlassCard
import com.example.ui.components.ShimmerChipButton
import com.example.ui.components.ShimmerGradientButton
import com.example.ui.components.ShimmerSmallButton
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberCardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberLavenderBorder
import com.example.ui.theme.CyberPrimary
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.google.firebase.Timestamp
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletScreen(
  state: WalletUiState,
  onSubmitDeposit: (
    method: PaymentMethod,
    amountText: String,
    senderNumber: String,
    trxId: String,
    senderBinanceId: String,
    screenshotBase64: String,
    onSuccess: () -> Unit,
  ) -> Unit,
  onSubmitWithdrawal: (
    method: PaymentMethod,
    receiverAccount: String,
    amountText: String,
    note: String,
    onSuccess: () -> Unit,
  ) -> Unit,
  onConsumeSnackbar: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }
  var showDepositSheet by remember { mutableStateOf(false) }
  var showWithdrawSheet by remember { mutableStateOf(false) }
  var selectedHistoryTab by remember { mutableIntStateOf(0) } // 0=Deposits, 1=Withdrawals, 2=Commissions

  LaunchedEffect(state.snackbarMessage) {
    val msg = state.snackbarMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    onConsumeSnackbar()
  }

  Box(modifier = modifier.fillMaxSize()) {
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item(key = "wallet_header") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column {
            Text(
              text = "Wallet & Refer",
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.ExtraBold,
              color = CyberTextPrimary,
            )
            Text(
              text = "Deposits, payouts & live referral earnings",
              fontSize = 12.sp,
              color = CyberTextSecondary,
            )
          }
          Surface(
            shape = CircleShape,
            color = CyberPrimary.copy(alpha = 0.25f),
            border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.55f)),
            modifier = Modifier.size(44.dp),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                imageVector = Icons.Filled.AccountBalanceWallet,
                contentDescription = "Wallet",
                tint = CyberAccent,
                modifier = Modifier.size(22.dp),
              )
            }
          }
        }
      }

      item(key = "wallet_hero_card") {
        WalletHeroCard(
          state = state,
          onDepositClick = { showDepositSheet = true },
          onWithdrawClick = { showWithdrawSheet = true },
        )
      }

      item(key = "referral_code_card") {
        ReferralCodeCard(
          referralCode = state.referralCode,
          commissionPercent = state.referralSettings.commissionPercent,
          onCopyCode = {
            if (state.referralCode.isNotBlank()) {
              copyToClipboard(context, "Referral Code", state.referralCode)
            }
          },
        )
      }

      item(key = "history_tab_bar") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val tabs = listOf("Deposits (${state.deposits.size})", "Withdraws (${state.withdrawals.size})", "Comm. (${state.commissions.size})")
          tabs.forEachIndexed { idx, title ->
            val selected = selectedHistoryTab == idx
            ShimmerChipButton(
              selected = selected,
              onClick = { selectedHistoryTab = idx },
              shape = RoundedCornerShape(12.dp),
              minHeight = 44.dp,
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
              modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("wallet_history_tab_$idx"),
            ) {
              Text(
                text = title,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) CyberTextPrimary else CyberTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }

      when (selectedHistoryTab) {
        0 -> {
          if (state.deposits.isEmpty()) {
            item(key = "empty_deposits") {
              EmptyHistoryCard(
                title = "No deposits yet",
                subtitle = "Tap Deposit to add funds via Nagad, bKash, or Binance Pay.",
              )
            }
          } else {
            items(state.deposits, key = { "dep_${it.id}" }) { dep ->
              DepositHistoryItem(record = dep)
            }
          }
        }
        1 -> {
          if (state.withdrawals.isEmpty()) {
            item(key = "empty_withdrawals") {
              EmptyHistoryCard(
                title = "No withdrawal requests yet",
                subtitle = "Withdraw anytime once your available balance reaches ৳${formatMoney(state.referralSettings.minWithdrawBdt)}.",
              )
            }
          } else {
            items(state.withdrawals, key = { "wd_${it.id}" }) { wd ->
              WithdrawalHistoryItem(record = wd)
            }
          }
        }
        else -> {
          if (state.commissions.isEmpty()) {
            item(key = "empty_commissions") {
              EmptyHistoryCard(
                title = "No referral commissions yet",
                subtitle = "Share your referral code to earn ${formatPercent(state.referralSettings.commissionPercent)}% on every friend's purchase or renewal!",
              )
            }
          } else {
            items(state.commissions, key = { "com_${it.id}" }) { com ->
              CommissionHistoryItem(record = com)
            }
          }
        }
      }

      item(key = "bottom_spacer") {
        Spacer(modifier = Modifier.height(16.dp))
      }
    }

    SnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
    )
  }

  if (showDepositSheet) {
    DepositBottomSheet(
      state = state,
      onDismiss = { showDepositSheet = false },
      onSubmit = { method, amount, sender, trx, binanceId, screenshot ->
        onSubmitDeposit(method, amount, sender, trx, binanceId, screenshot) {
          showDepositSheet = false
        }
      },
    )
  }

  if (showWithdrawSheet) {
    WithdrawBottomSheet(
      state = state,
      onDismiss = { showWithdrawSheet = false },
      onSubmit = { method, account, amount, note ->
        onSubmitWithdrawal(method, account, amount, note) {
          showWithdrawSheet = false
        }
      },
    )
  }
}

@Composable
private fun WalletHeroCard(
  state: WalletUiState,
  onDepositClick: () -> Unit,
  onWithdrawClick: () -> Unit,
) {
  CyberGlassCard(borderColor = CyberAccent) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "TOTAL WALLET BALANCE",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = CyberTextSecondary,
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = "৳ ${formatMoney(state.walletBalanceBdt)}",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 30.sp,
            fontWeight = FontWeight.ExtraBold,
            color = CyberTextPrimary,
          )
          Text(
            text = "≈ $${String.format(Locale.US, "%.2f", state.walletBalanceUsd)} USD · Avail: ৳${formatMoney(state.availableWalletBalanceBdt)}",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            color = CyberCyan,
          )
        }
        if (state.isLoading) {
          CircularProgressIndicator(
            color = CyberAccent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(22.dp),
          )
        }
      }

      if (state.pendingWithdrawTotalBdt > 0.0) {
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = CyberAmber.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, CyberAmber.copy(alpha = 0.45f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Info,
              contentDescription = "Pending withdrawal",
              tint = CyberAmber,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = "Pending withdrawal hold: ৳${formatMoney(state.pendingWithdrawTotalBdt)} (deducted after admin payout)",
              fontSize = 11.sp,
              color = CyberAmber,
              fontWeight = FontWeight.Medium,
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        StatPillBox(
          icon = Icons.Filled.Group,
          iconTint = CyberCyan,
          label = "Total Referrals",
          value = state.totalReferralsCount.toString(),
          modifier = Modifier.weight(1f),
        )
        StatPillBox(
          icon = Icons.Filled.TrendingUp,
          iconTint = CyberEmerald,
          label = "Ref Earnings",
          value = "৳${formatMoney(state.totalReferralEarningsBdt)}",
          modifier = Modifier.weight(1f),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        ShimmerGradientButton(
          onClick = onDepositClick,
          shape = RoundedCornerShape(14.dp),
          minHeight = 50.dp,
          modifier = Modifier.weight(1f).testTag("wallet_deposit_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.ArrowDownward,
            contentDescription = "Deposit",
            tint = CyberTextPrimary,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Deposit", color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        ShimmerSmallButton(
          onClick = onWithdrawClick,
          shape = RoundedCornerShape(14.dp),
          borderTint = CyberEmerald.copy(alpha = 0.75f),
          minHeight = 50.dp,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier.weight(1f).testTag("wallet_withdraw_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.ArrowUpward,
            contentDescription = "Withdraw",
            tint = CyberEmerald,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Withdraw", color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
      }
    }
  }
}

@Composable
private fun StatPillBox(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  iconTint: Color,
  label: String,
  value: String,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = CyberFieldBg.copy(alpha = 0.9f),
    border = BorderStroke(1.dp, CyberSurfaceBorder.copy(alpha = 0.55f)),
    modifier = modifier,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = iconTint,
        modifier = Modifier.size(18.dp),
      )
      Column {
        Text(text = label, fontSize = 10.sp, color = CyberTextMuted, maxLines = 1)
        Text(
          text = value,
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 14.sp,
          color = CyberTextPrimary,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
private fun ReferralCodeCard(
  referralCode: String,
  commissionPercent: Double,
  onCopyCode: () -> Unit,
) {
  CyberGlassCard(borderColor = CyberEmerald.copy(alpha = 0.7f)) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Filled.CardGiftcard,
          contentDescription = "Referral Program",
          tint = CyberEmerald,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "MY REFERRAL CODE",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
          color = CyberEmerald,
        )
      }

      Text(
        text = "Earn ${formatPercent(commissionPercent)}% every time your referred friends buy or renew a package!",
        fontSize = 13.sp,
        color = CyberTextPrimary,
        fontWeight = FontWeight.Medium,
      )

      Surface(
        shape = RoundedCornerShape(14.dp),
        color = CyberFieldBg,
        border = BorderStroke(1.dp, CyberEmerald.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = referralCode.ifBlank { "Generating..." },
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold,
            color = CyberTextPrimary,
            letterSpacing = 1.5.sp,
          )
          ShimmerSmallButton(
            onClick = onCopyCode,
            borderTint = CyberEmerald.copy(alpha = 0.8f),
            minHeight = 44.dp,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.minimumInteractiveComponentSize().testTag("copy_referral_code_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.ContentCopy,
              contentDescription = "Copy referral code",
              tint = CyberEmerald,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Copy", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
          }
        }
      }
    }
  }
}

@Composable
private fun EmptyHistoryCard(
  title: String,
  subtitle: String,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = CyberCardSurface.copy(alpha = 0.72f),
    border = BorderStroke(1.dp, CyberSurfaceBorder.copy(alpha = 0.45f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(20.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Filled.History,
        contentDescription = null,
        tint = CyberTextMuted,
        modifier = Modifier.size(28.dp),
      )
      Text(title, color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
      Text(subtitle, color = CyberTextMuted, fontSize = 12.sp)
    }
  }
}

@Composable
private fun DepositHistoryItem(record: WalletDepositRecord) {
  val statusColor = statusBadgeColor(record.status)
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = CyberCardSurface.copy(alpha = 0.9f),
    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "+ ৳${formatMoney(record.amountBdt)} · ${record.paymentMethod}",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 14.sp,
          color = CyberTextPrimary,
        )
        StatusChip(status = record.status, color = statusColor)
      }
      val refDetail =
        if (record.paymentMethod.equals("Binance", ignoreCase = true)) {
          "Pay ID: ${record.senderBinanceId.ifBlank { "-" }}"
        } else {
          "From: ${record.senderNumber.ifBlank { "-" }} · TrxID: ${record.trxId.ifBlank { "-" }}"
        }
      Text(refDetail, fontSize = 11.sp, color = CyberTextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(formatTimestamp(record.createdAt), fontSize = 10.sp, color = CyberTextMuted)
        if (!record.rejectReason.isNullOrBlank()) {
          Text("Note: ${record.rejectReason}", fontSize = 10.sp, color = CyberRose, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Composable
private fun WithdrawalHistoryItem(record: WithdrawalRequestRecord) {
  val statusColor = statusBadgeColor(record.status)
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = CyberCardSurface.copy(alpha = 0.9f),
    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "- ৳${formatMoney(record.amountBdt)} · ${record.method}",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 14.sp,
          color = CyberTextPrimary,
        )
        StatusChip(status = record.status, color = statusColor)
      }
      Text(
        text = "To: ${record.receiverAccount}",
        fontSize = 11.sp,
        color = CyberTextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(formatTimestamp(record.createdAt), fontSize = 10.sp, color = CyberTextMuted)
        if (!record.rejectReason.isNullOrBlank()) {
          Text("Reason: ${record.rejectReason}", fontSize = 10.sp, color = CyberRose, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Composable
private fun CommissionHistoryItem(record: ReferralCommissionRecord) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = CyberCardSurface.copy(alpha = 0.9f),
    border = BorderStroke(1.dp, CyberEmerald.copy(alpha = 0.35f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "+ ৳${formatMoney(record.amountBdt)}",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.ExtraBold,
          fontSize = 15.sp,
          color = CyberEmerald,
        )
        StatusChip(status = "${formatPercent(record.commissionPercent)}% bonus", color = CyberEmerald)
      }
      Text(
        text = "From: ${record.referredEmail.ifBlank { record.referredUid.take(8) }} · Plan: ${record.sourcePackage.ifBlank { "-" }}",
        fontSize = 11.sp,
        color = CyberTextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(formatTimestamp(record.createdAt), fontSize = 10.sp, color = CyberTextMuted)
    }
  }
}

@Composable
private fun StatusChip(status: String, color: Color) {
  Surface(
    shape = RoundedCornerShape(50),
    color = color.copy(alpha = 0.16f),
    border = BorderStroke(1.dp, color.copy(alpha = 0.55f)),
  ) {
    Text(
      text = status.replaceFirstChar { it.uppercase() },
      color = color,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 10.sp,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DepositBottomSheet(
  state: WalletUiState,
  onDismiss: () -> Unit,
  onSubmit: (
    method: PaymentMethod,
    amountText: String,
    senderNumber: String,
    trxId: String,
    senderBinanceId: String,
    screenshotBase64: String,
  ) -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  var selectedMethod by remember { mutableStateOf(PaymentMethod.NAGAD) }
  var amountText by remember { mutableStateOf("100") }
  var senderNumber by remember { mutableStateOf("") }
  var trxId by remember { mutableStateOf("") }
  var senderBinanceId by remember { mutableStateOf("") }
  var screenshotBase64 by remember { mutableStateOf("") }
  var screenshotBitmap by remember { mutableStateOf<Bitmap?>(null) }
  var compressingImage by remember { mutableStateOf(false) }

  val photoPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
      if (uri == null) return@rememberLauncherForActivityResult
      compressingImage = true
      scope.launch {
        val result = compressWalletScreenshot(context, uri)
        compressingImage = false
        if (result != null) {
          screenshotBase64 = result.first
          screenshotBitmap = result.second
        } else {
          Toast.makeText(context, "Could not compress screenshot under 150KB.", Toast.LENGTH_SHORT).show()
        }
      }
    }

  val targetNumber =
    when (selectedMethod) {
      PaymentMethod.NAGAD -> state.paymentMethods.nagadNumber
      PaymentMethod.BKASH -> state.paymentMethods.bkashNumber
      PaymentMethod.BINANCE -> state.paymentMethods.binancePayId
    }
  val targetLabel =
    when (selectedMethod) {
      PaymentMethod.NAGAD -> "Nagad Personal Number"
      PaymentMethod.BKASH -> "bKash Personal Number"
      PaymentMethod.BINANCE -> "Binance Pay ID"
    }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = CyberSurfaceElevated,
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .imePadding()
          .padding(horizontal = 20.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(Icons.Filled.AddCircleOutline, contentDescription = null, tint = CyberAccent)
        Text("Deposit to Wallet", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        PaymentMethod.entries.forEach { method ->
          val selected = selectedMethod == method
          ShimmerChipButton(
            selected = selected,
            onClick = { selectedMethod = method },
            shape = RoundedCornerShape(12.dp),
            minHeight = 46.dp,
            modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("deposit_method_${method.name.lowercase()}"),
          ) {
            Text(
              text = method.label,
              fontSize = 12.sp,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              color = if (selected) CyberTextPrimary else CyberTextSecondary,
            )
          }
        }
      }

      Surface(
        shape = RoundedCornerShape(14.dp),
        color = CyberFieldBg,
        border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(targetLabel, fontSize = 10.sp, color = CyberTextMuted)
            Text(
              text = targetNumber,
              fontFamily = JetBrainsMonoFontFamily,
              fontWeight = FontWeight.ExtraBold,
              fontSize = 16.sp,
              color = CyberCyan,
            )
          }
          IconButton(
            onClick = { copyToClipboard(context, targetLabel, targetNumber) },
            modifier = Modifier.minimumInteractiveComponentSize().testTag("copy_deposit_target_button"),
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy $targetLabel", tint = CyberCyan)
          }
        }
      }

      OutlinedTextField(
        value = amountText,
        onValueChange = { amountText = it.filter { ch -> ch.isDigit() || ch == '.' } },
        label = { Text("Amount (BDT, min 20 TK)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        colors = cyberTextFieldColors(),
        modifier = Modifier.fillMaxWidth().testTag("deposit_amount_input"),
      )

      AnimatedContent(
        targetState = selectedMethod == PaymentMethod.BINANCE,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
        label = "depositMethodFields",
      ) { isBinance ->
        if (isBinance) {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val usdPreview =
              (amountText.toDoubleOrNull() ?: 0.0) /
                (state.paymentMethods.bdtPerUsd.takeIf { it > 0.0 } ?: 125.0)
            Text(
              text = "Send ≈ $${String.format(Locale.US, "%.2f", usdPreview)} USDT to Binance Pay ID above.",
              fontSize = 12.sp,
              color = CyberCyan,
              fontWeight = FontWeight.Medium,
            )
            OutlinedTextField(
              value = senderBinanceId,
              onValueChange = { senderBinanceId = it },
              label = { Text("Your Binance Pay ID / Email") },
              singleLine = true,
              colors = cyberTextFieldColors(),
              modifier = Modifier.fillMaxWidth().testTag("deposit_binance_sender_input"),
            )
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = CyberFieldBg,
              border = BorderStroke(1.dp, if (screenshotBase64.isNotBlank()) CyberEmerald else CyberSurfaceBorder),
              modifier =
                Modifier.fillMaxWidth()
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(14.dp))
                  .clickable {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                  }
                  .testTag("deposit_pick_screenshot_button"),
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                if (compressingImage) {
                  CircularProgressIndicator(color = CyberAccent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                  Text("Compressing screenshot...", fontSize = 12.sp, color = CyberTextSecondary)
                } else if (screenshotBitmap != null) {
                  Image(
                    bitmap = screenshotBitmap!!.asImageBitmap(),
                    contentDescription = "Selected payment screenshot",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(10.dp)),
                  )
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = CyberEmerald, modifier = Modifier.size(16.dp))
                    Text("Screenshot attached (tap to change)", fontSize = 12.sp, color = CyberEmerald, fontWeight = FontWeight.SemiBold)
                  }
                } else {
                  Icon(Icons.Filled.Image, contentDescription = "Pick Screenshot", tint = CyberAccent, modifier = Modifier.size(26.dp))
                  Text("Attach Payment Screenshot (< 150KB)", fontSize = 13.sp, color = CyberTextPrimary, fontWeight = FontWeight.Medium)
                  Text("Uses Android Photo Picker (no storage permission)", fontSize = 10.sp, color = CyberTextMuted)
                }
              }
            }
          }
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
              value = senderNumber,
              onValueChange = { senderNumber = it },
              label = { Text("Sender ${selectedMethod.label} Number") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
              singleLine = true,
              colors = cyberTextFieldColors(),
              modifier = Modifier.fillMaxWidth().testTag("deposit_sender_number_input"),
            )
            OutlinedTextField(
              value = trxId,
              onValueChange = { trxId = it.uppercase(Locale.US) },
              label = { Text("Transaction ID (TrxID)") },
              singleLine = true,
              colors = cyberTextFieldColors(),
              modifier = Modifier.fillMaxWidth().testTag("deposit_trx_id_input"),
            )
          }
        }
      }

      ShimmerGradientButton(
        onClick = {
          onSubmit(selectedMethod, amountText, senderNumber, trxId, senderBinanceId, screenshotBase64)
        },
        enabled = !state.isSubmitting && !compressingImage,
        shape = RoundedCornerShape(14.dp),
        minHeight = 52.dp,
        modifier = Modifier.fillMaxWidth().testTag("deposit_submit_button"),
      ) {
        if (state.isSubmitting) {
          CircularProgressIndicator(color = CyberTextPrimary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        } else {
          Text("Submit Deposit Request", color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
      }

      Spacer(modifier = Modifier.height(10.dp))
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WithdrawBottomSheet(
  state: WalletUiState,
  onDismiss: () -> Unit,
  onSubmit: (
    method: PaymentMethod,
    receiverAccount: String,
    amountText: String,
    note: String,
  ) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var selectedMethod by remember { mutableStateOf(PaymentMethod.BKASH) }
  var receiverAccount by remember { mutableStateOf("") }
  var amountText by remember { mutableStateOf("") }
  var note by remember { mutableStateOf("") }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = CyberSurfaceElevated,
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .imePadding()
          .padding(horizontal = 20.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(Icons.Filled.ArrowUpward, contentDescription = null, tint = CyberEmerald)
        Text("Withdraw Funds", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
      }

      Surface(
        shape = RoundedCornerShape(12.dp),
        color = CyberFieldBg,
        border = BorderStroke(1.dp, CyberEmerald.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(12.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column {
            Text("Available to withdraw", fontSize = 10.sp, color = CyberTextMuted)
            Text(
              text = "৳ ${formatMoney(state.availableWalletBalanceBdt)}",
              fontFamily = JetBrainsMonoFontFamily,
              fontWeight = FontWeight.ExtraBold,
              fontSize = 18.sp,
              color = CyberEmerald,
            )
          }
          Text(
            text = "Min: ৳${formatMoney(state.referralSettings.minWithdrawBdt)}",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            color = CyberTextSecondary,
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        listOf(PaymentMethod.BKASH, PaymentMethod.NAGAD, PaymentMethod.BINANCE).forEach { method ->
          val selected = selectedMethod == method
          ShimmerChipButton(
            selected = selected,
            onClick = { selectedMethod = method },
            shape = RoundedCornerShape(12.dp),
            minHeight = 46.dp,
            modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("withdraw_method_${method.name.lowercase()}"),
          ) {
            Text(
              text = method.label,
              fontSize = 12.sp,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              color = if (selected) CyberTextPrimary else CyberTextSecondary,
            )
          }
        }
      }

      OutlinedTextField(
        value = receiverAccount,
        onValueChange = { receiverAccount = it },
        label = {
          Text(
            if (selectedMethod == PaymentMethod.BINANCE) "Your Binance Pay ID / Email"
            else "Receiver ${selectedMethod.label} Number",
          )
        },
        singleLine = true,
        colors = cyberTextFieldColors(),
        modifier = Modifier.fillMaxWidth().testTag("withdraw_account_input"),
      )

      OutlinedTextField(
        value = amountText,
        onValueChange = { amountText = it.filter { ch -> ch.isDigit() || ch == '.' } },
        label = { Text("Amount (BDT)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        colors = cyberTextFieldColors(),
        modifier = Modifier.fillMaxWidth().testTag("withdraw_amount_input"),
      )

      OutlinedTextField(
        value = note,
        onValueChange = { note = it },
        label = { Text("Note (Optional)") },
        singleLine = true,
        colors = cyberTextFieldColors(),
        modifier = Modifier.fillMaxWidth().testTag("withdraw_note_input"),
      )

      Text(
        text = "Your wallet balance is safely deducted by admin once payout is processed.",
        fontSize = 11.sp,
        color = CyberTextMuted,
      )

      ShimmerGradientButton(
        onClick = { onSubmit(selectedMethod, receiverAccount, amountText, note) },
        enabled = !state.isSubmitting,
        shape = RoundedCornerShape(14.dp),
        minHeight = 52.dp,
        modifier = Modifier.fillMaxWidth().testTag("withdraw_submit_button"),
      ) {
        if (state.isSubmitting) {
          CircularProgressIndicator(color = CyberTextPrimary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        } else {
          Text("Request Withdrawal", color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
      }

      Spacer(modifier = Modifier.height(10.dp))
    }
  }
}

@Composable
private fun cyberTextFieldColors() =
  OutlinedTextFieldDefaults.colors(
    focusedBorderColor = CyberAccent,
    unfocusedBorderColor = CyberSurfaceBorder,
    focusedTextColor = CyberTextPrimary,
    unfocusedTextColor = CyberTextPrimary,
    focusedLabelColor = CyberAccent,
    unfocusedLabelColor = CyberTextSecondary,
    focusedContainerColor = CyberFieldBg,
    unfocusedContainerColor = CyberFieldBg,
    cursorColor = CyberAccent,
  )

private fun statusBadgeColor(status: String): Color =
  when (status.trim().lowercase(Locale.US)) {
    "approved", "paid", "completed", "done" -> CyberEmerald
    "rejected", "declined", "failed" -> CyberRose
    else -> CyberAmber
  }

private fun formatMoney(value: Double): String {
  val rounded = (value * 100.0).roundToInt() / 100.0
  return if (rounded % 1.0 == 0.0) {
    String.format(Locale.US, "%.0f", rounded)
  } else {
    String.format(Locale.US, "%.2f", rounded)
  }
}

private fun formatPercent(value: Double): String {
  return if (value % 1.0 == 0.0) {
    value.toInt().toString()
  } else {
    String.format(Locale.US, "%.1f", value)
  }
}

private fun formatTimestamp(ts: Timestamp?): String {
  val date = ts?.toDate() ?: return "Just now"
  return SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(date)
}

private fun copyToClipboard(context: Context, label: String, text: String) {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
  cm.setPrimaryClip(ClipData.newPlainText(label, text))
  Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}

private suspend fun compressWalletScreenshot(
  context: Context,
  uri: Uri,
): Pair<String, Bitmap>? =
  withContext(Dispatchers.IO) {
    runCatching {
      val bytes =
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
      val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
      val maxDim = 800
      val scale =
        if (decoded.width > maxDim || decoded.height > maxDim) {
          maxDim.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
        } else {
          1f
        }
      val scaled =
        if (scale < 1f) {
          Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).roundToInt().coerceAtLeast(1),
            (decoded.height * scale).roundToInt().coerceAtLeast(1),
            true,
          )
        } else {
          decoded
        }
      var quality = 65
      var compressed: ByteArray
      val out = ByteArrayOutputStream()
      do {
        out.reset()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        compressed = out.toByteArray()
        quality -= 10
      } while (compressed.size > 145_000 && quality >= 25)
      if (compressed.size > 150_000) return@runCatching null
      val base64 = Base64.encodeToString(compressed, Base64.NO_WRAP)
      base64 to scaled
    }.getOrNull()
  }
