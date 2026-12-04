package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Tune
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
import com.example.ui.MainViewModel
import com.example.ui.SubscriptionViewModel
import com.example.ui.components.CyberAppBackground
import com.example.ui.components.ShimmerGradientButton
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.AutomationScreen
import com.example.ui.screens.CloneBlockedScreen
import com.example.ui.screens.DailyStatsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.ProxySettingsScreen
import com.example.ui.screens.SubscriptionScreen
import com.example.ui.theme.CyberAccent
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

  private var isCloneBlocked by mutableStateOf(false)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    isCloneBlocked = DeviceSecurityHelper.isClonedEnvironment(this)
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

      if (isCloneBlocked) {
        viewModel.stopEngine()
      }

      setContent {
        MyApplicationTheme {
          if (isCloneBlocked) {
            CloneBlockedScreen()
          } else {
            AppGatekeeperHost(
              mainViewModel = viewModel,
              subscriptionViewModel = subscriptionViewModel,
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
                Text("Aviso Pro • Startup Notice", color = CyberRose, fontWeight = FontWeight.Bold, fontSize = 20.sp)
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

  override fun onResume() {
    super.onResume()
    if (DeviceSecurityHelper.isClonedEnvironment(this)) {
      isCloneBlocked = true
      if (::viewModel.isInitialized) {
        viewModel.stopEngine()
      }
      return
    }
    if (::viewModel.isInitialized) {
      viewModel.refreshBatteryOptimizationStatus()
    }
    if (::subscriptionViewModel.isInitialized) {
      subscriptionViewModel.onAppResumed()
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
      (fadeIn(tween(250)) + slideInVertically(tween(250)) { it / 28 }) togetherWith fadeOut(tween(180))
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
          onSubmit = { name, email, password, confirmPassword ->
            subscriptionViewModel.submitEmailAuth(context, email, password, confirmPassword, name)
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
                    subscriptionViewModel.logout { mainViewModel.stopEngine() }
                  },
                  onScreenOpened = subscriptionViewModel::refreshPackagesSilent,
                )
              }
              GateUiPhase.MAIN_APP -> {
                val planText =
                  SubscriptionGatekeeper.formatRemainingCompact(
                    ms = gateState.remainingMs,
                    planType = gateState.activePlanType,
                  )
                AvisoPulseRoot(
                  viewModel = mainViewModel,
                  planStatusText = planText,
                  onLogout = {
                    subscriptionViewModel.logout { mainViewModel.stopEngine() }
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
  planStatusText: String,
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

  if (selectedTab != MainNavTab.DASHBOARD && !state.isFullscreenWeb) {
    BackHandler { viewModel.selectTab(MainNavTab.DASHBOARD) }
  }

  val navIcons =
    mapOf(
      MainNavTab.DASHBOARD to Icons.Filled.Dashboard,
      MainNavTab.AUTOMATION to Icons.Filled.Public,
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
                planStatusText = planStatusText,
                onLogout = onLogout,
                onStartEngine = ::handleStartEngineClick,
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
            planStatusText = planStatusText,
            onLogout = onLogout,
            onStartEngine = ::handleStartEngineClick,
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
          "To prevent Android Doze from pausing WebView automation when the screen turns off, allow Aviso Pro to ignore battery optimizations.",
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
          .padding(horizontal = 10.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      MainNavTab.entries.forEach { tab ->
        val selected = selectedTab == tab
        val label =
          when (tab) {
            MainNavTab.SETTINGS -> "Proxy"
            MainNavTab.STATS -> "Stats"
            else -> tab.label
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
  planStatusText: String,
  onLogout: () -> Unit,
  onStartEngine: () -> Unit,
  onRequestBatteryBypass: () -> Unit,
  modifier: Modifier = Modifier,
) {
  AnimatedContent(
    targetState = selectedTab,
    transitionSpec = {
      (fadeIn(tween(250)) + slideInVertically(tween(250)) { it / 28 }) togetherWith fadeOut(tween(180))
    },
    label = "navTabTransition",
    modifier = modifier.fillMaxSize(),
  ) { tab ->
    when (tab) {
      MainNavTab.DASHBOARD -> {
        DashboardScreen(
          state = state,
          onSelectDuration = viewModel::selectDuration,
          onSelectTaskMode = viewModel::setTaskMode,
          onToggleSurf = viewModel::setSurfEnabled,
          onGoToCaptchaTab = viewModel::goToCaptchaTab,
          onSilenceCaptcha = viewModel::silenceCaptchaAlert,
          onResumeFromCaptcha = viewModel::resumeFromCaptcha,
          onStartEngine = onStartEngine,
          onStopEngine = viewModel::stopEngine,
          onRequestBatteryBypass = onRequestBatteryBypass,
          onOpenLoginWebTab = viewModel::openLiveWebTab1,
          modifier = Modifier.fillMaxSize(),
          planStatusText = planStatusText,
          onLogout = onLogout,
        )
      }
      MainNavTab.AUTOMATION -> {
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
