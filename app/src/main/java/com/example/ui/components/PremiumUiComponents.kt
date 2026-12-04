package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAppBgBrush
import com.example.ui.theme.CyberCardSurface
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberLavenderBorder
import com.example.ui.theme.CyberMagentaGlow
import com.example.ui.theme.CyberPrimary
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.CyberVioletBright
import com.example.ui.theme.CyberVioletButtonGradient

/**
 * Full-screen deep obsidian-violet background with subtle radial ambient violet glow.
 */
@Composable
fun CyberAppBackground(
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  Box(
    modifier =
      modifier
        .fillMaxSize()
        .background(CyberAppBgBrush)
        .drawBehind {
          drawCircle(
            brush =
              Brush.radialGradient(
                colors = listOf(CyberPrimary.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(size.width * 0.5f, size.height * 0.08f),
                radius = size.maxDimension * 0.65f,
              ),
            radius = size.maxDimension * 0.65f,
            center = Offset(size.width * 0.5f, size.height * 0.08f),
          )
        },
    content = content,
  )
}

/**
 * Reusable primary CTA button with multi-stop Violet -> Dark Violet linear gradient,
 * soft glowing border & elevation, left-to-right shimmer sweep, and spring press bounce.
 */
@Composable
fun ShimmerGradientButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  isLoading: Boolean = false,
  shape: Shape = RoundedCornerShape(16.dp),
  minHeight: Dp = 52.dp,
  contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
  gradientColors: List<Color> = CyberVioletButtonGradient,
  borderTint: Color = CyberLavenderBorder,
  content: @Composable RowScope.() -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val pressScale by
    animateFloatAsState(
      targetValue = if (isPressed && enabled && !isLoading) 0.96f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "shimmerBtnScale",
    )

  val isInteractive = enabled && !isLoading

  Box(
    modifier =
      modifier
        .defaultMinSize(minHeight = minHeight)
        .graphicsLayer {
          scaleX = pressScale
          scaleY = pressScale
          alpha = if (enabled) 1f else 0.48f
        }
        .shadow(
          elevation = if (enabled) 10.dp else 0.dp,
          shape = shape,
          ambientColor = CyberAccent.copy(alpha = 0.45f),
          spotColor = CyberVioletBright.copy(alpha = 0.65f),
        )
        .clip(shape)
        .background(Brush.horizontalGradient(gradientColors))
        .border(
          width = 1.dp,
          brush =
            Brush.linearGradient(
              colors = listOf(borderTint.copy(alpha = 0.55f), CyberSurfaceBorder.copy(alpha = 0.35f))
            ),
          shape = shape,
        )
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(color = CyberAccent.copy(alpha = 0.25f)),
          enabled = isInteractive,
          role = Role.Button,
          onClick = onClick,
        )
        .padding(contentPadding),
    contentAlignment = Alignment.Center,
  ) {
    CompositionLocalProvider(LocalContentColor provides CyberTextPrimary) {
      ProvideTextStyle(
        value =
          MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.Bold,
            color = CyberTextPrimary,
          )
      ) {
        if (isLoading) {
          CircularProgressIndicator(
            color = CyberTextPrimary,
            strokeWidth = 2.4.dp,
            modifier = Modifier.size(22.dp),
          )
        } else {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            content = content,
          )
        }
      }
    }
  }
}

/**
 * Compact variant of ShimmerGradientButton for inline actions (Activate, Copy, Refresh,
 * Test Sound, Mute Alarm, Resume Automation, Go to Captcha Tab, Console Copy/Clear, etc.).
 */
@Composable
fun ShimmerSmallButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  shape: Shape = RoundedCornerShape(12.dp),
  minHeight: Dp = 42.dp,
  contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
  borderTint: Color = CyberLavenderBorder,
  gradientColors: List<Color> = CyberVioletButtonGradient,
  content: @Composable RowScope.() -> Unit,
) {
  ShimmerGradientButton(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    shape = shape,
    minHeight = minHeight,
    contentPadding = contentPadding,
    gradientColors = gradientColors,
    borderTint = borderTint,
    content = content,
  )
}

/**
 * Selectable chip / segmented tab button with Violet -> Dark Violet shimmer fill when selected,
 * deep translucent dark violet glass when unselected, and spring press bounce on every tap.
 */
