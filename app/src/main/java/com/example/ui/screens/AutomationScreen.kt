package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AutomationSubMode
import com.example.model.AutomationUiState
import com.example.model.LogEntry
import com.example.model.LogLevel
import com.example.ui.components.CyberGlassCard
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.ShimmerChipButton
import com.example.ui.components.ShimmerSmallButton
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberBg
import com.example.ui.theme.CyberCardSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.CyberEmerald
import com.example.ui.theme.CyberFieldBg
import com.example.ui.theme.CyberPrimary
import com.example.ui.theme.CyberRose
import com.example.ui.theme.CyberSurfaceBorder
import com.example.ui.theme.CyberTerminalBg
import com.example.ui.theme.CyberTextMuted
import com.example.ui.theme.CyberTextPrimary
import com.example.ui.theme.CyberTextSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.webview.WebViewManager

@Composable
fun AutomationScreen(
  state: AutomationUiState,
  webViewManager: WebViewManager,
  onSelectSubMode: (AutomationSubMode) -> Unit,
  onSelectWebTab: (Int) -> Unit,
  onReloadTab: () -> Unit,
  onLoadAvisoHome: () -> Unit,
  onOpenYouTubeLogin: () -> Unit,
  onOpenYouTubeHome: () -> Unit,
  onToggleFullscreen: (Boolean) -> Unit,
  onGoToCaptchaTab: () -> Unit,
  onSilenceCaptcha: () -> Unit,
  onResumeFromCaptcha: () -> Unit,
  onClearLogs: () -> Unit,
  cloneStorage: com.example.data.CloneStorageRepository,
  onStartMain: () -> Unit,
  onStopMain: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (state.isFullscreenWeb) {
    BackHandler { onToggleFullscreen(false) }
  }

  Column(
    modifier = modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Top Segmented Switcher
    if (!state.isFullscreenWeb) {
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = CyberCardSurface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(4.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          AutomationSubMode.entries.forEach { mode ->
            val selected = state.automationSubMode == mode
            ShimmerChipButton(
              selected = selected,
              onClick = { onSelectSubMode(mode) },
              shape = RoundedCornerShape(12.dp),
              minHeight = 44.dp,
              modifier =
                Modifier.weight(1f)
                  .height(44.dp)
                  .testTag("submode_${mode.name.lowercase()}"),
            ) {
              Icon(
                imageVector =
                  when (mode) {
                    AutomationSubMode.LIVE_WEB -> Icons.Filled.Web
                    AutomationSubMode.SPLIT -> Icons.Filled.GridView
                    AutomationSubMode.CONSOLE -> Icons.Filled.Terminal
                  },
                contentDescription = null,
                tint = if (selected) CyberTextPrimary else CyberTextSecondary,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(5.dp))
              Text(
                text =
                  when (mode) {
                    AutomationSubMode.LIVE_WEB -> "Live Web"
                    AutomationSubMode.SPLIT -> "Split"
                    AutomationSubMode.CONSOLE -> "Console"
                  },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) CyberTextPrimary else CyberTextSecondary,
                maxLines = 1,
              )
            }
          }
        }
      }
    }

    AnimatedVisibility(visible = state.captchaActive || state.status == com.example.model.EngineStatus.PAUSED_CAPTCHA) {
      val alertColor = if (state.captchaRinging) CyberRose else CyberAmber
      val typeLabel = state.captchaType.ifBlank { "Captcha" }
      val tabLabel = state.captchaSourceTab.ifBlank { "Live Web" }
      CyberGlassCard(borderColor = alertColor) {
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            PulsingStatusDot(color = alertColor, active = true, size = 8.dp)
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
              imageVector = if (state.captchaRinging) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
              contentDescription = "Captcha Alert",
              tint = alertColor,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "⚠️ Captcha Detected ($typeLabel) on $tabLabel",
              fontFamily = JetBrainsMonoFontFamily,
              fontWeight = FontWeight.Bold,
              fontSize = 11.sp,
              color = alertColor,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            ShimmerSmallButton(
              onClick = onGoToCaptchaTab,
              borderTint = CyberCyan.copy(alpha = 0.75f),
              minHeight = 40.dp,
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
              modifier = Modifier.minimumInteractiveComponentSize().testTag("go_to_captcha_tab_web"),
            ) {
              Icon(Icons.Filled.OpenInBrowser, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(14.dp))
              Spacer(modifier = Modifier.width(4.dp))
              Text("Go to Captcha Tab", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
            }
            if (state.captchaRinging) {
              ShimmerSmallButton(
                onClick = onSilenceCaptcha,
                borderTint = CyberRose.copy(alpha = 0.8f),
                minHeight = 40.dp,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.minimumInteractiveComponentSize().testTag("mute_captcha_web_button"),
              ) {
                Icon(Icons.Filled.VolumeOff, contentDescription = null, tint = CyberRose, modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Mute Alarm", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
              }
            }
            ShimmerSmallButton(
              onClick = onResumeFromCaptcha,
              borderTint = CyberEmerald.copy(alpha = 0.8f),
              minHeight = 40.dp,
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
              modifier = Modifier.minimumInteractiveComponentSize().testTag("resume_captcha_web_button"),
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = CyberEmerald, modifier = Modifier.size(14.dp))
              Spacer(modifier = Modifier.width(4.dp))
              Text("Resume Automation", color = CyberTextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
          }
        }
      }
    }

    AnimatedContent(
      targetState = state.automationSubMode,
      transitionSpec = {
        (fadeIn(tween(240)) + slideInVertically(tween(240)) { it / 24 }) togetherWith fadeOut(tween(180))
      },
      label = "automationSubModeTransition",
      modifier = Modifier.weight(1f),
    ) { subMode ->
      when (subMode) {
        AutomationSubMode.LIVE_WEB -> {
          LiveWebSection(
            state = state,
            webViewManager = webViewManager,
            onSelectWebTab = onSelectWebTab,
            onReloadTab = onReloadTab,
            onLoadAvisoHome = onLoadAvisoHome,
            onOpenYouTubeLogin = onOpenYouTubeLogin,
            onOpenYouTubeHome = onOpenYouTubeHome,
            onToggleFullscreen = onToggleFullscreen,
            onResumeFromCaptcha = onResumeFromCaptcha,
            modifier = Modifier.fillMaxSize(),
          )
        }
        AutomationSubMode.SPLIT -> {
          com.example.ui.components.CloneSplitGridSection(
            mainState = state,
            storage = cloneStorage,
            onOpenMainLiveWeb = { onSelectSubMode(AutomationSubMode.LIVE_WEB) },
            onStartMain = onStartMain,
            onStopMain = onStopMain,
            modifier = Modifier.fillMaxSize(),
          )
        }
        AutomationSubMode.CONSOLE -> {
          ConsoleSection(
            logs = state.logs,
            onClearLogs = onClearLogs,
            modifier = Modifier.fillMaxSize(),
          )
        }
      }
    }
  }
}

