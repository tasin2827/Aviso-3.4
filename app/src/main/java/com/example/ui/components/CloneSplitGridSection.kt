package com.example.ui.components

import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.CloneStorageRepository
import com.example.model.AutomationUiState
import com.example.model.CloneProfile
import com.example.model.CloneProxySettings
import com.example.model.CloneRunState
import com.example.model.CloneStatus
import com.example.model.EngineStatus
import com.example.service.BaseCloneWorkerService
import com.example.ui.theme.CyberAccent
import com.example.ui.theme.CyberAmber
import com.example.ui.theme.CyberCardSurface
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
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun CloneSplitGridSection(
  mainState: AutomationUiState,
  storage: CloneStorageRepository,
  onOpenMainLiveWeb: () -> Unit,
  onStartMain: () -> Unit,
  onStopMain: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  var isForeground by remember { mutableStateOf(true) }
  var refreshTick by remember { mutableIntStateOf(0) }
  var profiles by remember { mutableStateOf(storage.loadProfiles()) }
  var statuses by remember { mutableStateOf<Map<Int, CloneStatus>>(emptyMap()) }
  var proxies by remember { mutableStateOf<Map<Int, CloneProxySettings>>(emptyMap()) }
  var previews by remember { mutableStateOf<Map<Int, Bitmap?>>(emptyMap()) }

  var menuExpanded by remember { mutableStateOf(false) }
  var showBulkProxyDialog by remember { mutableStateOf(false) }
  var settingsTargetProfile by remember { mutableStateOf<CloneProfile?>(null) }
  var deleteTargetProfile by remember { mutableStateOf<CloneProfile?>(null) }

  DisposableEffect(lifecycleOwner) {
    val obs =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> isForeground = true
          Lifecycle.Event.ON_STOP -> isForeground = false
          else -> Unit
        }
      }
    lifecycleOwner.lifecycle.addObserver(obs)
    onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
  }

  LaunchedEffect(isForeground, refreshTick) {
    while (isForeground) {
      val loadedProfiles = storage.loadProfiles()
      profiles = loadedProfiles
      statuses = loadedProfiles.associate { it.slotId to storage.loadStatus(it.slotId) }
      proxies = loadedProfiles.associate { it.slotId to storage.loadProxySettings(it.slotId) }
      previews = loadedProfiles.associate { it.slotId to storage.loadPreviewBitmap(it.slotId) }
      delay(2500L)
    }
  }

  val duplicateIps = remember(statuses, proxies) { storage.detectDuplicateIps(statuses, proxies) }
  val totalProfiles = 1 + profiles.size
  val anyCloneRunning =
    statuses.values.any {
      it.runState == CloneRunState.RUNNING || it.runState == CloneRunState.STARTING
    }
  val allRunning = mainState.isRunning || anyCloneRunning

  Column(
    modifier = modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // Split Toolbar
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = CyberCardSurface.copy(alpha = 0.92f),
      border = BorderStroke(1.dp, CyberAccent.copy(alpha = 0.35f)),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = "Split · $totalProfiles",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
          color = CyberTextPrimary,
          modifier = Modifier.weight(1f),
        )
        ShimmerSmallButton(
          onClick = {
            val created = storage.addNextClone()
            if (created != null) {
              refreshTick++
              Toast.makeText(context, "Created ${created.name}", Toast.LENGTH_SHORT).show()
            } else {
              Toast.makeText(context, "Maximum 30 clones reached", Toast.LENGTH_SHORT).show()
            }
          },
          borderTint = CyberAccent.copy(alpha = 0.8f),
          minHeight = 38.dp,
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
          modifier = Modifier.minimumInteractiveComponentSize().testTag("split_add_clone_button"),
        ) {
          Icon(Icons.Filled.Add, contentDescription = "Add Clone", tint = CyberAccent, modifier = Modifier.size(15.dp))
          Spacer(modifier = Modifier.width(3.dp))
          Text("Clone", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
        }
        ShimmerSmallButton(
          onClick = {
            if (allRunning) {
              onStopMain()
              profiles.forEach { BaseCloneWorkerService.stopClone(context, it.slotId) }
            } else {
              onStartMain()
              profiles.forEach { p ->
                val hrs = statuses[p.slotId]?.selectedHours?.takeIf { it != 0 } ?: 4
                BaseCloneWorkerService.startClone(context, p.slotId, hrs)
              }
            }
            refreshTick++
          },
          borderTint = if (allRunning) CyberRose.copy(alpha = 0.8f) else CyberEmerald.copy(alpha = 0.8f),
          minHeight = 38.dp,
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
          modifier = Modifier.minimumInteractiveComponentSize().testTag("split_start_stop_all_button"),
        ) {
          Icon(
            imageVector = if (allRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
            contentDescription = if (allRunning) "Stop All" else "Start All",
            tint = if (allRunning) CyberRose else CyberEmerald,
            modifier = Modifier.size(15.dp),
          )
          Spacer(modifier = Modifier.width(3.dp))
          Text(
            if (allRunning) "Stop All" else "Start All",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = CyberTextPrimary,
          )
        }
        Box {
          IconButton(
            onClick = { menuExpanded = true },
            modifier = Modifier.minimumInteractiveComponentSize().testTag("split_more_menu_button"),
          ) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More clone options", tint = CyberTextPrimary)
          }
          DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            containerColor = CyberSurfaceElevated,
          ) {
            DropdownMenuItem(
              text = { Text("Bulk Assign Proxies", color = CyberTextPrimary) },
              onClick = {
                menuExpanded = false
                showBulkProxyDialog = true
              },
            )
          }
        }
      }
    }

    Text(
      text = "Save up to 30 clones; run 2–5 simultaneously depending on phone RAM.",
      fontSize = 10.sp,
      color = CyberTextMuted,
      modifier = Modifier.padding(horizontal = 4.dp),
    )

    // Dynamic Auto-Scaling Split Grid
    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
      val slotItems = remember(profiles) { listOf(0) + profiles.map { it.slotId } }
      val cardModifierBase = Modifier.fillMaxWidth()

      @Composable
      fun renderSlot(slotId: Int, mod: Modifier) {
        if (slotId == 0) {
          MainProfileTile(
            state = mainState,
            onOpenLiveWeb = onOpenMainLiveWeb,
            onStart = onStartMain,
            onStop = onStopMain,
            modifier = mod,
          )
        } else {
          val profile = profiles.firstOrNull { it.slotId == slotId } ?: return
          val st = statuses[slotId] ?: CloneStatus(slotId = slotId)
          val px = proxies[slotId] ?: CloneProxySettings(slotId = slotId)
          val bmp = previews[slotId]
          val ip = st.externalIp.ifBlank { px.lastVerifiedIp }
          val isDup = ip.isNotBlank() && ip in duplicateIps
          CloneProfileTile(
            profile = profile,
            status = st,
            proxySettings = px,
            previewBitmap = bmp,
            isDuplicateIp = isDup,
            onOpenWorkspace = {
              runCatching {
                val cls = Class.forName("com.example.ui.CloneWorkspaceActivity${profile.slotId}")
                context.startActivity(Intent(context, cls))
              }
            },
            onStart = {
              BaseCloneWorkerService.startClone(context, profile.slotId, st.selectedHours.takeIf { it != 0 } ?: 4)
              refreshTick++
            },
            onStop = {
              BaseCloneWorkerService.stopClone(context, profile.slotId)
              refreshTick++
            },
            onOpenSettings = { settingsTargetProfile = profile },
            onDelete = { deleteTargetProfile = profile },
            modifier = mod,
          )
        }
      }

      when (slotItems.size) {
        1 -> {
          renderSlot(slotItems[0], cardModifierBase.fillMaxSize())
        }
        2 -> {
          Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            renderSlot(slotItems[0], cardModifierBase.weight(1f))
            renderSlot(slotItems[1], cardModifierBase.weight(1f))
          }
        }
        3 -> {
          Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            renderSlot(slotItems[0], cardModifierBase.weight(1f))
            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              renderSlot(slotItems[1], Modifier.weight(1f).fillMaxSize())
              renderSlot(slotItems[2], Modifier.weight(1f).fillMaxSize())
            }
          }
        }
        4 -> {
          Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              renderSlot(slotItems[0], Modifier.weight(1f).fillMaxSize())
              renderSlot(slotItems[1], Modifier.weight(1f).fillMaxSize())
            }
            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              renderSlot(slotItems[2], Modifier.weight(1f).fillMaxSize())
              renderSlot(slotItems[3], Modifier.weight(1f).fillMaxSize())
            }
          }
        }
        else -> {
          Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            slotItems.chunked(2).forEach { rowSlots ->
              Row(
                modifier = Modifier.fillMaxWidth().height(250.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                renderSlot(rowSlots[0], Modifier.weight(1f).fillMaxSize())
                if (rowSlots.size > 1) {
                  renderSlot(rowSlots[1], Modifier.weight(1f).fillMaxSize())
                } else {
                  Spacer(modifier = Modifier.weight(1f))
                }
              }
            }
            Spacer(modifier = Modifier.height(8.dp))
          }
        }
      }
    }
  }

  settingsTargetProfile?.let { target ->
    CloneSettingsSheet(
      profile = target,
      proxySettings = proxies[target.slotId] ?: CloneProxySettings(slotId = target.slotId),
      duplicateIps = duplicateIps,
      onSave = { updatedProfile, updatedProxy ->
        storage.updateProfile(updatedProfile)
        storage.saveProxySettings(updatedProxy)
        BaseCloneWorkerService.reloadCloneConfig(context, updatedProfile.slotId)
        settingsTargetProfile = null
        refreshTick++
      },
      onDismiss = { settingsTargetProfile = null },
    )
  }

  deleteTargetProfile?.let { target ->
    AlertDialog(
      onDismissRequest = { deleteTargetProfile = null },
      containerColor = CyberSurfaceElevated,
      title = { Text("Delete ${target.name}?", color = CyberTextPrimary, fontWeight = FontWeight.Bold) },
      text = {
        Text(
          "This will stop the clone worker and delete its saved profile and proxy configuration.",
          color = CyberTextSecondary,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            BaseCloneWorkerService.stopClone(context, target.slotId)
            storage.deleteClone(target.slotId)
            deleteTargetProfile = null
            refreshTick++
          },
        ) {
          Text("Delete", color = CyberRose, fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { deleteTargetProfile = null }) {
          Text("Cancel", color = CyberTextSecondary)
        }
      },
    )
  }

  if (showBulkProxyDialog) {
    var bulkText by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showBulkProxyDialog = false },
      containerColor = CyberSurfaceElevated,
      title = { Text("Bulk Assign Proxies", color = CyberTextPrimary, fontWeight = FontWeight.Bold) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            "Paste one proxy per line (ip:port:user:pass or socks5://user:pass@ip:port). Assigned in order to Clone #1, #2, etc.",
            fontSize = 11.sp,
            color = CyberTextSecondary,
          )
          OutlinedTextField(
            value = bulkText,
            onValueChange = { bulkText = it },
            placeholder = { Text("1.2.3.4:1080:user:pass\n5.6.7.8:8080:user:pass") },
            minLines = 5,
            maxLines = 10,
            colors =
              OutlinedTextFieldDefaults.colors(
                focusedBorderColor = CyberAccent,
                unfocusedBorderColor = CyberSurfaceBorder,
                focusedTextColor = CyberTextPrimary,
                unfocusedTextColor = CyberTextPrimary,
                focusedContainerColor = CyberFieldBg,
                unfocusedContainerColor = CyberFieldBg,
              ),
            modifier = Modifier.fillMaxWidth().testTag("bulk_proxy_input"),
          )
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            val count = storage.bulkAssignProxies(bulkText)
            showBulkProxyDialog = false
            refreshTick++
            Toast.makeText(context, "Assigned proxies to $count clone(s)", Toast.LENGTH_SHORT).show()
          },
        ) {
          Text("Assign", color = CyberAccent, fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { showBulkProxyDialog = false }) {
          Text("Cancel", color = CyberTextSecondary)
        }
      },
    )
  }
}

