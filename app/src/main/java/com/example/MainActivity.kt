package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.SubscriptionGatekeeper
import com.example.model.AuthGateState
import com.example.model.MainNavTab
import com.example.security.DeviceSecurityHelper
import com.example.service.AutomationForegroundService
import com.example.ui.MainViewModel
import com.example.ui.SubscriptionViewModel
import com.example.ui.WalletViewModel
import com.example.ui.components.CyberAppBackground
import com.example.ui.components.ShimmerGradientButton
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.AutomationScreen
import com.example.ui.screens.CloneBlockedScreen
import com.example.ui.screens.DailyStatsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.ProxySettingsScreen
import com.example.ui.screens.SubscriptionScreen
import com.example.ui.screens.WalletScreen
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberLavenderBorder
import com.example.ui.theme.CyberPrimary
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberShimmerHighlight
import com.example.ui.theme.CyberSurface
import com.example.ui.theme.CyberSurfaceElevated
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.CyberVioletButtonGradient
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
  private lateinit var viewModel: MainViewModel
  private lateinit var subscriptionViewModel: SubscriptionViewModel
  private lateinit var walletViewModel: WalletViewModel

  private var isCloneBlocked by mutableStateOf(false)
  private var isOverlayGranted by mutableStateOf(true)
  private var isBatteryIgnored by mutableStateOf(true)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    isCloneBlocked = DeviceSecurityHelper.isClonedEnvironment(this)
    refreshBackgroundPermissions()
    try {
      viewModel = ViewModelProvider(this)[MainViewModel::class.java]
      subscriptionViewModel = ViewModelProvider(
        this,
        viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY]) as AvisoPulseApp
            SubscriptionViewModel(app.container.subscriptionGatekeeper)
          }
        }
      )[SubscriptionViewModel::class.java]
      walletViewModel = ViewModelProvider(
        this,
        viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY]) as AvisoPulseApp
            WalletViewModel(app.container.walletRepository, app.container.subscriptionGatekeeper)
          }
        }
      )[WalletViewModel::class.java]

      if (isCloneBlocked) {
        AutomationForegroundService.stop(this, "MainActivity onCreate: cloned environment blocked")
      }

      setContent {
        MyApplicationTheme {
          if (isCloneBlocked) {
            CloneBlockedScreen()
          } else {
            AppGatekeeperHost(
              mainViewModel = viewModel,
              subscriptionViewModel = subscriptionViewModel,
              walletViewModel = walletViewModel,
              isOverlayGranted = isOverlayGranted,
              isBatteryIgnored = isBatteryIgnored,
            )
          }
        }
      }
    } catch (e: Throwable) {
      setContent {
        MyApplicationTheme {
          CyberAppBackground(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            Box(
              modifier = Modifier.fillMaxSize(),
              contentAlignment = Alignment.Center,
            ) {
              Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                Text("Aviso Pulse • Startup Notice", color = CyberRose, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text(e.localizedMessage ?: e.toString(), color = CyberTextPrimary, fontSize = 14.sp)
                ShimmerGradientButton(
                  onClick = { recreate() },
                  modifier = Modifier.fillMaxWidth(0.7f),
                ) {
                  Text("Restart App", color = CyberTextPrimary, fontWeight = FontWeight.Bold)
                }
              }
            }
          }
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    AutomationForegroundService.onAppForegrounded(this)
  }

  override fun onResume() {
    super.onResume()
    refreshBackgroundPermissions()
    if (DeviceSecurityHelper.isClonedEnvironment(this)) {
      isCloneBlocked = true
      AutomationForegroundService.stop(this, "MainActivity onResume: cloned environment blocked")
      return
    }
    if (::viewModel.isInitialized) {
      viewModel.refreshBatteryOptimizationStatus()
    }
    if (::subscriptionViewModel.isInitialized) {
      subscriptionViewModel.onAppResumed()
    }
  }

  override fun onStop() {
    val active =
      AutomationForegroundService.isServiceRunning ||
        (::viewModel.isInitialized && viewModel.uiState.value.isRunning)
    if (!isChangingConfigurations && active) {
      AutomationForegroundService.onAppBackgrounded(this)
    }
    super.onStop()
  }

  private fun refreshBackgroundPermissions() {
    isOverlayGranted =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        Settings.canDrawOverlays(this)
      } else {
        true
      }
    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
    isBatteryIgnored =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm != null) {
        pm.isIgnoringBatteryOptimizations(packageName)
      } else {
        true
      }
  }
}

