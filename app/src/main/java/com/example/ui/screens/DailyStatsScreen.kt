package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.automation.AutomationEngine
import com.example.model.AutomationUiState
import com.example.ui.components.CyberAnimatedProgressBar
import com.example.ui.components.CyberGlassCard
import com.example.ui.components.PulsingStatusDot
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberMagentaGlow
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.CyberVioletBright
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

@Composable
fun DailyStatsScreen(
  state: AutomationUiState,
  modifier: Modifier = Modifier,
) {
  val tasksPerHour =
    if (state.todayRunTimeSeconds >= 60L) {
      (state.todayTasks.toDouble() / (state.todayRunTimeSeconds.toDouble() / 3600.0))
    } else {
      0.0
    }

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    CyberGlassCard(borderColor = CyberEmerald) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            PulsingStatusDot(color = CyberEmerald, active = state.isRunning, size = 7.dp)
            Text(
              text = "TODAY'S EARNINGS",
              style = MaterialTheme.typography.labelSmall,
              color = CyberTextSecondary,
            )
          }
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = String.format(Locale.US, "+%.3f ₽", state.todayEarningsRub),
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 32.sp,
            color = CyberEmerald,
          )
        }
        Icon(
          imageVector = Icons.AutoMirrored.Filled.TrendingUp,
          contentDescription = "Earnings Trend",
          tint = CyberEmerald,
          modifier = Modifier.size(34.dp),
        )
      }

      Spacer(modifier = Modifier.height(14.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        StatBox(
          title = "RUN TIME",
          value = AutomationEngine.formatDurationMs(state.todayRunTimeSeconds * 1000L),
          icon = { Icon(Icons.Filled.Schedule, null, tint = CyberCyan, modifier = Modifier.size(14.dp)) },
          modifier = Modifier.weight(1f),
        )
        StatBox(
          title = "TASKS / HR",
          value = String.format(Locale.US, "%.1f", tasksPerHour),
          icon = { Icon(Icons.Filled.Speed, null, tint = CyberAccent, modifier = Modifier.size(14.dp)) },
          modifier = Modifier.weight(1f),
        )
      }
    }

    CyberGlassCard {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Filled.Analytics,
          contentDescription = "7-Day History",
          tint = CyberAccent,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "7-Day Local History",
          style = MaterialTheme.typography.titleLarge,
          color = CyberTextPrimary,
        )
      }

      Spacer(modifier = Modifier.height(12.dp))

      if (state.dailyHistory.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "No completed sessions recorded yet.\nStart the engine to track daily tasks and earnings.",
            style = MaterialTheme.typography.bodyMedium,
            color = CyberTextMuted,
          )
        }
      } else {
        val maxTasks = (state.dailyHistory.maxOfOrNull { it.tasksCompleted } ?: 1).coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          state.dailyHistory.forEach { day ->
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = CyberFieldBg.copy(alpha = 0.90f),
              border = BorderStroke(1.dp, CyberSurfaceBorder.copy(alpha = 0.45f)),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = day.dateKey,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = CyberTextPrimary,
                  )
                  Text(
                    text = String.format(Locale.US, "+%.3f ₽", day.earningsRub),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = CyberEmerald,
                  )
                }
                CyberAnimatedProgressBar(
                  progress = (day.tasksCompleted.toFloat() / maxTasks.toFloat()).coerceIn(0f, 1f),
                  height = 7.dp,
                  gradientColors = listOf(CyberVioletBright, CyberAccent, CyberMagentaGlow),
                )
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = "${day.tasksCompleted} tasks • ${day.errorCount} recoveries",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    color = CyberTextSecondary,
                  )
                  Text(
                    text = AutomationEngine.formatDurationMs(day.runTimeSeconds * 1000L),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    color = CyberCyan,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun StatBox(
  title: String,
  value: String,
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
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        icon()
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = title,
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
        color = CyberTextPrimary,
      )
    }
  }
}