@Composable
private fun LiveWebSection(
  state: AutomationUiState,
  webViewManager: WebViewManager,
  onSelectWebTab: (Int) -> Unit,
  onReloadTab: () -> Unit,
  onLoadAvisoHome: () -> Unit,
  onOpenYouTubeLogin: () -> Unit,
  onOpenYouTubeHome: () -> Unit,
  onToggleFullscreen: (Boolean) -> Unit,
  onResumeFromCaptcha: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val activeTab by webViewManager.activeLiveWebTab.collectAsStateWithLifecycle()

  if (state.isFullscreenWeb) {
    Box(modifier = modifier.fillMaxSize()) {
      LiveWebHostSlot(
        webViewManager = webViewManager,
        modifier = Modifier.fillMaxSize(),
      )

      Surface(
        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        shape = RoundedCornerShape(20.dp),
        color = CyberCardSurface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, CyberCyan),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (state.captchaActive || state.status == com.example.model.EngineStatus.PAUSED_CAPTCHA) {
            ShimmerSmallButton(
              onClick = onResumeFromCaptcha,
              borderTint = CyberEmerald,
              minHeight = 32.dp,
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = CyberEmerald, modifier = Modifier.size(14.dp))
              Spacer(modifier = Modifier.width(4.dp))
              Text("Resume", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
            }
          }
          ShimmerSmallButton(
            onClick = { onToggleFullscreen(false) },
            borderTint = CyberCyan,
            minHeight = 32.dp,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
          ) {
            Icon(Icons.Filled.FullscreenExit, contentDescription = null, tint = CyberCyan, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Exit Fullscreen", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
          }
        }
      }
    }
    return
  }

  Column(
    modifier = modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    // Sub-tabs in ONE compact horizontal scroll row
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      WebTabChip(
        title = "Tab 1: Main",
        selected = activeTab == 0,
        onClick = {
          webViewManager.setActiveLiveWebTab(0)
          onSelectWebTab(0)
        },
        modifier = Modifier.width(105.dp).testTag("web_tab_1"),
      )
      WebTabChip(
        title = "Tab 2: Viewer",
        selected = activeTab == 1,
        onClick = {
          webViewManager.setActiveLiveWebTab(1)
          onSelectWebTab(1)
        },
        modifier = Modifier.width(105.dp).testTag("web_tab_2"),
      )
      WebTabChip(
        title = "Surf Main",
        selected = activeTab == 2,
        onClick = {
          webViewManager.setActiveLiveWebTab(2)
          onSelectWebTab(2)
        },
        modifier = Modifier.width(105.dp).testTag("web_tab_surf_main"),
      )
      WebTabChip(
        title = "Surf Viewer",
        selected = activeTab == 3,
        onClick = {
          webViewManager.setActiveLiveWebTab(3)
          onSelectWebTab(3)
        },
        modifier = Modifier.width(105.dp).testTag("web_tab_surf_viewer"),
      )
    }

    // URL Bar & Controls
    Surface(
      shape = RoundedCornerShape(12.dp),
      color = CyberFieldBg,
      border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.35f)),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onLoadAvisoHome,
          modifier = Modifier.minimumInteractiveComponentSize().testTag("web_home_button"),
        ) {
          Icon(Icons.Filled.Home, contentDescription = "Go to aviso.bz tasks", tint = CyberAccent)
        }
        val activeUrlText =
          when (activeTab) {
            0 -> state.mainTabUrl
            1 -> state.viewerTabUrl
            2 -> state.surfMainTabUrl
            else -> state.surfViewerTabUrl
          }
        Text(
          text = activeUrlText,
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 11.sp,
          color = CyberTextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
        )
        IconButton(
          onClick = onReloadTab,
          modifier = Modifier.minimumInteractiveComponentSize().testTag("web_reload_button"),
        ) {
          Icon(Icons.Filled.Refresh, contentDescription = "Reload page", tint = CyberTextPrimary)
        }
        IconButton(
          onClick = { onToggleFullscreen(!state.isFullscreenWeb) },
          modifier = Modifier.minimumInteractiveComponentSize().testTag("web_fullscreen_button"),
        ) {
          Icon(
            imageVector =
              if (state.isFullscreenWeb) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
            contentDescription = if (state.isFullscreenWeb) "Exit Fullscreen" else "Fullscreen",
            tint = CyberCyan,
          )
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      ShimmerSmallButton(
        onClick = onOpenYouTubeLogin,
        shape = RoundedCornerShape(10.dp),
        minHeight = 38.dp,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        borderTint = CyberAccent.copy(alpha = 0.7f),
        modifier = Modifier.weight(1.4f).height(38.dp).testTag("youtube_gmail_login_button"),
      ) {
        Icon(
          imageVector = Icons.Filled.AccountCircle,
          contentDescription = "Gmail YouTube Login",
          tint = CyberTextPrimary,
          modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
          text = "Gmail -> YT Login",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 11.sp,
          color = CyberTextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      ShimmerSmallButton(
        onClick = onOpenYouTubeHome,
        shape = RoundedCornerShape(10.dp),
        minHeight = 38.dp,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        borderTint = CyberRose.copy(alpha = 0.65f),
        modifier = Modifier.weight(1f).height(38.dp).testTag("youtube_home_button"),
      ) {
        Icon(
          imageVector = Icons.Filled.PlayCircle,
          contentDescription = "Open YouTube",
          tint = CyberRose,
          modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
          text = "YouTube",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 11.sp,
          color = CyberTextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    // Hosted WebView container (service-scoped, isolated from 1s AutomationUiState recompositions)
    Surface(
      modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)),
      color = Color.White,
      border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.35f)),
    ) {
      LiveWebHostSlot(
        webViewManager = webViewManager,
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

@Composable
private fun LiveWebHostSlot(
  webViewManager: WebViewManager,
  modifier: Modifier = Modifier,
) {
  val activeTab by webViewManager.activeLiveWebTab.collectAsStateWithLifecycle()
  val viewerVersion by webViewManager.viewerVersion.collectAsStateWithLifecycle()
  val surfViewerVersion by webViewManager.surfViewerVersion.collectAsStateWithLifecycle()

  PersistentWebViewHost(
    webViewManager = webViewManager,
    activeTab = activeTab,
    viewerVersion = viewerVersion,
    surfViewerVersion = surfViewerVersion,
    modifier = modifier,
  )
}

@Composable
private fun PersistentWebViewHost(
  webViewManager: WebViewManager,
  activeTab: Int,
  viewerVersion: Int,
  surfViewerVersion: Int,
  modifier: Modifier = Modifier,
) {
  val stateKey = "$activeTab-$viewerVersion-$surfViewerVersion"
  var containerRef by remember { mutableStateOf<FrameLayout?>(null) }

  DisposableEffect(webViewManager) {
    onDispose {
      containerRef?.let { container ->
        webViewManager.detachPersistentContainer(container)
      }
    }
  }

  AndroidView(
    factory = { ctx ->
      FrameLayout(ctx).apply {
        setBackgroundColor(android.graphics.Color.WHITE)
      }.also { frame ->
        containerRef = frame
        frame.tag = stateKey
        webViewManager.syncPersistentContainer(activeTab, frame, ctx)
      }
    },
    update = { frame ->
      containerRef = frame
      if (frame.tag == stateKey) return@AndroidView
      frame.tag = stateKey
      webViewManager.syncPersistentContainer(activeTab, frame, frame.context)
    },
    modifier = modifier,
  )
}

@Composable
private fun WebTabChip(
  title: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ShimmerChipButton(
    selected = selected,
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    minHeight = 42.dp,
    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
    modifier = modifier.height(42.dp),
  ) {
    Text(
      text = title,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
      fontSize = 11.sp,
      color = if (selected) CyberTextPrimary else CyberTextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun ConsoleSection(
  logs: List<LogEntry>,
  onClearLogs: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val listState = rememberLazyListState()

  val lastLogId = logs.lastOrNull()?.id
  LaunchedEffect(lastLogId) {
    if (logs.isNotEmpty()) {
      val target = logs.lastIndex
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      if (target - lastVisible > 6) {
        listState.scrollToItem(target)
      } else {
        listState.animateScrollToItem(target)
      }
    }
  }

  Column(
    modifier = modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        PulsingStatusDot(color = CyberEmerald, active = logs.isNotEmpty(), size = 7.dp)
        Text(
          text = "LIVE ENGINE CONSOLE (${logs.size})",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
          color = CyberTextSecondary,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShimmerSmallButton(
          onClick = {
            val text =
              logs.joinToString("\n") { "${it.timestamp} ${it.level.tag} ${it.message}" }
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("AvisoPulse Logs", text))
            Toast.makeText(context, "Logs copied to clipboard", Toast.LENGTH_SHORT).show()
          },
          shape = RoundedCornerShape(10.dp),
          minHeight = 38.dp,
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          borderTint = CyberCyan.copy(alpha = 0.65f),
          modifier = Modifier.minimumInteractiveComponentSize().testTag("copy_logs_button"),
        ) {
          Icon(Icons.Filled.ContentCopy, contentDescription = "Copy Logs", tint = CyberCyan, modifier = Modifier.size(15.dp))
          Spacer(modifier = Modifier.width(5.dp))
          Text("Copy", fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
        }

        ShimmerSmallButton(
          onClick = onClearLogs,
          shape = RoundedCornerShape(10.dp),
          minHeight = 38.dp,
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          borderTint = CyberAmber.copy(alpha = 0.65f),
          modifier = Modifier.minimumInteractiveComponentSize().testTag("clear_logs_button"),
        ) {
          Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear Logs", tint = CyberAmber, modifier = Modifier.size(15.dp))
          Spacer(modifier = Modifier.width(5.dp))
          Text("Clear", fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
        }
      }
    }

    Surface(
      modifier = Modifier.weight(1f).fillMaxWidth(),
      shape = RoundedCornerShape(16.dp),
      color = CyberTerminalBg,
      border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.35f)),
    ) {
      if (logs.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(
            text = "Waiting for automation engine events...",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 12.sp,
            color = CyberTextMuted,
          )
        }
      } else {
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize().padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          items(logs, key = { it.id }) { entry ->
            val tagColor =
              when (entry.level) {
                LogLevel.STATE -> CyberAccent
                LogLevel.TIMER -> CyberCyan
                LogLevel.SUCCESS -> CyberEmerald
                LogLevel.WARN -> CyberAmber
                LogLevel.PROXY -> CyberPrimary
                LogLevel.INFO -> CyberTextSecondary
                LogLevel.SURF -> CyberEmerald
                LogLevel.SURF_WARN -> CyberAmber
              }
            Row(modifier = Modifier.fillMaxWidth()) {
              Text(
                text = "${entry.timestamp} ",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                color = CyberTextMuted,
              )
              Text(
                text = "${entry.level.tag} ",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = tagColor,
              )
              Text(
                text = entry.message,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                color = CyberTextPrimary,
              )
            }
          }
        }
      }
    }
  }
}
