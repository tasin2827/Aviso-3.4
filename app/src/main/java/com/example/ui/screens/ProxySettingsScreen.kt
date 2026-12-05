package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.example.model.AutomationSettings
import com.example.model.AutomationUiState
import com.example.model.ProxyConfig
import com.example.model.ProxyProtocol
import com.example.model.ProxyTestResult
import com.example.model.UserAgentMode
import com.example.proxy.ProxyManager
import kotlinx.coroutines.launch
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

  val nordServers = ProxyManager.NORD_SOCKS_SERVERS
  var selectedNordServer by remember {
    mutableStateOf(
      nordServers.firstOrNull { it.host.equals(state.proxyConfig.host.trim(), ignoreCase = true) }
        ?: nordServers.first(),
    )
  }
  var nordMenuExpanded by remember { mutableStateOf(false) }
  var nordUsername by remember {
    mutableStateOf(
      if (nordServers.any { it.host.equals(state.proxyConfig.host.trim(), ignoreCase = true) }) {
        state.proxyConfig.username
      } else {
        ""
      },
    )
  }
  var nordPassword by remember {
    mutableStateOf(
      if (nordServers.any { it.host.equals(state.proxyConfig.host.trim(), ignoreCase = true) }) {
        state.proxyConfig.password
      } else {
        ""
      },
    )
  }
  var showNordPassword by remember { mutableStateOf(false) }
  var appIpResult by remember { mutableStateOf(ProxyTestResult()) }

  val isNordConnected =
    state.proxyConfig.enabled &&
      state.proxyConfig.protocol == ProxyProtocol.SOCKS5 &&
      state.proxyConfig.port == ProxyManager.NORD_SOCKS_PORT &&
      nordServers.any { it.host.equals(state.proxyConfig.host.trim(), ignoreCase = true) }

  LaunchedEffect(state.proxyConfig) {
    enabled = state.proxyConfig.enabled
    protocol = state.proxyConfig.protocol
    host = state.proxyConfig.host
    portText = state.proxyConfig.port.toString()
    username = state.proxyConfig.username
    password = state.proxyConfig.password
    val matchedNord =
      nordServers.firstOrNull { it.host.equals(state.proxyConfig.host.trim(), ignoreCase = true) }
    if (matchedNord != null) {
      selectedNordServer = matchedNord
      if (state.proxyConfig.username.isNotBlank()) nordUsername = state.proxyConfig.username
      if (state.proxyConfig.password.isNotBlank()) nordPassword = state.proxyConfig.password
    }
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

    // 1B. Built-In NordVPN (App-Only Mode)
    CyberGlassCard(borderColor = if (isNordConnected) CyberEmerald else CyberCyan.copy(alpha = 0.6f)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            Icons.Filled.VpnKey,
            contentDescription = null,
            tint = if (isNordConnected) CyberEmerald else CyberCyan,
            modifier = Modifier.size(22.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Column {
            Text("NordVPN (App-Only Mode)", style = MaterialTheme.typography.titleLarge, color = CyberTextPrimary)
            Text(
              text = "SOCKS5 Port ${ProxyManager.NORD_SOCKS_PORT} · WebViews only",
              style = MaterialTheme.typography.bodyMedium,
              color = CyberTextSecondary,
            )
          }
        }
        if (isNordConnected) {
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = CyberEmerald.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, CyberEmerald.copy(alpha = 0.6f)),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
              PulsingStatusDot(color = CyberEmerald, active = true, size = 7.dp)
              Text(
                text = "CONNECTED • App-Only",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                color = CyberEmerald,
              )
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(12.dp))

      Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
          value = "${selectedNordServer.label} · ${selectedNordServer.host} (Port: ${ProxyManager.NORD_SOCKS_PORT})",
          onValueChange = {},
          readOnly = true,
          label = { Text("Server Location (SOCKS5 Port: 1080)") },
          trailingIcon = {
            Icon(
              imageVector = Icons.Filled.ArrowDropDown,
              contentDescription = "Select NordVPN server location",
              tint = CyberCyan,
            )
          },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          colors = textFieldColors,
          modifier = Modifier.fillMaxWidth().testTag("nordvpn_server_dropdown"),
        )
        Box(
          modifier =
            Modifier.matchParentSize().clickable {
              nordMenuExpanded = true
            },
        )
        DropdownMenu(
          expanded = nordMenuExpanded,
          onDismissRequest = { nordMenuExpanded = false },
          containerColor = CyberSurfaceElevated,
        ) {
          nordServers.forEach { server ->
            DropdownMenuItem(
              text = {
                Column {
                  Text(
                    text = server.label,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = if (server.host == selectedNordServer.host) CyberCyan else CyberTextPrimary,
                  )
                  Text(
                    text = "${server.host}:1080",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    color = CyberTextSecondary,
                  )
                }
              },
              onClick = {
                selectedNordServer = server
                nordMenuExpanded = false
              },
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      OutlinedTextField(
        value = nordUsername,
        onValueChange = { nordUsername = it },
        label = { Text("NordVPN Service Username") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = textFieldColors,
        modifier = Modifier.fillMaxWidth().testTag("nordvpn_user_input"),
      )

      Spacer(modifier = Modifier.height(8.dp))

      OutlinedTextField(
        value = nordPassword,
        onValueChange = { nordPassword = it },
        label = { Text("NordVPN Service Password") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (showNordPassword) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
          IconButton(onClick = { showNordPassword = !showNordPassword }) {
            Icon(
              imageVector = if (showNordPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
              contentDescription = "Toggle NordVPN password visibility",
              tint = CyberTextSecondary,
            )
          }
        },
        colors = textFieldColors,
        modifier = Modifier.fillMaxWidth().testTag("nordvpn_pass_input"),
      )

      Spacer(modifier = Modifier.height(6.dp))

      Text(
        text = "Note: NordVPN blocks normal email/pass on 3rd-party apps—use your Service Username & Password from Nord Account -> Manual Setup.",
        style = MaterialTheme.typography.bodySmall,
        color = CyberAmber,
      )

      Spacer(modifier = Modifier.height(12.dp))

      if (isNordConnected) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          ShimmerSmallButton(
            onClick = {
              onSaveProxy(state.proxyConfig.copy(enabled = false))
              Toast.makeText(context, "NordVPN App-Only disconnected", Toast.LENGTH_SHORT).show()
            },
            shape = RoundedCornerShape(14.dp),
            minHeight = 48.dp,
            borderTint = CyberRose.copy(alpha = 0.8f),
            modifier = Modifier.weight(1f).height(48.dp).testTag("nordvpn_disconnect_button"),
          ) {
            Text("Disconnect", color = CyberRose, fontWeight = FontWeight.Bold, fontSize = 13.sp)
          }
          ShimmerGradientButton(
            onClick = {
              val cleanUser = nordUsername.trim()
              if (cleanUser.isBlank() || nordPassword.isBlank()) {
                Toast.makeText(context, "Enter NordVPN Service Username & Password", Toast.LENGTH_SHORT).show()
                return@ShimmerGradientButton
              }
              val cfg =
                ProxyConfig(
                  enabled = true,
                  protocol = ProxyProtocol.SOCKS5,
                  host = selectedNordServer.host,
                  port = ProxyManager.NORD_SOCKS_PORT,
                  username = cleanUser,
                  password = nordPassword,
                )
              onSaveProxy(cfg)
              onTestProxy(cfg)
            },
            enabled = !state.proxyTestResult.isTesting,
            isLoading = state.proxyTestResult.isTesting,
            shape = RoundedCornerShape(14.dp),
            minHeight = 48.dp,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.weight(1.3f).height(48.dp).testTag("nordvpn_connect_button"),
          ) {
            Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Verify IP", fontWeight = FontWeight.Bold, fontSize = 12.sp)
          }
        }
      } else {
        ShimmerGradientButton(
          onClick = {
            val cleanUser = nordUsername.trim()
            if (cleanUser.isBlank() || nordPassword.isBlank()) {
              Toast.makeText(context, "Enter NordVPN Service Username & Password", Toast.LENGTH_SHORT).show()
              return@ShimmerGradientButton
            }
            val cfg =
              ProxyConfig(
                enabled = true,
                protocol = ProxyProtocol.SOCKS5,
                host = selectedNordServer.host,
                port = ProxyManager.NORD_SOCKS_PORT,
                username = cleanUser,
                password = nordPassword,
              )
            onSaveProxy(cfg)
            onTestProxy(cfg)
          },
          enabled = !state.proxyTestResult.isTesting,
          isLoading = state.proxyTestResult.isTesting,
          shape = RoundedCornerShape(14.dp),
          minHeight = 48.dp,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("nordvpn_connect_button"),
        ) {
          Icon(Icons.Filled.VpnKey, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text("Connect NordVPN (App-Only)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
      }
    }

    // 1C. External VPN Apps (Split-Tunnel)
    CyberGlassCard(borderColor = CyberAccent.copy(alpha = 0.6f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Public, contentDescription = null, tint = CyberAccent, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Column {
          Text("External VPN Apps (Split-Tunnel)", style = MaterialTheme.typography.titleLarge, color = CyberTextPrimary)
          Text(
            text = "Log in inside the VPN app -> Turn ON Split Tunneling -> Select ONLY this app.",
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
          onClick = { launchVpnAppOrPlayStore(context, "com.nordvpn.android", "NordVPN") },
          modifier = Modifier.weight(1f).testTag("launch_vpn_nord"),
        )
        ExternalVpnLaunchButton(
          label = "ExpressVPN",
          onClick = { launchVpnAppOrPlayStore(context, "com.expressvpn.vpn", "ExpressVPN") },
          modifier = Modifier.weight(1f).testTag("launch_vpn_express"),
        )
        ExternalVpnLaunchButton(
          label = "Bitdefender",
          onClick = { launchVpnAppOrPlayStore(context, "com.bitdefender.vpn", "Bitdefender") },
          modifier = Modifier.weight(1f).testTag("launch_vpn_bitdefender"),
        )
      }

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
}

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
      imageVector = Icons.Filled.OpenInNew,
      contentDescription = "Open $label",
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

private fun launchVpnAppOrPlayStore(
  context: Context,
  packageName: String,
  displayName: String,
) {
  val launchIntent =
    context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  if (launchIntent != null) {
    runCatching { context.startActivity(launchIntent) }
      .onFailure {
        Toast.makeText(context, "Could not open $displayName", Toast.LENGTH_SHORT).show()
      }
    return
  }
  val marketIntent =
    Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  val webIntent =
    Intent(
      Intent.ACTION_VIEW,
      Uri.parse("https://play.google.com/store/apps/details?id=$packageName"),
    ).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  runCatching { context.startActivity(marketIntent) }
    .recoverCatching { context.startActivity(webIntent) }
    .onFailure {
      Toast.makeText(context, "Play Store unavailable for $displayName", Toast.LENGTH_SHORT).show()
    }
}