private enum class GateUiPhase {
  AUTH_LOADING,
  UNAUTHENTICATED,
  SUB_LOADING,
  SUBSCRIPTION,
  MAIN_APP,
}

@Composable
private fun AppGatekeeperHost(
  mainViewModel: MainViewModel,
  subscriptionViewModel: SubscriptionViewModel,
  walletViewModel: WalletViewModel,
  isOverlayGranted: Boolean,
  isBatteryIgnored: Boolean,
) {
  val authState by subscriptionViewModel.authState.collectAsStateWithLifecycle()
  val formState by subscriptionViewModel.authFormState.collectAsStateWithLifecycle()
  val gateState by subscriptionViewModel.gateState.collectAsStateWithLifecycle()

  val phase =
    when (authState) {
      AuthGateState.Loading -> GateUiPhase.AUTH_LOADING
      AuthGateState.Unauthenticated -> GateUiPhase.UNAUTHENTICATED
      is AuthGateState.Authenticated -> {
        when {
          gateState.isLoading -> GateUiPhase.SUB_LOADING
          !gateState.isPlanActive -> GateUiPhase.SUBSCRIPTION
          else -> GateUiPhase.MAIN_APP
        }
      }
    }

  AnimatedContent(
    targetState = phase,
    transitionSpec = {
      (fadeIn(tween(240)) + slideInVertically(tween(240)) { it / 24 }) togetherWith fadeOut(tween(180))
    },
    label = "gatePhaseTransition",
  ) { currentPhase ->
    when (currentPhase) {
      GateUiPhase.AUTH_LOADING -> {
        CyberAppBackground {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(color = CyberAccent)
          }
        }
      }
      GateUiPhase.UNAUTHENTICATED -> {
        val context = LocalContext.current
        AuthScreen(
          formState = formState,
          forceLogoutReason = gateState.forceLogoutReason,
          onToggleMode = subscriptionViewModel::setAuthMode,
          onForgotPassword = { email -> subscriptionViewModel.sendPasswordReset(context, email) },
          onSubmit = { name, email, password, confirmPassword, referralCode ->
            subscriptionViewModel.submitEmailAuth(context, email, password, confirmPassword, name, referralCode)
          },
        )
      }
      GateUiPhase.SUB_LOADING,
      GateUiPhase.SUBSCRIPTION,
      GateUiPhase.MAIN_APP -> {
        val auth = authState as? AuthGateState.Authenticated
        if (auth != null) {
          key(auth.uid) {
            when (currentPhase) {
              GateUiPhase.SUB_LOADING -> {
                CyberAppBackground {
                  Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                  ) {
                    Column(
                      horizontalAlignment = Alignment.CenterHorizontally,
                      verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                      CircularProgressIndicator(color = CyberAccent)
                      Text("Verifying subscription...", color = CyberTextSecondary)
                    }
                  }
                }
              }
              GateUiPhase.SUBSCRIPTION -> {
                val context = LocalContext.current
                SubscriptionScreen(
                  userEmail = auth.email,
                  state = gateState,
                  onStartTelegramTrial = subscriptionViewModel::startTelegramTrial,
                  onSubmitPayment = subscriptionViewModel::submitPayment,
                  onRedeemCode = subscriptionViewModel::redeemCode,
                  onRefreshStatus = subscriptionViewModel::refreshStatus,
                  onConsumeSnackbar = subscriptionViewModel::consumeSnackbar,
                  onDismissExpiredNotice = subscriptionViewModel::clearExpiredNotice,
                  onLogout = {
                    subscriptionViewModel.logout {
                      AutomationForegroundService.stop(context, "User logged out from subscription screen")
                    }
                  },
                  onScreenOpened = subscriptionViewModel::refreshPackagesSilent,
                )
              }
              GateUiPhase.MAIN_APP -> {
                val context = LocalContext.current
                val planText =
                  SubscriptionGatekeeper.formatRemainingCompact(
                    ms = gateState.remainingMs,
                    planType = gateState.activePlanType,
                    customLabel = gateState.activePlanLabel,
                  )
                AvisoPulseRoot(
                  viewModel = mainViewModel,
                  walletViewModel = walletViewModel,
                  planStatusText = planText,
                  isOverlayGranted = isOverlayGranted,
                  isBatteryIgnored = isBatteryIgnored,
                  onLogout = {
                    subscriptionViewModel.logout {
                      AutomationForegroundService.stop(context, "User logged out from dashboard")
                    }
                  },
                )
              }
              else -> Unit
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AvisoPulseRoot(
  viewModel: MainViewModel,
  walletViewModel: WalletViewModel,
  planStatusText: String,
  isOverlayGranted: Boolean,
  isBatteryIgnored: Boolean,
  onLogout: () -> Unit,
) {
  val context = LocalContext.current
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()

  var showBatteryPromptDialog by remember { mutableStateOf(false) }
  var showExactAlarmPromptDialog by remember { mutableStateOf(false) }

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
      viewModel.startEngine(
        onNeedBatteryOptPrompt = { showBatteryPromptDialog = true },
        onNeedExactAlarmPrompt = { showExactAlarmPromptDialog = true },
      )
    }

  fun launchBatteryOptimizationSettings() {
    viewModel.buildBatteryOptimizationIntent()?.let { intent ->
      runCatching { context.startActivity(intent) }
    }
  }

  fun launchExactAlarmSettings() {
    viewModel.buildExactAlarmIntent()?.let { intent ->
      runCatching { context.startActivity(intent) }
    }
  }

  fun launchOverlayPermissionSettings() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      val intent =
        Intent(
          Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
          Uri.parse("package:${context.packageName}"),
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
      runCatching { context.startActivity(intent) }
    }
  }

  fun handleStartEngineClick() {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      viewModel.startEngine(
        onNeedBatteryOptPrompt = { showBatteryPromptDialog = true },
        onNeedExactAlarmPrompt = { showExactAlarmPromptDialog = true },
      )
    }
  }

  if (state.isFullscreenWeb) {
    BackHandler { viewModel.setFullscreenWeb(false) }
  } else if (selectedTab != MainNavTab.DASHBOARD) {
    BackHandler { viewModel.selectTab(MainNavTab.DASHBOARD) }
  }

  BackHandler(
    enabled =
      selectedTab == MainNavTab.DASHBOARD &&
        !state.isFullscreenWeb &&
        (state.isRunning || AutomationForegroundService.isServiceRunning),
  ) {
    (context as? ComponentActivity)?.moveTaskToBack(true)
  }

  val navIcons =
    mapOf(
      MainNavTab.DASHBOARD to Icons.Filled.Dashboard,
      MainNavTab.AUTOMATION to Icons.Filled.Public,
      MainNavTab.WALLET to Icons.Filled.AccountBalanceWallet,
      MainNavTab.STATS to Icons.Filled.Analytics,
      MainNavTab.SETTINGS to Icons.Filled.Tune,
    )

  CyberAppBackground {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val useRail = maxWidth >= 700.dp

      if (useRail) {
        Scaffold(
          containerColor = Color.Transparent,
          contentWindowInsets = WindowInsets.safeDrawing,
        ) { innerPadding ->
          Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (!state.isFullscreenWeb) {
              NavigationRail(containerColor = CyberSurface) {
                MainNavTab.entries.forEach { tab ->
                  val selected = selectedTab == tab
                  NavigationRailItem(
                    selected = selected,
                    onClick = { viewModel.selectTab(tab) },
                    icon = {
                      Icon(
                        imageVector = navIcons.getValue(tab),
                        contentDescription = tab.label,
                      )
                    },
                    label = { Text(tab.label, maxLines = 1) },
                    colors =
                      NavigationRailItemDefaults.colors(
                        selectedIconColor = CyberTextPrimary,
                        selectedTextColor = CyberAccent,
                        indicatorColor = CyberPrimary.copy(alpha = 0.65f),
                        unselectedIconColor = CyberTextSecondary,
                        unselectedTextColor = CyberTextSecondary,
                      ),
                    modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}"),
                  )
                }
              }
            }
            Box(
              modifier = Modifier.weight(1f).fillMaxSize(),
              contentAlignment = Alignment.TopCenter,
            ) {
              ScreenHost(
                selectedTab = selectedTab,
                state = state,
                viewModel = viewModel,
                walletViewModel = walletViewModel,
                planStatusText = planStatusText,
                isOverlayGranted = isOverlayGranted,
                isBatteryIgnored = isBatteryIgnored,
                onLogout = onLogout,
                onStartEngine = ::handleStartEngineClick,
                onRequestOverlayPermission = ::launchOverlayPermissionSettings,
                onRequestBatteryBypass = ::launchBatteryOptimizationSettings,
                modifier = Modifier.widthIn(max = 760.dp),
              )
            }
          }
        }
      } else {
        Scaffold(
          containerColor = Color.Transparent,
          contentWindowInsets = WindowInsets.safeDrawing,
          bottomBar = {
            if (!state.isFullscreenWeb) {
              CyberBottomNavBar(
                selectedTab = selectedTab,
                navIcons = navIcons,
                onSelectTab = viewModel::selectTab,
              )
            }
          },
        ) { innerPadding ->
          ScreenHost(
            selectedTab = selectedTab,
            state = state,
            viewModel = viewModel,
            walletViewModel = walletViewModel,
            planStatusText = planStatusText,
            isOverlayGranted = isOverlayGranted,
            isBatteryIgnored = isBatteryIgnored,
            onLogout = onLogout,
            onStartEngine = ::handleStartEngineClick,
            onRequestOverlayPermission = ::launchOverlayPermissionSettings,
            onRequestBatteryBypass = ::launchBatteryOptimizationSettings,
            modifier = Modifier.padding(innerPadding),
          )
        }
      }
    }
  }

  if (showBatteryPromptDialog) {
    AlertDialog(
      onDismissRequest = { showBatteryPromptDialog = false },
      containerColor = CyberSurfaceElevated,
      title = {
        Text("Enable 24/7 Background Mode", color = CyberTextPrimary, fontWeight = FontWeight.Bold)
      },
      text = {
        Text(
          "To prevent Android Doze from pausing WebView automation when the screen turns off, allow Aviso Pulse to ignore battery optimizations.",
          color = CyberTextSecondary,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showBatteryPromptDialog = false
            launchBatteryOptimizationSettings()
          }
        ) {
          Text("Allow Now", color = CyberAccent, fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { showBatteryPromptDialog = false }) {
          Text("Later", color = CyberTextSecondary)
        }
      },
    )
  }

  if (showExactAlarmPromptDialog) {
    AlertDialog(
      onDismissRequest = { showExactAlarmPromptDialog = false },
      containerColor = CyberSurfaceElevated,
      title = {
        Text("Allow Exact Watchdog Alarms", color = CyberTextPrimary, fontWeight = FontWeight.Bold)
      },
      text = {
        Text(
          "Grant 'Alarms & reminders' permission so the 24/7 watchdog can keep the automation alive for the full scheduled duration without OS interruptions.",
          color = CyberTextSecondary,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showExactAlarmPromptDialog = false
            launchExactAlarmSettings()
          }
        ) {
          Text("Allow Now", color = CyberAccent, fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { showExactAlarmPromptDialog = false }) {
          Text("Later", color = CyberTextSecondary)
        }
      },
    )
  }
}

