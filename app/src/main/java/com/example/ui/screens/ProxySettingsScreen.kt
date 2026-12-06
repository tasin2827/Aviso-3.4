package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.AutomationSettings
import com.example.model.AutomationUiState
import com.example.model.ProxyConfig
import com.example.model.ProxyProtocol
import com.example.model.ProxyTestResult
import com.example.model.UserAgentMode
import com.example.proxy.ProxyManager
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener
import com.example.ui.components.CyberGlassCard
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.ShimmerChipButton
import com.example.ui.components.ShimmerGradientButton
import com.example.ui.components.ShimmerSmallButton
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberBg
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.CyberVioletBright
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.cyberOutlinedTextFieldColors
import kotlin.math.roundToInt

@Composable
fun ProxySettingsScreen(
  state: AutomationUiState,
  onSaveProxy: (ProxyConfig) -> Unit,
  onParseQuickProxy: (String, Boolean) -> ProxyConfig?,
  onTestProxy: (ProxyConfig) -> Unit,
  onUpdateSettings: (AutomationSettings) -> Unit,
  onToggleTestCaptchaSound: (Int) -> Unit,
  onRequestBatteryBypass: () -> Unit,
  onClearCookies: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val coroutineScope = rememberCoroutineScope()

  var enabled by remember { mutableStateOf(state.proxyConfig.enabled) }
  var protocol by remember { mutableStateOf(state.proxyConfig.protocol) }
  var host by remember { mutableStateOf(state.proxyConfig.host) }
  var portText by remember { mutableStateOf(state.proxyConfig.port.toString()) }
  var username by remember { mutableStateOf(state.proxyConfig.username) }
  var password by remember { mutableStateOf(state.proxyConfig.password) }
  var showPassword by remember { mutableStateOf(false) }
  var quickPasteText by remember { mutableStateOf("") }
  var showClearCookiesDialog by remember { mutableStateOf(false) }

  var appIpResult by remember { mutableStateOf(ProxyTestResult()) }
  var activeVpnPortal by remember { mutableStateOf<VpnWebPortal?>(null) }

  LaunchedEffect(state.proxyConfig) {
    enabled = state.proxyConfig.enabled
    protocol = state.proxyConfig.protocol
    host = state.proxyConfig.host
    portText = state.proxyConfig.port.toString()
    username = state.proxyConfig.username
    password = state.proxyConfig.password
  }

  fun currentDraftConfig(): ProxyConfig =
    ProxyConfig(
      enabled = enabled,
      protocol = protocol,
      host = host.trim(),
      port = portText.trim().toIntOrNull()?.coerceIn(1, 65535) ?: 1080,
      username = username.trim(),
      password = password,
    )

  val textFieldColors = cyberOutlinedTextFieldColors()

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // 1. Proxy Engine Configuration
    CyberGlassCard(borderColor = if (enabled) CyberCyan else CyberAccent) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Filled.Security, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(22.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Column {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              if (enabled) {
                PulsingStatusDot(color = CyberCyan, active = true, size = 7.dp)
              }
              Text("Proxy Tunnel Engine", style = MaterialTheme.typography.titleLarge, color = CyberTextPrimary)
            }
            Text(
              text = if (enabled) "Fail-Closed IP Leak Shield ON" else "Direct connection active",
              style = MaterialTheme.typography.bodyMedium,
              color = if (enabled) CyberCyan else CyberTextMuted,
            )
          }
        }
        Switch(
          checked = enabled,
          onCheckedChange = { checked ->
            enabled = checked
            onSaveProxy(currentDraftConfig().copy(enabled = checked))
          },
          colors =
            SwitchDefaults.colors(
              checkedThumbColor = CyberBg,
              checkedTrackColor = CyberCyan,
              uncheckedThumbColor = CyberTextSecondary,
              uncheckedTrackColor = CyberFieldBg,
            ),
          modifier = Modifier.testTag("proxy_enable_switch"),
        )
      }

      Spacer(modifier = Modifier.height(12.dp))

      // Protocol selector
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        ProxyProtocol.entries.forEach { proto ->
          val selected = protocol == proto
          ShimmerChipButton(
            selected = selected,
            onClick = { protocol = proto },
            shape = RoundedCornerShape(12.dp),
            minHeight = 42.dp,
            modifier = Modifier.weight(1f).height(42.dp).testTag("proto_${proto.name.lowercase()}"),
          ) {
            Text(
              text = proto.label,
              fontFamily = JetBrainsMonoFontFamily,
              fontWeight = FontWeight.Bold,
              fontSize = 12.sp,
              color = if (selected) CyberTextPrimary else CyberTextSecondary,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(12.dp))

      // Quick-Paste Parser
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OutlinedTextField(
          value = quickPasteText,
          onValueChange = { quickPasteText = it },
          label = { Text("Quick Paste (ip:port:user:pass or socks5://...)") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          colors = textFieldColors,
          modifier = Modifier.weight(1f).testTag("proxy_quick_paste_input"),
        )
        ShimmerSmallButton(
          onClick = {
            val parsed = onParseQuickProxy(quickPasteText, enabled)
            if (parsed != null) {
              protocol = parsed.protocol
              host = parsed.host
              portText = parsed.port.toString()
              username = parsed.username
              password = parsed.password
              quickPasteText = ""
              Toast.makeText(context, "Parsed & applied ${parsed.protocol.label} proxy", Toast.LENGTH_SHORT).show()
            } else {
              Toast.makeText(
                context,
                "Invalid format. Use host:port:username:password or scheme://host:port",
                Toast.LENGTH_SHORT,
              ).show()
            }
          },
          shape = RoundedCornerShape(14.dp),
          minHeight = 54.dp,
          borderTint = CyberCyan.copy(alpha = 0.65f),
          contentPadding = PaddingValues(horizontal = 14.dp),
          modifier = Modifier.height(54.dp).testTag("proxy_parse_button"),
        ) {
          Icon(Icons.Filled.ContentPaste, contentDescription = "Parse Proxy", tint = CyberCyan, modifier = Modifier.size(18.dp))
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
          value = host,
          onValueChange = { host = it },
          label = { Text("Host / IP") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          colors = textFieldColors,
          modifier = Modifier.weight(2f).testTag("proxy_host_input"),
        )
        OutlinedTextField(
          value = portText,
          onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
          label = { Text("Port") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          colors = textFieldColors,
          modifier = Modifier.weight(1f).testTag("proxy_port_input"),
        )
      }

      Spacer(modifier = Modifier.height(8.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
          value = username,
          onValueChange = { username = it },
          label = { Text("Username (Opt)") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          colors = textFieldColors,
          modifier = Modifier.weight(1f).testTag("proxy_user_input"),
        )
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password (Opt)") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
          trailingIcon = {
            IconButton(onClick = { showPassword = !showPassword }) {
              Icon(
                imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                contentDescription = "Toggle password visibility",
                tint = CyberTextSecondary,
              )
            }
          },
          colors = textFieldColors,
          modifier = Modifier.weight(1f).testTag("proxy_pass_input"),
        )
      }

      Spacer(modifier = Modifier.height(12.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        ShimmerSmallButton(
          onClick = {
            onSaveProxy(currentDraftConfig())
            Toast.makeText(context, "Proxy configuration saved", Toast.LENGTH_SHORT).show()
          },
          shape = RoundedCornerShape(14.dp),
          minHeight = 48.dp,
          modifier = Modifier.weight(1f).height(48.dp).testTag("save_proxy_button"),
        ) {
          Text("Save Config", color = CyberTextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }

        ShimmerGradientButton(
          onClick = {
            val draft = currentDraftConfig()
            onSaveProxy(draft)
            onTestProxy(draft)
          },
          enabled = !state.proxyTestResult.isTesting,
          isLoading = state.proxyTestResult.isTesting,
          shape = RoundedCornerShape(14.dp),
          minHeight = 48.dp,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
          modifier = Modifier.weight(1.3f).height(48.dp).testTag("test_proxy_button"),
        ) {
          Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Test Proxy & Verify IP", fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
      }

      // Test Result Badge
      AnimatedVisibility(visible = state.proxyTestResult.success != null) {
        val ok = state.proxyTestResult.success == true
        val badgeColor = if (ok) CyberEmerald else CyberRose
        Surface(
          modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
          shape = RoundedCornerShape(12.dp),
          color = badgeColor.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f)),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (ok) {
              PulsingStatusDot(color = CyberEmerald, active = true, size = 8.dp)
              Spacer(modifier = Modifier.width(8.dp))
            }
            Icon(
              imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Error,
              contentDescription = null,
              tint = badgeColor,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text(
                text =
                  if (ok) "External IP: ${state.proxyTestResult.externalIp} (${state.proxyTestResult.latencyMs}ms)"
                  else "Proxy Verification Failed",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = badgeColor,
              )
              if (state.proxyTestResult.message.isNotBlank()) {
                Text(
                  text = state.proxyTestResult.message,
                  style = MaterialTheme.typography.bodyMedium,
                  color = CyberTextSecondary,
                )
              }
            }
          }
        }
      }
    }

    // 1B. VPN Websites (Direct In-App Browser)
    CyberGlassCard(borderColor = CyberAccent.copy(alpha = 0.6f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Public, contentDescription = null, tint = CyberAccent, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Column {
          Text("VPN Websites (Open In-App)", style = MaterialTheme.typography.titleLarge, color = CyberTextPrimary)
          Text(
            text = "Open NordVPN, Bitdefender, or ExpressVPN directly inside the app browser.",
            style = MaterialTheme.typography.bodySmall,
            color = CyberTextSecondary,
          )
        }
      }

      Spacer(modifier = Modifier.height(12.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        ExternalVpnLaunchButton(
          label = "NordVPN",
          onClick = { activeVpnPortal = VpnWebPortal.NORDVPN },
          modifier = Modifier.weight(1f).testTag("launch_vpn_nord"),
        )
        ExternalVpnLaunchButton(
          label = "Bitdefender",
          onClick = { activeVpnPortal = VpnWebPortal.BITDEFENDER },
          modifier = Modifier.weight(1f).testTag("launch_vpn_bitdefender"),
        )
        ExternalVpnLaunchButton(
          label = "ExpressVPN",
          onClick = { activeVpnPortal = VpnWebPortal.EXPRESSVPN },
          modifier = Modifier.weight(1f).testTag("launch_vpn_express"),
        )
      }

      Spacer(modifier = Modifier.height(8.dp))

      Text(
        text = "Note: Android WebView does not run Chrome .crx extensions directly. On NordVPN Website, use Manual Setup -> Grab & Connect to tunnel all WebViews App-Only.",
        style = MaterialTheme.typography.bodySmall,
        color = CyberTextMuted,
      )

      Spacer(modifier = Modifier.height(10.dp))

      ShimmerSmallButton(
        onClick = {
          if (appIpResult.isTesting) return@ShimmerSmallButton
          appIpResult = ProxyTestResult(isTesting = true)
          coroutineScope.launch {
            appIpResult = ProxyManager.fetchDirectAppIp()
          }
        },
        shape = RoundedCornerShape(14.dp),
        minHeight = 48.dp,
        borderTint = CyberCyan.copy(alpha = 0.75f),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("check_app_ip_button"),
      ) {
        Icon(Icons.Filled.NetworkCheck, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = if (appIpResult.isTesting) "Checking App IP..." else "Check App IP",
          color = CyberTextPrimary,
          fontWeight = FontWeight.Bold,
          fontSize = 13.sp,
        )
      }

      AnimatedVisibility(visible = appIpResult.success != null) {
        val ok = appIpResult.success == true
        val badgeColor = if (ok) CyberEmerald else CyberRose
        Surface(
          modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
          shape = RoundedCornerShape(12.dp),
          color = badgeColor.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f)),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (ok) {
              PulsingStatusDot(color = CyberEmerald, active = true, size = 8.dp)
              Spacer(modifier = Modifier.width(8.dp))
            }
            Icon(
              imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Error,
              contentDescription = null,
              tint = badgeColor,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text(
                text =
                  if (ok) "App IP: ${appIpResult.externalIp} (${appIpResult.latencyMs}ms)"
                  else "App IP Check Failed",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = badgeColor,
              )
              if (appIpResult.message.isNotBlank()) {
                Text(
                  text = appIpResult.message,
                  style = MaterialTheme.typography.bodyMedium,
                  color = CyberTextSecondary,
                )
              }
            }
          }
        }
      }
    }

    // 2. Automation Tuning
    CyberGlassCard {
      Text("Automation Tuning", style = MaterialTheme.typography.titleLarge, color = CyberTextPrimary)
      Spacer(modifier = Modifier.height(12.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text("Extra Buffer Seconds", style = MaterialTheme.typography.bodyLarge, color = CyberTextPrimary)
        Text(
          text = "+${state.settings.bufferSeconds}s",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          color = CyberAccent,
        )
      }
      Slider(
        value = state.settings.bufferSeconds.toFloat(),
        onValueChange = { v ->
          onUpdateSettings(state.settings.copy(bufferSeconds = v.roundToInt().coerceIn(2, 10)))
        },
        valueRange = 2f..10f,
        steps = 7,
        colors =
          SliderDefaults.colors(
            thumbColor = CyberAccent,
            activeTrackColor = CyberVioletBright,
            inactiveTrackColor = CyberFieldBg,
          ),
        modifier = Modifier.testTag("buffer_seconds_slider"),
      )

      Spacer(modifier = Modifier.height(8.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text("Empty Queue Sleep Time", style = MaterialTheme.typography.bodyLarge, color = CyberTextPrimary)
        Text(
          text = "${state.settings.emptyQueueSleepSeconds}s",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          color = CyberAccent,
        )
      }
      Slider(
        value = state.settings.emptyQueueSleepSeconds.coerceIn(2, 120).toFloat(),
        onValueChange = { v ->
          onUpdateSettings(
            state.settings.copy(emptyQueueSleepSeconds = v.roundToInt().coerceIn(2, 120))
          )
        },
        valueRange = 2f..120f,
        steps = 117,
        colors =
          SliderDefaults.colors(
            thumbColor = CyberAccent,
            activeTrackColor = CyberVioletBright,
            inactiveTrackColor = CyberFieldBg,
          ),
        modifier = Modifier.testTag("empty_sleep_slider"),
      )

      Spacer(modifier = Modifier.height(8.dp))
      Text("WebView User-Agent", style = MaterialTheme.typography.bodyLarge, color = CyberTextPrimary)
      Spacer(modifier = Modifier.height(8.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        UserAgentMode.entries.forEach { mode ->
          val selected = state.settings.userAgentMode == mode
          ShimmerChipButton(
            selected = selected,
            onClick = { onUpdateSettings(state.settings.copy(userAgentMode = mode)) },
            shape = RoundedCornerShape(12.dp),
            minHeight = 46.dp,
            modifier = Modifier.weight(1f).height(46.dp).testTag("ua_${mode.name.lowercase()}"),
          ) {
            Text(
              text = mode.label,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Bold,
              color = if (selected) CyberTextPrimary else CyberTextSecondary,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(
            imageVector =
              if (state.settings.captchaAlertVolume <= 0) Icons.Filled.VolumeOff
              else Icons.Filled.VolumeUp,
            contentDescription = "Captcha Alert Volume",
            tint = if (state.settings.captchaAlertVolume <= 0) CyberTextMuted else CyberAccent,
            modifier = Modifier.size(18.dp),
          )
          Text("Captcha Alert Volume", style = MaterialTheme.typography.bodyLarge, color = CyberTextPrimary)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text =
              if (state.settings.captchaAlertVolume <= 0) "Muted"
              else "${state.settings.captchaAlertVolume}%",
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            color = if (state.settings.captchaAlertVolume <= 0) CyberTextMuted else CyberAccent,
          )
          ShimmerSmallButton(
            onClick = { onToggleTestCaptchaSound(state.settings.captchaAlertVolume) },
            shape = RoundedCornerShape(10.dp),
            minHeight = 38.dp,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            borderTint = if (state.captchaTestPlaying) CyberRose else CyberAccent.copy(alpha = 0.7f),
            modifier = Modifier.minimumInteractiveComponentSize().testTag("test_captcha_sound_button"),
          ) {
            Text(
              text = if (state.captchaTestPlaying) "Stop" else "Test Sound",
              fontFamily = JetBrainsMonoFontFamily,
              fontWeight = FontWeight.Bold,
              fontSize = 11.sp,
              color = if (state.captchaTestPlaying) CyberRose else CyberTextPrimary,
            )
          }
        }
      }
      Slider(
        value = state.settings.captchaAlertVolume.toFloat(),
        onValueChange = { v ->
          onUpdateSettings(
            state.settings.copy(captchaAlertVolume = v.roundToInt().coerceIn(0, 100))
          )
        },
        valueRange = 0f..100f,
        steps = 19,
        colors =
          SliderDefaults.colors(
            thumbColor = CyberAccent,
            activeTrackColor = CyberVioletBright,
            inactiveTrackColor = CyberFieldBg,
          ),
        modifier = Modifier.testTag("captcha_volume_slider"),
      )
    }

    // 3. System & Session
    CyberGlassCard {
      Text("System & Background Survival", style = MaterialTheme.typography.titleLarge, color = CyberTextPrimary)
      Spacer(modifier = Modifier.height(12.dp))

      ShimmerGradientButton(
        onClick = onRequestBatteryBypass,
        shape = RoundedCornerShape(14.dp),
        minHeight = 48.dp,
        borderTint = if (state.batteryOptimizationIgnored) CyberEmerald else CyberAmber,
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("disable_battery_opt_button"),
      ) {
        Icon(
          Icons.Filled.BatteryChargingFull,
          contentDescription = null,
          tint = if (state.batteryOptimizationIgnored) CyberEmerald else CyberAmber,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            if (state.batteryOptimizationIgnored) "Battery Optimization Disabled ✓"
            else "Disable Battery Optimization (Recommended)",
          fontWeight = FontWeight.Bold,
          fontSize = 13.sp,
          color = CyberTextPrimary,
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      ShimmerSmallButton(
        onClick = { showClearCookiesDialog = true },
        shape = RoundedCornerShape(14.dp),
        minHeight = 48.dp,
        borderTint = CyberRose.copy(alpha = 0.75f),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("clear_cookies_button"),
      ) {
        Icon(Icons.Filled.DeleteForever, contentDescription = null, tint = CyberRose, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Clear Cookies / Reset Session", color = CyberRose, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
      }
    }

    Spacer(modifier = Modifier.height(10.dp))
  }

  if (showClearCookiesDialog) {
    AlertDialog(
      onDismissRequest = { showClearCookiesDialog = false },
      containerColor = CyberSurfaceElevated,
      title = { Text("Reset WebView Session?", color = CyberTextPrimary) },
      text = {
        Text(
          "This clears all saved aviso.bz and YouTube cookies and reloads the login page.",
          color = CyberTextSecondary,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showClearCookiesDialog = false
            onClearCookies()
            Toast.makeText(context, "Cookies cleared", Toast.LENGTH_SHORT).show()
          }
        ) {
          Text("Reset", color = CyberRose, fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { showClearCookiesDialog = false }) {
          Text("Cancel", color = CyberTextSecondary)
        }
      },
    )
  }

  activeVpnPortal?.let { portal ->
    VpnWebsitePortalDialog(
      portal = portal,
      onDismiss = { activeVpnPortal = null },
      onApplyNordCredentials = { fetchedUser, fetchedPass ->
        val defaultServer = ProxyManager.NORD_SOCKS_SERVERS.first()
        val cfg =
          ProxyConfig(
            enabled = true,
            protocol = ProxyProtocol.SOCKS5,
            host = defaultServer.host,
            port = ProxyManager.NORD_SOCKS_PORT,
            username = fetchedUser.trim(),
            password = fetchedPass,
          )
        onSaveProxy(cfg)
        onTestProxy(cfg)
        activeVpnPortal = null
        Toast.makeText(
          context,
          "NordVPN SOCKS5 connected (${defaultServer.label})",
          Toast.LENGTH_SHORT,
        ).show()
      },
    )
  }
}

private enum class VpnWebPortal(
  val title: String,
  val initialUrl: String,
  val manualSetupUrl: String? = null,
) {
  NORDVPN(
    title = "NordVPN Website",
    initialUrl = "https://my.nordaccount.com/",
    manualSetupUrl = "https://my.nordaccount.com/dashboard/nordvpn/manual-configuration/service-credentials/",
  ),
  BITDEFENDER(
    title = "Bitdefender Central",
    initialUrl = "https://central.bitdefender.com/",
  ),
  EXPRESSVPN(
    title = "ExpressVPN Website",
    initialUrl = "https://www.expressvpn.com/sign-in",
  ),
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun VpnWebsitePortalDialog(
  portal: VpnWebPortal,
  onDismiss: () -> Unit,
  onApplyNordCredentials: (username: String, password: String) -> Unit,
) {
  val context = LocalContext.current
  var currentUrl by remember(portal) { mutableStateOf(portal.initialUrl) }
  var isLoading by remember(portal) { mutableStateOf(true) }
  var portalWebView by remember { mutableStateOf<WebView?>(null) }

  BackHandler {
    val wv = portalWebView
    if (wv != null && wv.canGoBack()) {
      wv.goBack()
    } else {
      onDismiss()
    }
  }

  DisposableEffect(portal) {
    onDispose {
      portalWebView?.let { wv ->
        runCatching {
          wv.stopLoading()
          (wv.parent as? ViewGroup)?.removeView(wv)
          wv.destroy()
        }
      }
      portalWebView = null
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier.fillMaxSize().padding(10.dp),
      shape = RoundedCornerShape(18.dp),
      color = CyberBg,
      border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.6f)),
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        // Header bar
        Surface(
          color = CyberSurfaceElevated,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            IconButton(
              onClick = {
                val wv = portalWebView
                if (wv != null && wv.canGoBack()) wv.goBack() else onDismiss()
              },
              modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = CyberTextPrimary,
              )
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
              Text(
                text = portal.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = CyberTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = currentUrl,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                color = CyberTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            IconButton(
              onClick = { portalWebView?.reload() },
              modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
              Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "Reload",
                tint = CyberCyan,
              )
            }
            IconButton(
              onClick = onDismiss,
              modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
              Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Close",
                tint = CyberRose,
              )
            }
          }
        }

        if (portal == VpnWebPortal.NORDVPN) {
          Surface(
            color = CyberFieldBg,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              ShimmerSmallButton(
                onClick = {
                  portal.manualSetupUrl?.let { url ->
                    portalWebView?.loadUrl(url)
                  }
                },
                shape = RoundedCornerShape(10.dp),
                minHeight = 40.dp,
                borderTint = CyberAccent.copy(alpha = 0.7f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).height(40.dp),
              ) {
                Text(
                  text = "1. Manual Setup",
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  color = CyberTextPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              ShimmerSmallButton(
                onClick = {
                  val wv = portalWebView ?: return@ShimmerSmallButton
                  wv.evaluateJavascript(EXTRACT_NORD_SERVICE_CREDS_JS) { raw ->
                    val decoded =
                      runCatching {
                        if (raw == null || raw == "null") ""
                        else if (raw.startsWith("\"") && raw.endsWith("\"")) {
                          JSONTokener(raw).nextValue()?.toString().orEmpty()
                        } else {
                          raw
                        }
                      }.getOrDefault("")
                    val json = runCatching { JSONObject(decoded) }.getOrNull()
                    val u = json?.optString("username", "")?.trim().orEmpty()
                    val p = json?.optString("password", "")?.trim().orEmpty()
                    if (u.isNotBlank() && p.isNotBlank()) {
                      onApplyNordCredentials(u, p)
                    } else {
                      Toast.makeText(
                        context,
                        "Log in and open Manual Setup -> Service Credentials first",
                        Toast.LENGTH_LONG,
                      ).show()
                    }
                  }
                },
                shape = RoundedCornerShape(10.dp),
                minHeight = 40.dp,
                borderTint = CyberEmerald.copy(alpha = 0.8f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).height(40.dp),
              ) {
                Text(
                  text = "2. Grab & Connect",
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  color = CyberEmerald,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }

        if (isLoading) {
          LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = CyberCyan,
            trackColor = CyberFieldBg,
          )
        }

        AndroidView(
          factory = { ctx ->
            WebView(ctx).apply {
              portalWebView = this
              val cm = CookieManager.getInstance()
              cm.setAcceptCookie(true)
              cm.setAcceptThirdPartyCookies(this, true)
              settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                javaScriptCanOpenWindowsAutomatically = true
                setSupportMultipleWindows(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                val baseUa = WebSettings.getDefaultUserAgent(ctx)
                userAgentString = baseUa.replace("; wv)", ")")
              }
              webChromeClient = WebChromeClient()
              webViewClient =
                object : WebViewClient() {
                  override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                  ): Boolean {
                    val url = request?.url?.toString().orEmpty()
                    return !(url.startsWith("http://", true) || url.startsWith("https://", true))
                  }

                  override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    isLoading = true
                    if (!url.isNullOrBlank()) currentUrl = url
                  }

                  override fun onPageFinished(view: WebView?, url: String?) {
                    isLoading = false
                    if (!url.isNullOrBlank()) currentUrl = url
                    runCatching { CookieManager.getInstance().flush() }
                  }
                }
              loadUrl(portal.initialUrl)
            }
          },
          modifier = Modifier.weight(1f).fillMaxWidth(),
        )
      }
    }
  }
}

private const val EXTRACT_NORD_SERVICE_CREDS_JS =
  """
  (function() {
    try {
      var href = (location.href || '').toLowerCase();
      var bodyText = (document.body && document.body.innerText || '');
      if (document.querySelector('input[type="email"]')) {
        return JSON.stringify({ username: '', password: '' });
      }
      var candidates = [];
      var inputs = document.querySelectorAll('input[readonly], input[type="text"], code, pre, [data-testid]');
      for (var i = 0; i < inputs.length; i++) {
        var el = inputs[i];
        var v = (el.value !== undefined && el.value !== null && el.value !== '') ? String(el.value).trim() : (el.innerText || '').trim();
        if (v.length >= 12 && v.length <= 64 && !/\s/.test(v) && v.indexOf('@') === -1 && v.indexOf('http') === -1) {
          if (candidates.indexOf(v) === -1) candidates.push(v);
        }
      }
      if (candidates.length >= 2) {
        return JSON.stringify({ username: candidates[0], password: candidates[1] });
      }
      var lines = bodyText.split(/\r?\n/).map(function(s) { return s.trim(); }).filter(Boolean);
      var foundUser = '';
      var foundPass = '';
      for (var j = 0; j < lines.length; j++) {
        var low = lines[j].toLowerCase();
        if ((low === 'username' || low.indexOf('service username') !== -1) && j + 1 < lines.length) {
          var nextU = lines[j + 1].trim();
          if (nextU.length >= 12 && nextU.length <= 64 && !/\s/.test(nextU) && nextU.indexOf('@') === -1) {
            foundUser = nextU;
          }
        }
        if ((low === 'password' || low.indexOf('service password') !== -1) && j + 1 < lines.length) {
          var nextP = lines[j + 1].trim();
          if (nextP.length >= 12 && nextP.length <= 64 && !/\s/.test(nextP)) {
            foundPass = nextP;
          }
        }
      }
      return JSON.stringify({ username: foundUser, password: foundPass });
    } catch (e) {
      return JSON.stringify({ username: '', password: '' });
    }
  })();
  """

@Composable
private fun ExternalVpnLaunchButton(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ShimmerSmallButton(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    minHeight = 48.dp,
    borderTint = CyberAccent.copy(alpha = 0.65f),
    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
    modifier = modifier.height(48.dp),
  ) {
    Icon(
      imageVector = Icons.Filled.Language,
      contentDescription = "Open $label Website",
      tint = CyberCyan,
      modifier = Modifier.size(14.dp),
    )
    Spacer(modifier = Modifier.width(4.dp))
    Text(
      text = label,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 11.sp,
      color = CyberTextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
