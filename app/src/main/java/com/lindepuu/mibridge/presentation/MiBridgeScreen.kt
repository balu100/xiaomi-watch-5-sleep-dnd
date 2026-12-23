package com.lindepuu.mibridge.presentation

import android.text.format.DateUtils
import android.os.Build
import android.os.SystemClock
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import com.lindepuu.mibridge.sleep.SleepDndController
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.lindepuu.mibridge.R
import com.lindepuu.mibridge.sleep.SleepMonitor
import com.lindepuu.mibridge.sleep.SleepDiagnostics
import com.lindepuu.mibridge.sleep.AutoSleepDnd
import com.lindepuu.mibridge.manager.BridgeManager
import com.lindepuu.mibridge.manager.BridgeManager.ForegroundStatus
import com.lindepuu.mibridge.manager.ComplicationBridgeManager
import com.lindepuu.mibridge.presentation.theme.MiBridgeTheme

@Composable
fun MiBridgeScreen(statusVersion: Long, uiActive: Boolean) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(ComplicationBridgeManager.getSnapshot(context)) }
    var sleepForegroundStatus by remember {
        mutableStateOf(BridgeManager.KeepAliveServiceRunningHolder.foregroundStatus)
    }
    var sleepEnabled by remember { mutableStateOf(BridgeManager.isSleepMonitorEnabled(context)) }
    var sleepStatus by remember { mutableStateOf(SleepMonitor.getStatus()) }
    var autoEnabled by remember { mutableStateOf(BridgeManager.isAutoDndEnabled(context)) }
    var autoError by remember { mutableStateOf<String?>(null) }
    var autoOwned by remember { mutableStateOf(AutoSleepDnd.hasPendingOwnership(context)) }
    var cleanupPending by remember { mutableStateOf(AutoSleepDnd.isCleanupPending(context)) }

    var diagnosticLogging by remember { mutableStateOf(SleepDiagnostics.isEnabled(context)) }
    var logPreferenceError by remember { mutableStateOf(false) }
    var developerTools by remember { mutableStateOf(false) }
    var titleTaps by remember { mutableStateOf(0) }
    var lastTitleTap by remember { mutableStateOf(0L) }
    var dndAccess by remember { mutableStateOf(false) }
    var ownRule by remember { mutableStateOf("UNKNOWN") }
    val supportsDnd = Build.VERSION.SDK_INT >= 35

    fun refreshDndUi() {
        sleepForegroundStatus = BridgeManager.KeepAliveServiceRunningHolder.foregroundStatus
        sleepEnabled = BridgeManager.isSleepMonitorEnabled(context)
        sleepStatus = SleepMonitor.getStatus()
        autoEnabled = BridgeManager.isAutoDndEnabled(context)
        autoOwned = AutoSleepDnd.hasPendingOwnership(context)
        cleanupPending = AutoSleepDnd.isCleanupPending(context)
        dndAccess = supportsDnd && runCatching {
            SleepDndController.hasAccess(context)
        }.getOrDefault(false)
        ownRule = if (dndAccess) {
            SleepDndController.ownRuleState(context)
        } else "UNKNOWN"
    }

    val permissionSettings = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshDndUi()
        autoError = if (dndAccess) null else "DND access is required"
    }

    fun requestPermission() {
        try {
            permissionSettings.launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        } catch (_: RuntimeException) {
            autoError = "DND settings unavailable; grant access via ADB"
        }
    }

    LaunchedEffect(statusVersion, uiActive, developerTools) {
        if (!uiActive) return@LaunchedEffect
        diagnosticLogging = SleepDiagnostics.isEnabled(context)
        snapshot = ComplicationBridgeManager.getSnapshot(context)
        refreshDndUi()
    }

    val foregroundUnavailable = when (sleepForegroundStatus) {
        ForegroundStatus.NOT_RUNNING -> "Service starting or unavailable"
        ForegroundStatus.RUNNING -> null
        ForegroundStatus.PROMOTION_FAILED -> "Foreground service start failed"
    }

    val sleepSummary = when {
        cleanupPending || (autoOwned && !autoEnabled) -> "Recovery pending"
        !autoEnabled && ownRule == "ACTIVE" -> "App DND active (manual)"
        !autoEnabled && sleepEnabled -> "Diagnostics only"
        !autoEnabled -> "Disabled"
        !dndAccess -> "Permission required"
        foregroundUnavailable != null -> foregroundUnavailable
        !sleepStatus.startsWith("Subscribed") -> sleepStatus.substringBefore(" • ")
        sleepStatus.contains("ASLEEP (5)") -> when (ownRule) {
            "ACTIVE" -> "Asleep · app DND active"
            "INACTIVE" -> "Asleep · app DND inactive"
            else -> "Asleep · DND unconfirmed"
        }
        sleepStatus.contains("AWAKE (4)") -> when (ownRule) {
            "ACTIVE" -> "Awake · app DND active"
            "INACTIVE" -> "Awake"
            else -> "Awake · DND unconfirmed"
        }
        else -> "Waiting for sleep signal"
    }

    val bridgeSummary = when {
        !snapshot.enabled -> stringResource(R.string.status_paused)
        !snapshot.watchfaceInstalled -> "Xiaomi watch-face service unavailable"
        snapshot.foregroundPromotionFailed -> "Foreground service start failed"
        !snapshot.serviceRunning -> "Service starting or unavailable"
        snapshot.bindingInFlight -> stringResource(R.string.status_connecting)
        snapshot.bound -> stringResource(R.string.status_active)
        else -> stringResource(R.string.status_retrying)
    }

    MiBridgeTheme {
        val scrollState = rememberScrollState()
        ScreenScaffold(scrollState = scrollState) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(start = 14.dp, end = 14.dp, top = 26.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.header_title),
                    modifier = Modifier.padding(horizontal = 24.dp).clickable {
                        val now = SystemClock.uptimeMillis()
                        titleTaps = if (now - lastTitleTap > 2000L) 1 else titleTaps + 1
                        lastTitleTap = now
                        if (titleTaps >= 7) {
                            developerTools = !developerTools
                            titleTaps = 0
                        }
                    },
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center
                )

                SwitchButton(
                    checked = snapshot.enabled,
                    onCheckedChange = { enabled ->
                        ComplicationBridgeManager.setBridgeEnabled(context, enabled)
                        snapshot = ComplicationBridgeManager.getSnapshot(context)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.toggle_bridge_title)) },
                    secondaryLabel = { Text(bridgeSummary) }
                )

                if (supportsDnd) {
                    SwitchButton(
                        checked = autoEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled && !runCatching {
                                    SleepDndController.hasAccess(context)
                                }.getOrDefault(false)) {
                                requestPermission()
                            } else {
                                autoError = try {
                                    BridgeManager.setAutoDndEnabled(context, enabled)
                                    null
                                } catch (e: Exception) {
                                    e.message ?: "DND setup failed"
                                }
                            }
                            refreshDndUi()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.toggle_auto_dnd_title)) },
                        secondaryLabel = { Text(sleepSummary) }
                    )
                    if (!dndAccess) {
                        Button(
                            onClick = { requestPermission() },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.dnd_grant_access)) }
                    }
                    if (cleanupPending || (autoOwned && !autoEnabled)) {
                        Text(
                            "App DND cleanup is not confirmed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        Button(
                            onClick = {
                                autoError = try {
                                    if (AutoSleepDnd.release(context, "user cleanup")) null
                                    else "Cleanup still pending"
                                } catch (e: Exception) {
                                    e.message ?: "Cleanup failed"
                                }
                                refreshDndUi()
                            },
                            enabled = dndAccess,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Retry cleanup") }
                    }
                    // A manual test can outlive the hidden developer menu.
                    // Give the user a direct OFF action without affecting native DND.
                    if (!autoEnabled && !autoOwned && ownRule == "ACTIVE") {
                        Button(onClick = {
                            autoError = try {
                                SleepDndController.setEnabled(context, false)
                                null
                            } catch (e: Exception) {
                                e.message ?: "App DND OFF request failed"
                            }
                            refreshDndUi()
                        }, modifier = Modifier.fillMaxWidth()) { Text("Turn off app DND") }
                    }
                    autoError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Text("Auto Sleep DND requires Android 15+",
                        style = MaterialTheme.typography.bodySmall)
                }

                if (snapshot.enabled) {
                    Text(
                        stringResource(R.string.hint_switch_watchface),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                    snapshot.lastError?.let {
                        if (!snapshot.foregroundPromotionFailed) {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }

                // Preserve existing diagnostic-only opt-ins on upgrade, but
                // make their background activity visible and easy to stop.
                if (sleepEnabled && !autoEnabled) {
                    Text(foregroundUnavailable ?: "Sleep diagnostics running (no automation)",
                        style = MaterialTheme.typography.bodySmall)
                    Button(onClick = {
                        BridgeManager.setSleepMonitorEnabled(context, false)
                        refreshDndUi()
                    }, modifier = Modifier.fillMaxWidth()) { Text("Stop diagnostics") }
                }

                if (developerTools) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Developer tools", style = MaterialTheme.typography.titleSmall)
                    StatusCard(
                        title = bridgeSummary,
                        subtitle = buildSubtitle(snapshot),
                        note = snapshot.lastError,
                        isOk = snapshot.enabled && snapshot.serviceRunning && snapshot.bound,
                        modifier = Modifier.fillMaxWidth()
                    )
                    SwitchButton(
                        checked = sleepEnabled,
                        enabled = !autoEnabled,
                        onCheckedChange = { enabled ->
                            BridgeManager.setSleepMonitorEnabled(context, enabled)
                            refreshDndUi()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.toggle_sleep_title)) },
                        secondaryLabel = { Text(if (sleepEnabled) foregroundUnavailable ?: sleepStatus else
                            stringResource(R.string.toggle_sleep_desc)) }
                    )
                    DndTestControls(autoEnabled)
                    Button(onClick = { developerTools = false },
                        modifier = Modifier.fillMaxWidth()) { Text("Hide developer tools") }
                }

                if (SleepDiagnostics.isAvailable(context)) {
                    SwitchButton(
                        checked = diagnosticLogging,
                        onCheckedChange = { enabled ->
                            logPreferenceError = !SleepDiagnostics.setEnabled(context, enabled)
                            diagnosticLogging = SleepDiagnostics.isEnabled(context)
                            if (diagnosticLogging) {
                                refreshDndUi()
                                SleepDiagnostics.critical(context,
                                    "Capture snapshot: monitor=" + sleepEnabled + " auto=" + autoEnabled +
                                        " foreground=" + sleepForegroundStatus + " status=" + sleepStatus +
                                        " owned=" + autoOwned + " cleanupPending=" + cleanupPending +
                                        " rule=" + ownRule)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.toggle_sleep_logs_title)) },
                        secondaryLabel = { Text(stringResource(if (logPreferenceError)
                            R.string.sleep_logs_unsaved else if (diagnosticLogging)
                            R.string.sleep_logs_on else R.string.sleep_logs_off)) }
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun StatusCard(
    title: String,
    subtitle: String,
    note: String?,
    isOk: Boolean,
    modifier: Modifier = Modifier
) {
    val containerColor = if (isOk) MaterialTheme.colorScheme.surfaceContainer
    else MaterialTheme.colorScheme.surfaceContainerHigh
    val accentColor = if (isOk) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.error

    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .background(containerColor)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(
                    id = if (isOk) R.drawable.ic_check_circle else R.drawable.ic_warning
                ),
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isOk) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.error
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!note.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

private fun buildSubtitle(snapshot: ComplicationBridgeManager.BridgeSnapshot): String {
    if (!snapshot.watchfaceInstalled) {
        return "Xiaomi watch-face package not found."
    }
    val since = if (snapshot.lastEventAtMs > 0L) {
        DateUtils.getRelativeTimeSpanString(
            snapshot.lastEventAtMs,
            System.currentTimeMillis(),
            DateUtils.SECOND_IN_MILLIS,
            DateUtils.FORMAT_ABBREV_RELATIVE
        ).toString()
    } else {
        "never"
    }
    val serviceStatus = when {
        snapshot.foregroundPromotionFailed -> "foreground start failed"
        snapshot.serviceRunning -> "running"
        else -> "stopped"
    }
    return "Service: $serviceStatus" +
        " • Binding: ${if (snapshot.bound) "held" else if (snapshot.bindingInFlight) "connecting" else "down"}" +
        " • Status updated: $since"
}