@Composable
private fun CyberBottomNavBar(
  selectedTab: MainNavTab,
  navIcons: Map<MainNavTab, ImageVector>,
  onSelectTab: (MainNavTab) -> Unit,
) {
  Surface(
    color = CyberSurface.copy(alpha = 0.96f),
    modifier =
      Modifier.fillMaxWidth().drawBehind {
        drawLine(
          color = CyberAccent.copy(alpha = 0.28f),
          start = Offset(0f, 0f),
          end = Offset(size.width, 0f),
          strokeWidth = 1.dp.toPx(),
        )
      },
  ) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .windowInsetsPadding(WindowInsets.navigationBars)
          .padding(horizontal = 6.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      MainNavTab.entries.forEach { tab ->
        val selected = selectedTab == tab
        val label =
          when (tab) {
            MainNavTab.DASHBOARD -> "Home"
            MainNavTab.AUTOMATION -> "Auto"
            MainNavTab.WALLET -> "Wallet"
            MainNavTab.STATS -> "Stats"
            MainNavTab.SETTINGS -> "Proxy"
          }
        val contentColor by
          animateColorAsState(
            targetValue = if (selected) CyberTextPrimary else CyberTextSecondary,
            animationSpec = tween(220),
            label = "navItemColor",
          )
        val pillShape = RoundedCornerShape(14.dp)
        val interactionSource = remember { MutableInteractionSource() }

        Box(
          modifier =
            Modifier.weight(1f)
              .minimumInteractiveComponentSize()
              .height(52.dp)
              .clip(pillShape)
              .then(
                if (selected) {
                  Modifier.background(Brush.horizontalGradient(CyberVioletButtonGradient))
                    .border(
                      BorderStroke(1.dp, CyberLavenderBorder.copy(alpha = 0.55f)),
                      pillShape,
                    )
                } else {
                  Modifier.background(Color.Transparent)
                }
              )
              .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = CyberShimmerHighlight.copy(alpha = 0.22f)),
                role = Role.Tab,
                onClick = { onSelectTab(tab) },
              )
              .testTag("nav_tab_${tab.name.lowercase()}"),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            Icon(
              imageVector = navIcons.getValue(tab),
              contentDescription = tab.label,
              tint = contentColor,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = label,
              color = contentColor,
              fontSize = 11.sp,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ScreenHost(
  selectedTab: MainNavTab,
  state: com.example.model.AutomationUiState,
  viewModel: MainViewModel,
  walletViewModel: WalletViewModel,
  planStatusText: String,
  isOverlayGranted: Boolean,
  isBatteryIgnored: Boolean,
  onLogout: () -> Unit,
  onStartEngine: () -> Unit,
  onRequestOverlayPermission: () -> Unit,
  onRequestBatteryBypass: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  AnimatedContent(
    targetState = selectedTab,
    transitionSpec = {
      (fadeIn(tween(240)) + slideInVertically(tween(240)) { it / 24 }) togetherWith fadeOut(tween(180))
    },
    label = "navTabTransition",
    modifier = modifier.fillMaxSize(),
  ) { tab ->
    when (tab) {
      MainNavTab.DASHBOARD -> {
        Column(modifier = Modifier.fillMaxSize()) {
          if (!isOverlayGranted || !isBatteryIgnored) {
            BackgroundPermissionWarningPill(
              needsOverlay = !isOverlayGranted,
              needsBattery = !isBatteryIgnored,
              onGrantOverlay = onRequestOverlayPermission,
              onGrantBattery = onRequestBatteryBypass,
            )
          }
          DashboardScreen(
            state = state,
            onSelectDuration = viewModel::selectDuration,
            onSelectTaskMode = viewModel::setTaskMode,
            onToggleSurf = viewModel::setSurfEnabled,
            onGoToCaptchaTab = viewModel::goToCaptchaTab,
            onSilenceCaptcha = viewModel::silenceCaptchaAlert,
            onResumeFromCaptcha = viewModel::resumeFromCaptcha,
            onStartEngine = onStartEngine,
            onStopEngine = {
              AutomationForegroundService.stop(
                context = context,
                reason = "Dashboard: user confirmed Stop button",
              )
            },
            onRequestBatteryBypass = onRequestBatteryBypass,
            onOpenLoginWebTab = viewModel::openLiveWebTab1,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            planStatusText = planStatusText,
            onLogout = onLogout,
          )
        }
      }
      MainNavTab.AUTOMATION -> {
        val app = context.applicationContext as AvisoPulseApp
        AutomationScreen(
          state = state,
          webViewManager = viewModel.webViewManager,
          onSelectSubMode = viewModel::setAutomationSubMode,
          onSelectWebTab = viewModel::setActiveWebTab,
          onReloadTab = viewModel::reloadActiveWebTab,
          onLoadAvisoHome = viewModel::loadAvisoHomeInTab1,
          onOpenYouTubeLogin = viewModel::openYouTubeGmailLogin,
          onOpenYouTubeHome = viewModel::openYouTubeHomeInViewer,
          onToggleFullscreen = viewModel::setFullscreenWeb,
          onGoToCaptchaTab = viewModel::goToCaptchaTab,
          onSilenceCaptcha = viewModel::silenceCaptchaAlert,
          onResumeFromCaptcha = viewModel::resumeFromCaptcha,
          onClearLogs = viewModel::clearLogs,
          cloneStorage = app.container.cloneStorageRepository,
          onStartMain = onStartEngine,
          onStopMain = {
            AutomationForegroundService.stop(
              context = context,
              reason = "Split Grid: user stopped Main",
            )
          },
          modifier = Modifier.fillMaxSize(),
        )
      }
      MainNavTab.WALLET -> {
        val walletState by walletViewModel.uiState.collectAsStateWithLifecycle()
        WalletScreen(
          state = walletState,
          onSubmitDeposit = walletViewModel::submitDeposit,
          onSubmitWithdrawal = walletViewModel::submitWithdrawal,
          onConsumeSnackbar = walletViewModel::consumeSnackbar,
          modifier = Modifier.fillMaxSize(),
        )
      }
      MainNavTab.STATS -> {
        DailyStatsScreen(
          state = state,
          modifier = Modifier.fillMaxSize(),
        )
      }
      MainNavTab.SETTINGS -> {
        ProxySettingsScreen(
          state = state,
          onSaveProxy = viewModel::updateProxyConfig,
          onParseQuickProxy = viewModel::parseAndApplyQuickProxy,
          onTestProxy = viewModel::testProxy,
          onUpdateSettings = viewModel::updateAutomationSettings,
          onToggleTestCaptchaSound = viewModel::toggleTestCaptchaSound,
          onRequestBatteryBypass = onRequestBatteryBypass,
          onClearCookies = viewModel::clearCookiesAndResetSession,
          modifier = Modifier.fillMaxSize(),
        )
      }
    }
  }
}

@Composable
private fun BackgroundPermissionWarningPill(
  needsOverlay: Boolean,
  needsBattery: Boolean,
  onGrantOverlay: () -> Unit,
  onGrantBattery: () -> Unit,
) {
  Surface(
    color = CyberAmber.copy(alpha = 0.14f),
    border = BorderStroke(1.dp, CyberAmber.copy(alpha = 0.55f)),
    shape = RoundedCornerShape(14.dp),
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.Filled.Warning,
        contentDescription = "Background permission warning",
        tint = CyberAmber,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text =
          when {
            needsOverlay && needsBattery -> "Allow Overlay & Battery bypass for 24/7 speed"
            needsOverlay -> "Allow Display Over Apps for full-speed background"
            else -> "Disable Battery Optimization for 24/7 background"
          },
        color = CyberTextPrimary,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.weight(1f),
      )
      if (needsOverlay) {
        Surface(
          color = CyberAmber.copy(alpha = 0.24f),
          border = BorderStroke(1.dp, CyberAmber),
          shape = RoundedCornerShape(10.dp),
          modifier =
            Modifier.minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(10.dp))
              .clickable(onClick = onGrantOverlay)
              .testTag("grant_overlay_pill_button"),
        ) {
          Text(
            text = "Overlay",
            color = CyberTextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          )
        }
      }
      if (needsBattery) {
        Surface(
          color = CyberAccent.copy(alpha = 0.22f),
          border = BorderStroke(1.dp, CyberAccent),
          shape = RoundedCornerShape(10.dp),
          modifier =
            Modifier.minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(10.dp))
              .clickable(onClick = onGrantBattery)
              .testTag("grant_battery_pill_button"),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.BatteryChargingFull,
              contentDescription = "Allow battery bypass",
              tint = CyberAccent,
              modifier = Modifier.size(14.dp),
            )
            Text(
              text = "Battery",
              color = CyberTextPrimary,
              fontSize = 11.sp,
              fontWeight = FontWeight.Bold,
            )
          }
        }
      }
    }
  }
}
