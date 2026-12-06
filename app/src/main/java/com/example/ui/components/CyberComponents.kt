package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.EngineStatus
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberBg
import com.example.ui.theme.CyberCardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberLavenderBorder
import com.example.ui.theme.CyberPrimary
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberVioletBright
import com.example.ui.theme.CyberVioletDeep
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CyberGlassCard(
  modifier: Modifier = Modifier,
  borderColor: Color = CyberAccent,
  content: @Composable ColumnScope.() -> Unit,
) {
  val shape = RoundedCornerShape(18.dp)
  val borderBrush =
    if (borderColor == CyberAccent || borderColor == CyberSurfaceBorder) {
      Brush.linearGradient(
        colors = listOf(CyberAccent.copy(alpha = 0.45f), CyberSurfaceBorder.copy(alpha = 0.15f))
      )
    } else {
      Brush.linearGradient(
        colors = listOf(borderColor.copy(alpha = 0.65f), CyberSurfaceBorder.copy(alpha = 0.18f))
      )
    }

  Surface(
    modifier =
      modifier
        .fillMaxWidth()
        .shadow(
          elevation = 10.dp,
          shape = shape,
          ambientColor = CyberPrimary.copy(alpha = 0.25f),
          spotColor = CyberBg.copy(alpha = 0.6f),
        ),
    shape = shape,
    color = Color.Transparent,
    border = BorderStroke(1.dp, borderBrush),
  ) {
    Column(
      modifier =
        Modifier.background(CyberCardSurface.copy(alpha = 0.90f))
          .background(
            Brush.verticalGradient(
              colors = listOf(CyberAccent.copy(alpha = 0.08f), Color.Transparent)
            )
          )
          .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
          .padding(16.dp),
      content = content,
    )
  }
}

@Composable
fun EngineStatusPill(status: EngineStatus, isNonStop: Boolean, modifier: Modifier = Modifier) {
  val dotColor =
    when (status) {
      EngineStatus.IDLE -> CyberTextMuted
      EngineStatus.RUNNING -> CyberEmerald
      EngineStatus.PAUSED_LOGIN -> CyberAmber
      EngineStatus.PAUSED_NETWORK -> CyberCyan
      EngineStatus.PAUSED_PROXY_LOCK -> CyberRose
      EngineStatus.PAUSED_CAPTCHA -> CyberRose
      EngineStatus.STOPPING -> CyberAmber
    }

  val label =
    if (status == EngineStatus.RUNNING && isNonStop) {
      "NON-STOP · LOCKED"
    } else {
      status.displayLabel
    }

  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(50),
    color = CyberCardSurface.copy(alpha = 0.90f),
    border = BorderStroke(1.dp, dotColor.copy(alpha = 0.5f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PulsingStatusDot(
        color = dotColor,
        active = status != EngineStatus.IDLE,
        size = 8.dp,
      )
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = label,
        color = dotColor,
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
      )
    }
  }
}

@Composable
fun StartOrHoldStopButton(
  isRunning: Boolean,
  onStart: () -> Unit,
  onStopConfirmed: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptics = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()
  var holdProgress by remember { mutableFloatStateOf(0f) }
  var isHolding by remember { mutableStateOf(false) }

  val shape = RoundedCornerShape(18.dp)

  if (!isRunning) {
    ShimmerGradientButton(
      onClick = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onStart()
      },
      shape = shape,
      minHeight = 60.dp,
      modifier = modifier.fillMaxWidth().height(60.dp).testTag("start_automation_button"),
    ) {
      Icon(
        imageVector = Icons.Filled.PlayArrow,
        contentDescription = "Start Automation",
        tint = CyberTextPrimary,
        modifier = Modifier.size(24.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = "Start Automation",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = CyberTextPrimary,
      )
    }
  } else {
    val borderColor by
      animateColorAsState(
        targetValue = if (isHolding) CyberRose else CyberLavenderBorder.copy(alpha = 0.55f),
        label = "stopBorder",
      )
    val pressScale by
      animateFloatAsState(
        targetValue = if (isHolding) 0.96f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "stopHoldScale",
      )

    Box(
      modifier =
        modifier
          .fillMaxWidth()
          .height(60.dp)
          .graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
          }
          .shadow(
            elevation = 10.dp,
            shape = shape,
            ambientColor = CyberRose.copy(alpha = 0.35f),
            spotColor = CyberVioletBright.copy(alpha = 0.45f),
          )
          .clip(shape)
          .background(
            Brush.horizontalGradient(
              colors = listOf(CyberVioletDeep, Color(0xFF581C87), Color(0xFF7F1D1D))
            )
          )
          .border(1.5.dp, borderColor, shape)
          .testTag("hold_to_stop_button")
          .pointerInput(Unit) {
            detectTapGestures(
              onPress = {
                isHolding = true
                holdProgress = 0f
                val holdJob =
                  scope.launch {
                    val totalMs = 2000L
                    val stepMs = 40L
                    var elapsed = 0L
                    while (elapsed < totalMs) {
                      delay(stepMs)
                      elapsed += stepMs
                      holdProgress = (elapsed.toFloat() / totalMs).coerceIn(0f, 1f)
                    }
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onStopConfirmed()
                  }
                tryAwaitRelease()
                holdJob.cancel()
                isHolding = false
                holdProgress = 0f
              }
            )
          },
      contentAlignment = Alignment.CenterStart,
    ) {
      if (holdProgress > 0f) {
        Box(
          modifier =
            Modifier.fillMaxHeight()
              .fillMaxWidth(holdProgress)
              .background(
                Brush.horizontalGradient(
                  colors = listOf(CyberRose.copy(alpha = 0.65f), CyberRose.copy(alpha = 0.92f))
                )
              )
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
      ) {
        Icon(
          imageVector = Icons.Filled.Stop,
          contentDescription = "Hold 2 seconds to Stop Engine",
          tint = CyberTextPrimary,
          modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            if (isHolding) {
              val remSec = ((1f - holdProgress) * 2f).coerceAtLeast(0.1f)
              String.format(Locale.US, "Keep holding (%.1fs)...", remSec)
            } else {
              "Hold 2s to Stop Engine"
            },
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = CyberTextPrimary,
        )
      }
    }
  }
}
