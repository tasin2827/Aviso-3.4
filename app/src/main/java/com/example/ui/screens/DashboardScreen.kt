package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.automation.AutomationEngine
import com.example.model.AutomationTaskMode
import com.example.model.AutomationUiState
import com.example.model.DurationPreset
import com.example.model.EngineStatus
import com.example.ui.components.CyberAnimatedProgressBar
import com.example.ui.components.CyberGlassCard
import com.example.ui.components.EngineStatusPill
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.ShimmerChipButton
import com.example.ui.components.ShimmerSmallButton
import com.example.ui.components.StartOrHoldStopButton
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberBg
import com.example.ui.theme.CyberCardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberMagentaGlow
import com.example.ui.theme.CyberPrimary
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.CyberVioletBright
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

@Composable
fun DashboardScreen(
  state: AutomationUiState,
  onSelectDuration: (DurationPreset, Int, Int) -> Unit,
  onSelectTaskMode: (AutomationTaskMode) -> Unit,
  onToggleSurf: (Boolean) -> Unit,
  onGoToCaptchaTab: () -> Unit,
  onSilenceCaptcha: () -> Unit,
  onResumeFromCaptcha: () -> Unit,
  onStartEngine: () -> Unit,
  onStopEngine: () -> Unit,
  onRequestBatteryBypass: () -> Unit,
  onOpenLoginWebTab: () -> Unit,
  modifier: Modifier = Modifier,
  planStatusText: String = "",
  onLogout: (() -> Unit)? = null,
) {
  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    if (planStatusText.isNotBlank() || onLogout != null) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (planStatusText.isNotBlank()) {
          Surface(
            shape = RoundedCornerShape(50),
            color = CyberCardSurface.copy(alpha = 0.90f),
            border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.55f)),
            modifier = Modifier.testTag("dashboard_plan_pill"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              PulsingStatusDot(color = CyberEmerald, active = true, size = 7.dp)
              Icon(
                imageVector = Icons.Filled.Timer,
                contentDescription = "Active Plan",
                tint = CyberAccent,
                modifier = Modifier.size(14.dp),
              )
              Text(
                text = planStatusText,
                color = CyberTextPrimary,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
              )
            }
          }
        } else {
          Spacer(modifier = Modifier.width(1.dp))
        }
        if (onLogout != null) {
          ShimmerSmallButton(
            onClick = onLogout,
            shape = RoundedCornerShape(12.dp),
            minHeight = 40.dp,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            borderTint = CyberRose.copy(alpha = 0.65f),
            modifier = Modifier.minimumInteractiveComponentSize().testTag("dashboard_logout_button"),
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
    }

    // 1. Top Status Banner
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      EngineStatusPill(status = state.status, isNonStop = state.isNonStop)

      // Active Proxy Pill
      val proxyColor =
        when {
          !state.proxyConfig.enabled -> CyberTextSecondary
          state.proxyLeakBlocked || !state.proxyHealthy -> CyberRose
          else -> CyberEmerald
        }
      val proxyConnected =
        state.proxyConfig.enabled && !state.proxyLeakBlocked && state.proxyHealthy
      Surface(
        shape = RoundedCornerShape(50),
        color = CyberCardSurface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, proxyColor.copy(alpha = 0.45f)),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (proxyConnected) {
            PulsingStatusDot(color = proxyColor, active = true, size = 7.dp)
            Spacer(modifier = Modifier.width(5.dp))
          }
          Icon(
            imageVector = Icons.Filled.Security,
            contentDescription = "Proxy Status",
            tint = proxyColor,
            modifier = Modifier.size(13.dp),
          )
          Spacer(modifier = Modifier.width(5.dp))
          Text(
            text = state.proxyStatusPill,
            color = proxyColor,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
          )
        }
      }

      // Battery Optimization Pill
      val batColor = if (state.batteryOptimizationIgnored) CyberEmerald else CyberAmber
      Surface(
        modifier =
          Modifier.clip(RoundedCornerShape(50))
            .clickable { onRequestBatteryBypass() }
            .testTag("battery_status_pill"),
        shape = RoundedCornerShape(50),
        color = CyberCardSurface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, batColor.copy(alpha = 0.45f)),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Filled.BatteryChargingFull,
            contentDescription = "Battery Optimization",
            tint = batColor,
            modifier = Modifier.size(13.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            text = if (state.batteryOptimizationIgnored) "DOZE BYPASSED" else "OPTIMIZED · TAP FIX",
            color = batColor,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
          )
        }
      }
    }

    // Captcha Alert Banner with Captcha Type, Tab, and 3 Action Buttons
    AnimatedVisibility(visible = state.captchaActive || state.status == EngineStatus.PAUSED_CAPTCHA) {
      val alertColor = if (state.captchaRinging) CyberRose else CyberAmber
      val typeLabel = state.captchaType.ifBlank { "Human Verification" }
      val tabLabel = state.captchaSourceTab.ifBlank { "Live Web" }
      CyberGlassCard(borderColor = alertColor) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            PulsingStatusDot(color = alertColor, active = true, size = 9.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
              imageVector = if (state.captchaRinging) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
              contentDescription = "Captcha Alert",
              tint = alertColor,
              modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text =
                  if (state.captchaRinging) "⚠️ Captcha Detected ($typeLabel)"
                  else "⚠️ Captcha Paused ($typeLabel)",
                style = MaterialTheme.typography.titleMedium,
                color = alertColor,
              )
              Text(
                text = "Found on $tabLabel • Engine paused until solved",
                style = MaterialTheme.typography.bodyMedium,
                color = CyberTextSecondary,
              )
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            ShimmerSmallButton(
              onClick = onGoToCaptchaTab,
              borderTint = CyberCyan.copy(alpha = 0.75f),
              minHeight = 42.dp,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("go_to_captcha_tab_dashboard"),
            ) {
              Icon(Icons.Filled.OpenInBrowser, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(5.dp))
              Text("Go to Captcha Tab", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = CyberTextPrimary)
            }
            if (state.captchaRinging) {
              ShimmerSmallButton(
                onClick = onSilenceCaptcha,
                borderTint = CyberRose.copy(alpha = 0.8f),
                minHeight = 42.dp,
                modifier = Modifier.minimumInteractiveComponentSize().testTag("mute_captcha_dashboard_button"),
              ) {
                Icon(Icons.Filled.VolumeOff, contentDescription = null, tint = CyberRose, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("Mute Alarm", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = CyberTextPrimary)
              }
            }
            ShimmerSmallButton(
              onClick = onResumeFromCaptcha,
              borderTint = CyberEmerald.copy(alpha = 0.8f),
              minHeight = 42.dp,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("resume_captcha_dashboard_button"),
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = CyberEmerald, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(5.dp))
              Text("Resume Automation", color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
          }
        }
      }
    }

    // Login Alert Banner if paused for login
    AnimatedVisibility(visible = state.status == EngineStatus.PAUSED_LOGIN) {
      CyberGlassCard(borderColor = CyberAmber) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Filled.Warning,
              contentDescription = "Login Required",
              tint = CyberAmber,
              modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text(
                text = "Login Required on aviso.bz",
                style = MaterialTheme.typography.titleMedium,
                color = CyberAmber,
              )
              Text(
                text = "Sign in inside Live Web -> Tab 1. Engine will auto-resume.",
                style = MaterialTheme.typography.bodyMedium,
                color = CyberTextSecondary,
              )
            }
          }
          Spacer(modifier = Modifier.width(8.dp))
          ShimmerSmallButton(
            onClick = onOpenLoginWebTab,
            borderTint = CyberAmber.copy(alpha = 0.75f),
            minHeight = 42.dp,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("open_login_tab_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.OpenInBrowser,
              contentDescription = null,
              tint = CyberAmber,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text("Login", fontWeight = FontWeight.Bold, color = CyberTextPrimary)
          }
        }
      }
    }

    // 2. Earnings & Stats Hero Card
    CyberGlassCard(borderColor = CyberAccent) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
      ) {
        Column {
          Text(
            text = "ОСНОВНОЙ СЧЕТ · BALANCE",
            style = MaterialTheme.typography.labelSmall,
            color = CyberTextSecondary,
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = String.format(Locale.US, "%.2f ₽", state.balanceRub),
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 34.sp,
            color = CyberTextPrimary,
          )
        }
        Surface(
          shape = RoundedCornerShape(50),
          color = CyberEmerald.copy(alpha = 0.16f),
          border = BorderStroke(1.dp, CyberEmerald.copy(alpha = 0.55f)),
        ) {
          Text(
            text = String.format(Locale.US, "+%.3f ₽ today", state.todayEarningsRub),
            color = CyberEmerald,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          )
        }
      }

      Spacer(modifier = Modifier.height(16.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        StatMiniTile(
          label = "SESSION TASKS",
          value = "${state.sessionTasks}",
          accent = CyberAccent,
          icon = {
            Icon(
              Icons.Filled.CheckCircle,
              contentDescription = null,
              tint = CyberAccent,
              modifier = Modifier.size(15.dp),
            )
          },
          modifier = Modifier.weight(1f),
        )
        StatMiniTile(
          label = "TODAY TASKS",
          value = "${state.todayTasks}",
          accent = CyberCyan,
          icon = {
            Icon(
              Icons.Filled.Timer,
              contentDescription = null,
              tint = CyberCyan,
              modifier = Modifier.size(15.dp),
            )
          },
          modifier = Modifier.weight(1f),
        )
        StatMiniTile(
          label = "RECOVERIES",
          value = "${state.sessionErrors}",
          accent = if (state.sessionErrors > 0) CyberAmber else CyberTextMuted,
          icon = {
            Icon(
              Icons.Filled.ErrorOutline,
              contentDescription = null,
              tint = if (state.sessionErrors > 0) CyberAmber else CyberTextMuted,
              modifier = Modifier.size(15.dp),
            )
          },
          modifier = Modifier.weight(1f),
        )
      }
    }

    // 3. Duration / Hour Selector Card (Locked while running)
    CyberGlassCard {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = "Run Duration",
            style = MaterialTheme.typography.titleLarge,
            color = CyberTextPrimary,
          )
          if (state.isRunning) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
              imageVector = Icons.Filled.Lock,
              contentDescription = "Locked while running",
              tint = CyberAmber,
              modifier = Modifier.size(16.dp),
            )
          }
        }
        Text(
          text =
            if (state.isNonStop) "∞ NON-STOP"
            else AutomationEngine.formatDurationMs(state.remainingMillis),
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 20.sp,
          color = if (state.isRunning) CyberEmerald else CyberAccent,
        )
      }

      Spacer(modifier = Modifier.height(12.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        AutomationTaskMode.entries.forEach { mode ->
          val selected = state.settings.taskMode == mode
          val label = if (mode == AutomationTaskMode.YOUTUBE) "YouTube" else "Surfing (Серфинг)"
          ShimmerChipButton(
            selected = selected,
            onClick = {
              if (!state.isRunning) {
                onSelectTaskMode(mode)
              }
            },
            enabled = !state.isRunning,
            minHeight = 44.dp,
            modifier =
              Modifier.weight(1f)
                .height(44.dp)
                .testTag("mode_${mode.name.lowercase()}"),
          ) {
            Text(
              text = label,
              fontFamily = JetBrainsMonoFontFamily,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              fontSize = 12.sp,
              color = if (selected) CyberTextPrimary else CyberTextSecondary,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      // Parallel Surfing Module Toggle (runs concurrently on aviso.bz/tasks-surf)
      val surfToggleColor = if (state.surfEnabled) CyberEmerald else CyberTextSecondary
      Surface(
        onClick = { onToggleSurf(!state.surfEnabled) },
        shape = RoundedCornerShape(14.dp),
        color = if (state.surfEnabled) CyberEmerald.copy(alpha = 0.14f) else CyberFieldBg.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, if (state.surfEnabled) CyberEmerald.copy(alpha = 0.7f) else CyberSurfaceBorder.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().testTag("parallel_surf_toggle"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (state.surfEnabled) {
                PulsingStatusDot(color = CyberEmerald, active = state.surfRunning || state.surfEnabled, size = 7.dp)
              }
              Text(
                text = if (state.surfEnabled) "Surf: ON" else "Surf: OFF",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = surfToggleColor,
              )
              if (state.surfRunning || state.surfSessionTasks > 0) {
                Surface(
                  shape = RoundedCornerShape(50),
                  color = CyberAccent.copy(alpha = 0.18f),
                  border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.55f)),
                ) {
                  Text(
                    text = "SF #${state.surfSessionTasks}",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = CyberTextPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                  )
                }
              }
            }
            Text(
              text = "Parallel 2-tab Surfing (aviso.bz/tasks-surf)",
              style = MaterialTheme.typography.labelSmall,
              color = CyberTextMuted,
            )
          }
          Switch(
            checked = state.surfEnabled,
            onCheckedChange = onToggleSurf,
            colors =
              SwitchDefaults.colors(
                checkedThumbColor = CyberBg,
                checkedTrackColor = CyberEmerald,
                uncheckedThumbColor = CyberTextSecondary,
                uncheckedTrackColor = CyberFieldBg,
              ),
            modifier = Modifier.testTag("surf_switch"),
          )
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      val presets = DurationPreset.entries
      // Two neat rows of 4 chips
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.chunked(4).forEach { rowPresets ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            rowPresets.forEach { preset ->
              val selected = state.selectedPreset == preset
              val label =
                if (preset == DurationPreset.NON_STOP) "∞" else preset.label
              ShimmerChipButton(
                selected = selected,
                onClick = {
                  if (!state.isRunning) {
                    onSelectDuration(preset, state.customHours, state.customMinutes)
                  }
                },
                enabled = !state.isRunning,
                minHeight = 44.dp,
                modifier =
                  Modifier.weight(1f)
                    .height(44.dp)
                    .testTag("duration_chip_${preset.name.lowercase()}"),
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
        }
      }

      AnimatedVisibility(visible = state.selectedPreset == DurationPreset.CUSTOM) {
        Column {
          Spacer(modifier = Modifier.height(12.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            DurationStepper(
              label = "Hours",
              value = state.customHours,
              enabled = !state.isRunning,
              onDecrement = {
                val nextH = (state.customHours - 1).coerceAtLeast(0)
                onSelectDuration(DurationPreset.CUSTOM, nextH, state.customMinutes)
              },
              onIncrement = {
                val nextH = (state.customHours + 1).coerceAtMost(99)
                onSelectDuration(DurationPreset.CUSTOM, nextH, state.customMinutes)
              },
              modifier = Modifier.weight(1f),
            )
            DurationStepper(
              label = "Minutes",
              value = state.customMinutes,
              enabled = !state.isRunning,
              onDecrement = {
                val nextM = (state.customMinutes - 5).coerceAtLeast(0)
                onSelectDuration(DurationPreset.CUSTOM, state.customHours, nextM)
              },
              onIncrement = {
                val nextM = (state.customMinutes + 5).coerceAtMost(55)
                onSelectDuration(DurationPreset.CUSTOM, state.customHours, nextM)
              },
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }

    // 4. Live Task Progress Card
    CyberGlassCard {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          PulsingStatusDot(
            color = if (state.isRunning) CyberAccent else CyberTextMuted,
            active = state.isRunning,
            size = 8.dp,
          )
          Text(
            text = "Live Task Progress",
            style = MaterialTheme.typography.titleMedium,
            color = CyberTextPrimary,
          )
        }
        Text(
          text =
            if (state.currentTaskTargetSec > 0) {
              "WATCH: ${state.currentTaskElapsedSec}s / ${state.currentTaskTargetSec}s"
            } else {
              "STANDBY"
            },
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
          color = CyberAccent,
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      val progress =
        if (state.currentTaskTargetSec > 0) {
          (state.currentTaskElapsedSec.toFloat() / state.currentTaskTargetSec.toFloat())
            .coerceIn(0f, 1f)
        } else {
          0f
        }

      CyberAnimatedProgressBar(
        progress = progress,
        height = 10.dp,
        gradientColors = listOf(CyberVioletBright, CyberAccent, CyberMagentaGlow),
      )

      Spacer(modifier = Modifier.height(10.dp))

      Text(
        text = state.currentStateLabel,
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 12.sp,
        color = CyberTextSecondary,
      )

      AnimatedVisibility(visible = state.surfEnabled || state.surfRunning || state.surfSessionTasks > 0) {
        Column(modifier = Modifier.fillMaxWidth()) {
          Spacer(modifier = Modifier.height(12.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              PulsingStatusDot(
                color = if (state.surfRunning) CyberEmerald else CyberTextMuted,
                active = state.surfRunning,
                size = 7.dp,
              )
              Text(
                text = "Parallel Surfing",
                style = MaterialTheme.typography.titleSmall,
                color = CyberEmerald,
              )
              Surface(
                shape = RoundedCornerShape(50),
                color = CyberEmerald.copy(alpha = 0.15f),
                border = BorderStroke(1.dp, CyberEmerald.copy(alpha = 0.5f)),
              ) {
                Text(
                  text = "SF #${state.surfSessionTasks}",
                  fontFamily = JetBrainsMonoFontFamily,
                  fontWeight = FontWeight.Bold,
                  fontSize = 11.sp,
                  color = CyberEmerald,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
              }
            }
            Text(
              text =
                if (state.surfTargetSec > 0) {
                  "SURF: ${state.surfElapsedSec}s / ${state.surfTargetSec}s"
                } else if (state.surfRunning) {
                  "SURF: ACTIVE"
                } else {
                  "SURF: STANDBY"
                },
              fontFamily = JetBrainsMonoFontFamily,
              fontWeight = FontWeight.Bold,
              fontSize = 12.sp,
              color = CyberEmerald,
            )
          }
          Spacer(modifier = Modifier.height(8.dp))
          val surfProgress =
            if (state.surfTargetSec > 0) {
              (state.surfElapsedSec.toFloat() / state.surfTargetSec.toFloat()).coerceIn(0f, 1f)
            } else {
              0f
            }
          CyberAnimatedProgressBar(
            progress = surfProgress,
            height = 9.dp,
            gradientColors = listOf(CyberPrimary, CyberAccent, CyberMagentaGlow),
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = state.surfStateLabel,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            color = CyberTextSecondary,
          )
        }
      }
    }

    // 5. Primary Action Button
    StartOrHoldStopButton(
      isRunning = state.isRunning,
      onStart = onStartEngine,
      onStopConfirmed = onStopEngine,
    )

    Spacer(modifier = Modifier.height(8.dp))
  }
}

@Composable
private fun StatMiniTile(
  label: String,
  value: String,
  accent: Color,
  icon: @Composable () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(14.dp),
    color = CyberFieldBg.copy(alpha = 0.90f),
    border = BorderStroke(1.dp, CyberSurfaceBorder.copy(alpha = 0.45f)),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        icon()
        Spacer(modifier = Modifier.width(4.dp))
        Text(
          text = label,
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
          color = CyberTextMuted,
        )
      }
      Text(
        text = value,
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        color = accent,
      )
    }
  }
}

@Composable
private fun DurationStepper(
  label: String,
  value: Int,
  enabled: Boolean,
  onDecrement: () -> Unit,
  onIncrement: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(14.dp),
    color = CyberFieldBg.copy(alpha = 0.90f),
    border = BorderStroke(1.dp, CyberSurfaceBorder.copy(alpha = 0.45f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      IconButton(
        onClick = onDecrement,
        enabled = enabled,
        modifier = Modifier.minimumInteractiveComponentSize(),
      ) {
        Icon(Icons.Filled.Remove, contentDescription = "Decrease $label", tint = CyberTextPrimary)
      }
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
          text = String.format(Locale.US, "%02d", value),
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 18.sp,
          color = CyberTextPrimary,
        )
        Text(
          text = label,
          style = MaterialTheme.typography.labelSmall,
          color = CyberTextMuted,
        )
      }
      IconButton(
        onClick = onIncrement,
        enabled = enabled,
        modifier = Modifier.minimumInteractiveComponentSize(),
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Increase $label", tint = CyberTextPrimary)
      }
    }
  }
}