@Composable
fun ShimmerChipButton(
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  shape: Shape = RoundedCornerShape(12.dp),
  minHeight: Dp = 44.dp,
  contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
  content: @Composable RowScope.() -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val pressScale by
    animateFloatAsState(
      targetValue = if (isPressed && enabled) 0.96f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "shimmerChipScale",
    )

  val borderColor by
    animateColorAsState(
      targetValue =
        if (selected) CyberLavenderBorder.copy(alpha = 0.65f)
        else CyberSurfaceBorder.copy(alpha = 0.42f),
      animationSpec = tween(220),
      label = "chipBorderColor",
    )
  val textColor by
    animateColorAsState(
      targetValue = if (selected) CyberTextPrimary else CyberTextSecondary,
      animationSpec = tween(220),
      label = "chipTextColor",
    )

  val bgBrush =
    if (selected) {
      Brush.horizontalGradient(CyberVioletButtonGradient)
    } else {
      Brush.verticalGradient(
        listOf(CyberCardSurface.copy(alpha = 0.90f), CyberFieldBg.copy(alpha = 0.90f))
      )
    }

  Box(
    modifier =
      modifier
        .defaultMinSize(minHeight = minHeight)
        .graphicsLayer {
          scaleX = pressScale
          scaleY = pressScale
          alpha = if (enabled) 1f else if (selected) 0.72f else 0.45f
        }
        .then(
          if (selected && enabled) {
            Modifier.shadow(
              elevation = 8.dp,
              shape = shape,
              ambientColor = CyberAccent.copy(alpha = 0.4f),
              spotColor = CyberVioletBright.copy(alpha = 0.55f),
            )
          } else {
            Modifier
          }
        )
        .clip(shape)
        .background(bgBrush)
        .border(width = 1.dp, color = borderColor, shape = shape)
        .clickable(
          interactionSource = interactionSource,
          indication = ripple(color = CyberAccent.copy(alpha = 0.22f)),
          enabled = enabled,
          role = Role.Button,
          onClick = onClick,
        )
        .padding(contentPadding),
    contentAlignment = Alignment.Center,
  ) {
    CompositionLocalProvider(LocalContentColor provides textColor) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content,
      )
    }
  }
}

/**
 * Gentle pulsing dot for active engine, proxy connection, and parallel surfing indicators.
 */
@Composable
fun PulsingStatusDot(
  color: Color,
  active: Boolean,
  modifier: Modifier = Modifier,
  size: Dp = 8.dp,
) {
  val infiniteTransition = rememberInfiniteTransition(label = "statusDotPulse")
  val pulseAlpha by
    infiniteTransition.animateFloat(
      initialValue = 0.45f,
      targetValue = 1.0f,
      animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
      label = "dotAlpha",
    )
  val pulseScale by
    infiniteTransition.animateFloat(
      initialValue = 0.85f,
      targetValue = 1.22f,
      animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
      label = "dotScale",
    )

  Box(
    modifier =
      modifier
        .size(size)
        .graphicsLayer {
          val s = if (active) pulseScale else 1f
          scaleX = s
          scaleY = s
          alpha = if (active) pulseAlpha else 1f
        }
        .clip(CircleShape)
        .background(color)
  )
}

/**
 * Smoothly animated progress bar with glowing violet-to-magenta gradient fill.
 */
@Composable
fun CyberAnimatedProgressBar(
  progress: Float,
  modifier: Modifier = Modifier,
  height: Dp = 10.dp,
  gradientColors: List<Color> = listOf(CyberVioletBright, CyberAccent, CyberMagentaGlow),
) {
  val animatedProgress by
    animateFloatAsState(
      targetValue = progress.coerceIn(0f, 1f),
      animationSpec = tween(durationMillis = 350),
      label = "animatedBarProgress",
    )
  val shape = RoundedCornerShape(50)

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .height(height)
        .clip(shape)
        .background(CyberFieldBg)
        .border(1.dp, CyberSurfaceBorder.copy(alpha = 0.35f), shape)
  ) {
    if (animatedProgress > 0.005f) {
      Box(
        modifier =
          Modifier.fillMaxHeight()
            .fillMaxWidth(animatedProgress)
            .clip(shape)
            .background(Brush.horizontalGradient(gradientColors))
      )
    }
  }
}