@Composable
private fun MainProfileTile(
  state: AutomationUiState,
  onOpenLiveWeb: () -> Unit,
  onStart: () -> Unit,
  onStop: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val statusColor =
    when (state.status) {
      EngineStatus.RUNNING -> CyberEmerald
      EngineStatus.PAUSED_CAPTCHA, EngineStatus.PAUSED_PROXY_LOCK -> CyberRose
      EngineStatus.PAUSED_LOGIN -> CyberAmber
      else -> CyberTextMuted
    }
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = CyberCardSurface.copy(alpha = 0.94f),
    border = BorderStroke(1.2.dp, CyberAccent.copy(alpha = 0.65f)),
    modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onOpenLiveWeb).testTag("split_card_main"),
  ) {
    Column(
      modifier = Modifier.fillMaxSize().padding(12.dp),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "#0 Main",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.ExtraBold,
          fontSize = 13.sp,
          color = CyberAccent,
        )
        TileBadge(text = if (state.isRunning) "RUNNING" else "IDLE", color = statusColor)
      }

      Column(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Icon(Icons.Filled.Web, contentDescription = "Main WebView", tint = CyberAccent, modifier = Modifier.size(34.dp))
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          text = state.currentStateLabel,
          fontSize = 11.sp,
          color = CyberTextSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = state.proxyStatusPill,
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
          color = CyberCyan,
          maxLines = 1,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "YT ${state.sessionTasks} · SF ${state.surfSessionTasks} · ₽${String.format(Locale.US, "%.2f", state.balanceRub)}",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
          color = CyberEmerald,
          maxLines = 1,
        )
      }

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ShimmerSmallButton(
          onClick = { if (state.isRunning) onStop() else onStart() },
          borderTint = if (state.isRunning) CyberRose else CyberEmerald,
          minHeight = 36.dp,
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
          modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
        ) {
          Icon(
            imageVector = if (state.isRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
            contentDescription = if (state.isRunning) "Stop Main" else "Start Main",
            tint = if (state.isRunning) CyberRose else CyberEmerald,
            modifier = Modifier.size(14.dp),
          )
          Spacer(modifier = Modifier.width(3.dp))
          Text(if (state.isRunning) "Stop" else "Start", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberTextPrimary)
        }
        ShimmerSmallButton(
          onClick = onOpenLiveWeb,
          borderTint = CyberAccent,
          minHeight = 36.dp,
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
          modifier = Modifier.minimumInteractiveComponentSize(),
        ) {
          Icon(Icons.Filled.OpenInFull, contentDescription = "Open Main Workspace", tint = CyberAccent, modifier = Modifier.size(14.dp))
        }
      }
    }
  }
}

