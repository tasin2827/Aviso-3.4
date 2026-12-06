package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

private const val VPN_PREFS_NAME = "aviso_vpn_prefs"
private const val KEY_NORD_USER = "nord_service_user"
private const val KEY_NORD_PASS = "nord_service_pass"
private const val KEY_NORD_COUNTRY_ID = "nord_country_id"
private const val KEY_SAVED_PROFILES = "saved_proxy_profiles_json"

private data class SavedProxyProfile(
  val id: String,
  val label: String,
  val protocol: ProxyProtocol,
  val host: String,
  val port: Int,
  val username: String,
  val password: String,
) {
  fun toProxyConfig(enabled: Boolean = true): ProxyConfig =
    ProxyConfig(
      enabled = enabled,
      protocol = protocol,
      host = host,
      port = port,
      username = username,
      password = password,
    )
}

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
  val vpnPrefs = remember { context.getSharedPreferences(VPN_PREFS_NAME, Context.MODE_PRIVATE) }

  var enabled by remember { mutableStateOf(state.proxyConfig.enabled) }
  var protocol by remember { mutableStateOf(state.proxyConfig.protocol) }
  var host by remember { mutableStateOf(state.proxyConfig.host) }
  var portText by remember { mutableStateOf(state.proxyConfig.port.toString()) }
  var username by remember { mutableStateOf(state.proxyConfig.username) }
  var password by remember { mutableStateOf(state.proxyConfig.password) }
  var showPassword by remember { mutableStateOf(false) }
  var quickPasteText by remember { mutableStateOf("") }
  var profileLabelText by remember { mutableStateOf("") }
  var savedProfiles by remember { mutableStateOf(loadSavedProxyProfiles(vpnPrefs)) }
  var showClearCookiesDialog by remember { mutableStateOf(false) }

  // NordVPN All Live Countries state
  var nordCountries by remember { mutableStateOf(ProxyManager.NORD_FALLBACK_COUNTRIES) }
  var countriesLoading by remember { mutableStateOf(false) }
  var selectedNordCountry by remember {
    val savedCountryId = vpnPrefs.getInt(KEY_NORD_COUNTRY_ID, 228)
    mutableStateOf(
      ProxyManager.NORD_FALLBACK_COUNTRIES.firstOrNull { it.id == savedCountryId }
        ?: ProxyManager.NORD_FALLBACK_COUNTRIES.first(),
    )
  }
  var showCountryPicker by remember { mutableStateOf(false) }
  var nordUsername by remember {
    mutableStateOf(
      vpnPrefs.getString(KEY_NORD_USER, "")?.takeIf { it.isNotBlank() }
        ?: if (state.proxyConfig.host.contains("nord", ignoreCase = true)) state.proxyConfig.username else "",
    )
  }
  var nordPassword by remember {
    mutableStateOf(
      vpnPrefs.getString(KEY_NORD_PASS, "")?.takeIf { it.isNotBlank() }
        ?: if (state.proxyConfig.host.contains("nord", ignoreCase = true)) state.proxyConfig.password else "",
    )
  }
  var showNordPassword by remember { mutableStateOf(false) }
  var nordConnecting by remember { mutableStateOf(false) }
  var nordConnectResult by remember { mutableStateOf<ProxyManager.NordConnectResult?>(null) }
  var showNordWebPortal by remember { mutableStateOf(false) }

  // Honest Split-Tunnel Verify App IP state (ExpressVPN & Bitdefender)
  var expressIpResult by remember { mutableStateOf(ProxyTestResult()) }
  var bitdefenderIpResult by remember { mutableStateOf(ProxyTestResult()) }

  val isNordTunnelActive =
    state.proxyConfig.enabled &&
      (state.proxyConfig.host.trim().endsWith(".nordvpn.com", ignoreCase = true) ||
        state.proxyConfig.host.trim().endsWith(".nordhold.net", ignoreCase = true))

  LaunchedEffect(Unit) {
    countriesLoading = true
    val live = ProxyManager.fetchNordCountries()
    if (live.isNotEmpty()) {
      nordCountries = live
      val savedId = vpnPrefs.getInt(KEY_NORD_COUNTRY_ID, selectedNordCountry.id)
      selectedNordCountry = live.firstOrNull { it.id == savedId } ?: live.first()
    }
    countriesLoading = false
  }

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

  fun triggerNordConnect(country: ProxyManager.NordCountry, user: String, pass: String) {
    if (nordConnecting) return
    val cleanUser = user.trim()
    if (cleanUser.isBlank() || pass.isBlank()) {
      Toast.makeText(
        context,
        "Enter NordVPN Service Username & Password (from Manual Setup)",
        Toast.LENGTH_SHORT,
      ).show()
      return
    }
    vpnPrefs.edit()
      .putString(KEY_NORD_USER, cleanUser)
      .putString(KEY_NORD_PASS, pass)
      .putInt(KEY_NORD_COUNTRY_ID, country.id)
      .apply()

    nordConnecting = true
    nordConnectResult = null
    coroutineScope.launch {
      val result = ProxyManager.connectNordCountry(country, cleanUser, pass)
      nordConnecting = false
      nordConnectResult = result
      if (result.success && result.config != null) {
        onSaveProxy(result.config)
        Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
      } else {
        Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
      }
    }
  }

  val textFieldColors = cyberOutlinedTextFieldColors()

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // 1. Proxy Tunnel Engine + Saved Country Profiles (Unlimited Countries)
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

      Spacer(modifier = Modifier.height(14.dp))
      HorizontalDivider(color = CyberSurfaceBorder.copy(alpha = 0.6f))
      Spacer(modifier = Modifier.height(12.dp))

      // Saved Country Profiles (Unlimited Countries)
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(Icons.Filled.Bookmark, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(18.dp))
        Text("Saved Country Profiles", style = MaterialTheme.typography.titleMedium, color = CyberTextPrimary)
      }
      Spacer(modifier = Modifier.height(8.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        OutlinedTextField(
          value = profileLabelText,
          onValueChange = { profileLabelText = it },
          label = { Text("Profile Name (e.g. USA Residential)") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          colors = textFieldColors,
          modifier = Modifier.weight(1f).testTag("proxy_profile_label_input"),
        )
        ShimmerSmallButton(
          onClick = {
            val draft = currentDraftConfig()
            if (!draft.isValid()) {
              Toast.makeText(context, "Enter a valid Host & Port first", Toast.LENGTH_SHORT).show()
              return@ShimmerSmallButton
            }
            val label = profileLabelText.trim().ifBlank { "${draft.protocol.label} · ${draft.host}" }
            val created =
              SavedProxyProfile(
                id = UUID.randomUUID().toString(),
                label = label,
                protocol = draft.protocol,
                host = draft.host,
                port = draft.port,
                username = draft.username,
                password = draft.password,
              )
            val updated = listOf(created) + savedProfiles
            savedProfiles = updated
            saveProxyProfiles(vpnPrefs, updated)
            profileLabelText = ""
            Toast.makeText(context, "Saved profile: $label", Toast.LENGTH_SHORT).show()
          },
          shape = RoundedCornerShape(14.dp),
          minHeight = 54.dp,
          borderTint = CyberEmerald.copy(alpha = 0.7f),
          contentPadding = PaddingValues(horizontal = 12.dp),
          modifier = Modifier.height(54.dp).testTag("save_proxy_profile_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = "Save Profile", tint = CyberEmerald, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Save", color = CyberEmerald, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
      }

      if (savedProfiles.isEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = "Save unlimited country proxies above to switch in 1 tap.",
          style = MaterialTheme.typography.bodySmall,
          color = CyberTextMuted,
        )
      } else {
        Spacer(modifier = Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          savedProfiles.forEach { profile ->
            val isActiveProfile =
              enabled &&
                protocol == profile.protocol &&
                host.trim().equals(profile.host.trim(), ignoreCase = true) &&
                portText.trim().toIntOrNull() == profile.port
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = if (isActiveProfile) CyberCyan.copy(alpha = 0.14f) else CyberFieldBg,
              border =
                BorderStroke(
                  1.dp,
                  if (isActiveProfile) CyberCyan.copy(alpha = 0.75f) else CyberSurfaceBorder,
                ),
              modifier =
                Modifier.fillMaxWidth().clickable {
                  enabled = true
                  protocol = profile.protocol
                  host = profile.host
                  portText = profile.port.toString()
                  username = profile.username
                  password = profile.password
                  val cfg = profile.toProxyConfig(enabled = true)
                  onSaveProxy(cfg)
                  onTestProxy(cfg)
                  Toast.makeText(context, "Switched to ${profile.label}", Toast.LENGTH_SHORT).show()
                },
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = profile.label,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = if (isActiveProfile) CyberCyan else CyberTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = "${profile.protocol.label} · ${profile.host}:${profile.port}",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    color = CyberTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                IconButton(
                  onClick = {
                    val updated = savedProfiles.filterNot { it.id == profile.id }
                    savedProfiles = updated
                    saveProxyProfiles(vpnPrefs, updated)
                  },
                  modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                  Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete ${profile.label}",
                    tint = CyberRose,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      }
    }

    // 2. NordVPN (ALL Live Countries via proxy_ssl Port 89)
    CyberGlassCard(borderColor = if (isNordTunnelActive) CyberEmerald else CyberCyan.copy(alpha = 0.65f)) {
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
            tint = if (isNordTunnelActive) CyberEmerald else CyberCyan,
            modifier = Modifier.size(22.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Column {
            Text("NordVPN (All Live Countries)", style = MaterialTheme.typography.titleLarge, color = CyberTextPrimary)
            Text(
              text = "HTTPS TLS Port ${ProxyManager.NORD_PROXY_SSL_PORT} (proxy_ssl) · App-Only",
              style = MaterialTheme.typography.bodyMedium,
              color = CyberTextSecondary,
            )
          }
        }
        if (isNordTunnelActive) {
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
                text = "ACTIVE",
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

      // Country Picker Field (60-100+ Live Countries)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(modifier = Modifier.weight(1f)) {
          OutlinedTextField(
            value = "${selectedNordCountry.flag} ${selectedNordCountry.name} (${nordCountries.size} countries)",
            onValueChange = {},
            readOnly = true,
            label = { Text("Select Country (Searchable)") },
            trailingIcon = {
              Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = "Choose NordVPN country",
                tint = CyberCyan,
              )
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = textFieldColors,
            modifier = Modifier.fillMaxWidth().testTag("nord_country_selector"),
          )
          Box(
            modifier =
              Modifier.matchParentSize().clickable {
                showCountryPicker = true
              },
          )
        }
        ShimmerSmallButton(
          onClick = {
            if (!countriesLoading) {
              countriesLoading = true
              coroutineScope.launch {
                val live = ProxyManager.fetchNordCountries()
                if (live.isNotEmpty()) {
                  nordCountries = live
                }
                countriesLoading = false
                Toast.makeText(context, "Loaded ${nordCountries.size} NordVPN countries", Toast.LENGTH_SHORT).show()
              }
            }
          },
          shape = RoundedCornerShape(14.dp),
          minHeight = 54.dp,
          borderTint = CyberCyan.copy(alpha = 0.6f),
          contentPadding = PaddingValues(horizontal = 12.dp),
          modifier = Modifier.height(54.dp).testTag("refresh_nord_countries_button"),
        ) {
          Icon(Icons.Filled.Refresh, contentDescription = "Refresh NordVPN countries", tint = CyberCyan, modifier = Modifier.size(18.dp))
        }
      }

      Spacer(modifier = Modifier.height(10.dp))

      ShimmerSmallButton(
        onClick = { showNordWebPortal = true },
        shape = RoundedCornerShape(14.dp),
        minHeight = 48.dp,
        borderTint = CyberCyan.copy(alpha = 0.75f),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_nord_manual_setup_button"),
      ) {
        Icon(Icons.Filled.Language, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "Open NordVPN Website (Grab Service Creds)",
          color = CyberTextPrimary,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      OutlinedTextField(
        value = nordUsername,
        onValueChange = {
          nordUsername = it
          vpnPrefs.edit().putString(KEY_NORD_USER, it.trim()).apply()
        },
        label = { Text("NordVPN Service Username") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = textFieldColors,
        modifier = Modifier.fillMaxWidth().testTag("nord_service_user_input"),
      )

      Spacer(modifier = Modifier.height(8.dp))

      OutlinedTextField(
        value = nordPassword,
        onValueChange = {
          nordPassword = it
          vpnPrefs.edit().putString(KEY_NORD_PASS, it).apply()
        },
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
        modifier = Modifier.fillMaxWidth().testTag("nord_service_pass_input"),
      )

      Spacer(modifier = Modifier.height(6.dp))

      Text(
        text = "Use Service Credentials from my.nordaccount.com -> Manual Setup (not your account email).",
        style = MaterialTheme.typography.bodySmall,
        color = CyberAmber,
      )

      Spacer(modifier = Modifier.height(12.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (isNordTunnelActive) {
          ShimmerSmallButton(
            onClick = {
              onSaveProxy(state.proxyConfig.copy(enabled = false))
              nordConnectResult = null
              Toast.makeText(context, "NordVPN disconnected", Toast.LENGTH_SHORT).show()
            },
            shape = RoundedCornerShape(14.dp),
            minHeight = 48.dp,
            borderTint = CyberRose.copy(alpha = 0.8f),
            modifier = Modifier.weight(0.9f).height(48.dp).testTag("disconnect_nord_button"),
          ) {
            Text("Disconnect", color = CyberRose, fontWeight = FontWeight.Bold, fontSize = 13.sp)
          }
        }

        ShimmerGradientButton(
          onClick = { triggerNordConnect(selectedNordCountry, nordUsername, nordPassword) },
          enabled = !nordConnecting,
          isLoading = nordConnecting,
          shape = RoundedCornerShape(14.dp),
          minHeight = 48.dp,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
          modifier = Modifier.weight(1.3f).height(48.dp).testTag("connect_nord_button"),
        ) {
          Icon(Icons.Filled.VpnKey, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = if (nordConnecting) "Connecting..." else "Connect NordVPN",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
          )
        }
      }

      AnimatedVisibility(visible = nordConnectResult != null) {
        val res = nordConnectResult ?: return@AnimatedVisibility
        val ok = res.success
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
                  if (ok) "CONNECTED • ${res.verifiedCountry} (IP: ${res.externalIp})"
                  else "NordVPN Connection Failed",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = badgeColor,
              )
              val subText =
                if (ok && res.config != null) {
                  "${res.config.host}:${res.config.port} (${res.config.protocol.label} · ${res.latencyMs}ms)"
                } else {
                  res.message
                }
              if (subText.isNotBlank()) {
                Text(
                  text = subText,
                  style = MaterialTheme.typography.bodySmall,
                  color = CyberTextSecondary,
                )
              }
            }
          }
        }
      }
    }

    // 3. ExpressVPN (Honest Split-Tunnel Card)
    HonestSplitTunnelVpnCard(
      title = "ExpressVPN",
      description =
        "ExpressVPN blocks 3rd-party email/password logins and SOCKS5/HTTPS proxy APIs. Use ExpressVPN's official app with Split Tunneling (Select ONLY this app), OR use Custom Proxy/NordVPN above.",
      openButtonLabel = "Open ExpressVPN (Split-Tunnel)",
      openTestTag = "open_expressvpn_split_button",
      verifyTestTag = "verify_expressvpn_ip_button",
      ipResult = expressIpResult,
      onOpenApp = {
        launchSplitTunnelVpnApp(
          context = context,
          packageName = "com.expressvpn.vpn",
          appDisplayName = "ExpressVPN",
        )
      },
      onVerifyAppIp = {
        if (expressIpResult.isTesting) return@HonestSplitTunnelVpnCard
        expressIpResult = ProxyTestResult(isTesting = true)
        coroutineScope.launch {
          expressIpResult = ProxyManager.fetchDirectAppIp()
        }
      },
    )

    // 4. Bitdefender VPN (Honest Split-Tunnel Card)
    HonestSplitTunnelVpnCard(
      title = "Bitdefender VPN",
      description =
        "Bitdefender VPN uses a closed proprietary engine with no 3rd-party login or proxy export. Use Bitdefender app's Split Tunneling for this app, then tap Verify App IP.",
      openButtonLabel = "Open Bitdefender (Split-Tunnel)",
      openTestTag = "open_bitdefender_split_button",
      verifyTestTag = "verify_bitdefender_ip_button",
      ipResult = bitdefenderIpResult,
      onOpenApp = {
        launchSplitTunnelVpnApp(
          context = context,
          packageName = "com.bitdefender.vpn",
          appDisplayName = "Bitdefender VPN",
        )
      },
      onVerifyAppIp = {
        if (bitdefenderIpResult.isTesting) return@HonestSplitTunnelVpnCard
        bitdefenderIpResult = ProxyTestResult(isTesting = true)
        coroutineScope.launch {
          bitdefenderIpResult = ProxyManager.fetchDirectAppIp()
        }
      },
    )

    // 5. Automation Tuning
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

    // 6. System & Session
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

  if (showCountryPicker) {
    NordCountryPickerDialog(
      countries = nordCountries,
      selectedCountry = selectedNordCountry,
      isLoading = countriesLoading,
      onSelect = { picked ->
        selectedNordCountry = picked
        vpnPrefs.edit().putInt(KEY_NORD_COUNTRY_ID, picked.id).apply()
        showCountryPicker = false
      },
      onDismiss = { showCountryPicker = false },
    )
  }

  if (showNordWebPortal) {
    NordManualSetupPortalDialog(
      onDismiss = { showNordWebPortal = false },
      onGrabCredentials = { fetchedUser, fetchedPass ->
        nordUsername = fetchedUser
        nordPassword = fetchedPass
        vpnPrefs.edit()
          .putString(KEY_NORD_USER, fetchedUser.trim())
          .putString(KEY_NORD_PASS, fetchedPass)
          .apply()
        showNordWebPortal = false
        triggerNordConnect(selectedNordCountry, fetchedUser, fetchedPass)
      },
    )
  }
}

@Composable
private fun HonestSplitTunnelVpnCard(
  title: String,
  description: String,
  openButtonLabel: String,
  openTestTag: String,
  verifyTestTag: String,
  ipResult: ProxyTestResult,
  onOpenApp: () -> Unit,
  onVerifyAppIp: () -> Unit,
) {
  CyberGlassCard(borderColor = CyberAccent.copy(alpha = 0.55f)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Filled.Public, contentDescription = null, tint = CyberAccent, modifier = Modifier.size(22.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text(title, style = MaterialTheme.typography.titleLarge, color = CyberTextPrimary)
    }

    Spacer(modifier = Modifier.height(8.dp))

    Text(
      text = description,
      style = MaterialTheme.typography.bodySmall,
      color = CyberTextSecondary,
    )

    Spacer(modifier = Modifier.height(12.dp))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      ShimmerSmallButton(
        onClick = onOpenApp,
        shape = RoundedCornerShape(14.dp),
        minHeight = 48.dp,
        borderTint = CyberAccent.copy(alpha = 0.7f),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag(openTestTag),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.OpenInNew,
          contentDescription = null,
          tint = CyberAccent,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = openButtonLabel,
          color = CyberTextPrimary,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      ShimmerSmallButton(
        onClick = onVerifyAppIp,
        shape = RoundedCornerShape(14.dp),
        minHeight = 48.dp,
        borderTint = CyberCyan.copy(alpha = 0.75f),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag(verifyTestTag),
      ) {
        Icon(Icons.Filled.NetworkCheck, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = if (ipResult.isTesting) "Verifying App IP..." else "Verify App IP",
          color = CyberTextPrimary,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
        )
      }
    }

    AnimatedVisibility(visible = ipResult.success != null) {
      val ok = ipResult.success == true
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
                if (ok) ipResult.message.ifBlank { "App IP: ${ipResult.externalIp}" }
                else "App IP Check Failed",
              fontFamily = JetBrainsMonoFontFamily,
              fontWeight = FontWeight.Bold,
              fontSize = 12.sp,
              color = badgeColor,
            )
            if (!ok && ipResult.message.isNotBlank()) {
              Text(
                text = ipResult.message,
                style = MaterialTheme.typography.bodySmall,
                color = CyberTextSecondary,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun NordCountryPickerDialog(
  countries: List<ProxyManager.NordCountry>,
  selectedCountry: ProxyManager.NordCountry,
  isLoading: Boolean,
  onSelect: (ProxyManager.NordCountry) -> Unit,
  onDismiss: () -> Unit,
) {
  var searchQuery by remember { mutableStateOf("") }
  val filtered =
    remember(countries, searchQuery) {
      val q = searchQuery.trim().lowercase()
      if (q.isEmpty()) countries
      else countries.filter { it.name.lowercase().contains(q) || it.code.lowercase().contains(q) }
    }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.84f),
      shape = RoundedCornerShape(18.dp),
      color = CyberSurfaceElevated,
      border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.6f)),
    ) {
      Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "NordVPN Countries (${countries.size})",
              style = MaterialTheme.typography.titleLarge,
              color = CyberTextPrimary,
            )
            Text(
              text = if (isLoading) "Syncing live country list..." else "Select country for proxy_ssl (Port 89)",
              style = MaterialTheme.typography.bodySmall,
              color = CyberTextSecondary,
            )
          }
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.minimumInteractiveComponentSize(),
          ) {
            Icon(Icons.Filled.Close, contentDescription = "Close country picker", tint = CyberRose)
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          label = { Text("Search country (e.g. United States, UK, Japan)") },
          leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = CyberCyan) },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          colors = cyberOutlinedTextFieldColors(),
          modifier = Modifier.fillMaxWidth().testTag("nord_country_search_input"),
        )

        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          items(filtered, key = { it.id }) { country ->
            val isSelected = country.id == selectedCountry.id
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = if (isSelected) CyberCyan.copy(alpha = 0.16f) else CyberFieldBg,
              border =
                BorderStroke(
                  1.dp,
                  if (isSelected) CyberCyan else CyberSurfaceBorder.copy(alpha = 0.6f),
                ),
              modifier = Modifier.fillMaxWidth().clickable { onSelect(country) },
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.weight(1f),
                ) {
                  Text(text = country.flag, fontSize = 18.sp)
                  Spacer(modifier = Modifier.width(10.dp))
                  Text(
                    text = country.name,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 14.sp,
                    color = if (isSelected) CyberCyan else CyberTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                Text(
                  text = country.code.uppercase(),
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 11.sp,
                  color = CyberTextSecondary,
                )
              }
            }
          }
        }
      }
    }
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun NordManualSetupPortalDialog(
  onDismiss: () -> Unit,
  onGrabCredentials: (username: String, password: String) -> Unit,
) {
  val context = LocalContext.current
  val initialUrl = "https://my.nordaccount.com/"
  val manualSetupUrl = "https://my.nordaccount.com/dashboard/nordvpn/manual-configuration/service-credentials/"
  var currentUrl by remember { mutableStateOf(initialUrl) }
  var isLoading by remember { mutableStateOf(true) }
  var portalWebView by remember { mutableStateOf<WebView?>(null) }

  BackHandler {
    val wv = portalWebView
    if (wv != null && wv.canGoBack()) {
      wv.goBack()
    } else {
      onDismiss()
    }
  }

  DisposableEffect(Unit) {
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
                text = "NordVPN Website",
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
              onClick = { portalWebView?.loadUrl(manualSetupUrl) },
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
                    onGrabCredentials(u, p)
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
              loadUrl(initialUrl)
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

private fun launchSplitTunnelVpnApp(
  context: Context,
  packageName: String,
  appDisplayName: String,
) {
  val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
  if (launchIntent != null) {
    runCatching {
      launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(launchIntent)
      Toast.makeText(
        context,
        "Opening $appDisplayName — enable Split Tunneling for this app only",
        Toast.LENGTH_LONG,
      ).show()
    }.onFailure {
      Toast.makeText(context, "Could not launch $appDisplayName", Toast.LENGTH_SHORT).show()
    }
  } else {
    val marketIntent =
      Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    val openedStore =
      runCatching {
        context.startActivity(marketIntent)
        true
      }.getOrDefault(false)
    if (!openedStore) {
      runCatching {
        val webIntent =
          Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=$packageName"),
          ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.startActivity(webIntent)
      }.onFailure {
        Toast.makeText(context, "$appDisplayName is not installed", Toast.LENGTH_SHORT).show()
      }
    }
  }
}

private fun loadSavedProxyProfiles(prefs: android.content.SharedPreferences): List<SavedProxyProfile> {
  val raw = prefs.getString(KEY_SAVED_PROFILES, null).orEmpty()
  if (raw.isBlank()) return emptyList()
  return runCatching {
    val arr = JSONArray(raw)
    buildList {
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val host = obj.optString("host", "").trim()
        val port = obj.optInt("port", 1080)
        if (host.isBlank() || port !in 1..65535) continue
        val proto =
          runCatching { ProxyProtocol.valueOf(obj.optString("protocol", "SOCKS5")) }
            .getOrDefault(ProxyProtocol.SOCKS5)
        add(
          SavedProxyProfile(
            id = obj.optString("id", UUID.randomUUID().toString()),
            label = obj.optString("label", host),
            protocol = proto,
            host = host,
            port = port,
            username = obj.optString("username", ""),
            password = obj.optString("password", ""),
          )
        )
      }
    }
  }.getOrDefault(emptyList())
}

private fun saveProxyProfiles(
  prefs: android.content.SharedPreferences,
  profiles: List<SavedProxyProfile>,
) {
  val arr = JSONArray()
  profiles.forEach { p ->
    arr.put(
      JSONObject().apply {
        put("id", p.id)
        put("label", p.label)
        put("protocol", p.protocol.name)
        put("host", p.host)
        put("port", p.port)
        put("username", p.username)
        put("password", p.password)
      }
    )
  }
  prefs.edit().putString(KEY_SAVED_PROFILES, arr.toString()).apply()
}
