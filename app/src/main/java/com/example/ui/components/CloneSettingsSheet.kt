package com.example.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SettingsRepository
import com.example.model.CloneProfile
import com.example.model.CloneProxySettings
import com.example.model.ProxyConfig
import com.example.model.ProxyProtocol
import com.example.model.UserAgentPresets
import com.example.proxy.ProxyManager
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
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
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloneSettingsSheet(
  profile: CloneProfile,
  proxySettings: CloneProxySettings,
  duplicateIps: Set<String>,
  onSave: (CloneProfile, CloneProxySettings) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  var name by remember(profile) { mutableStateOf(profile.name) }
  var selectedUaPresetId by remember(profile) { mutableStateOf(profile.userAgentPresetId) }
  var customUa by remember(profile) { mutableStateOf(profile.customUserAgent) }

  var useProxy by remember(proxySettings) { mutableStateOf(proxySettings.useProxy) }
  var protocol by remember(proxySettings) { mutableStateOf(proxySettings.proxyConfig.protocol) }
  var host by remember(proxySettings) { mutableStateOf(proxySettings.proxyConfig.host) }
  var portText by remember(proxySettings) { mutableStateOf(proxySettings.proxyConfig.port.toString()) }
  var username by remember(proxySettings) { mutableStateOf(proxySettings.proxyConfig.username) }
  var password by remember(proxySettings) { mutableStateOf(proxySettings.proxyConfig.password) }
  var quickPaste by remember { mutableStateOf("") }

  var nordCountryId by remember(proxySettings) { mutableStateOf(proxySettings.nordCountryId) }
  var nordCountryName by remember(proxySettings) { mutableStateOf(proxySettings.nordCountryName) }
  var nordCountries by remember { mutableStateOf<List<ProxyManager.NordCountry>>(emptyList()) }
  var showNordPicker by remember { mutableStateOf(false) }
  var nordConnecting by remember { mutableStateOf(false) }

  var testing by remember { mutableStateOf(false) }
  var testResultMsg by remember { mutableStateOf("") }
  var testResultOk by remember { mutableStateOf<Boolean?>(null) }
  var verifiedIp by remember(proxySettings) { mutableStateOf(proxySettings.lastVerifiedIp) }
  var verifiedLatency by remember(proxySettings) { mutableStateOf(proxySettings.lastLatencyMs) }

  LaunchedEffect(Unit) {
    nordCountries = ProxyManager.fetchNordCountries()
  }

  val isDuplicateIp = verifiedIp.isNotBlank() && verifiedIp in duplicateIps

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
          .padding(horizontal = 18.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Clone #${profile.slotId} Settings",
          fontSize = 18.sp,
          fontWeight = FontWeight.Bold,
          color = CyberTextPrimary,
        )
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.minimumInteractiveComponentSize(),
        ) {
          Icon(Icons.Filled.Close, contentDescription = "Close", tint = CyberTextSecondary)
        }
      }

      OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text("Clone Name") },
        singleLine = true,
        colors = cloneFieldColors(),
        modifier = Modifier.fillMaxWidth().testTag("clone_settings_name_input"),
      )

      // Proxy Toggle
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = CyberFieldBg,
        border = BorderStroke(1.dp, if (useProxy) CyberCyan.copy(alpha = 0.6f) else CyberSurfaceBorder),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Security, contentDescription = null, tint = if (useProxy) CyberCyan else CyberTextMuted)
            Column {
              Text("Use Proxy (Optional)", color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
              Text(
                if (useProxy) "Fail-closed zero IP leak" else "OFF · Uses direct device IP",
                color = if (useProxy) CyberCyan else CyberTextMuted,
                fontSize = 11.sp,
              )
            }
          }
          Switch(
            checked = useProxy,
            onCheckedChange = { useProxy = it },
            colors = SwitchDefaults.colors(checkedThumbColor = CyberTextPrimary, checkedTrackColor = CyberCyan),
            modifier = Modifier.testTag("clone_proxy_toggle"),
          )
        }
      }

      AnimatedVisibility(visible = useProxy) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          // Protocol pills
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProxyProtocol.entries.forEach { proto ->
              val sel = protocol == proto
              ShimmerChipButton(
                selected = sel,
                onClick = { protocol = proto },
                shape = RoundedCornerShape(10.dp),
                minHeight = 42.dp,
                modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("clone_proto_${proto.name.lowercase()}"),
              ) {
                Text(
                  text = proto.label,
                  fontSize = 11.sp,
                  fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                  color = if (sel) CyberTextPrimary else CyberTextSecondary,
                )
              }
            }
          }

          // Quick Paste
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedTextField(
              value = quickPaste,
              onValueChange = { quickPaste = it },
              label = { Text("Quick Paste (ip:port:user:pass)") },
              singleLine = true,
              colors = cloneFieldColors(),
              modifier = Modifier.weight(1f).testTag("clone_quick_paste_input"),
            )
            ShimmerSmallButton(
              onClick = {
                val parsed = SettingsRepository.parseProxyQuickString(quickPaste, currentEnabled = true)
                if (parsed != null) {
                  protocol = parsed.protocol
                  host = parsed.host
                  portText = parsed.port.toString()
                  username = parsed.username
                  password = parsed.password
                  quickPaste = ""
                  Toast.makeText(context, "Parsed ${parsed.protocol.label} proxy", Toast.LENGTH_SHORT).show()
                } else {
                  Toast.makeText(context, "Invalid format. Use ip:port:user:pass", Toast.LENGTH_SHORT).show()
                }
              },
              borderTint = CyberAccent,
              minHeight = 48.dp,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_quick_paste_apply"),
            ) {
              Text("Parse", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
            }
          }

          // NordVPN Country Picker
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = CyberFieldBg,
            border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.5f)),
            modifier =
              Modifier.fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(12.dp))
                .clickable { showNordPicker = true }
                .testTag("clone_nord_picker_button"),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Public, contentDescription = "NordVPN Countries", tint = CyberAccent, modifier = Modifier.size(18.dp))
                Column {
                  Text(
                    text = if (nordCountryName.isNotBlank()) "NordVPN · $nordCountryName" else "NordVPN 100+ Countries (Port 89)",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = CyberTextPrimary,
                  )
                  Text("Uses Service Username & Password below", fontSize = 10.sp, color = CyberTextMuted)
                }
              }
              if (nordConnecting) {
                CircularProgressIndicator(color = CyberAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
              } else {
                Text("Select", color = CyberAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
              }
            }
          }

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = host,
              onValueChange = { host = it },
              label = { Text("Host / IP") },
              singleLine = true,
              colors = cloneFieldColors(),
              modifier = Modifier.weight(1.7f),
            )
            OutlinedTextField(
              value = portText,
              onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
              label = { Text("Port") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              singleLine = true,
              colors = cloneFieldColors(),
              modifier = Modifier.weight(0.9f),
            )
          }

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = username,
              onValueChange = { username = it },
              label = { Text("Username") },
              singleLine = true,
              colors = cloneFieldColors(),
              modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
              value = password,
              onValueChange = { password = it },
              label = { Text("Password") },
              visualTransformation = PasswordVisualTransformation(),
              singleLine = true,
              colors = cloneFieldColors(),
              modifier = Modifier.weight(1f),
            )
          }
        }
      }

      // Test Proxy & Check IP Button
      ShimmerSmallButton(
        onClick = {
          testing = true
          testResultMsg = ""
          testResultOk = null
          scope.launch {
            val res =
              if (useProxy) {
                val cfg =
                  ProxyConfig(
                    enabled = true,
                    protocol = protocol,
                    host = host.trim(),
                    port = portText.toIntOrNull() ?: 1080,
                    username = username.trim(),
                    password = password,
                  )
                ProxyManager.verifyProxyViaBridge(cfg)
              } else {
                ProxyManager.fetchDirectAppIp()
              }
            testing = false
            testResultOk = res.success
            testResultMsg = res.message
            if (res.success == true && res.externalIp.isNotBlank()) {
              verifiedIp = res.externalIp
              verifiedLatency = res.latencyMs
            }
          }
        },
        borderTint = CyberCyan.copy(alpha = 0.75f),
        minHeight = 46.dp,
        modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("clone_test_proxy_button"),
      ) {
        if (testing) {
          CircularProgressIndicator(color = CyberCyan, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text("Testing...", color = CyberTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        } else {
          Icon(Icons.Filled.NetworkCheck, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            if (useProxy) "Test Proxy & Check IP" else "Check Direct IP",
            color = CyberTextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
          )
        }
      }

      if (testResultMsg.isNotBlank()) {
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = (if (testResultOk == true) CyberEmerald else CyberRose).copy(alpha = 0.14f),
          border = BorderStroke(1.dp, (if (testResultOk == true) CyberEmerald else CyberRose).copy(alpha = 0.55f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = if (testResultOk == true) Icons.Filled.CheckCircle else Icons.Filled.Warning,
              contentDescription = null,
              tint = if (testResultOk == true) CyberEmerald else CyberRose,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = testResultMsg,
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 11.sp,
              color = if (testResultOk == true) CyberEmerald else CyberRose,
            )
          }
        }
      }

      if (isDuplicateIp) {
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = CyberAmber.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, CyberAmber.copy(alpha = 0.55f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(Icons.Filled.Warning, contentDescription = "Duplicate IP warning", tint = CyberAmber, modifier = Modifier.size(16.dp))
            Text(
              text = "Duplicate IP ($verifiedIp): another clone is using the same IP. Use a unique proxy to protect accounts.",
              fontSize = 11.sp,
              color = CyberAmber,
            )
          }
        }
      }

      // User-Agent Presets
      Text("User-Agent Preset", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        UserAgentPresets.PRESETS.forEach { preset ->
          val sel = selectedUaPresetId == preset.id
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (sel) CyberAccent.copy(alpha = 0.18f) else CyberFieldBg,
            border = BorderStroke(1.dp, if (sel) CyberAccent else CyberSurfaceBorder.copy(alpha = 0.5f)),
            modifier =
              Modifier.fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(10.dp))
                .clickable { selectedUaPresetId = preset.id },
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(preset.label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(preset.subtitle, fontSize = 10.sp, color = CyberTextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
              if (sel) {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Selected", tint = CyberAccent, modifier = Modifier.size(18.dp))
              }
            }
          }
        }
      }

      AnimatedVisibility(visible = selectedUaPresetId == UserAgentPresets.ID_CUSTOM) {
        OutlinedTextField(
          value = customUa,
          onValueChange = { customUa = it },
          label = { Text("Custom User-Agent String") },
          colors = cloneFieldColors(),
          modifier = Modifier.fillMaxWidth().testTag("clone_custom_ua_input"),
        )
      }

      ShimmerGradientButton(
        onClick = {
          val updatedProfile =
            profile.copy(
              name = name.trim().ifBlank { "Clone #${profile.slotId}" },
              userAgentPresetId = selectedUaPresetId,
              customUserAgent = customUa.trim(),
            )
          val updatedProxy =
            CloneProxySettings(
              slotId = profile.slotId,
              useProxy = useProxy,
              proxyConfig =
                ProxyConfig(
                  enabled = useProxy,
                  protocol = protocol,
                  host = host.trim(),
                  port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 1080,
                  username = username.trim(),
                  password = password,
                ),
              nordCountryId = nordCountryId,
              nordCountryName = nordCountryName,
              lastVerifiedIp = verifiedIp,
              lastLatencyMs = verifiedLatency,
              lastError = if (testResultOk == false) testResultMsg else "",
            )
          onSave(updatedProfile, updatedProxy)
        },
        shape = RoundedCornerShape(14.dp),
        minHeight = 52.dp,
        modifier = Modifier.fillMaxWidth().testTag("clone_settings_save_button"),
      ) {
        Text("Save Clone Settings", color = CyberTextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
      }

      Spacer(modifier = Modifier.height(10.dp))
    }
  }

  if (showNordPicker) {
    var search by remember { mutableStateOf("") }
    val filtered =
      remember(nordCountries, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) nordCountries
        else nordCountries.filter { it.name.lowercase().contains(q) || it.code.lowercase().contains(q) }
      }
    AlertDialog(
      onDismissRequest = { showNordPicker = false },
      containerColor = CyberSurfaceElevated,
      title = { Text("Select NordVPN Country", color = CyberTextPrimary, fontWeight = FontWeight.Bold) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            label = { Text("Search country...") },
            singleLine = true,
            colors = cloneFieldColors(),
            modifier = Modifier.fillMaxWidth(),
          )
          LazyColumn(modifier = Modifier.height(260.dp)) {
            items(filtered, key = { it.id }) { country ->
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable {
                      showNordPicker = false
                      nordCountryId = country.id
                      nordCountryName = country.name
                      nordConnecting = true
                      scope.launch {
                        val res = ProxyManager.connectNordCountry(country, username, password)
                        nordConnecting = false
                        val cfg = res.config
                        if (cfg != null) {
                          protocol = cfg.protocol
                          host = cfg.host
                          portText = cfg.port.toString()
                        }
                        testResultOk = res.success
                        testResultMsg = res.message
                        if (res.success && res.externalIp.isNotBlank()) {
                          verifiedIp = res.externalIp
                          verifiedLatency = res.latencyMs
                        }
                      }
                    }
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Text(country.flag, fontSize = 18.sp)
                Text(country.name, color = CyberTextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(country.code, color = CyberTextMuted, fontSize = 11.sp, fontFamily = JetBrainsMonoFontFamily)
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showNordPicker = false }) {
          Text("Close", color = CyberAccent)
        }
      },
    )
  }
}

@Composable
private fun cloneFieldColors() =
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
