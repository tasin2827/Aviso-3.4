package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val CyberDarkColorScheme =
  darkColorScheme(
    primary = CyberVioletBright,
    onPrimary = CyberTextPrimary,
    primaryContainer = CyberAccentSoft,
    onPrimaryContainer = CyberTextPrimary,
    secondary = CyberAccent,
    onSecondary = CyberBg,
    secondaryContainer = CyberSurfaceElevated,
    onSecondaryContainer = CyberTextPrimary,
    tertiary = CyberCyan,
    onTertiary = CyberBg,
    background = CyberBg,
    onBackground = CyberTextPrimary,
    surface = CyberSurface,
    onSurface = CyberTextPrimary,
    surfaceVariant = CyberCardSurface,
    onSurfaceVariant = CyberTextSecondary,
    outline = CyberSurfaceBorder,
    outlineVariant = CyberSurfaceBorder.copy(alpha = 0.45f),
    error = CyberRose,
    onError = CyberTextPrimary,
  )

val CyberShapes =
  Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(22.dp),
  )

@Composable
fun cyberOutlinedTextFieldColors(
  focusedBorderColor: Color = CyberVioletBright,
  unfocusedBorderColor: Color = CyberSurfaceBorder.copy(alpha = 0.65f),
): TextFieldColors =
  OutlinedTextFieldDefaults.colors(
    focusedBorderColor = focusedBorderColor,
    unfocusedBorderColor = unfocusedBorderColor,
    focusedLabelColor = CyberTextSecondary,
    unfocusedLabelColor = CyberTextMuted,
    cursorColor = CyberAccent,
    focusedTextColor = CyberTextPrimary,
    unfocusedTextColor = CyberTextPrimary,
    focusedContainerColor = CyberFieldBg,
    unfocusedContainerColor = CyberFieldBg.copy(alpha = 0.85f),
    focusedLeadingIconColor = CyberAccent,
    unfocusedLeadingIconColor = CyberTextSecondary,
    focusedTrailingIconColor = CyberTextSecondary,
    unfocusedTrailingIconColor = CyberTextMuted,
  )

@Composable
fun MyApplicationTheme(content: @Composable () -> Unit) {
  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window
      if (window != null) {
        @Suppress("DEPRECATION")
        window.statusBarColor = CyberBg.toArgb()
        @Suppress("DEPRECATION")
        window.navigationBarColor = CyberSurface.toArgb()
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = false
      }
    }
  }

  MaterialTheme(
    colorScheme = CyberDarkColorScheme,
    typography = Typography,
    shapes = CyberShapes,
    content = content,
  )
}