@Composable
private fun CloneProfileTile(
  profile: CloneProfile,
  status: CloneStatus,
  proxySettings: CloneProxySettings,
  previewBitmap: Bitmap?,
  isDuplicateIp: Boolean,
  onOpenWorkspace: () -> Unit,
  onStart: () -> Unit,
  onStop: () -> Unit,
  onOpenSettings: () -> Unit,
  onDelete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isRunning = status.runState == CloneRunState.RUNNING || status.runState == CloneRunState.STARTING
  val stateColor =
    when (status.runState) {
      CloneRunState.RUNNING -> CyberEmerald
      CloneRunState.STARTING -> CyberCyan
      CloneRunState.PAUSED_LOGIN, CloneRunState.PAUSED_CAPTCHA -> CyberAmber
      CloneRunState.PROXY_ERROR -> CyberRose
      else -> CyberTextMuted
    }
  val ipLabel = status.externalIp.ifBlank { proxySettings.lastVerifiedIp }.ifBlank {
    if (proxySettings.useProxy) "PROXY" else "DIRECT"
  }

  Surface(
    shape = RoundedCornerShape(16.dp),
    color = CyberCardSurface.copy(alpha = 0.94f),
    border = BorderStroke(1.dp, if (isDuplicateIp) CyberAmber.copy(alpha = 0.75f) else CyberSurfaceBorder),
    modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onOpenWorkspace).testTag("split_card_clone_${profile.slotId}"),
  ) {
    Column(
      modifier = Modifier.fillMaxSize().padding(8.dp),
      verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "#${profile.slotId} ${profile.name}",
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          color = CyberTextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        TileBadge(text = status.runState.label, color = stateColor)
      }

      // Live snapshot thumbnail
      Box(
        modifier =
          Modifier.weight(1f)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CyberFieldBg),
        contentAlignment = Alignment.Center,
      ) {
        if (previewBitmap != null) {
          Image(
            bitmap = previewBitmap.asImageBitmap(),
            contentDescription = "Clone #${profile.slotId} preview",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Text(
            text = status.statusMessage,
            fontSize = 10.sp,
            color = CyberTextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(6.dp),
          )
        }
        // IP pill overlay
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = Color.Black.copy(alpha = 0.72f),
          modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            if (isDuplicateIp) {
              Icon(Icons.Filled.Warning, contentDescription = "Duplicate IP", tint = CyberAmber, modifier = Modifier.size(11.dp))
            }
            Text(
              text = ipLabel,
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 9.sp,
              color = if (isDuplicateIp) CyberAmber else CyberCyan,
              maxLines = 1,
            )
          }
        }
      }

      Text(
        text = "YT ${status.ytCompleted} · SF ${status.sfCompleted} · ₽${String.format(Locale.US, "%.2f", status.balanceRub)}",
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 9.sp,
        color = CyberEmerald,
        maxLines = 1,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        IconButton(
          onClick = { if (isRunning) onStop() else onStart() },
          modifier = Modifier.minimumInteractiveComponentSize().size(36.dp).testTag("clone_card_toggle_${profile.slotId}"),
        ) {
          Icon(
            imageVector = if (isRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
            contentDescription = if (isRunning) "Stop Clone" else "Start Clone",
            tint = if (isRunning) CyberRose else CyberEmerald,
            modifier = Modifier.size(18.dp),
          )
        }
        IconButton(
          onClick = onOpenWorkspace,
          modifier = Modifier.minimumInteractiveComponentSize().size(36.dp),
        ) {
          Icon(Icons.Filled.OpenInFull, contentDescription = "Open Fullscreen", tint = CyberCyan, modifier = Modifier.size(16.dp))
        }
        IconButton(
          onClick = onOpenSettings,
          modifier = Modifier.minimumInteractiveComponentSize().size(36.dp),
        ) {
          Icon(Icons.Filled.Settings, contentDescription = "Clone Settings", tint = CyberAccent, modifier = Modifier.size(16.dp))
        }
        IconButton(
          onClick = onDelete,
          modifier = Modifier.minimumInteractiveComponentSize().size(36.dp),
        ) {
          Icon(Icons.Filled.Delete, contentDescription = "Delete Clone", tint = CyberRose.copy(alpha = 0.8f), modifier = Modifier.size(16.dp))
        }
      }
    }
  }
}

@Composable
private fun TileBadge(text: String, color: Color) {
  Surface(
    shape = RoundedCornerShape(50),
    color = color.copy(alpha = 0.16f),
    border = BorderStroke(1.dp, color.copy(alpha = 0.55f)),
  ) {
    Text(
      text = text,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 8.sp,
      color = color,
      modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
      maxLines = 1,
    )
  }
}
