package com.example.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.CloneStorageRepository
import com.example.model.CloneHourPreset
import com.example.model.CloneProfile
import com.example.model.CloneProxySettings
import com.example.model.CloneRunState
import com.example.model.CloneStatus
import com.example.service.BaseCloneWorkerService
import com.example.ui.components.CloneSettingsSheet
import com.example.ui.components.CyberAppBackground
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.ShimmerChipButton
import com.example.ui.components.ShimmerSmallButton
import com.example.ui.components.StartOrHoldStopButton
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberCardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MyApplicationTheme
import java.util.Locale

abstract class BaseCloneWorkspaceActivity(val slotId: Int) : ComponentActivity() {

  private lateinit var storage: CloneStorageRepository
  private var workerService by mutableStateOf<BaseCloneWorkerService?>(null)
  private var isBound = false

  private val serviceConnection =
    object : ServiceConnection {
      override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
        val local = service as? BaseCloneWorkerService.LocalBinder ?: return
        workerService = local.getService()
      }

      override fun onServiceDisconnected(name: ComponentName?) {
        workerService = null
      }
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    BaseCloneWorkerService.ensureWebViewDataDirSuffix(slotId)
    enableEdgeToEdge()
    storage = CloneStorageRepository(this)

    val svcIntent = Intent(this, BaseCloneWorkerService.serviceClassFor(slotId))
    runCatching {
      startService(svcIntent)
      bindService(svcIntent, serviceConnection, Context.BIND_AUTO_CREATE)
      isBound = true
    }

    setContent {
      MyApplicationTheme {
        var profile by remember {
          mutableStateOf(
            storage.loadProfiles().firstOrNull { it.slotId == slotId }
              ?: CloneProfile(slotId = slotId),
          )
        }
        var proxySettings by remember { mutableStateOf(storage.loadProxySettings(slotId)) }
        var showSettings by remember { mutableStateOf(false) }
        var isFullscreen by remember { mutableStateOf(false) }
        var selectedHours by remember { mutableIntStateOf(storage.loadStatus(slotId).selectedHours.let { if (it == 0) 4 else it }) }
        var activeTab by remember { mutableIntStateOf(0) }

        val svc = workerService
        val status by
          (svc?.status?.collectAsState()
            ?: remember { mutableStateOf(storage.loadStatus(slotId)) })

        val duplicateIps =
          remember(showSettings, status.externalIp) {
            val allProfiles = storage.loadProfiles()
            val statuses = allProfiles.associate { it.slotId to storage.loadStatus(it.slotId) }
            val proxies = allProfiles.associate { it.slotId to storage.loadProxySettings(it.slotId) }
            storage.detectDuplicateIps(statuses, proxies)
          }

        if (isFullscreen) {
          BackHandler { isFullscreen = false }
        }

        CloneWorkspaceScreen(
          slotId = slotId,
          profile = profile,
          status = status,
          activeTab = activeTab,
          isFullscreen = isFullscreen,
          selectedHours = selectedHours,
          workerService = svc,
          onBack = { finish() },
          onOpenSettings = {
            proxySettings = storage.loadProxySettings(slotId)
            profile =
              storage.loadProfiles().firstOrNull { it.slotId == slotId }
                ?: CloneProfile(slotId = slotId)
            showSettings = true
          },
          onSwitchTab = { tab ->
            activeTab = tab
            svc?.switchTab(tab)
          },
          onHome = { svc?.loadHomeInActiveTab() },
          onReload = { svc?.reloadActiveWebView() },
          onToggleFullscreen = { isFullscreen = !isFullscreen },
          onSelectHours = { hrs -> selectedHours = hrs },
          onStart = {
            if (svc != null) svc.startFromUi(selectedHours)
            else BaseCloneWorkerService.startClone(this, slotId, selectedHours)
          },
          onStop = {
            if (svc != null) svc.stopFromUi()
            else BaseCloneWorkerService.stopClone(this, slotId)
          },
        )

        if (showSettings) {
          CloneSettingsSheet(
            profile = profile,
            proxySettings = proxySettings,
            duplicateIps = duplicateIps,
            onSave = { updatedProfile, updatedProxy ->
              storage.updateProfile(updatedProfile)
              storage.saveProxySettings(updatedProxy)
              profile = updatedProfile
              proxySettings = updatedProxy
              showSettings = false
              svc?.applyConfigReloadAsync()
            },
            onDismiss = { showSettings = false },
          )
        }
      }
    }
  }

  override fun onDestroy() {
    if (isBound) {
      runCatching { unbindService(serviceConnection) }
      isBound = false
    }
    super.onDestroy()
  }
}

@Composable
private fun CloneWorkspaceScreen(
  slotId: Int,
  profile: CloneProfile,
  status: CloneStatus,
  activeTab: Int,
  isFullscreen: Boolean,
  selectedHours: Int,
  workerService: BaseCloneWorkerService?,
  onBack: () -> Unit,
  onOpenSettings: () -> Unit,
  onSwitchTab: (Int) -> Unit,
  onHome: () -> Unit,
  onReload: () -> Unit,
  onToggleFullscreen: () -> Unit,
  onSelectHours: (Int) -> Unit,
  onStart: () -> Unit,
  onStop: () -> Unit,
) {
  val isRunning =
    status.runState == CloneRunState.RUNNING ||
      status.runState == CloneRunState.STARTING ||
      status.runState == CloneRunState.PAUSED_CAPTCHA ||
      status.runState == CloneRunState.PAUSED_LOGIN
  val stateColor =
    when (status.runState) {
      CloneRunState.RUNNING -> CyberEmerald
      CloneRunState.STARTING -> CyberCyan
      CloneRunState.PAUSED_LOGIN, CloneRunState.PAUSED_CAPTCHA -> CyberAmber
      CloneRunState.PROXY_ERROR -> CyberRose
      else -> CyberTextMuted
    }

  CyberAppBackground(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
    Column(modifier = Modifier.fillMaxSize()) {
      if (!isFullscreen) {
        // Top Header Bar
        Surface(color = CyberSurface, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            IconButton(
              onClick = onBack,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_workspace_back"),
            ) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = CyberTextPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                  text = "#$slotId · ${profile.name}",
                  color = CyberTextPrimary,
                  fontWeight = FontWeight.Bold,
                  fontSize = 14.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                PulsingStatusDot(color = stateColor, active = isRunning, size = 7.dp)
              }
              Text(
                text = "${status.runState.label} · ${if (status.externalIp.isNotBlank()) status.externalIp else if (status.proxyEnabled) "PROXY" else "DIRECT IP"} · ${status.statusMessage}",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                color = stateColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            IconButton(
              onClick = onOpenSettings,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_workspace_settings"),
            ) {
              Icon(Icons.Filled.Settings, contentDescription = "Clone Settings", tint = CyberAccent)
            }
          }
        }
      }

      // WebView Toolbar
      Surface(color = CyberFieldBg, modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          ShimmerChipButton(
            selected = activeTab == 0,
            onClick = { onSwitchTab(0) },
            shape = RoundedCornerShape(10.dp),
            minHeight = 38.dp,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_tab_yt"),
          ) {
            Text("YT / Aviso", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
          }
          ShimmerChipButton(
            selected = activeTab == 1,
            onClick = { onSwitchTab(1) },
            shape = RoundedCornerShape(10.dp),
            minHeight = 38.dp,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_tab_surf"),
          ) {
            Text("Surf", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
          }
          Spacer(modifier = Modifier.weight(1f))
          IconButton(
            onClick = onHome,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_toolbar_home"),
          ) {
            Icon(Icons.Filled.Home, contentDescription = "Home", tint = CyberAccent, modifier = Modifier.size(20.dp))
          }
          IconButton(
            onClick = onReload,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_toolbar_reload"),
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = CyberTextPrimary, modifier = Modifier.size(20.dp))
          }
          IconButton(
            onClick = onToggleFullscreen,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_toolbar_fullscreen"),
          ) {
            Icon(
              imageVector = if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
              contentDescription = if (isFullscreen) "Exit Fullscreen" else "Fullscreen",
              tint = CyberCyan,
              modifier = Modifier.size(20.dp),
            )
          }
        }
      }

      // Live WebView Host
      Box(modifier = Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
        CloneLiveWebViewHost(
          workerService = workerService,
          activeTab = activeTab,
          modifier = Modifier.fillMaxSize(),
        )
      }

      if (!isFullscreen) {
        // Bottom Controls Bar
        Surface(
          color = CyberCardSurface,
          border = BorderStroke(1.dp, CyberSurfaceBorder.copy(alpha = 0.6f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "YT ${status.ytCompleted}  /  SF ${status.sfCompleted}",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = CyberCyan,
              )
              Text(
                text = "₽ ${String.format(Locale.US, "%.2f", status.balanceRub)}",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp,
                color = CyberEmerald,
              )
              if (isRunning) {
                Text(
                  text = BaseCloneWorkerService.formatRemainingCompact(status.remainingSeconds, status.selectedHours),
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 11.sp,
                  color = CyberAccent,
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              CloneHourPreset.entries.forEach { preset ->
                val sel = selectedHours == preset.hours
                ShimmerChipButton(
                  selected = sel,
                  onClick = { onSelectHours(preset.hours) },
                  shape = RoundedCornerShape(10.dp),
                  minHeight = 36.dp,
                  contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                  modifier = Modifier.minimumInteractiveComponentSize().testTag("clone_hour_${preset.name.lowercase()}"),
                ) {
                  Text(
                    text = preset.label,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 11.sp,
                    color = if (sel) CyberTextPrimary else CyberTextSecondary,
                  )
                }
              }
            }

            StartOrHoldStopButton(
              isRunning = isRunning,
              onStart = onStart,
              onStopConfirmed = onStop,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CloneLiveWebViewHost(
  workerService: BaseCloneWorkerService?,
  activeTab: Int,
  modifier: Modifier = Modifier,
) {
  var containerRef by remember { mutableStateOf<FrameLayout?>(null) }

  DisposableEffect(workerService, containerRef) {
    val frame = containerRef
    if (workerService != null && frame != null) {
      workerService.attachActiveWebView(frame, activeTab)
    }
    onDispose {
      if (workerService != null && frame != null) {
        workerService.detachWebViewContainer(frame)
      }
    }
  }

  AndroidView(
    factory = { ctx ->
      FrameLayout(ctx).apply {
        setBackgroundColor(android.graphics.Color.WHITE)
        containerRef = this
        workerService?.attachActiveWebView(this, activeTab)
      }
    },
    update = { frame ->
      containerRef = frame
      workerService?.attachActiveWebView(frame, activeTab)
    },
    modifier = modifier,
  )
}
